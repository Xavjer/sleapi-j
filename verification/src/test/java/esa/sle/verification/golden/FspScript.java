package esa.sle.verification.golden;

import static esa.sle.verification.golden.CommonSteps.common;

import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.it.SLE_Diagnostics;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isle.it.SLE_SlduStatusNotification;
import ccsds.sle.api.isle.it.SLE_YesNo;
import ccsds.sle.api.isrv.ifsp.IFSP_AsyncNotify;
import ccsds.sle.api.isrv.ifsp.IFSP_GetParameter;
import ccsds.sle.api.isrv.ifsp.IFSP_InvokeDirective;
import ccsds.sle.api.isrv.ifsp.IFSP_Start;
import ccsds.sle.api.isrv.ifsp.IFSP_StatusReport;
import ccsds.sle.api.isrv.ifsp.IFSP_ThrowEvent;
import ccsds.sle.api.isrv.ifsp.IFSP_TransferData;
import ccsds.sle.api.isrv.ifsp.types.FSP_AbsolutePriority;
import ccsds.sle.api.isrv.ifsp.types.FSP_BlockingUsage;
import ccsds.sle.api.isrv.ifsp.types.FSP_ChannelType;
import ccsds.sle.api.isrv.ifsp.types.FSP_ClcwGvcId;
import ccsds.sle.api.isrv.ifsp.types.FSP_ClcwPhysicalChannel;
import ccsds.sle.api.isrv.ifsp.types.FSP_ConfType;
import ccsds.sle.api.isrv.ifsp.types.FSP_DirectiveTimeoutType;
import ccsds.sle.api.isrv.ifsp.types.FSP_FopAlert;
import ccsds.sle.api.isrv.ifsp.types.FSP_FopState;
import ccsds.sle.api.isrv.ifsp.types.FSP_GetParameterDiagnostic;
import ccsds.sle.api.isrv.ifsp.types.FSP_GvcId;
import ccsds.sle.api.isrv.ifsp.types.FSP_InvokeDirectiveDiagnostic;
import ccsds.sle.api.isrv.ifsp.types.FSP_MuxScheme;
import ccsds.sle.api.isrv.ifsp.types.FSP_NotificationType;
import ccsds.sle.api.isrv.ifsp.types.FSP_PacketStatus;
import ccsds.sle.api.isrv.ifsp.types.FSP_ParameterName;
import ccsds.sle.api.isrv.ifsp.types.FSP_PermittedTransmissionMode;
import ccsds.sle.api.isrv.ifsp.types.FSP_ProductionStatus;
import ccsds.sle.api.isrv.ifsp.types.FSP_StartDiagnostic;
import ccsds.sle.api.isrv.ifsp.types.FSP_ThrowEventDiagnostic;
import ccsds.sle.api.isrv.ifsp.types.FSP_TimeoutType;
import ccsds.sle.api.isrv.ifsp.types.FSP_TransferDataDiagnostic;
import ccsds.sle.api.isrv.ifsp.types.FSP_TransmissionMode;
import esa.sle.verification.support.Enums;
import esa.sle.verification.support.Hex;

/** Forward Space Packet (CCSDS 912.3). */
final class FspScript
{
    private FspScript()
    {
    }

    @FunctionalInterface
    private interface Directive
    {
        void apply(IFSP_InvokeDirective directive);
    }

    static void run(Conversation c)
    {
        CommonSteps.bind(c);
        start(c);
        transferData(c);
        throwEvent(c);
        invokeDirective(c);
        getParameter(c);
        asyncNotify(c);
        statusReport(c);
        CommonSteps.closing(c);
    }

