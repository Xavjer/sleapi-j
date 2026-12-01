package esa.sle.verification.golden;

import static esa.sle.verification.golden.CommonSteps.common;
import static esa.sle.verification.golden.Conversation.POSITIVE;

import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.iop.ISLE_TransferBuffer;
import ccsds.sle.api.isle.it.SLE_Diagnostics;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isrv.ircf.IRCF_GetParameter;
import ccsds.sle.api.isrv.ircf.IRCF_Start;
import ccsds.sle.api.isrv.ircf.IRCF_StatusReport;
import ccsds.sle.api.isrv.ircf.IRCF_SyncNotify;
import ccsds.sle.api.isrv.ircf.IRCF_TransferData;
import ccsds.sle.api.isrv.ircf.types.RCF_ChannelType;
import ccsds.sle.api.isrv.ircf.types.RCF_DeliveryMode;
import ccsds.sle.api.isrv.ircf.types.RCF_GetParameterDiagnostic;
import ccsds.sle.api.isrv.ircf.types.RCF_Gvcid;
import ccsds.sle.api.isrv.ircf.types.RCF_LockStatus;
import ccsds.sle.api.isrv.ircf.types.RCF_ParameterName;
import ccsds.sle.api.isrv.ircf.types.RCF_ProductionStatus;
import ccsds.sle.api.isrv.ircf.types.RCF_StartDiagnostic;
import esa.sle.verification.support.Enums;
import esa.sle.verification.support.Hex;

/** Return Channel Frames (CCSDS 911.2). */
final class RcfScript
{
    private RcfScript()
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

    static RCF_Gvcid gvcid(RCF_ChannelType type, int vcid)
    {
        RCF_Gvcid id = new RCF_Gvcid();
        id.setScid(100);
        id.setVersion(0);
        id.setType(type);
        id.setVcid(vcid);
        return id;
    }

    private static IRCF_Start newStart(Conversation c, RCF_Gvcid gvcid, boolean withTimes) throws SleApiException
    {
        IRCF_Start start = c.userOp(IRCF_Start.class, SLE_OpType.sleOT_start);
        if (withTimes)
        {
            start.setStartTime(Fixtures.time(c.userUtil, Fixtures.T0));
            start.setStopTime(Fixtures.time(c.userUtil, Fixtures.T1));
        }
        start.setGvcid(gvcid);
        return start;
    }

    private static void start(Conversation c)
    {
        c.section("START");
        RCF_Gvcid master = gvcid(RCF_ChannelType.rcfCT_MasterChannel, 0);
        RCF_Gvcid virtual = gvcid(RCF_ChannelType.rcfCT_VirtualChannel, 1);
        c.attempt("START master channel", () -> c.exchange("START master channel", newStart(c, master, true), POSITIVE));
        c.attempt("START virtual channel", () -> c.exchange("START virtual channel", newStart(c, virtual, true), POSITIVE));
        c.attempt("START no times", () -> c.exchange("START without times", newStart(c, virtual, false), POSITIVE));
        for (RCF_StartDiagnostic diagnostic : Enums.valid(RCF_StartDiagnostic.class))
        {
            c.attempt("START " + diagnostic, () -> c.exchange("START rejected " + diagnostic, newStart(c, virtual, true),
                    op -> op.queryInterface(IRCF_Start.class).setStartDiagnostic(diagnostic)));
        }
        for (SLE_Diagnostics diagnostic : Enums.valid(SLE_Diagnostics.class))
        {
            c.attempt("START " + diagnostic,
                    () -> c.exchange("START rejected " + diagnostic, newStart(c, virtual, true), common(diagnostic)));
        }
    }

    private static IRCF_GetParameter newGetParameter(Conversation c, RCF_ParameterName name) throws SleApiException
    {
        IRCF_GetParameter gp = c.userOp(IRCF_GetParameter.class, SLE_OpType.sleOT_getParameter);
        gp.setRequestedParameter(name);
        return gp;
    }

    private static void answer(IRCF_GetParameter gp, RCF_ParameterName name)
    {
        switch (name)
        {
        case rcfPN_bufferSize -> gp.setTransferBufferSize(10);
        case rcfPN_deliveryMode -> gp.setDeliveryMode(RCF_DeliveryMode.rcfDM_timelyOnline);
        case rcfPN_latencyLimit -> gp.setLatencyLimit(2);
        case rcfPN_minReportingCycle -> gp.setMinimumReportingCycle(8);
        case rcfPN_permittedGvcidSet -> gp.setPermittedGvcidSet(new RCF_Gvcid[] {
                gvcid(RCF_ChannelType.rcfCT_MasterChannel, 0), gvcid(RCF_ChannelType.rcfCT_VirtualChannel, 1),
                gvcid(RCF_ChannelType.rcfCT_VirtualChannel, 7) });
        case rcfPN_reportingCycle -> gp.setReportingCycle(30);
        case rcfPN_requestedGvcid -> gp.setRequestedGvcid(gvcid(RCF_ChannelType.rcfCT_VirtualChannel, 1));
        case rcfPN_returnTimeoutPeriod -> gp.setReturnTimeoutPeriod(60);
        default -> throw new IllegalStateException("no value for " + name);
        }
    }

