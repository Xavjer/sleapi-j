package esa.sle.verification.e2e;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.iop.ISLE_Bind;
import ccsds.sle.api.isle.iop.ISLE_ConfirmedOperation;
import ccsds.sle.api.isle.iop.ISLE_PeerAbort;
import ccsds.sle.api.isle.iop.ISLE_ScheduleStatusReport;
import ccsds.sle.api.isle.iop.ISLE_Stop;
import ccsds.sle.api.isle.iop.ISLE_Unbind;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isle.it.SLE_PeerAbortDiagnostic;
import ccsds.sle.api.isle.it.SLE_ReportRequestType;
import ccsds.sle.api.isle.it.SLE_Result;
import ccsds.sle.api.isle.it.SLE_SIState;
import ccsds.sle.api.isle.it.SLE_UnbindReason;
import ccsds.sle.api.isle.iutl.ISLE_SII;
import ccsds.sle.api.isle.iutl.ISLE_Time;
import ccsds.sle.api.isrv.iraf.IRAF_GetParameter;
import ccsds.sle.api.isrv.iraf.IRAF_SIAdmin;
import ccsds.sle.api.isrv.iraf.IRAF_Start;
import ccsds.sle.api.isrv.iraf.IRAF_TransferData;
import ccsds.sle.api.isrv.iraf.types.RAF_DeliveryMode;
import ccsds.sle.api.isrv.iraf.types.RAF_FrameQuality;
import ccsds.sle.api.isrv.iraf.types.RAF_GetParameterDiagnostic;
import ccsds.sle.api.isrv.iraf.types.RAF_LockStatus;
import ccsds.sle.api.isrv.iraf.types.RAF_ParFrameQuality;
import ccsds.sle.api.isrv.iraf.types.RAF_ParameterName;
import ccsds.sle.api.isrv.iraf.types.RAF_ProductionStatus;
import ccsds.sle.api.isrv.iraf.types.RAF_RequestedFrameQuality;
import esa.sle.verification.support.CdsTime;
import esa.sle.verification.support.Enums;
import esa.sle.verification.support.GoldenFile;

/**
 * Roadmap P0.5: provider and user API instances in one JVM, talking ISP1 over loopback TCP.
 */
@Timeout(180)
class RafEndToEndTest
{
    private static final SLE_ApplicationIdentifier RAF = SLE_ApplicationIdentifier.sleAI_rtnAllFrames;

    private static final int FRAMES = 5;

    @TempDir
    Path dir;

    @Test
    void fullServiceLifecycleForEveryVersion() throws Exception
    {
        int port = ConfigFiles.freePort();
        Transcript t = new Transcript();
        try (SleNode provider = SleNode.provider(this.dir, port);
             SleNode user = SleNode.user(this.dir, port, ConfigFiles.USER_PASSWORD))
        {
            for (int version = 1; version <= 6; version++)
            {
                t.section("RAF version " + version);
                lifecycle(t, provider, user, version);
            }
        }
        finally
        {
            GoldenFile.writeActual("e2e/raf-lifecycle.txt", t.toString());
        }
        GoldenFile.check("e2e/raf-lifecycle.txt", t.toString());
    }

    /** Also used by ImmediateReturnTest. */
    static SleNode.ServiceInstance providerInstance(SleNode provider, int version) throws SleApiException
    {
        SleNode.ServiceInstance si = provider.create(RAF, version, provider.siiFor(RAF, version));
        IRAF_SIAdmin raf = si.admin.queryInterface(IRAF_SIAdmin.class);
        raf.setDeliveryMode(RAF_DeliveryMode.rafDM_timelyOnline);
        raf.setLatencyLimit(1);
        raf.setTransferBufferSize(3);
        raf.setInitialProductionStatus(RAF_ProductionStatus.rafPS_running);
        raf.setInitialFrameSyncLock(RAF_LockStatus.rafLS_inLock);
        raf.setInitialCarrierDemodLock(RAF_LockStatus.rafLS_inLock);
        raf.setInitialSubCarrierDemodLock(RAF_LockStatus.rafLS_inLock);
        raf.setInitialSymbolSyncLock(RAF_LockStatus.rafLS_inLock);
        raf.setPermittedFrameQuality(new RAF_ParFrameQuality[] { RAF_ParFrameQuality.rafPQ_goodFramesOnly,
                                                                 RAF_ParFrameQuality.rafPQ_erredFramesOnly,
                                                                 RAF_ParFrameQuality.rafPQ_allFrames });
        raf.setMinimumReportCycle(8);
        si.configCompleted();
        return si;
    }

