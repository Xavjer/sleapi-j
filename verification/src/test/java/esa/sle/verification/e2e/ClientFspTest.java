package esa.sle.verification.e2e;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.iop.ISLE_Bind;
import ccsds.sle.api.isle.iop.ISLE_Stop;
import ccsds.sle.api.isle.iop.ISLE_Unbind;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isle.it.SLE_SlduStatusNotification;
import ccsds.sle.api.isle.it.SLE_YesNo;
import ccsds.sle.api.isle.iutl.ISLE_Time;
import ccsds.sle.api.isrv.ifsp.IFSP_InvokeDirective;
import ccsds.sle.api.isrv.ifsp.IFSP_SIUpdate;
import ccsds.sle.api.isrv.ifsp.IFSP_Start;
import ccsds.sle.api.isrv.ifsp.IFSP_TransferData;
import ccsds.sle.api.isrv.ifsp.types.FSP_Directive;
import ccsds.sle.api.isrv.ifsp.types.FSP_FopAlert;
import ccsds.sle.api.isrv.ifsp.types.FSP_InvokeDirectiveDiagnostic;
import ccsds.sle.api.isrv.ifsp.types.FSP_ProductionStatus;
import ccsds.sle.api.isrv.ifsp.types.FSP_TransmissionMode;
import esa.sle.client.Authentication;
import esa.sle.client.FspDirective;
import esa.sle.client.FspEvent;
import esa.sle.client.FspPacket;
import esa.sle.client.FspParameter;
import esa.sle.client.FspProvider;
import esa.sle.client.FspReceipt;
import esa.sle.client.FspUser;
import esa.sle.client.MuxControl;
import esa.sle.client.Secret;
import esa.sle.client.SleConfig;
import esa.sle.client.SleException;
import esa.sle.client.SleUser;
import esa.sle.verification.support.CdsTime;

/** Phase 4: FSP with the user written against the client API and the provider against the core. */
@Timeout(120)
class ClientFspTest
{
    private static final Duration WAIT = Duration.ofSeconds(10);

    private static final long MAX_BUFFER = 100_000;

    @TempDir
    Path dir;

    private static ISLE_Time time(SleNode node, int second) throws SleApiException
    {
        ISLE_Time time = node.util().createTime(ISLE_Time.class);
        time.setCDS(CdsTime.of(LocalDateTime.of(2026, 12, 1, 16, 0, second)));
        return time;
    }

    private static Instant instant(int second)
    {
        return LocalDateTime.of(2026, 12, 1, 16, 0, second).toInstant(ZoneOffset.UTC);
    }

    private static <T> T done(CompletableFuture<T> future) throws Exception
    {
        return future.get(WAIT.toMillis(), TimeUnit.MILLISECONDS);
    }

    private static void await(List<?> list, int size) throws InterruptedException
    {
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (list.size() < size && System.nanoTime() < deadline)
        {
            Thread.sleep(20);
        }
        assertEquals(size, list.size(), "received " + list);
    }

