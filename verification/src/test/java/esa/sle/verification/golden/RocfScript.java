package esa.sle.verification.golden;

import static esa.sle.verification.golden.CommonSteps.common;
import static esa.sle.verification.golden.Conversation.POSITIVE;

import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.iop.ISLE_TransferBuffer;
import ccsds.sle.api.isle.it.SLE_Diagnostics;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isrv.irocf.IROCF_GetParameter;
import ccsds.sle.api.isrv.irocf.IROCF_Start;
import ccsds.sle.api.isrv.irocf.IROCF_StatusReport;
import ccsds.sle.api.isrv.irocf.IROCF_SyncNotify;
import ccsds.sle.api.isrv.irocf.IROCF_TransferData;
import ccsds.sle.api.isrv.irocf.types.ROCF_ChannelType;
import ccsds.sle.api.isrv.irocf.types.ROCF_ControlWordType;
import ccsds.sle.api.isrv.irocf.types.ROCF_DeliveryMode;
import ccsds.sle.api.isrv.irocf.types.ROCF_GetParameterDiagnostic;
import ccsds.sle.api.isrv.irocf.types.ROCF_Gvcid;
import ccsds.sle.api.isrv.irocf.types.ROCF_LockStatus;
import ccsds.sle.api.isrv.irocf.types.ROCF_ParameterName;
import ccsds.sle.api.isrv.irocf.types.ROCF_ProductionStatus;
import ccsds.sle.api.isrv.irocf.types.ROCF_StartDiagnostic;
import ccsds.sle.api.isrv.irocf.types.ROCF_UpdateMode;
import esa.sle.verification.support.Enums;
import esa.sle.verification.support.Hex;

/** Return Operational Control Fields (CCSDS 911.5). */
final class RocfScript
{
    private RocfScript()
    {
    }

    static void run(Conversation c)
    {
        CommonSteps.bind(c);
        start(c);
        getParameter(c);
        transferBuffer(c);
        statusReport(c);
        CommonSteps.closing(c);
    }

    static ROCF_Gvcid gvcid(ROCF_ChannelType type, int vcid)
    {
        ROCF_Gvcid id = new ROCF_Gvcid();
        id.setScid(100);
        id.setVersion(0);
        id.setType(type);
        id.setVcid(vcid);
        return id;
    }

    private static IROCF_Start newStart(Conversation c, ROCF_ControlWordType type, long tcVcid, ROCF_UpdateMode mode,
                                        boolean withTimes) throws SleApiException
    {
        IROCF_Start start = c.userOp(IROCF_Start.class, SLE_OpType.sleOT_start);
        if (withTimes)
        {
            start.setStartTime(Fixtures.time(c.userUtil, Fixtures.T0));
            start.setStopTime(Fixtures.time(c.userUtil, Fixtures.T1));
        }
        start.setGvcid(gvcid(ROCF_ChannelType.rocfCT_VirtualChannel, 1));
        start.setControlWordType(type);
        start.setTcVcid(tcVcid);
        start.setUpdateMode(mode);
        return start;
    }

    private static void start(Conversation c)
    {
        c.section("START");
        for (ROCF_ControlWordType type : Enums.valid(ROCF_ControlWordType.class))
        {
            for (ROCF_UpdateMode mode : Enums.valid(ROCF_UpdateMode.class))
            {
                long tcVcid = type == ROCF_ControlWordType.rocfCWT_clcw ? 1 : -1;
                c.attempt("START " + type + " " + mode, () -> c.exchange("START " + type + " " + mode,
                        newStart(c, type, tcVcid, mode, true), POSITIVE));
            }
        }
        ROCF_ControlWordType clcw = ROCF_ControlWordType.rocfCWT_clcw;
        ROCF_UpdateMode continuous = ROCF_UpdateMode.rocfUM_continuous;
        c.attempt("START no times", () -> c.exchange("START without times", newStart(c, clcw, 1, continuous, false), POSITIVE));
        for (ROCF_StartDiagnostic diagnostic : Enums.valid(ROCF_StartDiagnostic.class))
        {
            c.attempt("START " + diagnostic, () -> c.exchange("START rejected " + diagnostic,
                    newStart(c, clcw, 1, continuous, true),
                    op -> op.queryInterface(IROCF_Start.class).setStartDiagnostic(diagnostic)));
        }
        for (SLE_Diagnostics diagnostic : Enums.valid(SLE_Diagnostics.class))
        {
            c.attempt("START " + diagnostic, () -> c.exchange("START rejected " + diagnostic,
                    newStart(c, clcw, 1, continuous, true), common(diagnostic)));
        }
    }