    /** Finding F14: GET-PARAMETER blocking usage 'not permitted' was encoded as 'invalid'. */
    /** Blocking switched off: usage not permitted (F14) and no timeout (F6). */
    static void blockingOff(Conversation c)
    {
        CommonSteps.bind(c);
        c.section("GET-PARAMETER blocking usage not permitted");
        c.attempt("GET-PARAMETER blocking usage not permitted", () -> c.exchange(
                "GET-PARAMETER fspPN_blockingUsage not permitted",
                newGetParameter(c, FSP_ParameterName.fspPN_blockingUsage), op -> {
                    op.queryInterface(IFSP_GetParameter.class).setBlockingUsage(FSP_BlockingUsage.fspAU_notPermitted);
                    op.setPositiveResult();
                }));
        c.section("GET-PARAMETER blocking timeout off");
        c.attempt("GET-PARAMETER blocking timeout off", () -> c.exchange(
                "GET-PARAMETER fspPN_blockingTimeoutPeriod off",
                newGetParameter(c, FSP_ParameterName.fspPN_blockingTimeoutPeriod), op -> {
                    op.queryInterface(IFSP_GetParameter.class).setBlockingTimeout(0);
                    op.setPositiveResult();
                }));
        CommonSteps.closing(c);
    }

    private static IFSP_Start newStart(Conversation c) throws SleApiException
    {
        IFSP_Start start = c.userOp(IFSP_Start.class, SLE_OpType.sleOT_start);
        start.setFirstPacketId(1);
        return start;
    }

    private static void start(Conversation c)
    {
        c.section("START");
        c.attempt("START", () -> c.exchange("START", newStart(c), op -> {
            IFSP_Start start = op.queryInterface(IFSP_Start.class);
            start.setStartProductionTime(Fixtures.time(c.providerUtil, Fixtures.T0));
            start.setStopProductionTime(Fixtures.time(c.providerUtil, Fixtures.T1));
            op.setPositiveResult();
        }));
        for (FSP_StartDiagnostic diagnostic : Enums.valid(FSP_StartDiagnostic.class))
        {
            c.attempt("START " + diagnostic, () -> c.exchange("START rejected " + diagnostic, newStart(c),
                    op -> op.queryInterface(IFSP_Start.class).setStartDiagnostic(diagnostic)));
        }
        for (SLE_Diagnostics diagnostic : Enums.valid(SLE_Diagnostics.class))
        {
            c.attempt("START " + diagnostic, () -> c.exchange("START rejected " + diagnostic, newStart(c), common(diagnostic)));
        }
    }

    private static IFSP_TransferData newTransferData(Conversation c, long id, FSP_TransmissionMode mode, boolean timed)
            throws SleApiException
    {
        SLE_SlduStatusNotification produce = SLE_SlduStatusNotification.sleSN_produceNotification;
        IFSP_TransferData td = c.userOp(IFSP_TransferData.class, SLE_OpType.sleOT_transferData);
        td.setPacketId(id);
        if (timed)
        {
            td.setEarliestProdTime(Fixtures.time(c.userUtil, Fixtures.T0));
            td.setLatestProdTime(Fixtures.time(c.userUtil, Fixtures.T1));
        }
        td.setDelayTime(timed ? 500 : 0);
        td.setTransmissionMode(mode);
        td.setMapId(1);
        td.setBlocking(SLE_YesNo.sleYN_No);
        td.setProcessingStartedNotification(produce);
        td.setRadiatedNotification(SLE_SlduStatusNotification.sleSN_doNotProduceNotification);
        td.setAcknowledgedNotification(produce);
        td.setData(Hex.pattern(24));
        return td;
    }

