package esa.sle.verification.e2e;

import static ccsds.sle.api.isle.it.SLE_ApplicationIdentifier.sleAI_fwdCltu;
import static ccsds.sle.api.isle.it.SLE_ApplicationIdentifier.sleAI_rtnAllFrames;
import static ccsds.sle.api.isle.it.SLE_ApplicationIdentifier.sleAI_rtnChFrames;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.iop.ISLE_Bind;
import ccsds.sle.api.isle.iop.ISLE_ConfirmedOperation;
import ccsds.sle.api.isle.iop.ISLE_Operation;
import ccsds.sle.api.isle.iop.ISLE_ScheduleStatusReport;
import ccsds.sle.api.isle.iop.ISLE_Stop;
import ccsds.sle.api.isle.iop.ISLE_Unbind;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isle.it.SLE_ReportRequestType;
import ccsds.sle.api.isle.it.SLE_Result;
import ccsds.sle.api.isle.it.SLE_SlduStatusNotification;
import ccsds.sle.api.isle.it.SLE_UnbindReason;
import ccsds.sle.api.isle.iutl.ISLE_Time;
import ccsds.sle.api.isrv.icltu.ICLTU_GetParameter;
import ccsds.sle.api.isrv.icltu.ICLTU_SIAdmin;
import ccsds.sle.api.isrv.icltu.ICLTU_Start;
import ccsds.sle.api.isrv.icltu.ICLTU_ThrowEvent;
import ccsds.sle.api.isrv.icltu.ICLTU_TransferData;
import ccsds.sle.api.isrv.icltu.types.CLTU_ParameterName;
import ccsds.sle.api.isrv.iraf.IRAF_GetParameter;
import ccsds.sle.api.isrv.iraf.IRAF_SIAdmin;
import ccsds.sle.api.isrv.iraf.IRAF_Start;
import ccsds.sle.api.isrv.iraf.IRAF_TransferData;
import ccsds.sle.api.isrv.iraf.types.RAF_DeliveryMode;
import ccsds.sle.api.isrv.iraf.types.RAF_FrameQuality;
import ccsds.sle.api.isrv.iraf.types.RAF_LockStatus;
import ccsds.sle.api.isrv.iraf.types.RAF_ParFrameQuality;
import ccsds.sle.api.isrv.iraf.types.RAF_ParameterName;
import ccsds.sle.api.isrv.iraf.types.RAF_ProductionStatus;
import ccsds.sle.api.isrv.iraf.types.RAF_RequestedFrameQuality;
import ccsds.sle.api.isrv.ircf.IRCF_GetParameter;
import ccsds.sle.api.isrv.ircf.IRCF_SIAdmin;
import ccsds.sle.api.isrv.ircf.IRCF_Start;
import ccsds.sle.api.isrv.ircf.IRCF_TransferData;
import ccsds.sle.api.isrv.ircf.types.RCF_ChannelType;
import ccsds.sle.api.isrv.ircf.types.RCF_DeliveryMode;
import ccsds.sle.api.isrv.ircf.types.RCF_Gvcid;
import ccsds.sle.api.isrv.ircf.types.RCF_LockStatus;
import ccsds.sle.api.isrv.ircf.types.RCF_ParameterName;
import ccsds.sle.api.isrv.ircf.types.RCF_ProductionStatus;
import esa.sle.impl.api.apise.slese.EE_APISE_ParameterVersions;
import esa.sle.verification.support.CdsTime;
import esa.sle.verification.support.Enums;
import esa.sle.verification.support.GoldenFile;

/**
 * Interoperability with an independent implementation, jsle (roadmap P0.6): the fork {@code Xavjer/jsle},
 * which has the fixes of the jsle defects these tests found (J1 to J7).
 * <p>
 * Both directions for RAF, RCF and CLTU in SLE versions 2 to 6 (jsle 1.2.0-xavjer.3 binds as
 * provider with versions 5 and 6 too, J10). Version 6 sessions use a USLP channel (frame version 12,
 * spacecraft 40000). Each case has one golden transcript with what this library's side saw and,
 * separately, what jsle saw.
 */
class JsleInteropTest
{
    private static final int FRAMES = 3;

    private static final Pattern TIMESTAMP = Pattern.compile("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?Z?");

    @TempDir
    Path dir;

    static Stream<Arguments> jsleProviderCases()
    {
        return cases(2, 6);
    }

    static Stream<Arguments> jsleUserCases()
    {
        return cases(2, 6);
    }