    private static SleNode.ServiceInstance userInstance(SleNode user, int version, ISLE_SII sii) throws SleApiException
    {
        SleNode.ServiceInstance si = user.create(RAF, version, sii);
        si.configCompleted();
        return si;
    }

    private static byte[] frame(int i)
    {
        byte[] data = new byte[64];
        for (int b = 0; b < data.length; b++)
        {
            data[b] = (byte) (i * 16 + b);
        }
        return data;
    }

    private static void lifecycle(Transcript t, SleNode providerNode, SleNode userNode, int version) throws Exception
    {
        SleNode.ServiceInstance provider = providerInstance(providerNode, version);
        SleNode.ServiceInstance user = userInstance(userNode, version, userNode.siiFor(RAF, version));

        // BIND
        user.invoke(user.op(ISLE_Bind.class, SLE_OpType.sleOT_bind));
        ISLE_Bind bind = provider.events.expectInvoke(ISLE_Bind.class, SLE_OpType.sleOT_bind);
        t.op("provider received BIND", bind);
        bind.setPositiveResult();
        provider.respond(bind);
        ISLE_ConfirmedOperation bound = user.events.expectReturn(SLE_OpType.sleOT_bind);
        t.op("user received BIND return", bound);
        assertEquals(SLE_Result.sleRES_positive, bound.getResult());

        // START
        IRAF_Start start = user.op(IRAF_Start.class, SLE_OpType.sleOT_start);
        start.setRequestedFrameQuality(RAF_RequestedFrameQuality.rafRQ_allFrames);
        user.invoke(start);
        IRAF_Start started = provider.events.expectInvoke(IRAF_Start.class, SLE_OpType.sleOT_start);
        t.op("provider received START", started);
        started.setPositiveResult();
        provider.respond(started);
        assertEquals(SLE_Result.sleRES_positive, user.events.expectReturn(SLE_OpType.sleOT_start).getResult());
        assertEquals(SLE_SIState.sleSIS_active, user.state());

        // TRANSFER-DATA: more frames than the transfer buffer holds, so both the "buffer full"
        // and the latency limit path deliver
        for (int i = 0; i < FRAMES; i++)
        {
            IRAF_TransferData td = provider.op(IRAF_TransferData.class, SLE_OpType.sleOT_transferData);
            ISLE_Time ert = providerNode.util().createTime(ISLE_Time.class);
            ert.setCDS(CdsTime.of(LocalDateTime.of(2026, 12, 1, 12, 0, i)));
            td.setEarthReceiveTime(ert);
            td.setAntennaIdLF("ANT-01".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            td.setDataLinkContinuity(0);
            td.setFrameQuality(RAF_FrameQuality.rafFQ_good);
            td.setData(frame(i));
            provider.invoke(td);
        }
        for (int i = 0; i < FRAMES; i++)
        {
            IRAF_TransferData received = user.events.expectInvoke(IRAF_TransferData.class, SLE_OpType.sleOT_transferData);
            assertArrayEquals(frame(i), received.getData(), "frame " + i);
            t.op("user received TRANSFER-DATA " + i, received);
        }

        // GET-PARAMETER, answered by the provider API itself (see defect F3 for the others)
        for (RAF_ParameterName name : Enums.valid(RAF_ParameterName.class))
        {
            if (!answeredInVersion(name, version))
            {
                continue;
            }
            IRAF_GetParameter gp = user.op(IRAF_GetParameter.class, SLE_OpType.sleOT_getParameter);
            gp.setRequestedParameter(name);
            user.invoke(gp);
            t.op("user received GET-PARAMETER " + name, user.events.expectReturn(SLE_OpType.sleOT_getParameter));
        }

        // SCHEDULE-STATUS-REPORT immediately: a return and a STATUS-REPORT, in either order
        ISLE_ScheduleStatusReport ssr = user.op(ISLE_ScheduleStatusReport.class, SLE_OpType.sleOT_scheduleStatusReport);
        ssr.setReportRequestType(SLE_ReportRequestType.sleRRT_immediately);
        user.invoke(ssr);
        List<EventSink.Event> reports = List.of(user.events.next(), user.events.next());
        reports.stream()
                .sorted(Comparator.comparing(EventSink::describe))
                .forEach(e -> t.op("user received " + EventSink.describe(e), opOf(e)));

        // STOP
        user.invoke(user.op(ISLE_Stop.class, SLE_OpType.sleOT_stop));
        ISLE_Stop stop = provider.events.expectInvoke(ISLE_Stop.class, SLE_OpType.sleOT_stop);
        stop.setPositiveResult();
        provider.respond(stop);
        assertEquals(SLE_Result.sleRES_positive, user.events.expectReturn(SLE_OpType.sleOT_stop).getResult());

        // UNBIND
        ISLE_Unbind unbind = user.op(ISLE_Unbind.class, SLE_OpType.sleOT_unbind);
        unbind.setUnbindReason(SLE_UnbindReason.sleUBR_end);
        user.invoke(unbind);
        ISLE_Unbind unbound = provider.events.expectInvoke(ISLE_Unbind.class, SLE_OpType.sleOT_unbind);
        t.op("provider received UNBIND", unbound);
        unbound.setPositiveResult();
        provider.respond(unbound);
        assertEquals(SLE_Result.sleRES_positive, user.events.expectReturn(SLE_OpType.sleOT_unbind).getResult());
        assertEquals(SLE_SIState.sleSIS_unbound, user.state());

        userNode.destroy(user);
        providerNode.destroy(provider);
    }

    /**
     * Defect F3: before version 5 the provider cannot encode these parameters, while the user
     * API still sends the request; the user then waits for the return timeout.
     */
    private static boolean answeredInVersion(RAF_ParameterName name, int version)
    {
        return version >= 5
               || (name != RAF_ParameterName.rafPN_minReportingCycle && name != RAF_ParameterName.rafPN_permittedFrameQuality);
    }

    /** Finding F3: the provider answers 'unknown parameter' instead of failing to encode the return. */
    @Test
    void getParameterUnknownInVersion4IsRejected() throws Exception
    {
        int port = ConfigFiles.freePort();
        Transcript t = new Transcript();
        try (SleNode providerNode = SleNode.provider(this.dir, port);
             SleNode userNode = SleNode.user(this.dir, port, ConfigFiles.USER_PASSWORD))
        {
            SleNode.ServiceInstance provider = providerInstance(providerNode, 4);
            SleNode.ServiceInstance user = userNode.create(RAF, 4, userNode.siiFor(RAF, 4), 5);
            user.configCompleted();
            user.invoke(user.op(ISLE_Bind.class, SLE_OpType.sleOT_bind));
            ISLE_Bind bind = provider.events.expectInvoke(ISLE_Bind.class, SLE_OpType.sleOT_bind);
            bind.setPositiveResult();
            provider.respond(bind);
            user.events.expectReturn(SLE_OpType.sleOT_bind);

            IRAF_GetParameter gp = user.op(IRAF_GetParameter.class, SLE_OpType.sleOT_getParameter);
            gp.setRequestedParameter(RAF_ParameterName.rafPN_minReportingCycle);
            try
            {
                user.invoke(gp);
                t.line("user invoke accepted");
            }
            catch (SleApiException e)
            {
                t.line("user invoke rejected: " + e.getHResult());
            }
            ISLE_ConfirmedOperation rejected = user.events.expectReturn(SLE_OpType.sleOT_getParameter);
            t.op("user received GET-PARAMETER return", rejected);
            assertEquals(SLE_Result.sleRES_negative, rejected.getResult());
            assertEquals(RAF_GetParameterDiagnostic.rafGP_unknownParameter,
                         rejected.queryInterface(IRAF_GetParameter.class).getGetParameterDiagnostic());
            t.line("user state: " + user.state());
            t.line("provider events: "
                   + provider.events.drain(Duration.ofSeconds(1)).stream().map(EventSink::describe).toList());
            t.line("provider state: " + provider.state());
        }
        finally
        {
            GoldenFile.writeActual("e2e/raf-get-parameter-unknown-in-v4.txt", t.toString());
        }
        GoldenFile.check("e2e/raf-get-parameter-unknown-in-v4.txt", t.toString());
    }

    private static ccsds.sle.api.isle.iop.ISLE_Operation opOf(EventSink.Event event)
    {
        return switch (event)
        {
        case EventSink.Invoke(ccsds.sle.api.isle.iop.ISLE_Operation op, long seq) -> op;
        case EventSink.Return(ISLE_ConfirmedOperation op, long seq) -> op;
        default -> throw new IllegalStateException("unexpected " + event);
        };
    }

    @Test
    void bindToUnknownServiceInstanceIsRejectedByTheProviderApi() throws Exception
    {
        int port = ConfigFiles.freePort();
        Transcript t = new Transcript();
        try (SleNode provider = SleNode.provider(this.dir, port);
             SleNode user = SleNode.user(this.dir, port, ConfigFiles.USER_PASSWORD))
        {
            SleNode.ServiceInstance known = providerInstance(provider, 5);
            SleNode.ServiceInstance stranger = userInstance(user, 5,
                    user.sii("sagr=3.spack=facility-PASS1.rsl-fg=1.raf=onlt9"));
            stranger.invoke(stranger.op(ISLE_Bind.class, SLE_OpType.sleOT_bind));
            ISLE_ConfirmedOperation rejected = stranger.events.expectReturn(SLE_OpType.sleOT_bind);
            t.op("user received BIND return", rejected);
            assertEquals(SLE_Result.sleRES_negative, rejected.getResult());
            t.line("provider application events: " + known.events.drain(Duration.ofSeconds(1)).size());
        }
        GoldenFile.check("e2e/raf-bind-unknown-sii.txt", t.toString());
    }

    @Test
    void bindWithWrongPasswordDoesNotSucceed() throws Exception
    {
        int port = ConfigFiles.freePort();
        Transcript t = new Transcript();
        try (SleNode provider = SleNode.provider(this.dir, port);
             SleNode user = SleNode.user(this.dir, port, "0102030405060708090a0b0c0d0e0f10"))
        {
            SleNode.ServiceInstance known = providerInstance(provider, 5);
            SleNode.ServiceInstance si = userInstance(user, 5, user.siiFor(RAF, 5));
            si.invoke(si.op(ISLE_Bind.class, SLE_OpType.sleOT_bind));
            EventSink.Event outcome = si.events.next();
            t.line("user event: " + EventSink.describe(outcome));
            assertNotEquals("return " + SLE_OpType.sleOT_bind + " " + SLE_Result.sleRES_positive, EventSink.describe(outcome));
            t.line("provider application events: " + known.events.drain(Duration.ofSeconds(1)).size());
            t.line("user state: " + si.state());
        }
        GoldenFile.check("e2e/raf-bind-wrong-password.txt", t.toString());
    }

    @Test
    void peerAbortByUser() throws Exception
    {
        int port = ConfigFiles.freePort();
        Transcript t = new Transcript();
        try (SleNode providerNode = SleNode.provider(this.dir, port);
             SleNode userNode = SleNode.user(this.dir, port, ConfigFiles.USER_PASSWORD))
        {
            SleNode.ServiceInstance provider = providerInstance(providerNode, 5);
            SleNode.ServiceInstance user = userInstance(userNode, 5, userNode.siiFor(RAF, 5));
            user.invoke(user.op(ISLE_Bind.class, SLE_OpType.sleOT_bind));
            ISLE_Bind bind = provider.events.expectInvoke(ISLE_Bind.class, SLE_OpType.sleOT_bind);
            bind.setPositiveResult();
            provider.respond(bind);
            user.events.expectReturn(SLE_OpType.sleOT_bind);

            ISLE_PeerAbort abort = user.op(ISLE_PeerAbort.class, SLE_OpType.sleOT_peerAbort);
            abort.setPeerAbortDiagnostic(SLE_PeerAbortDiagnostic.slePAD_operationalRequirement);
            user.invoke(abort);
            t.line("user state after abort: " + user.state());
            // characterisation: the ESA procedure raf5-provider.ctl waits up to 60 s for this
            long t0 = System.nanoTime();
            java.util.Optional<EventSink.Event> seen = provider.events.poll(Duration.ofSeconds(65));
            long seconds = Duration.ofNanos(System.nanoTime() - t0).toSeconds();
            t.line("provider informed: " + seen.map(EventSink::describe).orElse("no, within 65 s")
                   + (seen.isPresent() ? (seconds < 5 ? " (within 5 s)" : " (after " + (seconds / 5 * 5) + " s or more)") : ""));
            if (seen.isPresent() && seen.get() instanceof EventSink.Invoke(ccsds.sle.api.isle.iop.ISLE_Operation op, long seq))
            {
                t.op("provider received", op);
            }
            t.line("provider state: " + provider.state());
            t.line("user events: " + user.events.drain(Duration.ofSeconds(1)).stream().map(EventSink::describe).toList());
            assertEquals(SLE_SIState.sleSIS_unbound, user.state());
        }
        GoldenFile.check("e2e/raf-peer-abort-by-user.txt", t.toString());
    }
}