    private static void transferData(Conversation c)
    {
        c.section("TRANSFER-DATA");
        long id = 1;
        for (FSP_TransmissionMode mode : Enums.valid(FSP_TransmissionMode.class))
        {
            for (boolean timed : new boolean[] { false, true })
            {
                long packetId = id++;
                c.attempt("TRANSFER-DATA " + packetId, () -> c.exchange(
                        "TRANSFER-DATA " + mode + (timed ? " with production window" : ""),
                        newTransferData(c, packetId, mode, timed), op -> {
                            IFSP_TransferData td = op.queryInterface(IFSP_TransferData.class);
                            td.setExpectedPacketId(packetId + 1);
                            td.setPacketBufferAvailable(100_000);
                            op.setPositiveResult();
                        }));
            }
        }
        FSP_TransmissionMode expedited = FSP_TransmissionMode.fspTM_expedited;
        for (FSP_TransferDataDiagnostic diagnostic : Enums.valid(FSP_TransferDataDiagnostic.class))
        {
            c.attempt("TRANSFER-DATA " + diagnostic, () -> c.exchange("TRANSFER-DATA rejected " + diagnostic,
                    newTransferData(c, 99, expedited, false), op -> {
                        IFSP_TransferData td = op.queryInterface(IFSP_TransferData.class);
                        td.setExpectedPacketId(50);
                        td.setPacketBufferAvailable(2048);
                        td.setTransferDataDiagnostic(diagnostic);
                    }));
        }
        for (SLE_Diagnostics diagnostic : Enums.valid(SLE_Diagnostics.class))
        {
            c.attempt("TRANSFER-DATA " + diagnostic, () -> c.exchange("TRANSFER-DATA rejected " + diagnostic,
                    newTransferData(c, 99, expedited, false), op -> {
                        IFSP_TransferData td = op.queryInterface(IFSP_TransferData.class);
                        td.setExpectedPacketId(50);
                        td.setPacketBufferAvailable(2048);
                        op.setDiagnostics(diagnostic);
                    }));
        }
    }

    private static IFSP_ThrowEvent newThrowEvent(Conversation c) throws SleApiException
    {
        IFSP_ThrowEvent event = c.userOp(IFSP_ThrowEvent.class, SLE_OpType.sleOT_throwEvent);
        event.setEventId(5);
        event.setEventInvocationId(1);
        event.setEventQualifier(Hex.pattern(6));
        return event;
    }

    private static void throwEvent(Conversation c)
    {
        c.section("THROW-EVENT");
        c.attempt("THROW-EVENT", () -> c.exchange("THROW-EVENT", newThrowEvent(c), op -> {
            op.queryInterface(IFSP_ThrowEvent.class).setExpectedEventInvocationId(2);
            op.setPositiveResult();
        }));
        for (FSP_ThrowEventDiagnostic diagnostic : Enums.valid(FSP_ThrowEventDiagnostic.class))
        {
            c.attempt("THROW-EVENT " + diagnostic, () -> c.exchange("THROW-EVENT rejected " + diagnostic, newThrowEvent(c),
                    op -> {
                        IFSP_ThrowEvent event = op.queryInterface(IFSP_ThrowEvent.class);
                        event.setExpectedEventInvocationId(1);
                        event.setThrowEventDiagnostic(diagnostic);
                    }));
        }
        for (SLE_Diagnostics diagnostic : Enums.valid(SLE_Diagnostics.class))
        {
            c.attempt("THROW-EVENT " + diagnostic, () -> c.exchange("THROW-EVENT rejected " + diagnostic, newThrowEvent(c),
                    op -> {
                        op.queryInterface(IFSP_ThrowEvent.class).setExpectedEventInvocationId(1);
                        op.setDiagnostics(diagnostic);
                    }));
        }
    }

    private static FSP_AbsolutePriority[] priorities()
    {
        return new FSP_AbsolutePriority[] { new FSP_AbsolutePriority(0, 2), new FSP_AbsolutePriority(1, 1) };
    }

    private static IFSP_InvokeDirective newDirective(Conversation c, long id, Directive kind) throws SleApiException
    {
        IFSP_InvokeDirective directive = c.userOp(IFSP_InvokeDirective.class, SLE_OpType.sleOT_invokeDirective);
        directive.setDirectiveId(id);
        kind.apply(directive);
        return directive;
    }