    private static Stream<Arguments> cases(int from, int to)
    {
        List<Arguments> cases = new ArrayList<>();
        for (String service : List.of("raf", "rcf", "cltu"))
        {
            for (int version = from; version <= to; version++)
            {
                cases.add(Arguments.of(service, version));
            }
        }
        return cases.stream();
    }

    // ------------------------------------------------------------------ this library as user

    @ParameterizedTest(name = "{0} v{1}")
    @MethodSource("jsleProviderCases")
    void userAgainstJsleProvider(String service, int version) throws Exception
    {
        int port = ConfigFiles.freePort();
        Transcript t = new Transcript();
        String peerOutput = "";
        String exit = "not started";
        String golden = "interop/" + service + "-v" + version + "-jsle-provider.txt";
        try (SleNode user = SleNode.user(this.dir.resolve("user"), port, ConfigFiles.USER_PASSWORD))
        {
            SleNode.ServiceInstance si = user.create(applicationId(service), version,
                                                     user.siiFor(applicationId(service), version));
            si.configCompleted();
            try (JslePeerProcess peer = JslePeerProcess.start(this.dir.resolve("jsle"), peerArgs("provider", service,
                                                                                                 version, port,
                                                                                                 si.sii())))
            {
                try
                {
                    peer.await("listening");
                    userSession(t, si, service, version);
                    user.destroy(si);
                    exit = peer.finish();
                }
                finally
                {
                    if (peer.alive())
                    {
                        exit = "killed, the test failed first";
                    }
                    peer.stop();
                    peerOutput = peer.output();
                }
            }
        }
        finally
        {
            GoldenFile.writeActual(golden, transcript(t, "user", exit, peerOutput));
        }
        GoldenFile.check(golden, transcript(t, "user", exit, peerOutput));
    }

    /**
     * The user side against a jsle provider. Every answer is recorded as it comes; when the association
     * is aborted the session ends there, so the transcript shows how far interoperation goes.
     */
    private static void userSession(Transcript t, SleNode.ServiceInstance user, String service, int version)
            throws Exception
    {
        user.invoke(user.op(ISLE_Bind.class, SLE_OpType.sleOT_bind));
        EventSink.Event bound = user.events.next();
        if (!record(t, bound) || !(bound instanceof EventSink.Return(ISLE_ConfirmedOperation op, long seq))
            || op.getResult() != SLE_Result.sleRES_positive)
        {
            return;
        }

        switch (service)
        {
        case "raf" -> {
            IRAF_Start start = user.op(IRAF_Start.class, SLE_OpType.sleOT_start);
            start.setRequestedFrameQuality(RAF_RequestedFrameQuality.rafRQ_allFrames);
            user.invoke(start);
            if (!records(t, user, 1 + FRAMES))
            {
                return;
            }
            for (RAF_ParameterName name : Enums.valid(RAF_ParameterName.class))
            {
                if (EE_APISE_ParameterVersions.isDefined(name, version))
                {
                    IRAF_GetParameter gp = user.op(IRAF_GetParameter.class, SLE_OpType.sleOT_getParameter);
                    gp.setRequestedParameter(name);
                    user.invoke(gp);
                    t.line("GET-PARAMETER " + name);
                    if (!records(t, user, 1))
                    {
                        return;
                    }
                }
            }
        }
        case "rcf" -> {
            IRCF_Start start = user.op(IRCF_Start.class, SLE_OpType.sleOT_start);
            start.setGvcid(virtualChannel1(version));
            user.invoke(start);
            if (!records(t, user, 1 + FRAMES))
            {
                return;
            }
            for (RCF_ParameterName name : Enums.valid(RCF_ParameterName.class))
            {
                if (EE_APISE_ParameterVersions.isDefined(name, version))
                {
                    IRCF_GetParameter gp = user.op(IRCF_GetParameter.class, SLE_OpType.sleOT_getParameter);
                    gp.setRequestedParameter(name);
                    user.invoke(gp);
                    t.line("GET-PARAMETER " + name);
                    if (!records(t, user, 1))
                    {
                        return;
                    }
                }
            }
        }
        default -> {
            ICLTU_Start start = user.op(ICLTU_Start.class, SLE_OpType.sleOT_start);
            start.setFirstCltuId(0);
            user.invoke(start);
            if (!records(t, user, 1))
            {
                return;
            }
            for (int i = 0; i < 2; i++)
            {
                ICLTU_TransferData td = user.op(ICLTU_TransferData.class, SLE_OpType.sleOT_transferData);
                td.setCltuId(i);
                td.setData(cltu(i));
                td.setRadiationNotification(SLE_SlduStatusNotification.sleSN_produceNotification);
                td.setDelayTime(0);
                user.invoke(td);
                // the return, 'CLTU radiated' and 'buffer empty' may arrive in any order
                if (!records(t, user, 3))
                {
                    return;
                }
            }
            ICLTU_ThrowEvent event = user.op(ICLTU_ThrowEvent.class, SLE_OpType.sleOT_throwEvent);
            event.setEventId(5);
            event.setEventInvocationId(0);
            event.setEventQualifier(new byte[] { 1, 2, 3 });
            user.invoke(event);
            if (!records(t, user, 1))
            {
                return;
            }
            for (CLTU_ParameterName name : Enums.valid(CLTU_ParameterName.class))
            {
                if (!EE_APISE_ParameterVersions.isDefined(name, version))
                {
                    continue;
                }
                ICLTU_GetParameter gp = user.op(ICLTU_GetParameter.class, SLE_OpType.sleOT_getParameter);
                gp.setRequestedParameter(name);
                user.invoke(gp);
                t.line("GET-PARAMETER " + name);
                if (!records(t, user, 1))
                {
                    return;
                }
            }
        }
        }

        // one report now: the return, then the report
        ISLE_ScheduleStatusReport immediately = user.op(ISLE_ScheduleStatusReport.class,
                                                        SLE_OpType.sleOT_scheduleStatusReport);
        immediately.setReportRequestType(SLE_ReportRequestType.sleRRT_immediately);
        user.invoke(immediately);
        if (!records(t, user, 2))
        {
            return;
        }
        // periodic: the first report follows at once, the next one only after the cycle
        ISLE_ScheduleStatusReport periodic = user.op(ISLE_ScheduleStatusReport.class,
                                                     SLE_OpType.sleOT_scheduleStatusReport);
        periodic.setReportRequestType(SLE_ReportRequestType.sleRRT_periodically);
        periodic.setReportingCycle(60);
        user.invoke(periodic);
        if (!records(t, user, 2))
        {
            return;
        }
        ISLE_ScheduleStatusReport stopReports = user.op(ISLE_ScheduleStatusReport.class,
                                                        SLE_OpType.sleOT_scheduleStatusReport);
        stopReports.setReportRequestType(SLE_ReportRequestType.sleRRT_stop);
        user.invoke(stopReports);
        if (!records(t, user, 1))
        {
            return;
        }

        user.invoke(user.op(ISLE_Stop.class, SLE_OpType.sleOT_stop));
        if (!records(t, user, 1))
        {
            return;
        }

        ISLE_Unbind unbind = user.op(ISLE_Unbind.class, SLE_OpType.sleOT_unbind);
        unbind.setUnbindReason(SLE_UnbindReason.sleUBR_end);
        user.invoke(unbind);
        records(t, user, 1);
    }