    static IROCF_GetParameter newGetParameter(Conversation c, ROCF_ParameterName name) throws SleApiException
    {
        IROCF_GetParameter gp = c.userOp(IROCF_GetParameter.class, SLE_OpType.sleOT_getParameter);
        gp.setRequestedParameter(name);
        return gp;
    }

    static void answer(IROCF_GetParameter gp, ROCF_ParameterName name)
    {
        switch (name)
        {
        case rocfPN_bufferSize -> gp.setTransferBufferSize(10);
        case rocfPN_deliveryMode -> gp.setDeliveryMode(ROCF_DeliveryMode.rocfDM_timelyOnline);
        case rocfPN_latencyLimit -> gp.setLatencyLimit(2);
        case rocfPN_minReportingCycle -> gp.setMinimumReportingCycle(8);
        case rocfPN_permittedControlWordTypeSet -> gp.setPermittedControlWordTypeSet(new ROCF_ControlWordType[] {
                ROCF_ControlWordType.rocfCWT_allControlWords, ROCF_ControlWordType.rocfCWT_clcw,
                ROCF_ControlWordType.rocfCWT_notClcw });
        case rocfPN_permittedGvcidSet -> gp.setPermittedGvcidSet(new ROCF_Gvcid[] {
                gvcid(ROCF_ChannelType.rocfCT_MasterChannel, 0), gvcid(ROCF_ChannelType.rocfCT_VirtualChannel, 1) });
        case rocfPN_permittedTcVcidSet -> gp.setPermittedTcVcidSet(new long[] { 1, 2, 7 });
        case rocfPN_permittedUpdateModeSet -> gp.setPermittedUpdateModeSet(new ROCF_UpdateMode[] {
                ROCF_UpdateMode.rocfUM_continuous, ROCF_UpdateMode.rocfUM_changeBased });
        case rocfPN_reportingCycle -> gp.setReportingCycle(30);
        case rocfPN_requestedControlWordType -> gp.setRequestedControlWordType(ROCF_ControlWordType.rocfCWT_clcw);
        case rocfPN_requestedGvcid -> gp.setRequestedGvcid(gvcid(ROCF_ChannelType.rocfCT_VirtualChannel, 1));
        case rocfPN_requestedTcVcid -> gp.setRequestedTcVcid(1);
        case rocfPN_requestedUpdateMode -> gp.setRequestedUpdateMode(ROCF_UpdateMode.rocfUM_changeBased);
        case rocfPN_returnTimeoutPeriod -> gp.setReturnTimeoutPeriod(60);
        default -> throw new IllegalStateException("no value for " + name);
        }
    }

    /**
     * F41, F42: the requested values a provider reports before START in versions 1 to 4
     * ('undefined'); the TC VCID is the same 'undefined' there.
     */
    static void undefinedRequestedValues(Conversation c)
    {
        CommonSteps.bind(c);
        c.section("GET-PARAMETER before START");
        c.attempt("GVCID", () -> c.exchange("GET-PARAMETER requested GVCID undefined",
                newGetParameter(c, ROCF_ParameterName.rocfPN_requestedGvcid), op -> {
                    op.queryInterface(IROCF_GetParameter.class).setRequestedGvcid(null);
                    op.setPositiveResult();
                }));
        c.attempt("control word type", () -> c.exchange("GET-PARAMETER requested control word type undefined",
                newGetParameter(c, ROCF_ParameterName.rocfPN_requestedControlWordType), op -> {
                    op.queryInterface(IROCF_GetParameter.class)
                            .setRequestedControlWordType(ROCF_ControlWordType.rocfCWT_invalid);
                    op.setPositiveResult();
                }));
        c.attempt("TC VCID", () -> c.exchange("GET-PARAMETER requested TC VCID none",
                newGetParameter(c, ROCF_ParameterName.rocfPN_requestedTcVcid), op -> {
                    ((esa.sle.impl.api.apiop.rocfop.EE_ROCF_GetParameter) op).setNoRequestedTcVcid();
                    op.setPositiveResult();
                }));
        c.attempt("update mode", () -> c.exchange("GET-PARAMETER requested update mode undefined",
                newGetParameter(c, ROCF_ParameterName.rocfPN_requestedUpdateMode), op -> {
                    op.queryInterface(IROCF_GetParameter.class).setRequestedUpdateMode(ROCF_UpdateMode.rocfUM_invalid);
                    op.setPositiveResult();
                }));
    }

