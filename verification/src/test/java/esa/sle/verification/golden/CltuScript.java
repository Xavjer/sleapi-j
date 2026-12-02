package esa.sle.verification.golden;

import static esa.sle.verification.golden.CommonSteps.common;

import java.io.ByteArrayInputStream;
import java.io.IOException;

import com.beanit.asn1bean.ber.ReverseByteArrayOutputStream;

import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.iop.ISLE_Operation;
import ccsds.sle.api.isle.it.SLE_Diagnostics;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isle.it.SLE_SlduStatusNotification;
import ccsds.sle.api.isle.it.SLE_YesNo;
import ccsds.sle.api.isle.iutl.ISLE_Time;
import ccsds.sle.api.isrv.icltu.ICLTU_AsyncNotify;
import ccsds.sle.api.isrv.icltu.ICLTU_GetParameter;
import ccsds.sle.api.isrv.icltu.ICLTU_Start;
import ccsds.sle.api.isrv.icltu.ICLTU_StatusReport;
import ccsds.sle.api.isrv.icltu.ICLTU_ThrowEvent;
import ccsds.sle.api.isrv.icltu.ICLTU_TransferData;
import ccsds.sle.api.isrv.icltu.types.CLTU_ChannelType;
import ccsds.sle.api.isrv.icltu.types.CLTU_ClcwGvcId;
import ccsds.sle.api.isrv.icltu.types.CLTU_ClcwPhysicalChannel;
import ccsds.sle.api.isrv.icltu.types.CLTU_ConfType;
import ccsds.sle.api.isrv.icltu.types.CLTU_GetParameterDiagnostic;
import ccsds.sle.api.isrv.icltu.types.CLTU_GvcId;
import ccsds.sle.api.isrv.icltu.types.CLTU_NotificationMode;
import ccsds.sle.api.isrv.icltu.types.CLTU_NotificationType;
import ccsds.sle.api.isrv.icltu.types.CLTU_ParameterName;
import ccsds.sle.api.isrv.icltu.types.CLTU_PlopInEffect;
import ccsds.sle.api.isrv.icltu.types.CLTU_ProductionStatus;
import ccsds.sle.api.isrv.icltu.types.CLTU_ProtocolAbortMode;
import ccsds.sle.api.isrv.icltu.types.CLTU_StartDiagnostic;
import ccsds.sle.api.isrv.icltu.types.CLTU_Status;
import ccsds.sle.api.isrv.icltu.types.CLTU_ThrowEventDiagnostic;
import ccsds.sle.api.isrv.icltu.types.CLTU_TransferDataDiagnostic;
import ccsds.sle.api.isrv.icltu.types.CLTU_UplinkStatus;
import ccsds.sle.transfer.service.common.types.ConditionalTime;
import ccsds.sle.transfer.service.common.types.Time;
import ccsds.sle.transfer.service.common.types.TimeCCSDSpico;
import esa.sle.verification.support.CdsTime;
import esa.sle.verification.support.Enums;
import esa.sle.verification.support.Hex;
import isp1.cltu.pdus.CltuStartReturnPdu;

/** Forward CLTU (CCSDS 912.1). */
final class CltuScript
{
    private CltuScript()
    {
    }

    static void run(Conversation c)
    {
        CommonSteps.bind(c);
        start(c);
        transferData(c);
        throwEvent(c);
        getParameter(c);
        asyncNotify(c);
        statusReport(c);
        CommonSteps.closing(c);
    }