    private static void directive(Conversation c, long id, String label, Directive kind)
    {
        c.attempt("INVOKE-DIRECTIVE " + label, () -> c.exchange("INVOKE-DIRECTIVE " + label, newDirective(c, id, kind),
                op -> {
                    op.queryInterface(IFSP_InvokeDirective.class).setExpectedDirectiveId(id + 1);
                    op.setPositiveResult();
                }));
    }

    private static void invokeDirective(Conversation c)
    {
        c.section("INVOKE-DIRECTIVE");
        directive(c, 1, "initiate AD without CLCW", IFSP_InvokeDirective::setInitiateADwithoutCLCW);
        directive(c, 2, "initiate AD with CLCW", IFSP_InvokeDirective::setInitiateADwithCLCW);
        directive(c, 3, "initiate AD with unlock", IFSP_InvokeDirective::setInitiateADwithUnlock);
        directive(c, 4, "initiate AD with set V(R)", d -> d.setInitiateADwithSetVR(17));
        directive(c, 5, "terminate AD", IFSP_InvokeDirective::setTerminateAD);
        directive(c, 6, "resume AD", IFSP_InvokeDirective::setResumeAD);
        directive(c, 7, "set V(S)", d -> d.setVS(23));
        directive(c, 8, "set FOP sliding window", d -> d.setFopSlidingWindow(10));
        directive(c, 9, "set T1 initial", d -> d.setTimerInitial(100));
        directive(c, 10, "set transmission limit", d -> d.setTransmissionLimit(3));
        long id = 11;
        for (FSP_DirectiveTimeoutType type : Enums.valid(FSP_DirectiveTimeoutType.class))
        {
            directive(c, id++, "set timeout type " + type, d -> d.setTimeoutType(type));
        }
        directive(c, id++, "abort VC", IFSP_InvokeDirective::setAbortVC);
        directive(c, id++, "modify map priority list", d -> d.setModifyMapPriorityList(priorities()));
        directive(c, id, "modify map polling vector", d -> d.setModifyMapPollingVector(new long[] { 0, 1, 1, 0 }));

        for (FSP_InvokeDirectiveDiagnostic diagnostic : Enums.valid(FSP_InvokeDirectiveDiagnostic.class))
        {
            c.attempt("INVOKE-DIRECTIVE " + diagnostic, () -> c.exchange("INVOKE-DIRECTIVE rejected " + diagnostic,
                    newDirective(c, 99, IFSP_InvokeDirective::setResumeAD), op -> {
                        IFSP_InvokeDirective d = op.queryInterface(IFSP_InvokeDirective.class);
                        d.setExpectedDirectiveId(50);
                        d.setInvokeDirectiveDiagnostic(diagnostic);
                    }));
        }
        for (SLE_Diagnostics diagnostic : Enums.valid(SLE_Diagnostics.class))
        {
            c.attempt("INVOKE-DIRECTIVE " + diagnostic, () -> c.exchange("INVOKE-DIRECTIVE rejected " + diagnostic,
                    newDirective(c, 99, IFSP_InvokeDirective::setResumeAD), op -> {
                        op.queryInterface(IFSP_InvokeDirective.class).setExpectedDirectiveId(50);
                        op.setDiagnostics(diagnostic);
                    }));
        }
    }

    static IFSP_GetParameter newGetParameter(Conversation c, FSP_ParameterName name) throws SleApiException
    {
        IFSP_GetParameter gp = c.userOp(IFSP_GetParameter.class, SLE_OpType.sleOT_getParameter);
        gp.setRequestedParameter(name);
        return gp;
    }

    private static FSP_GvcId gvcid()
    {
        FSP_GvcId id = new FSP_GvcId();
        id.setScid(100);
        id.setVersion(0);
        id.setType(FSP_ChannelType.fspCT_VirtualChannel);
        id.setVcid(1);
        return id;
    }