    private static void getParameter(Conversation c)
    {
        c.section("GET-PARAMETER");
        for (RCF_ParameterName name : Enums.valid(RCF_ParameterName.class))
        {
            c.attempt("GET-PARAMETER " + name, () -> c.exchange("GET-PARAMETER " + name, newGetParameter(c, name), op -> {
                answer(op.queryInterface(IRCF_GetParameter.class), name);
                op.setPositiveResult();
            }));
        }
        RCF_ParameterName first = RCF_ParameterName.rcfPN_bufferSize;
        for (RCF_GetParameterDiagnostic diagnostic : Enums.valid(RCF_GetParameterDiagnostic.class))
        {
            c.attempt("GET-PARAMETER " + diagnostic, () -> c.exchange("GET-PARAMETER rejected " + diagnostic,
                    newGetParameter(c, first),
                    op -> op.queryInterface(IRCF_GetParameter.class).setGetParameterDiagnostic(diagnostic)));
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

            IRCF_TransferData local = c.providerOp(IRCF_TransferData.class, SLE_OpType.sleOT_transferData);
            local.setEarthReceiveTime(Fixtures.time(c.providerUtil, Fixtures.T0));
            local.setAntennaIdLF(Fixtures.ANTENNA_LF);
            local.setDataLinkContinuity(0);
            local.setPrivateAnnotation(Hex.pattern(4));
            local.setData(Hex.pattern(32));
            buffer.append(local);

            IRCF_TransferData global = c.providerOp(IRCF_TransferData.class, SLE_OpType.sleOT_transferData);
            global.setEarthReceiveTime(Fixtures.picoTime(c.providerUtil, Fixtures.T0));
            global.setAntennaIdGF(Fixtures.ANTENNA_GF);
            global.setDataLinkContinuity(-1);
            global.setData(Hex.pattern(16));
            buffer.append(global);

            IRCF_SyncNotify lossOfLock = c.providerOp(IRCF_SyncNotify.class, SLE_OpType.sleOT_syncNotify);
            lossOfLock.setLossOfFrameSync(Fixtures.time(c.providerUtil, Fixtures.T1), RCF_LockStatus.rcfLS_inLock,
                    RCF_LockStatus.rcfLS_outOfLock, RCF_LockStatus.rcfLS_notInUse);
            buffer.append(lossOfLock);

            for (RCF_ProductionStatus status : Enums.valid(RCF_ProductionStatus.class))
            {
                IRCF_SyncNotify change = c.providerOp(IRCF_SyncNotify.class, SLE_OpType.sleOT_syncNotify);
                change.setProductionStatusChange(status);
                buffer.append(change);
            }

            IRCF_SyncNotify discarded = c.providerOp(IRCF_SyncNotify.class, SLE_OpType.sleOT_syncNotify);
            discarded.setDataDiscarded();
            buffer.append(discarded);

            IRCF_SyncNotify endOfData = c.providerOp(IRCF_SyncNotify.class, SLE_OpType.sleOT_syncNotify);
            endOfData.setEndOfData();
            buffer.append(endOfData);

            c.providerInvokes("TRANSFER-BUFFER", buffer);
        });
    }

    private static void statusReport(Conversation c)
    {
        c.section("STATUS-REPORT");
        c.attempt("STATUS-REPORT", () -> {
            IRCF_StatusReport report = c.providerOp(IRCF_StatusReport.class, SLE_OpType.sleOT_statusReport);
            report.setNumFrames(120);
            report.setFrameSyncLock(RCF_LockStatus.rcfLS_inLock);
            report.setCarrierDemodLock(RCF_LockStatus.rcfLS_inLock);
            report.setSubCarrierDemodLock(RCF_LockStatus.rcfLS_outOfLock);
            report.setSymbolSyncLock(RCF_LockStatus.rcfLS_notInUse);
            report.setProductionStatus(RCF_ProductionStatus.rcfPS_running);
            c.providerInvokes("STATUS-REPORT running", report);
        });
        c.attempt("STATUS-REPORT unknown", () -> {
            IRCF_StatusReport report = c.providerOp(IRCF_StatusReport.class, SLE_OpType.sleOT_statusReport);
            report.setNumFrames(0);
            report.setFrameSyncLock(RCF_LockStatus.rcfLS_unknown);
            report.setCarrierDemodLock(RCF_LockStatus.rcfLS_unknown);
            report.setSubCarrierDemodLock(RCF_LockStatus.rcfLS_unknown);
            report.setSymbolSyncLock(RCF_LockStatus.rcfLS_unknown);
            report.setProductionStatus(RCF_ProductionStatus.rcfPS_interrupted);
            c.providerInvokes("STATUS-REPORT interrupted", report);
        });
    }
}
