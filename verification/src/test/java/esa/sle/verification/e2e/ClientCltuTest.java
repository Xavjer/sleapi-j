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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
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
import ccsds.sle.api.isle.iutl.ISLE_Time;
import ccsds.sle.api.isrv.icltu.ICLTU_AsyncNotify;
import ccsds.sle.api.isrv.icltu.ICLTU_SIAdmin;
import ccsds.sle.api.isrv.icltu.ICLTU_Start;
import ccsds.sle.api.isrv.icltu.ICLTU_ThrowEvent;
import ccsds.sle.api.isrv.icltu.ICLTU_TransferData;
import ccsds.sle.api.isrv.icltu.types.CLTU_NotificationType;
import ccsds.sle.api.isrv.icltu.types.CLTU_ProductionStatus;
import ccsds.sle.api.isrv.icltu.types.CLTU_Status;
import ccsds.sle.api.isrv.icltu.types.CLTU_TransferDataDiagnostic;
import ccsds.sle.api.isrv.icltu.types.CLTU_UplinkStatus;
import esa.sle.client.Authentication;
import esa.sle.client.Cltu;
import esa.sle.client.CltuEvent;
import esa.sle.client.CltuParameter;
import esa.sle.client.CltuProvider;
import esa.sle.client.CltuReceipt;
import esa.sle.client.CltuUser;
import esa.sle.client.Secret;
import esa.sle.client.SleConfig;
import esa.sle.client.SleException;
import esa.sle.client.SleUser;
import esa.sle.verification.support.CdsTime;

/** Phase 4: CLTU with the user written against the client API and the provider against the core. */
@Timeout(120)
class ClientCltuTest
{
    private static final Duration WAIT = Duration.ofSeconds(10);

    private static final long MAX_BUFFER = 1024;

    @TempDir
    Path dir;

    private static byte[] cltu(int i)
    {
        byte[] data = new byte[24];
        data[0] = (byte) 0xeb;
        data[1] = (byte) 0x90;
        data[2] = (byte) i;
        return data;
    }

    private static ISLE_Time time(SleNode node, int second) throws SleApiException
    {
        ISLE_Time time = node.util().createTime(ISLE_Time.class);
        time.setCDS(CdsTime.of(LocalDateTime.of(2026, 12, 1, 15, 0, second)));
        return time;
    }

    private static Instant instant(int second)
    {
        return LocalDateTime.of(2026, 12, 1, 15, 0, second).toInstant(ZoneOffset.UTC);
    }