    private static void getParameter(Conversation c)
    {
        c.section("GET-PARAMETER");
        for (ROCF_ParameterName name : Enums.valid(ROCF_ParameterName.class))
        {
            c.attempt("GET-PARAMETER " + name, () -> c.exchange("GET-PARAMETER " + name, newGetParameter(c, name), op -> {
                answer(op.queryInterface(IROCF_GetParameter.class), name);
                op.setPositiveResult();
            }));
        }
        ROCF_ParameterName first = ROCF_ParameterName.rocfPN_bufferSize;
        for (ROCF_GetParameterDiagnostic diagnostic : Enums.valid(ROCF_GetParameterDiagnostic.class))
        {
            c.attempt("GET-PARAMETER " + diagnostic, () -> c.exchange("GET-PARAMETER rejected " + diagnostic,
                    newGetParameter(c, first),
                    op -> op.queryInterface(IROCF_GetParameter.class).setGetParameterDiagnostic(diagnostic)));
        }
        for (SLE_Diagnostics diagnostic : Enums.valid(SLE_Diagnostics.class))
        {
            c.attempt("GET-PARAMETER " + diagnostic, () -> c.exchange("GET-PARAMETER rejected " + diagnostic,
                    newGetParameter(c, first), common(diagnostic)));
        }
    }

    private static void transferBuffer(Conversation c)
    {
        c.section("TRANSFER-BUFFER");
        c.attempt("TRANSFER-BUFFER", () -> {
            ISLE_TransferBuffer buffer = c.providerOp(ISLE_TransferBuffer.class, SLE_OpType.sleOT_transferBuffer);
            buffer.setMaximumSize(32);

            IROCF_TransferData local = c.providerOp(IROCF_TransferData.class, SLE_OpType.sleOT_transferData);
            local.setEarthReceiveTime(Fixtures.time(c.providerUtil, Fixtures.T0));
            local.setAntennaIdLF(Fixtures.ANTENNA_LF);
            local.setDataLinkContinuity(0);
            local.setPrivateAnnotation(Hex.pattern(4));
            local.setData(Hex.pattern(4));
            buffer.append(local);

            IROCF_TransferData global = c.providerOp(IROCF_TransferData.class, SLE_OpType.sleOT_transferData);
            global.setEarthReceiveTime(Fixtures.picoTime(c.providerUtil, Fixtures.T0));
            global.setAntennaIdGF(Fixtures.ANTENNA_GF);
            global.setDataLinkContinuity(-1);
            global.setData(Hex.pattern(4));
            buffer.append(global);

            IROCF_SyncNotify lossOfLock = c.providerOp(IROCF_SyncNotify.class, SLE_OpType.sleOT_syncNotify);
            lossOfLock.setLossOfFrameSync(Fixtures.time(c.providerUtil, Fixtures.T1), ROCF_LockStatus.rocfLS_inLock,
                    ROCF_LockStatus.rocfLS_outOfLock, ROCF_LockStatus.rocfLS_notInUse);
            buffer.append(lossOfLock);

            for (ROCF_ProductionStatus status : Enums.valid(ROCF_ProductionStatus.class))
            {
                IROCF_SyncNotify change = c.providerOp(IROCF_SyncNotify.class, SLE_OpType.sleOT_syncNotify);
                change.setProductionStatusChange(status);
                buffer.append(change);
            }

            IROCF_SyncNotify discarded = c.providerOp(IROCF_SyncNotify.class, SLE_OpType.sleOT_syncNotify);
            discarded.setDataDiscarded();
            buffer.append(discarded);

            IROCF_SyncNotify endOfData = c.providerOp(IROCF_SyncNotify.class, SLE_OpType.sleOT_syncNotify);
            endOfData.setEndOfData();
            buffer.append(endOfData);

            c.providerInvokes("TRANSFER-BUFFER", buffer);
        });
    }

    private static void statusReport(Conversation c)
    {
        c.section("STATUS-REPORT");
        c.attempt("STATUS-REPORT", () -> {
            IROCF_StatusReport report = c.providerOp(IROCF_StatusReport.class, SLE_OpType.sleOT_statusReport);
            report.setNumFrames(120);
            report.setNumOcfDelivered(118);
            report.setFrameSyncLock(ROCF_LockStatus.rocfLS_inLock);
            report.setCarrierDemodLock(ROCF_LockStatus.rocfLS_inLock);
            report.setSubCarrierDemodLock(ROCF_LockStatus.rocfLS_outOfLock);
            report.setSymbolSyncLock(ROCF_LockStatus.rocfLS_notInUse);
            report.setProductionStatus(ROCF_ProductionStatus.rocfPS_running);
            c.providerInvokes("STATUS-REPORT running", report);
        });
    }
}
