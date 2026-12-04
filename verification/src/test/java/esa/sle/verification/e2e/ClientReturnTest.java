package esa.sle.verification.e2e;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.iop.ISLE_Bind;
import ccsds.sle.api.isle.iop.ISLE_ConfirmedOperation;
import ccsds.sle.api.isle.iop.ISLE_Stop;
import ccsds.sle.api.isle.iop.ISLE_Unbind;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.it.SLE_BindDiagnostic;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isle.iutl.ISLE_Time;
import ccsds.sle.api.isrv.iraf.IRAF_Start;
import ccsds.sle.api.isrv.iraf.IRAF_TransferData;
import ccsds.sle.api.isrv.iraf.types.RAF_FrameQuality;
import ccsds.sle.api.isrv.iraf.types.RAF_StartDiagnostic;
import ccsds.sle.api.isrv.ircf.IRCF_SIAdmin;
import ccsds.sle.api.isrv.ircf.IRCF_Start;
import ccsds.sle.api.isrv.ircf.IRCF_TransferData;
import ccsds.sle.api.isrv.ircf.types.RCF_ChannelType;
import ccsds.sle.api.isrv.ircf.types.RCF_DeliveryMode;
import ccsds.sle.api.isrv.ircf.types.RCF_Gvcid;
import ccsds.sle.api.isrv.ircf.types.RCF_LockStatus;
import ccsds.sle.api.isrv.ircf.types.RCF_ProductionStatus;
import ccsds.sle.api.isrv.irocf.IROCF_SIAdmin;
import ccsds.sle.api.isrv.irocf.IROCF_Start;
import ccsds.sle.api.isrv.irocf.IROCF_SyncNotify;
import ccsds.sle.api.isrv.irocf.IROCF_TransferData;
import ccsds.sle.api.isrv.irocf.types.ROCF_ChannelType;
import ccsds.sle.api.isrv.irocf.types.ROCF_ControlWordType;
import ccsds.sle.api.isrv.irocf.types.ROCF_DeliveryMode;
import ccsds.sle.api.isrv.irocf.types.ROCF_Gvcid;
import ccsds.sle.api.isrv.irocf.types.ROCF_LockStatus;
import ccsds.sle.api.isrv.irocf.types.ROCF_ProductionStatus;
import ccsds.sle.api.isrv.irocf.types.ROCF_UpdateMode;
import esa.sle.client.Authentication;
import esa.sle.client.BindRejection;
import esa.sle.client.ControlWord;
import esa.sle.client.DeliveryMode;
import esa.sle.client.Frame;
import esa.sle.client.Gvcid;
import esa.sle.client.InstanceConfig;
import esa.sle.client.InstanceState;
import esa.sle.client.ParameterRejection;
import esa.sle.client.RafParameter;
import esa.sle.client.RafStart;
import esa.sle.client.RafUser;
import esa.sle.client.RcfParameter;
import esa.sle.client.RcfStart;
import esa.sle.client.RcfUser;
import esa.sle.client.ReturnEvent;
import esa.sle.client.RocfParameter;
import esa.sle.client.RocfStart;
import esa.sle.client.RocfUser;
import esa.sle.client.Secret;
import esa.sle.client.SleConfig;
import esa.sle.client.SleException;
import esa.sle.client.SleUser;
import esa.sle.client.StartRejection;
import esa.sle.client.UnbindReason;
import esa.sle.verification.support.CdsTime;

/**
 * Phase 4: the return services with the user written against the client API
 * ({@code esa.sle.client}) and the provider against the core, in one JVM.
 */
@Timeout(120)
class ClientReturnTest
{
    private static final int FRAMES = 5;

    private static final Duration WAIT = Duration.ofSeconds(10);

    @TempDir
    Path dir;

    private static SleConfig config(int port)
    {
        return SleConfig.builder()
                .local(ConfigFiles.USER_ID, Secret.hex(ConfigFiles.USER_PASSWORD))
                .peer(ConfigFiles.PROVIDER_ID, Secret.hex(ConfigFiles.PROVIDER_PASSWORD), Authentication.ALL)
                .responderPort(ConfigFiles.PORT_NAME, "127.0.0.1", port)
                .build();
    }

    private static byte[] frame(int i)
    {
        byte[] data = new byte[32];
        for (int b = 0; b < data.length; b++)
        {
            data[b] = (byte) (i * 16 + b);
        }
        return data;
    }