    /**
     * Records the next {@code n} events, sorted because their order is not guaranteed. Stops early and
     * returns false once the association is aborted.
     */
    private static boolean records(Transcript t, SleNode.ServiceInstance user, int n)
    {
        List<EventSink.Event> events = new ArrayList<>();
        for (int i = 0; i < n; i++)
        {
            EventSink.Event e = user.events.next();
            events.add(e);
            if (aborted(e))
            {
                break;
            }
        }
        boolean alive = true;
        for (EventSink.Event e : events.stream().sorted(Comparator.comparing(EventSink::describe)).toList())
        {
            alive &= record(t, e);
        }
        return alive;
    }

    private static boolean record(Transcript t, EventSink.Event e)
    {
        switch (e)
        {
        case EventSink.Invoke(ISLE_Operation op, long seq) -> t.op("user received " + EventSink.describe(e), op);
        case EventSink.Return(ISLE_ConfirmedOperation op, long seq) -> t.op("user received "
                                                                             + EventSink.describe(e), op);
        default -> t.line("user received " + EventSink.describe(e));
        }
        return !aborted(e);
    }

    private static boolean aborted(EventSink.Event e)
    {
        return switch (e)
        {
        case EventSink.Invoke(ISLE_Operation op, long seq) -> op.getOperationType() == SLE_OpType.sleOT_peerAbort;
        case EventSink.Return r -> false;
        default -> true;
        };
    }

    // ------------------------------------------------------------------ this library as provider