    /**
     * START return with both radiation times in picosecond resolution, as other implementations
     * send it (jsle in versions 3 and 4, finding F12). This library sends microseconds, so the
     * return is rewritten on the wire. Versions 1 and 2 have no picoseconds; their user reduces
     * the times to microseconds.
     */
    static void picosecondTimes(Conversation c)
    {
        CommonSteps.bind(c);
        c.section("START return with picosecond times");
        c.attempt("START picosecond times", () -> {
            ISLE_Operation received = c.providerReturns("START picosecond times",
                    c.userInvokes("START picosecond times", newStart(c)), op -> {
                        ICLTU_Start start = op.queryInterface(ICLTU_Start.class);
                        start.setStartProductionTime(Fixtures.time(c.providerUtil, Fixtures.T0));
                        start.setStopProductionTime(Fixtures.time(c.providerUtil, Fixtures.T1));
                        op.setPositiveResult();
                    }, CltuScript::picosecondRadiationTimes);
            if (received != null)
            {
                ICLTU_Start start = received.queryInterface(ICLTU_Start.class);
                c.note("start radiation time " + picoseconds(start.getStartProductionTime()));
                c.note("stop radiation time " + picoseconds(start.getStopProductionTime()));
            }
        });
        CommonSteps.closing(c);
    }

    private static byte[] picosecondRadiationTimes(byte[] pdu) throws IOException
    {
        CltuStartReturnPdu ret = new CltuStartReturnPdu();
        ret.decode(new ByteArrayInputStream(pdu));
        ret.getResult().getPositiveResult().setStartRadiationTime(picoTime(CdsTime.pico(Fixtures.T0, 789)));
        ConditionalTime stop = new ConditionalTime();
        stop.setKnown(picoTime(CdsTime.pico(Fixtures.T1, 456)));
        ret.getResult().getPositiveResult().setStopRadiationTime(stop);
        ReverseByteArrayOutputStream out = new ReverseByteArrayOutputStream(256, true);
        ret.encode(out);
        return out.getArray();
    }

    private static String picoseconds(ISLE_Time time)
    {
        return time == null ? "<null>"
                : "picoseconds used " + time.getPicosecondsResUsed() + ", CDS " + Hex.of(time.getCDSToPicosecondsRes());
    }

    private static Time picoTime(byte[] cds)
    {
        Time time = new Time();
        time.setCcsdsPicoFormat(new TimeCCSDSpico(cds));
        return time;
    }

    private static ICLTU_Start newStart(Conversation c) throws SleApiException
    {
        ICLTU_Start start = c.userOp(ICLTU_Start.class, SLE_OpType.sleOT_start);
        start.setFirstCltuId(1);
        return start;
    }

    private static void start(Conversation c)
    {
        c.section("START");
        c.attempt("START", () -> c.exchange("START", newStart(c), op -> {
            ICLTU_Start start = op.queryInterface(ICLTU_Start.class);
            start.setStartProductionTime(Fixtures.time(c.providerUtil, Fixtures.T0));
            start.setStopProductionTime(Fixtures.time(c.providerUtil, Fixtures.T1));
            op.setPositiveResult();
        }));
        c.attempt("START open end", () -> c.exchange("START without stop time", newStart(c), op -> {
            op.queryInterface(ICLTU_Start.class).setStartProductionTime(Fixtures.time(c.providerUtil, Fixtures.T0));
            op.setPositiveResult();
        }));
        for (CLTU_StartDiagnostic diagnostic : Enums.valid(CLTU_StartDiagnostic.class))
        {
            c.attempt("START " + diagnostic, () -> c.exchange("START rejected " + diagnostic, newStart(c),
                    op -> op.queryInterface(ICLTU_Start.class).setStartDiagnostic(diagnostic)));
        }
        for (SLE_Diagnostics diagnostic : Enums.valid(SLE_Diagnostics.class))
        {
            c.attempt("START " + diagnostic, () -> c.exchange("START rejected " + diagnostic, newStart(c), common(diagnostic)));
        }
    }

    private static ICLTU_TransferData newTransferData(Conversation c, long id, boolean timed,
                                                      SLE_SlduStatusNotification notification) throws SleApiException
    {
        ICLTU_TransferData td = c.userOp(ICLTU_TransferData.class, SLE_OpType.sleOT_transferData);
        td.setCltuId(id);
        if (timed)
        {
            td.setEarliestRadTime(Fixtures.time(c.userUtil, Fixtures.T0));
            td.setLatestRadTime(Fixtures.time(c.userUtil, Fixtures.T1));
        }
        td.setDelayTime(timed ? 1000 : 0);
        td.setRadiationNotification(notification);
        td.setData(Hex.pattern(32));
        return td;
    }