    static void answer(IFSP_GetParameter gp, FSP_ParameterName name)
    {
        SLE_YesNo yes = SLE_YesNo.sleYN_Yes;
        switch (name)
        {
        case fspPN_apidList -> gp.setApIdList(new long[] { 1, 2, 3 });
        case fspPN_bitLockRequired -> gp.setBitLockRequired(yes);
        case fspPN_blockingTimeoutPeriod -> gp.setBlockingTimeout(5);
        case fspPN_blockingUsage -> gp.setBlockingUsage(FSP_BlockingUsage.fspAU_permitted);
        case fspPN_clcwGlobalVcId -> gp.setClcwGlobalVcid(new FSP_ClcwGvcId(gvcid(), FSP_ConfType.fspCT_configured));
        case fspPN_clcwPhysicalChannel -> gp.setClcwPhysicalChannel(new FSP_ClcwPhysicalChannel("PC-1"));
        case fspPN_copCntrFramesRepetion -> gp.setCopCntrFramesRepetition(2);
        case fspPN_deliveryMode -> gp.setDeliveryMode();
        case fspPN_directiveInvocationEnabled -> gp.setDirectiveInvocationEnabled(yes);
        case fspPN_directiveInvocationOnline -> gp.setDirectiveInvocationOnline(yes);
        case fspPN_expectedDirectiveId -> gp.setExpectedDirectiveId(4);
        case fspPN_expectedEventInvocationId -> gp.setExpectedEventInvocationId(7);
        case fspPN_expectedSlduIdentification -> gp.setExpectedSlduId(5);
        case fspPN_fopSlidingWindow -> gp.setFopSlidingWindow(10);
        case fspPN_fopState -> gp.setFopState(FSP_FopState.fspFS_active);
        case fspPN_mapList -> gp.setMapList(new long[] { 0, 1 });
        case fspPN_mapMuxControl -> gp.setMapPriorityList(priorities());
        case fspPN_mapMuxScheme -> gp.setMapMuxScheme(FSP_MuxScheme.fspMS_absolutePriority);
        case fspPN_maximumFrameLength -> gp.setMaxFrameLength(1024);
        case fspPN_maximumPacketLength -> gp.setMaxPacketLength(2048);
        case fspPN_minReportingCycle -> gp.setMinReportingCycle(8);
        case fspPN_permittedTransmissionMode -> gp.setPermittedTransmissionMode(FSP_PermittedTransmissionMode.fspPTM_any);
        case fspPN_reportingCycle -> gp.setReportingCycle(30);
        case fspPN_returnTimeoutPeriod -> gp.setReturnTimeoutPeriod(60);
        case fspPN_rfAvailableRequired -> gp.setRfAvailableRequired(SLE_YesNo.sleYN_No);
        case fspPN_segmentHeader -> gp.setSegmentHeaderPresent(yes);
        case fspPN_seqCntrFramesRepetition -> gp.setSeqCntrFramesRepetition(1);
        case fspPN_throwEventOperation -> gp.setThrowEventOperation(yes);
        case fspPN_timeoutType -> gp.setTimeoutType(FSP_TimeoutType.fspTT_generateAlert);
        case fspPN_timerInitial -> gp.setTimerInitial(100);
        case fspPN_transmissionLimit -> gp.setTransmissionLimit(3);
        case fspPN_transmitterFrameSequenceNumber -> gp.setTransmitterFrameSequenceNumber(42);
        case fspPN_vcMuxControl -> gp.setVcPriorityList(priorities());
        case fspPN_vcMuxScheme -> gp.setVcMuxScheme(FSP_MuxScheme.fspMS_fifo);
        case fspPN_virtualChannel -> gp.setVirtualChannel(1);
        default -> throw new IllegalStateException("no value for " + name);
        }
    }