    @ParameterizedTest(name = "{0} v{1}")
    @MethodSource("jsleUserCases")
    void jsleUserAgainstProvider(String service, int version) throws Exception
    {
        int port = ConfigFiles.freePort();
        Transcript t = new Transcript();
        String peerOutput = "";
        String exit = "not started";
        String golden = "interop/" + service + "-v" + version + "-jsle-user.txt";
        try (SleNode provider = SleNode.provider(this.dir.resolve("provider"), port))
        {
            SleNode.ServiceInstance si = providerInstance(provider, service, version);
            try (JslePeerProcess peer = JslePeerProcess.start(this.dir.resolve("jsle"),
                                                              peerArgs("user", service, version, port, si.sii())))
            {
                try
                {
                    providerSession(t, provider, si, service);
                    exit = peer.finish();
                }
                finally
                {
                    if (peer.alive())
                    {
                        exit = "killed, the test failed first";
                    }
                    peer.stop();
                    peerOutput = peer.output();
                }
            }
            provider.destroy(si);
        }
        finally
        {
            GoldenFile.writeActual(golden, transcript(t, "provider", exit, peerOutput));
        }
        GoldenFile.check(golden, transcript(t, "provider", exit, peerOutput));
    }

    private static SleNode.ServiceInstance providerInstance(SleNode node, String service, int version)
            throws SleApiException
    {
        SleNode.ServiceInstance si = node.create(applicationId(service), version,
                                                 node.siiFor(applicationId(service), version));
        switch (service)
        {
        case "raf" -> {
            IRAF_SIAdmin raf = si.admin.queryInterface(IRAF_SIAdmin.class);
            raf.setDeliveryMode(RAF_DeliveryMode.rafDM_timelyOnline);
            raf.setLatencyLimit(1);
            raf.setTransferBufferSize(FRAMES);
            raf.setInitialProductionStatus(RAF_ProductionStatus.rafPS_running);
            raf.setInitialFrameSyncLock(RAF_LockStatus.rafLS_inLock);
            raf.setInitialCarrierDemodLock(RAF_LockStatus.rafLS_inLock);
            raf.setInitialSubCarrierDemodLock(RAF_LockStatus.rafLS_inLock);
            raf.setInitialSymbolSyncLock(RAF_LockStatus.rafLS_inLock);
            raf.setPermittedFrameQuality(new RAF_ParFrameQuality[] { RAF_ParFrameQuality.rafPQ_goodFramesOnly,
                                                                     RAF_ParFrameQuality.rafPQ_erredFramesOnly,
                                                                     RAF_ParFrameQuality.rafPQ_allFrames });
            raf.setMinimumReportCycle(8);
        }
        case "rcf" -> {
            IRCF_SIAdmin rcf = si.admin.queryInterface(IRCF_SIAdmin.class);
            rcf.setDeliveryMode(RCF_DeliveryMode.rcfDM_timelyOnline);
            rcf.setLatencyLimit(1);
            rcf.setTransferBufferSize(FRAMES);
            rcf.setPermittedGvcidSet(new RCF_Gvcid[] { virtualChannel1(version) });
            rcf.setInitialProductionStatus(RCF_ProductionStatus.rcfPS_running);
            rcf.setInitialFrameSyncLock(RCF_LockStatus.rcfLS_inLock);
            rcf.setInitialCarrierDemodLock(RCF_LockStatus.rcfLS_inLock);
            rcf.setInitialSubCarrierDemodLock(RCF_LockStatus.rcfLS_inLock);
            rcf.setInitialSymbolSyncLock(RCF_LockStatus.rcfLS_inLock);
            rcf.setMinimumReportCycle(8);
        }
        default -> CltuEndToEndTest.configure(si.admin.queryInterface(ICLTU_SIAdmin.class));
        }
        si.configCompleted();
        return si;
    }