    private static void transferData(Conversation c)
    {
        c.section("TRANSFER-DATA");
        long id = 1;
        for (SLE_SlduStatusNotification notification : Enums.valid(SLE_SlduStatusNotification.class))
        {
            for (boolean timed : new boolean[] { false, true })
            {
                long cltuId = id++;
                c.attempt("TRANSFER-DATA " + cltuId, () -> c.exchange(
                        "TRANSFER-DATA " + notification + (timed ? " with radiation window" : ""),
                        newTransferData(c, cltuId, timed, notification), op -> {
                            ICLTU_TransferData td = op.queryInterface(ICLTU_TransferData.class);
                            td.setExpectedCltuId(cltuId + 1);
                            td.setCltuBufferAvailable(100_000);
                            op.setPositiveResult();
                        }));
            }
        }
        SLE_SlduStatusNotification produce = SLE_SlduStatusNotification.sleSN_produceNotification;
        for (CLTU_TransferDataDiagnostic diagnostic : Enums.valid(CLTU_TransferDataDiagnostic.class))
        {
            c.attempt("TRANSFER-DATA " + diagnostic, () -> c.exchange("TRANSFER-DATA rejected " + diagnostic,
                    newTransferData(c, 99, false, produce), op -> {
                        ICLTU_TransferData td = op.queryInterface(ICLTU_TransferData.class);
                        td.setExpectedCltuId(50);
                        td.setCltuBufferAvailable(2048);
                        td.setTransferDataDiagnostic(diagnostic);
                    }));
        }
        for (SLE_Diagnostics diagnostic : Enums.valid(SLE_Diagnostics.class))
        {
            c.attempt("TRANSFER-DATA " + diagnostic, () -> c.exchange("TRANSFER-DATA rejected " + diagnostic,
                    newTransferData(c, 99, false, produce), op -> {
                        ICLTU_TransferData td = op.queryInterface(ICLTU_TransferData.class);
                        td.setExpectedCltuId(50);
                        td.setCltuBufferAvailable(2048);
                        op.setDiagnostics(diagnostic);
                    }));
        }
    }

    private static ICLTU_ThrowEvent newThrowEvent(Conversation c) throws SleApiException
    {
        ICLTU_ThrowEvent event = c.userOp(ICLTU_ThrowEvent.class, SLE_OpType.sleOT_throwEvent);
        event.setEventId(5);
        event.setEventInvocationId(1);
        event.setEventQualifier(Hex.pattern(6));
        return event;
    }

    private static void throwEvent(Conversation c)
    {
        c.section("THROW-EVENT");
        c.attempt("THROW-EVENT", () -> c.exchange("THROW-EVENT", newThrowEvent(c), op -> {
            op.queryInterface(ICLTU_ThrowEvent.class).setExpectedEventInvocationId(2);
            op.setPositiveResult();
        }));
        for (CLTU_ThrowEventDiagnostic diagnostic : Enums.valid(CLTU_ThrowEventDiagnostic.class))
        {
            c.attempt("THROW-EVENT " + diagnostic, () -> c.exchange("THROW-EVENT rejected " + diagnostic, newThrowEvent(c),
                    op -> {
                        ICLTU_ThrowEvent event = op.queryInterface(ICLTU_ThrowEvent.class);
                        event.setExpectedEventInvocationId(1);
                        event.setThrowEventDiagnostic(diagnostic);
                    }));
        }
        for (SLE_Diagnostics diagnostic : Enums.valid(SLE_Diagnostics.class))
        {
            c.attempt("THROW-EVENT " + diagnostic, () -> c.exchange("THROW-EVENT rejected " + diagnostic, newThrowEvent(c),
                    op -> {
                        op.queryInterface(ICLTU_ThrowEvent.class).setExpectedEventInvocationId(1);
                        op.setDiagnostics(diagnostic);
                    }));
        }
    }