    private static void getParameter(Conversation c)
    {
        c.section("GET-PARAMETER");
        for (FSP_ParameterName name : Enums.valid(FSP_ParameterName.class))
        {
            c.attempt("GET-PARAMETER " + name, () -> c.exchange("GET-PARAMETER " + name, newGetParameter(c, name), op -> {
                answer(op.queryInterface(IFSP_GetParameter.class), name);
                op.setPositiveResult();
            }));
        }
        c.attempt("GET-PARAMETER map polling vector", () -> c.exchange("GET-PARAMETER fspPN_mapMuxControl polling vector",
                newGetParameter(c, FSP_ParameterName.fspPN_mapMuxControl), op -> {
                    op.queryInterface(IFSP_GetParameter.class).setMapPollingVector(new long[] { 0, 1, 1 });
                    op.setPositiveResult();
                }));
        c.attempt("GET-PARAMETER vc polling vector", () -> c.exchange("GET-PARAMETER fspPN_vcMuxControl polling vector",
                newGetParameter(c, FSP_ParameterName.fspPN_vcMuxControl), op -> {
                    op.queryInterface(IFSP_GetParameter.class).setVcPollingVector(new long[] { 1, 0 });
                    op.setPositiveResult();
                }));
        FSP_ParameterName first = FSP_ParameterName.fspPN_bitLockRequired;
        for (FSP_GetParameterDiagnostic diagnostic : Enums.valid(FSP_GetParameterDiagnostic.class))
        {
            c.attempt("GET-PARAMETER " + diagnostic, () -> c.exchange("GET-PARAMETER rejected " + diagnostic,
                    newGetParameter(c, first),
                    op -> op.queryInterface(IFSP_GetParameter.class).setGetParameterDiagnostic(diagnostic)));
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
        for (FSP_NotificationType type : Enums.valid(FSP_NotificationType.class))
        {
            c.attempt("ASYNC-NOTIFY " + type, () -> {
                IFSP_AsyncNotify notify = c.providerOp(IFSP_AsyncNotify.class, SLE_OpType.sleOT_asyncNotify);
                notify.setNotificationType(type);
                notify.setDirectiveExecutedId(3);
                notify.setEventThrownId(5);
                notify.setPacketIdentificationList(new long[] { 1, 2 });
                notify.setFopAlert(FSP_FopAlert.fspFA_noAlert);
                notify.setPacketLastProcessed(2);
                notify.setProductionStartTime(Fixtures.time(c.providerUtil, Fixtures.T0));
                notify.setPacketStatus(FSP_PacketStatus.fspST_radiated);
                notify.setPacketLastOk(2);
                notify.setProductionStopTime(Fixtures.time(c.providerUtil, Fixtures.T1));
                notify.setProductionStatus(FSP_ProductionStatus.fspPS_operationalAdAndBd);
                notify.setFrameSequenceNumber(42);
                c.providerInvokes("ASYNC-NOTIFY " + type, notify);
            });
        }
    }

    private static void statusReport(Conversation c)
    {
        c.section("STATUS-REPORT");
        c.attempt("STATUS-REPORT", () -> {
            IFSP_StatusReport report = c.providerOp(IFSP_StatusReport.class, SLE_OpType.sleOT_statusReport);
            report.setPacketLastProcessed(2);
            report.setProductionStartTime(Fixtures.time(c.providerUtil, Fixtures.T0));
            report.setPacketStatus(FSP_PacketStatus.fspST_acknowledged);
            report.setPacketLastOk(2);
            report.setProductionStopTime(Fixtures.time(c.providerUtil, Fixtures.T1));
            report.setProductionStatus(FSP_ProductionStatus.fspPS_operationalBd);
            report.setNumberOfADPacketsReceived(5);
            report.setNumberOfBDPacketsReceived(6);
            report.setNumberOfADPacketsProcessed(4);
            report.setNumberOfBDPacketsProcessed(6);
            report.setNumberOfADPacketsRadiated(4);
            report.setNumberOfBDPacketsRadiated(5);
            report.setNumberOfPacketsAcknowledged(4);
            report.setPacketBufferAvailable(100_000);
            c.providerInvokes("STATUS-REPORT", report);
        });
    }
}