    private static void providerSession(Transcript t, SleNode node, SleNode.ServiceInstance provider, String service)
            throws Exception
    {
        ISLE_Bind bind = provider.events.expectInvoke(ISLE_Bind.class, SLE_OpType.sleOT_bind);
        t.op("provider received BIND", bind);
        bind.setPositiveResult();
        provider.respond(bind);

        switch (service)
        {
        case "raf" -> {
            provider.respond(Flows.acceptNext(t, provider, IRAF_Start.class, SLE_OpType.sleOT_start));
            for (int i = 0; i < FRAMES; i++)
            {
                IRAF_TransferData td = provider.op(IRAF_TransferData.class, SLE_OpType.sleOT_transferData);
                td.setEarthReceiveTime(time(node, i));
                td.setAntennaIdLF("ANT-01".getBytes(StandardCharsets.US_ASCII));
                td.setDataLinkContinuity(0);
                td.setFrameQuality(RAF_FrameQuality.rafFQ_good);
                td.setData(frame(i));
                provider.invoke(td);
            }
        }
        case "rcf" -> {
            provider.respond(Flows.acceptNext(t, provider, IRCF_Start.class, SLE_OpType.sleOT_start));
            for (int i = 0; i < FRAMES; i++)
            {
                IRCF_TransferData td = provider.op(IRCF_TransferData.class, SLE_OpType.sleOT_transferData);
                td.setEarthReceiveTime(time(node, i));
                td.setAntennaIdLF("ANT-01".getBytes(StandardCharsets.US_ASCII));
                td.setDataLinkContinuity(0);
                td.setData(frame(i));
                provider.invoke(td);
            }
        }
        default -> {
            ICLTU_Start start = Flows.acceptNext(t, provider, ICLTU_Start.class, SLE_OpType.sleOT_start);
            start.setStartProductionTime(time(node, 0));
            provider.respond(start);
            for (int i = 0; i < 2; i++)
            {
                ICLTU_TransferData td = Flows.acceptNext(t, provider, ICLTU_TransferData.class,
                                                         SLE_OpType.sleOT_transferData);
                td.setExpectedCltuId(td.getCltuId() + 1);
                td.setCltuBufferAvailable(1000);
                provider.respond(td);
            }
            ICLTU_ThrowEvent event = Flows.acceptNext(t, provider, ICLTU_ThrowEvent.class,
                                                      SLE_OpType.sleOT_throwEvent);
            event.setExpectedEventInvocationId(event.getEventInvocationId() + 1);
            provider.respond(event);
        }
        }

        provider.respond(Flows.acceptNext(t, provider, ISLE_Stop.class, SLE_OpType.sleOT_stop));
        provider.respond(Flows.acceptNext(t, provider, ISLE_Unbind.class, SLE_OpType.sleOT_unbind));
    }

    // ------------------------------------------------------------------ helpers

    private static String[] peerArgs(String role, String service, int version, int port, String sii)
    {
        return new String[] { "role=" + role, "service=" + service, "version=" + version, "port=" + port,
                              "sii=" + sii, "responderPort=" + ConfigFiles.PORT_NAME,
                              "user=" + ConfigFiles.USER_ID + ":" + ConfigFiles.USER_PASSWORD,
                              "provider=" + ConfigFiles.PROVIDER_ID + ":" + ConfigFiles.PROVIDER_PASSWORD };
    }

    private static String transcript(Transcript t, String side, String peerExit, String peerOutput)
    {
        String text = "## this library as " + side + "\n" + t + "\n## jsle (exit " + peerExit + ")\n" + peerOutput;
        return withoutNow(text);
    }

    /** jsle reports some times as "now" (e.g. the CLTU start of production); those become {@code <now>}. */
    private static String withoutNow(String text)
    {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        return TIMESTAMP.matcher(text).replaceAll(m -> {
            LocalDateTime t = LocalDateTime.parse(m.group().substring(0, 19));
            return Math.abs(Duration.between(t, now).toMinutes()) < 30 ? "<now>" : Matcher.quoteReplacement(m.group());
        });
    }

    private static SLE_ApplicationIdentifier applicationId(String service)
    {
        return switch (service)
        {
        case "raf" -> sleAI_rtnAllFrames;
        case "rcf" -> sleAI_rtnChFrames;
        default -> sleAI_fwdCltu;
        };
    }

    /**
     * Virtual channel 1 of spacecraft 100 (TM frames), from SLE version 6 of spacecraft 40000 (USLP
     * frames): the channel the jsle user asks for.
     */
    private static RCF_Gvcid virtualChannel1(int version)
    {
        RCF_Gvcid id = new RCF_Gvcid();
        id.setScid(version >= 6 ? 40000 : 100);
        id.setVersion(version >= 6 ? 12 : 0);
        id.setType(RCF_ChannelType.rcfCT_VirtualChannel);
        id.setVcid(1);
        return id;
    }

    private static ISLE_Time time(SleNode node, int second) throws SleApiException
    {
        ISLE_Time time = node.util().createTime(ISLE_Time.class);
        time.setCDS(CdsTime.of(LocalDateTime.of(2020, 6, 1, 16, 0, second)));
        return time;
    }

    private static byte[] frame(int i)
    {
        byte[] data = new byte[32];
        for (int b = 0; b < data.length; b++)
        {
            data[b] = (byte) (0x10 + i * 8 + b);
        }
        return data;
    }

    private static byte[] cltu(int i)
    {
        return ("CLTU-" + i + "-FROM-SLEAPI-J").getBytes(StandardCharsets.US_ASCII);
    }
}