    private static ICLTU_GetParameter newGetParameter(Conversation c, CLTU_ParameterName name) throws SleApiException
    {
        ICLTU_GetParameter gp = c.userOp(ICLTU_GetParameter.class, SLE_OpType.sleOT_getParameter);
        gp.setRequestedParameter(name);
        return gp;
    }

    private static CLTU_GvcId gvcid()
    {
        CLTU_GvcId id = new CLTU_GvcId();
        id.setScid(100);
        id.setVersion(0);
        id.setType(CLTU_ChannelType.cltuCT_VirtualChannel);
        id.setVcid(1);
        return id;
    }

    private static void answer(ICLTU_GetParameter gp, CLTU_ParameterName name)
    {
        switch (name)
        {
        case cltuPN_acquisitionSequenceLength -> gp.setAcquisitionSequenceLength(16);
        case cltuPN_bitLockRequired -> gp.setBitLockRequired(SLE_YesNo.sleYN_Yes);
        case cltuPN_clcwGlobalVcid -> gp.setClcwGlobalVcid(new CLTU_ClcwGvcId(gvcid(), CLTU_ConfType.cltuCT_configured));
        case cltuPN_clcwPhysicalChannel -> gp.setClcwPhysicalChannel(
                new CLTU_ClcwPhysicalChannel("PC-1", CLTU_ConfType.cltuCT_configured));
        case cltuPN_deliveryMode -> gp.setDeliveryMode();
        case cltuPN_expectedEventInvocationId -> gp.setExpectedEventInvocationId(7);
        case cltuPN_expectedSlduIdentification -> gp.setExpectedCltuId(5);
        case cltuPN_maximumSlduLength -> gp.setMaximumSlduLength(2048);
        case cltuPN_minimumDelayTime -> gp.setMinimumDelayTime(100);
        case cltuPN_minimumReportingCycle -> gp.setMinimumReportingCycle(8);
        case cltuPN_modulationFrequency -> gp.setModulationFrequency(160_000);
        case cltuPN_modulationIndex -> gp.setModulationIndex(1);
        case cltuPN_notificationMode -> gp.setNotificationMode(CLTU_NotificationMode.cltuNM_immediate);
        case cltuPN_plop1IdleSequenceLength -> gp.setPlop1IdleSequenceLength(8);
        case cltuPN_plopInEffect -> gp.setPlopInEffect(CLTU_PlopInEffect.cltuPIE_plop2);
        case cltuPN_protocolAbortMode -> gp.setProtocolAbortMode(CLTU_ProtocolAbortMode.cltuPAM_abort);
        case cltuPN_reportingCycle -> gp.setReportingCycle(30);
        case cltuPN_returnTimeoutPeriod -> gp.setReturnTimeoutPeriod(60);
        case cltuPN_rfAvailableRequired -> gp.setRfAvailableRequired(SLE_YesNo.sleYN_No);
        case cltuPN_subcarrierToBitRateRatio -> gp.setSubcarrierToBitRateRatio(8);
        default -> throw new IllegalStateException("no value for " + name);
        }
    }

    private static void getParameter(Conversation c)
    {
        c.section("GET-PARAMETER");
        for (CLTU_ParameterName name : Enums.valid(CLTU_ParameterName.class))
        {
            c.attempt("GET-PARAMETER " + name, () -> c.exchange("GET-PARAMETER " + name, newGetParameter(c, name), op -> {
                answer(op.queryInterface(ICLTU_GetParameter.class), name);
                op.setPositiveResult();
            }));
        }
        CLTU_ParameterName first = CLTU_ParameterName.cltuPN_bitLockRequired;
        for (CLTU_GetParameterDiagnostic diagnostic : Enums.valid(CLTU_GetParameterDiagnostic.class))
        {
            c.attempt("GET-PARAMETER " + diagnostic, () -> c.exchange("GET-PARAMETER rejected " + diagnostic,
                    newGetParameter(c, first),
                    op -> op.queryInterface(ICLTU_GetParameter.class).setGetParameterDiagnostic(diagnostic)));
        }
        for (SLE_Diagnostics diagnostic : Enums.valid(SLE_Diagnostics.class))
        {
            c.attempt("GET-PARAMETER " + diagnostic, () -> c.exchange("GET-PARAMETER rejected " + diagnostic,
                    newGetParameter(c, first), common(diagnostic)));
        }
    }