    private static <T> T done(CompletableFuture<T> future) throws Exception
    {
        return future.get(WAIT.toMillis(), TimeUnit.MILLISECONDS);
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
            SLE_ApplicationIdentifier type = SLE_ApplicationIdentifier.sleAI_fwdCltu;
            SleNode.ServiceInstance provider = providerNode.create(type, 5, providerNode.siiFor(type, 5));
            CltuEndToEndTest.configure(provider.admin.queryInterface(ICLTU_SIAdmin.class));
            provider.configCompleted();

            try (CltuUser cltu = sle.cltu(provider.sii()))
            {
                List<CltuEvent> events = new CopyOnWriteArrayList<>();
                cltu.onEvent(events::add);

                CompletableFuture<Void> bound = cltu.bind();
                ISLE_Bind bind = provider.events.expectInvoke(ISLE_Bind.class, SLE_OpType.sleOT_bind);
                bind.setPositiveResult();
                provider.respond(bind);
                done(bound);

                CompletableFuture<Void> started = cltu.start();
                ICLTU_Start start = provider.events.expectInvoke(ICLTU_Start.class, SLE_OpType.sleOT_start);
                assertEquals(0, start.getFirstCltuId());
                start.setStartProductionTime(time(providerNode, 0));
                start.setPositiveResult();
                provider.respond(start);
                done(started);

                // three CLTUs on their way at once; the client numbers them 0, 1, 2
                List<CompletableFuture<CltuReceipt>> sent = new ArrayList<>();
                for (int i = 0; i < 3; i++)
                {
                    sent.add(cltu.transferData(cltu(i)));
                }
                sent.add(cltu.transferData(Cltu.of(cltu(3)).delay(Duration.ofMillis(5)).withoutRadiationNotification()));
                for (int i = 0; i < 4; i++)
                {
                    ICLTU_TransferData td = provider.events.expectInvoke(ICLTU_TransferData.class,
                                                                         SLE_OpType.sleOT_transferData);
                    assertEquals(i, td.getCltuId());
                    assertArrayEquals(cltu(i), td.getData());
                    if (i == 3)
                    {
                        assertEquals(5000, td.getDelayTime());
                        assertEquals(SLE_SlduStatusNotification.sleSN_doNotProduceNotification,
                                     td.getRadiationNotification());
                        // rejected: the provider still expects 3
                        td.setTransferDataDiagnostic(CLTU_TransferDataDiagnostic.cltuXFD_unableToStore);
                        td.setExpectedCltuId(3);
                    }
                    else
                    {
                        td.setPositiveResult();
                        td.setExpectedCltuId(i + 1);
                    }
                    td.setCltuBufferAvailable(MAX_BUFFER - 24L * (i + 1));
                    provider.respond(td);
                }
                for (int i = 0; i < 3; i++)
                {
                    assertEquals(new CltuReceipt(i, MAX_BUFFER - 24L * (i + 1)), done(sent.get(i)));
                }
                CompletionException rejected = assertThrows(CompletionException.class, sent.get(3)::join);
                SleException e = assertInstanceOf(SleException.class, rejected.getCause());
                assertEquals(CLTU_TransferDataDiagnostic.cltuXFD_unableToStore.toString(), e.diagnostic());
                assertEquals(Optional.of(CltuProvider.TransferRejection.UNABLE_TO_STORE), e.rejection());

                // sent again with the identification the provider expects
                CompletableFuture<CltuReceipt> again = cltu.transferData(cltu(3));
                ICLTU_TransferData td = provider.events.expectInvoke(ICLTU_TransferData.class,
                                                                     SLE_OpType.sleOT_transferData);
                assertEquals(3, td.getCltuId());
                td.setPositiveResult();
                td.setExpectedCltuId(4);
                td.setCltuBufferAvailable(MAX_BUFFER - 96);
                provider.respond(td);
                assertEquals(3, done(again).cltuId());

                ICLTU_AsyncNotify radiated = provider.op(ICLTU_AsyncNotify.class, SLE_OpType.sleOT_asyncNotify);
                radiated.setNotificationType(CLTU_NotificationType.cltuNT_cltuRadiated);
                radiated.setCltuLastProcessed(2);
                radiated.setRadiationStartTime(time(providerNode, 10));
                radiated.setRadiationStopTime(time(providerNode, 11));
                radiated.setCltuStatus(CLTU_Status.cltuST_radiated);
                radiated.setCltuLastOk(2);
                radiated.setProductionStatus(CLTU_ProductionStatus.cltuPS_operational);
                radiated.setUplinkStatus(CLTU_UplinkStatus.cltuUS_nominal);
                provider.invoke(radiated);

                CompletableFuture<Long> thrown = cltu.throwEvent(5, new byte[] { 1, 2, 3 });
                ICLTU_ThrowEvent event = provider.events.expectInvoke(ICLTU_ThrowEvent.class,
                                                                      SLE_OpType.sleOT_throwEvent);
                assertEquals(5, event.getEventId());
                assertEquals(0, event.getEventInvocationId());
                assertArrayEquals(new byte[] { 1, 2, 3 }, event.getEventQualifier());
                event.setPositiveResult();
                event.setExpectedEventInvocationId(1);
                provider.respond(event);
                assertEquals(Long.valueOf(0), done(thrown));

                // answered by the provider API itself
                assertEquals(Long.valueOf(512), done(cltu.getParameter(CltuParameter.MAXIMUM_CLTU_LENGTH)));
                assertEquals(CltuParameter.Plop.PLOP_1, done(cltu.getParameter(CltuParameter.PLOP_IN_EFFECT)));
                assertEquals(Boolean.TRUE, done(cltu.getParameter(CltuParameter.BIT_LOCK_REQUIRED)));
                assertEquals(CltuParameter.NotificationMode.IMMEDIATE,
                             done(cltu.getParameter(CltuParameter.NOTIFICATION_MODE)));
                assertEquals(Long.valueOf(4), done(cltu.getParameter(CltuParameter.EXPECTED_CLTU_ID)));
                assertEquals(Optional.empty(), done(cltu.getParameter(CltuParameter.CLCW_PHYSICAL_CHANNEL)));

                done(cltu.statusReportNow());
                long deadline = System.nanoTime() + WAIT.toNanos();
                while (events.size() < 2 && System.nanoTime() < deadline)
                {
                    Thread.sleep(20);
                }
                assertEquals(new CltuEvent.Radiated(2, instant(10), instant(11)), events.get(0));
                CltuEvent.StatusReport report = assertInstanceOf(CltuEvent.StatusReport.class, events.get(1));
                // counted by the provider API from its SIUpdate calls, which this provider does not make
                assertEquals(OptionalLong.empty(), report.lastProcessed(), report.toString());
                assertEquals(OptionalLong.empty(), report.lastRadiated());
                assertEquals(CltuEvent.ProductionStatus.OPERATIONAL, report.production());
                assertEquals(CltuEvent.UplinkStatus.NOMINAL, report.uplink());
                assertEquals(4, report.received(), report.toString());

                CompletableFuture<Void> stopped = cltu.stop();
                ISLE_Stop stop = provider.events.expectInvoke(ISLE_Stop.class, SLE_OpType.sleOT_stop);
                stop.setPositiveResult();
                provider.respond(stop);
                done(stopped);

                CompletableFuture<Void> unbound = cltu.unbind();
                ISLE_Unbind unbind = provider.events.expectInvoke(ISLE_Unbind.class, SLE_OpType.sleOT_unbind);
                unbind.setPositiveResult();
                provider.respond(unbind);
                done(unbound);
            }
        }
    }
}