    @Test
    void lifecycle() throws Exception
    {
        int port = ConfigFiles.freePort();
        SleConfig config = SleConfig.builder()
                .local(ConfigFiles.USER_ID, Secret.hex(ConfigFiles.USER_PASSWORD))
                .peer(ConfigFiles.PROVIDER_ID, Secret.hex(ConfigFiles.PROVIDER_PASSWORD), Authentication.ALL)
                .responderPort(ConfigFiles.PORT_NAME, "127.0.0.1", port)
                .build();
        try (SleNode providerNode = SleNode.provider(this.dir, port);
             SleUser sle = SleUser.start(config))
        {
            SLE_ApplicationIdentifier type = SLE_ApplicationIdentifier.sleAI_fwdTcSpacePkt;
            SleNode.ServiceInstance provider = providerNode.create(type, 5, providerNode.siiFor(type, 5));
            FspEndToEndTest.configure(provider);
            provider.configCompleted();
            IFSP_SIUpdate update = provider.admin.queryInterface(IFSP_SIUpdate.class);

            try (FspUser fsp = sle.fsp(provider.sii()))
            {
                List<FspEvent> events = new CopyOnWriteArrayList<>();
                fsp.onEvent(events::add);

                CompletableFuture<Void> bound = fsp.bind();
                ISLE_Bind bind = provider.events.expectInvoke(ISLE_Bind.class, SLE_OpType.sleOT_bind);
                bind.setPositiveResult();
                provider.respond(bind);
                done(bound);
                update.productionStatusChange(FSP_ProductionStatus.fspPS_operationalBd, null,
                                              FSP_FopAlert.fspFA_noAlert, MAX_BUFFER, false);

                CompletableFuture<Void> started = fsp.start();
                IFSP_Start start = provider.events.expectInvoke(IFSP_Start.class, SLE_OpType.sleOT_start);
                assertEquals(0, start.getFirstPacketId());
                start.setStartProductionTime(time(providerNode, 0));
                start.setStopProductionTime(time(providerNode, 59));
                start.setPositiveResult();
                provider.respond(start);
                done(started);

                byte[] packet = FspEndToEndTest.packet(1, 0);
                CompletableFuture<FspReceipt> sent = fsp.transferData(FspPacket.expedited(packet).map(1)
                        .notifyOn(FspPacket.Notification.PROCESSING_STARTED, FspPacket.Notification.RADIATED));
                IFSP_TransferData td = provider.events.expectInvoke(IFSP_TransferData.class,
                                                                    SLE_OpType.sleOT_transferData);
                assertEquals(0, td.getPacketId());
                assertArrayEquals(packet, td.getData());
                assertEquals(FSP_TransmissionMode.fspTM_expedited, td.getTransmissionMode());
                assertEquals(1, td.getMapId());
                assertEquals(SLE_YesNo.sleYN_No, td.getBlocking());
                assertEquals(SLE_SlduStatusNotification.sleSN_produceNotification, td.getRadiatedNotification());
                assertEquals(SLE_SlduStatusNotification.sleSN_doNotProduceNotification,
                             td.getAcknowledgedNotification());
                td.setPositiveResult();
                td.setExpectedPacketId(1);
                td.setPacketBufferAvailable(MAX_BUFFER - 16);
                provider.respond(td);
                assertEquals(new FspReceipt(0, MAX_BUFFER - 16), done(sent));

                update.packetStarted(0, FSP_TransmissionMode.fspTM_expedited, time(providerNode, 1), MAX_BUFFER - 16,
                                     true);
                update.packetRadiated(0, FSP_TransmissionMode.fspTM_expedited, time(providerNode, 2), true);
                await(events, 2);
                assertEquals(new FspEvent.ProcessingStarted(0, instant(1)), events.get(0));
                assertEquals(0, assertInstanceOf(FspEvent.Radiated.class, events.get(1)).packetId());

                // directives go to the provider application
                CompletableFuture<Long> directive = fsp.invokeDirective(new FspDirective.SetVs(5));
                IFSP_InvokeDirective setVs = provider.events.expectInvoke(IFSP_InvokeDirective.class,
                                                                          SLE_OpType.sleOT_invokeDirective);
                assertEquals(0, setVs.getDirectiveId());
                assertEquals(FSP_Directive.fspDV_setVS, setVs.getDirective());
                assertEquals(5, setVs.getVS());
                setVs.setPositiveResult();
                setVs.setExpectedDirectiveId(1);
                provider.respond(setVs);
                assertEquals(Long.valueOf(0), done(directive));

                CompletableFuture<Long> second = fsp.invokeDirective(new FspDirective.ModifyMapMuxControl(
                        new MuxControl.PollingVector(List.of(1, 2, 1))));
                IFSP_InvokeDirective mux = provider.events.expectInvoke(IFSP_InvokeDirective.class,
                                                                        SLE_OpType.sleOT_invokeDirective);
                assertEquals(1, mux.getDirectiveId());
                assertArrayEquals(new long[] { 1, 2, 1 }, mux.getPollingVector());
                mux.setInvokeDirectiveDiagnostic(FSP_InvokeDirectiveDiagnostic.fspID_directiveInvocationNotAllowed);
                mux.setExpectedDirectiveId(1);
                provider.respond(mux);
                CompletionException rejected = assertThrows(CompletionException.class, () -> second.orTimeout(10, TimeUnit.SECONDS).join());
                assertEquals(FSP_InvokeDirectiveDiagnostic.fspID_directiveInvocationNotAllowed.toString(),
                             assertInstanceOf(SleException.class, rejected.getCause()).diagnostic());
                assertEquals(Optional.of(FspProvider.DirectiveRejection.NOT_ALLOWED),
                             ((SleException) rejected.getCause()).rejection());

                // answered by the provider API itself
                assertEquals(Long.valueOf(500), done(fsp.getParameter(FspParameter.MAXIMUM_PACKET_LENGTH)));
                assertEquals(List.of(1, 2, 3, 4), done(fsp.getParameter(FspParameter.APID_LIST)));
                assertEquals(List.of(2, 3, 4, 1), done(fsp.getParameter(FspParameter.MAP_LIST)));
                assertEquals(Optional.of(Duration.ofSeconds(1)), done(fsp.getParameter(FspParameter.BLOCKING_TIMEOUT)));
                assertEquals(Boolean.TRUE, done(fsp.getParameter(FspParameter.BLOCKING_PERMITTED)));
                assertEquals(FspParameter.MuxScheme.FIFO, done(fsp.getParameter(FspParameter.VC_MUX_SCHEME)));
                assertEquals(new MuxControl.Fifo(), done(fsp.getParameter(FspParameter.MAP_MUX_CONTROL)));
                assertEquals(Duration.ofMillis(1), done(fsp.getParameter(FspParameter.T1_INITIAL)));
                assertEquals(Long.valueOf(3), done(fsp.getParameter(FspParameter.FOP_SLIDING_WINDOW)));
                assertEquals(FspParameter.FopState.ACTIVE, done(fsp.getParameter(FspParameter.FOP_STATE)));
                assertEquals(FspDirective.TimeoutType.TERMINATE_AD, done(fsp.getParameter(FspParameter.TIMEOUT_TYPE)));
                assertEquals(FspParameter.PermittedTransmissionMode.ANY,
                             done(fsp.getParameter(FspParameter.PERMITTED_TRANSMISSION_MODE)));
                assertEquals(Boolean.FALSE, done(fsp.getParameter(FspParameter.DIRECTIVE_INVOCATION_ONLINE)));
                assertEquals(Long.valueOf(1), done(fsp.getParameter(FspParameter.EXPECTED_PACKET_ID)));
                assertEquals(Long.valueOf(1), done(fsp.getParameter(FspParameter.EXPECTED_DIRECTIVE_ID)));

                done(fsp.statusReportNow());
                await(events, 3);
                FspEvent.StatusReport report = assertInstanceOf(FspEvent.StatusReport.class, events.get(2));
                assertEquals(1, report.bdPacketsReceived(), report.toString());
                assertEquals(FspEvent.ProductionStatus.OPERATIONAL_BD, report.production());

                CompletableFuture<Void> stopped = fsp.stop();
                ISLE_Stop stop = provider.events.expectInvoke(ISLE_Stop.class, SLE_OpType.sleOT_stop);
                stop.setPositiveResult();
                provider.respond(stop);
                done(stopped);

                CompletableFuture<Void> unbound = fsp.unbind();
                ISLE_Unbind unbind = provider.events.expectInvoke(ISLE_Unbind.class, SLE_OpType.sleOT_unbind);
                unbind.setPositiveResult();
                provider.respond(unbind);
                done(unbound);
            }
        }
    }
}