    private static void asyncNotify(Conversation c)
    {
        c.section("ASYNC-NOTIFY");
        for (CLTU_NotificationType type : Enums.valid(CLTU_NotificationType.class))
        {
            c.attempt("ASYNC-NOTIFY " + type, () -> {
                ICLTU_AsyncNotify notify = c.providerOp(ICLTU_AsyncNotify.class, SLE_OpType.sleOT_asyncNotify);
                notify.setNotificationType(type);
                notify.setEventThrownId(5);
                notify.setCltuLastProcessed(3);
                notify.setRadiationStartTime(Fixtures.time(c.providerUtil, Fixtures.T0));
                notify.setCltuStatus(CLTU_Status.cltuST_radiated);
                notify.setCltuLastOk(3);
                notify.setRadiationStopTime(Fixtures.time(c.providerUtil, Fixtures.T1));
                notify.setProductionStatus(CLTU_ProductionStatus.cltuPS_operational);
                notify.setUplinkStatus(CLTU_UplinkStatus.cltuUS_nominal);
                c.providerInvokes("ASYNC-NOTIFY " + type, notify);
            });
        }
        c.attempt("ASYNC-NOTIFY nothing processed", () -> {
            ICLTU_AsyncNotify notify = c.providerOp(ICLTU_AsyncNotify.class, SLE_OpType.sleOT_asyncNotify);
            notify.setNotificationType(CLTU_NotificationType.cltuNT_bufferEmpty);
            notify.setProductionStatus(CLTU_ProductionStatus.cltuPS_interrupted);
            notify.setUplinkStatus(CLTU_UplinkStatus.cltuUS_noRfAvailable);
            c.providerInvokes("ASYNC-NOTIFY buffer empty, nothing processed", notify);
        });
    }

    private static void statusReport(Conversation c)
    {
        c.section("STATUS-REPORT");
        c.attempt("STATUS-REPORT", () -> {
            ICLTU_StatusReport report = c.providerOp(ICLTU_StatusReport.class, SLE_OpType.sleOT_statusReport);
            report.setCltuLastProcessed(3);
            report.setRadiationStartTime(Fixtures.time(c.providerUtil, Fixtures.T0));
            report.setCltuStatus(CLTU_Status.cltuST_radiated);
            report.setCltuLastOk(3);
            report.setRadiationStopTime(Fixtures.time(c.providerUtil, Fixtures.T1));
            report.setProductionStatus(CLTU_ProductionStatus.cltuPS_operational);
            report.setUplinkStatus(CLTU_UplinkStatus.cltuUS_nominal);
            report.setNumberOfCltusReceived(4);
            report.setNumberOfCltusProcessed(3);
            report.setNumberOfCltusRadiated(3);
            report.setCltuBufferAvailable(100_000);
            c.providerInvokes("STATUS-REPORT", report);
        });
        c.attempt("STATUS-REPORT idle", () -> {
            ICLTU_StatusReport report = c.providerOp(ICLTU_StatusReport.class, SLE_OpType.sleOT_statusReport);
            report.setProductionStatus(CLTU_ProductionStatus.cltuPS_configured);
            report.setUplinkStatus(CLTU_UplinkStatus.cltuUS_notAvailable);
            report.setCltuBufferAvailable(100_000);
            c.providerInvokes("STATUS-REPORT idle", report);
        });
    }
}