    private static ISLE_Time ert(SleNode node, int second) throws SleApiException
    {
        ISLE_Time ert = node.util().createTime(ISLE_Time.class);
        ert.setCDS(CdsTime.of(LocalDateTime.of(2026, 12, 1, 12, 0, second)));
        return ert;
    }

    private static Instant ert(int second)
    {
        return LocalDateTime.of(2026, 12, 1, 12, 0, second).toInstant(ZoneOffset.UTC);
    }

    /** The next invocation of that type at the provider, answered positively. */
    private static <T extends ISLE_ConfirmedOperation> T accept(SleNode.ServiceInstance provider, Class<T> type,
                                                               SLE_OpType opType) throws Exception
    {
        T op = provider.events.expectInvoke(type, opType);
        op.setPositiveResult();
        provider.respond(op);
        return op;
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
    void rafLifecycle() throws Exception
    {
        int port = ConfigFiles.freePort();
        try (SleNode providerNode = SleNode.provider(this.dir, port);
             SleUser sle = SleUser.start(config(port)))
        {
            SleNode.ServiceInstance provider = RafEndToEndTest.providerInstance(providerNode, 5);
            // the only peer and responder port of the configuration
            RafUser raf = sle.raf(provider.sii());
            List<Frame> frames = new CopyOnWriteArrayList<>();
            List<ReturnEvent> events = new CopyOnWriteArrayList<>();
            raf.onData(frames::add);
            raf.onEvent(events::add);

            CompletableFuture<Void> bound = raf.bind();
            accept(provider, ISLE_Bind.class, SLE_OpType.sleOT_bind);
            done(bound);
            assertEquals(InstanceState.BOUND, raf.state());

            CompletableFuture<Void> started = raf.start(RafStart.allFrames());
            accept(provider, IRAF_Start.class, SLE_OpType.sleOT_start);
            done(started);

            for (int i = 0; i < FRAMES; i++)
            {
                IRAF_TransferData td = provider.op(IRAF_TransferData.class, SLE_OpType.sleOT_transferData);
                td.setEarthReceiveTime(ert(providerNode, i));
                td.setAntennaIdLF("ANT-01".getBytes(StandardCharsets.US_ASCII));
                td.setDataLinkContinuity(0);
                td.setFrameQuality(RAF_FrameQuality.rafFQ_good);
                td.setData(frame(i));
                provider.invoke(td);
            }
            await(frames, FRAMES);
            for (int i = 0; i < FRAMES; i++)
            {
                Frame f = frames.get(i);
                assertArrayEquals(frame(i), f.data());
                assertEquals(ert(i), f.earthReceiveTime());
                assertEquals("ANT-01", f.antennaId());
                assertEquals(Frame.Quality.GOOD, f.quality());
            }

            // answered by the provider API itself
            assertEquals(Long.valueOf(3), done(raf.getParameter(RafParameter.BUFFER_SIZE)));
            assertEquals(DeliveryMode.TIMELY_ONLINE, done(raf.getParameter(RafParameter.DELIVERY_MODE)));
            assertEquals(Duration.ofSeconds(8), done(raf.getParameter(RafParameter.MINIMUM_REPORTING_CYCLE)));
            assertEquals(Set.of(RafStart.RequestedQuality.values()),
                         done(raf.getParameter(RafParameter.PERMITTED_FRAME_QUALITY)));

            done(raf.statusReportNow());
            await(events, 1);
            ReturnEvent.StatusReport report = assertInstanceOf(ReturnEvent.StatusReport.class, events.getFirst());
            assertEquals(FRAMES, report.frames());
            assertEquals(OptionalLong.of(FRAMES), report.errorFreeFrames());
            assertEquals(ReturnEvent.ProductionStatus.RUNNING, report.production());

            CompletableFuture<Void> stopped = raf.stop();
            accept(provider, ISLE_Stop.class, SLE_OpType.sleOT_stop);
            done(stopped);

            CompletableFuture<Void> unbound = raf.unbind(UnbindReason.SUSPEND);
            accept(provider, ISLE_Unbind.class, SLE_OpType.sleOT_unbind);
            done(unbound);
            assertEquals(InstanceState.UNBOUND, raf.state());

            // a second association on the same service instance: both sides count from 1 again
            provider.restartCounting();
            CompletableFuture<Void> again = raf.bind();
            accept(provider, ISLE_Bind.class, SLE_OpType.sleOT_bind);
            done(again);
            raf.close();
        }
    }

    @Test
    void aRejectedStartFailsTheFutureWithItsDiagnostic() throws Exception
    {
        int port = ConfigFiles.freePort();
        try (SleNode providerNode = SleNode.provider(this.dir, port);
             SleUser sle = SleUser.start(config(port)))
        {
            SleNode.ServiceInstance provider = RafEndToEndTest.providerInstance(providerNode, 4);
            try (RafUser raf = sle.raf(InstanceConfig.builder(provider.sii())
                    .peer(ConfigFiles.PROVIDER_ID)
                    .responderPort(ConfigFiles.PORT_NAME)
                    .version(4)
                    .build()))
            {
                CompletableFuture<Void> bound = raf.bind();
                accept(provider, ISLE_Bind.class, SLE_OpType.sleOT_bind);
                done(bound);

                Instant from = Instant.now().minusSeconds(60);
                CompletableFuture<Void> started = raf.start(RafStart.allFrames().between(from, from.plusSeconds(30)));
                IRAF_Start start = provider.events.expectInvoke(IRAF_Start.class, SLE_OpType.sleOT_start);
                start.setStartDiagnostic(RAF_StartDiagnostic.rafSD_invalidStopTime);
                provider.respond(start);
                CompletionException e = assertThrows(CompletionException.class, () -> started.orTimeout(10, TimeUnit.SECONDS).join());
                SleException rejected = assertInstanceOf(SleException.class, e.getCause());
                assertEquals(SLE_OpType.sleOT_start.toString(), rejected.operation());
                assertEquals(RAF_StartDiagnostic.rafSD_invalidStopTime.toString(), rejected.diagnostic());
                assertEquals(Optional.of(StartRejection.INVALID_STOP_TIME), rejected.rejection());

                // minimum reporting cycle is a version 5 parameter (F3)
                CompletionException unknown = assertThrows(CompletionException.class,
                        () -> raf.getParameter(RafParameter.MINIMUM_REPORTING_CYCLE).orTimeout(10, TimeUnit.SECONDS).join());
                assertEquals(Optional.of(ParameterRejection.UNKNOWN_PARAMETER),
                             assertInstanceOf(SleException.class, unknown.getCause()).rejection());
            }
        }
    }

    @Test
    void aRejectedBindCanBeRetried() throws Exception
    {
        int port = ConfigFiles.freePort();
        try (SleNode providerNode = SleNode.provider(this.dir, port);
             SleUser sle = SleUser.start(config(port)))
        {
            SleNode.ServiceInstance provider = RafEndToEndTest.providerInstance(providerNode, 5);
            try (RafUser raf = sle.raf(provider.sii()))
            {
                CompletableFuture<Void> first = raf.bind();
                ISLE_Bind bind = provider.events.expectInvoke(ISLE_Bind.class, SLE_OpType.sleOT_bind);
                bind.setBindDiagnostic(SLE_BindDiagnostic.sleBD_outOfService);
                provider.respond(bind);
                CompletionException e = assertThrows(CompletionException.class, () -> first.orTimeout(10, TimeUnit.SECONDS).join());
                assertEquals(SLE_BindDiagnostic.sleBD_outOfService.toString(),
                             assertInstanceOf(SleException.class, e.getCause()).diagnostic());
                assertEquals(Optional.of(BindRejection.OUT_OF_SERVICE), ((SleException) e.getCause()).rejection());

                // both sides count from 1 again
                provider.restartCounting();
                CompletableFuture<Void> second = raf.bind();
                accept(provider, ISLE_Bind.class, SLE_OpType.sleOT_bind);
                done(second);
                assertEquals(InstanceState.BOUND, raf.state());
                done(raf.statusReportNow());
            }
        }
    }

    @Test
    void anUnknownPeerIsRejectedBeforeAnythingIsCreated() throws Exception
    {
        try (SleUser sle = SleUser.start(config(ConfigFiles.freePort())))
        {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> sle.raf(InstanceConfig.builder("sagr=1.spack=x.rsl-fg=1.raf=onlt1").peer("NOBODY").build()));
            assertTrue(e.getMessage().contains("NOBODY"), e.getMessage());
        }
    }

    @Test
    void rcfLifecycle() throws Exception
    {
        int port = ConfigFiles.freePort();
        try (SleNode providerNode = SleNode.provider(this.dir, port);
             SleUser sle = SleUser.start(config(port)))
        {
            SLE_ApplicationIdentifier rcf = SLE_ApplicationIdentifier.sleAI_rtnChFrames;
            SleNode.ServiceInstance provider = providerNode.create(rcf, 5, providerNode.siiFor(rcf, 5));
            IRCF_SIAdmin admin = provider.admin.queryInterface(IRCF_SIAdmin.class);
            admin.setDeliveryMode(RCF_DeliveryMode.rcfDM_timelyOnline);
            admin.setLatencyLimit(1);
            admin.setTransferBufferSize(3);
            admin.setPermittedGvcidSet(new RCF_Gvcid[] { new RCF_Gvcid(100, 0, 0, RCF_ChannelType.rcfCT_MasterChannel),
                                                         new RCF_Gvcid(100, 0, 1, RCF_ChannelType.rcfCT_VirtualChannel) });
            admin.setInitialProductionStatus(RCF_ProductionStatus.rcfPS_running);
            admin.setInitialFrameSyncLock(RCF_LockStatus.rcfLS_inLock);
            admin.setInitialCarrierDemodLock(RCF_LockStatus.rcfLS_inLock);
            admin.setInitialSubCarrierDemodLock(RCF_LockStatus.rcfLS_inLock);
            admin.setInitialSymbolSyncLock(RCF_LockStatus.rcfLS_inLock);
            admin.setMinimumReportCycle(8);
            provider.configCompleted();

            try (RcfUser user = sle.rcf(provider.sii()))
            {
                List<Frame> frames = new CopyOnWriteArrayList<>();
                user.onData(frames::add);
                CompletableFuture<Void> bound = user.bind();
                accept(provider, ISLE_Bind.class, SLE_OpType.sleOT_bind);
                done(bound);

                assertEquals(Set.of(Gvcid.masterChannel(100, 0), Gvcid.virtualChannel(100, 0, 1)),
                             done(user.getParameter(RcfParameter.PERMITTED_GVCIDS)));

                Gvcid vc1 = Gvcid.virtualChannel(100, 0, 1);
                CompletableFuture<Void> started = user.start(RcfStart.of(vc1));
                IRCF_Start start = accept(provider, IRCF_Start.class, SLE_OpType.sleOT_start);
                assertEquals(1, start.getGvcid().getVcid());
                assertEquals(RCF_ChannelType.rcfCT_VirtualChannel, start.getGvcid().getType());
                done(started);
                assertEquals(java.util.Optional.of(vc1), done(user.getParameter(RcfParameter.REQUESTED_GVCID)));

                for (int i = 0; i < FRAMES; i++)
                {
                    IRCF_TransferData td = provider.op(IRCF_TransferData.class, SLE_OpType.sleOT_transferData);
                    td.setEarthReceiveTime(ert(providerNode, i));
                    td.setAntennaIdLF("ANT-02".getBytes(StandardCharsets.US_ASCII));
                    td.setDataLinkContinuity(0);
                    td.setData(frame(i));
                    provider.invoke(td);
                }
                await(frames, FRAMES);
                for (int i = 0; i < FRAMES; i++)
                {
                    assertArrayEquals(frame(i), frames.get(i).data());
                    assertEquals(ert(i), frames.get(i).earthReceiveTime());
                }

                CompletableFuture<Void> stopped = user.stop();
                accept(provider, ISLE_Stop.class, SLE_OpType.sleOT_stop);
                done(stopped);
                CompletableFuture<Void> unbound = user.unbind();
                accept(provider, ISLE_Unbind.class, SLE_OpType.sleOT_unbind);
                done(unbound);
            }
        }
    }

    @Test
    void rocfLifecycle() throws Exception
    {
        int port = ConfigFiles.freePort();
        try (SleNode providerNode = SleNode.provider(this.dir, port);
             SleUser sle = SleUser.start(config(port)))
        {
            SLE_ApplicationIdentifier rocf = SLE_ApplicationIdentifier.sleAI_rtnChOcf;
            SleNode.ServiceInstance provider = providerNode.create(rocf, 5, providerNode.siiFor(rocf, 5));
            IROCF_SIAdmin admin = provider.admin.queryInterface(IROCF_SIAdmin.class);
            admin.setDeliveryMode(ROCF_DeliveryMode.rocfDM_timelyOnline);
            admin.setLatencyLimit(1);
            admin.setTransferBufferSize(3);
            admin.setPermittedGvcidSet(new ROCF_Gvcid[] { new ROCF_Gvcid(ROCF_ChannelType.rocfCT_VirtualChannel, 100,
                                                                         0, 1) });
            admin.setPermittedControlWordTypeSet(new ROCF_ControlWordType[] { ROCF_ControlWordType.rocfCWT_clcw });
            admin.setPermittedTcVcidSet(new long[] { 1, 2 });
            admin.setPermittedUpdateModeSet(new ROCF_UpdateMode[] { ROCF_UpdateMode.rocfUM_continuous,
                                                                    ROCF_UpdateMode.rocfUM_changeBased });
            admin.setInitialProductionStatus(ROCF_ProductionStatus.rocfPS_running);
            admin.setInitialFrameSyncLock(ROCF_LockStatus.rocfLS_inLock);
            admin.setInitialCarrierDemodLock(ROCF_LockStatus.rocfLS_inLock);
            admin.setInitialSubCarrierDemodLock(ROCF_LockStatus.rocfLS_inLock);
            admin.setInitialSymbolSyncLock(ROCF_LockStatus.rocfLS_inLock);
            admin.setMinimumReportCycle(8);
            provider.configCompleted();

            try (RocfUser user = sle.rocf(provider.sii()))
            {
                List<ControlWord> words = new CopyOnWriteArrayList<>();
                List<ReturnEvent> events = new CopyOnWriteArrayList<>();
                user.onData(words::add);
                user.onEvent(events::add);
                CompletableFuture<Void> bound = user.bind();
                accept(provider, ISLE_Bind.class, SLE_OpType.sleOT_bind);
                done(bound);

                assertEquals(Set.of(1, 2), done(user.getParameter(RocfParameter.PERMITTED_TC_VIRTUAL_CHANNELS)));
                assertEquals(Set.of(RocfStart.ControlWords.CLCW),
                             done(user.getParameter(RocfParameter.PERMITTED_CONTROL_WORDS)));

                CompletableFuture<Void> started = user.start(RocfStart.clcws(Gvcid.virtualChannel(100, 0, 1), 2)
                        .changeBased());
                IROCF_Start start = accept(provider, IROCF_Start.class, SLE_OpType.sleOT_start);
                assertEquals(ROCF_ControlWordType.rocfCWT_clcw, start.getControlWordType());
                assertTrue(start.getTcVcidUsed());
                assertEquals(2, start.getTcVcid());
                assertEquals(ROCF_UpdateMode.rocfUM_changeBased, start.getUpdateMode());
                done(started);
                assertEquals(OptionalInt.of(2), done(user.getParameter(RocfParameter.REQUESTED_TC_VIRTUAL_CHANNEL)));

                byte[] clcw = { 0x01, 0x08, 0x00, 0x2a };
                IROCF_TransferData td = provider.op(IROCF_TransferData.class, SLE_OpType.sleOT_transferData);
                td.setEarthReceiveTime(ert(providerNode, 7));
                td.setAntennaIdLF("ANT-03".getBytes(StandardCharsets.US_ASCII));
                td.setDataLinkContinuity(0);
                td.setData(clcw);
                provider.invoke(td);

                IROCF_SyncNotify sn = provider.op(IROCF_SyncNotify.class, SLE_OpType.sleOT_syncNotify);
                // the API takes symbol, subcarrier and carrier, in that order
                sn.setLossOfFrameSync(ert(providerNode, 8), ROCF_LockStatus.rocfLS_outOfLock,
                                      ROCF_LockStatus.rocfLS_inLock, ROCF_LockStatus.rocfLS_inLock);
                provider.invoke(sn);

                await(words, 1);
                assertArrayEquals(clcw, words.getFirst().data());
                assertEquals(ert(7), words.getFirst().earthReceiveTime());
                assertEquals("ANT-03", words.getFirst().antennaId());
                await(events, 1);
                assertEquals(new ReturnEvent.LossOfFrameSync(ert(8), ReturnEvent.LockStatus.IN_LOCK,
                                                             ReturnEvent.LockStatus.IN_LOCK,
                                                             ReturnEvent.LockStatus.OUT_OF_LOCK),
                             events.getFirst());

                done(user.statusReportNow());
                await(events, 2);
                ReturnEvent.StatusReport report = assertInstanceOf(ReturnEvent.StatusReport.class, events.get(1));
                assertEquals(OptionalLong.of(1), report.controlWords());
                assertEquals(OptionalLong.empty(), report.errorFreeFrames());
            }
        }
    }
}
