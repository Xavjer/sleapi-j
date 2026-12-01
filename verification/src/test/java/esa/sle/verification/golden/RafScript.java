package esa.sle.verification.golden;

import static esa.sle.verification.golden.CommonSteps.common;
import static esa.sle.verification.golden.Conversation.POSITIVE;

import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.iop.ISLE_TransferBuffer;
import ccsds.sle.api.isle.it.SLE_Diagnostics;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isrv.iraf.IRAF_GetParameter;
import ccsds.sle.api.isrv.iraf.IRAF_Start;
import ccsds.sle.api.isrv.iraf.IRAF_StatusReport;
import ccsds.sle.api.isrv.iraf.IRAF_SyncNotify;
import ccsds.sle.api.isrv.iraf.IRAF_TransferData;
import ccsds.sle.api.isrv.iraf.types.RAF_DeliveryMode;
import ccsds.sle.api.isrv.iraf.types.RAF_FrameQuality;
import ccsds.sle.api.isrv.iraf.types.RAF_GetParameterDiagnostic;
import ccsds.sle.api.isrv.iraf.types.RAF_LockStatus;
import ccsds.sle.api.isrv.iraf.types.RAF_ParFrameQuality;
import ccsds.sle.api.isrv.iraf.types.RAF_ParameterName;
import ccsds.sle.api.isrv.iraf.types.RAF_ProductionStatus;
import ccsds.sle.api.isrv.iraf.types.RAF_RequestedFrameQuality;
import ccsds.sle.api.isrv.iraf.types.RAF_StartDiagnostic;
import esa.sle.verification.support.Enums;
import esa.sle.verification.support.Hex;

/** Return All Frames (CCSDS 911.1). */
final class RafScript
{
    private RafScript()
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

    private static IRAF_Start newStart(Conversation c, RAF_RequestedFrameQuality quality, boolean withTimes) throws SleApiException
    {
        IRAF_Start start = c.userOp(IRAF_Start.class, SLE_OpType.sleOT_start);
        if (withTimes)
        {
            start.setStartTime(Fixtures.time(c.userUtil, Fixtures.T0));
            start.setStopTime(Fixtures.time(c.userUtil, Fixtures.T1));
        }
        start.setRequestedFrameQuality(quality);
        return start;
    }

    private static void start(Conversation c)
    {
        c.section("START");
        for (RAF_RequestedFrameQuality quality : Enums.valid(RAF_RequestedFrameQuality.class))
        {
            c.attempt("START " + quality, () -> c.exchange("START " + quality, newStart(c, quality, true), POSITIVE));
        }
        RAF_RequestedFrameQuality all = RAF_RequestedFrameQuality.rafRQ_allFrames;
        c.attempt("START no times", () -> c.exchange("START without times", newStart(c, all, false), POSITIVE));
        for (RAF_StartDiagnostic diagnostic : Enums.valid(RAF_StartDiagnostic.class))
        {
            c.attempt("START " + diagnostic, () -> c.exchange("START rejected " + diagnostic, newStart(c, all, true),
                    op -> op.queryInterface(IRAF_Start.class).setStartDiagnostic(diagnostic)));
        }
        for (SLE_Diagnostics diagnostic : Enums.valid(SLE_Diagnostics.class))
        {
            c.attempt("START " + diagnostic,
                    () -> c.exchange("START rejected " + diagnostic, newStart(c, all, true), common(diagnostic)));
        }
    }

    private static IRAF_GetParameter newGetParameter(Conversation c, RAF_ParameterName name) throws SleApiException
    {
        IRAF_GetParameter gp = c.userOp(IRAF_GetParameter.class, SLE_OpType.sleOT_getParameter);
        gp.setRequestedParameter(name);
        return gp;
    }

    /** Every setter also selects the returned parameter, so only the requested one is set. */
    private static void answer(IRAF_GetParameter gp, RAF_ParameterName name)
    {
        switch (name)
        {
        case rafPN_bufferSize -> gp.setTransferBufferSize(10);
        case rafPN_deliveryMode -> gp.setDeliveryMode(RAF_DeliveryMode.rafDM_timelyOnline);
        case rafPN_latencyLimit -> gp.setLatencyLimit(2);
        case rafPN_minReportingCycle -> gp.setMinimumReportingCycle(8);
        case rafPN_permittedFrameQuality -> gp.setPermittedFrameQuality(new RAF_ParFrameQuality[] {
                RAF_ParFrameQuality.rafPQ_goodFramesOnly, RAF_ParFrameQuality.rafPQ_erredFramesOnly,
                RAF_ParFrameQuality.rafPQ_allFrames });
        case rafPN_reportingCycle -> gp.setReportingCycle(30);
        case rafPN_requestFrameQuality -> gp.setRequestedFrameQuality(RAF_ParFrameQuality.rafPQ_allFrames);
        case rafPN_returnTimeoutPeriod -> gp.setReturnTimeoutPeriod(60);
        default -> throw new IllegalStateException("no value for " + name);
        }
    }

    private static void getParameter(Conversation c)
    {
        c.section("GET-PARAMETER");
        for (RAF_ParameterName name : Enums.valid(RAF_ParameterName.class))
        {
            c.attempt("GET-PARAMETER " + name, () -> c.exchange("GET-PARAMETER " + name, newGetParameter(c, name), op -> {
                answer(op.queryInterface(IRAF_GetParameter.class), name);
                op.setPositiveResult();
            }));
        }
        RAF_ParameterName first = RAF_ParameterName.rafPN_bufferSize;
        for (RAF_GetParameterDiagnostic diagnostic : Enums.valid(RAF_GetParameterDiagnostic.class))
        {
            c.attempt("GET-PARAMETER " + diagnostic, () -> c.exchange("GET-PARAMETER rejected " + diagnostic,
                    newGetParameter(c, first),
                    op -> op.queryInterface(IRAF_GetParameter.class).setGetParameterDiagnostic(diagnostic)));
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

            IRAF_TransferData local = c.providerOp(IRAF_TransferData.class, SLE_OpType.sleOT_transferData);
            local.setEarthReceiveTime(Fixtures.time(c.providerUtil, Fixtures.T0));
            local.setAntennaIdLF(Fixtures.ANTENNA_LF);
            local.setDataLinkContinuity(0);
            local.setFrameQuality(RAF_FrameQuality.rafFQ_good);
            local.setPrivateAnnotation(Hex.pattern(4));
            local.setData(Hex.pattern(32));
            buffer.append(local);

            IRAF_TransferData global = c.providerOp(IRAF_TransferData.class, SLE_OpType.sleOT_transferData);
            global.setEarthReceiveTime(Fixtures.picoTime(c.providerUtil, Fixtures.T0));
            global.setAntennaIdGF(Fixtures.ANTENNA_GF);
            global.setDataLinkContinuity(3);
            global.setFrameQuality(RAF_FrameQuality.rafFQ_erred);
            global.setData(Hex.pattern(16));
            buffer.append(global);

            IRAF_TransferData undetermined = c.providerOp(IRAF_TransferData.class, SLE_OpType.sleOT_transferData);
            undetermined.setEarthReceiveTime(Fixtures.time(c.providerUtil, Fixtures.T1));
            undetermined.setAntennaIdLF(Fixtures.ANTENNA_LF);
            undetermined.setDataLinkContinuity(-1);
            undetermined.setFrameQuality(RAF_FrameQuality.rafFQ_undetermined);
            undetermined.setData(Hex.pattern(8));
            buffer.append(undetermined);

            IRAF_SyncNotify lossOfLock = c.providerOp(IRAF_SyncNotify.class, SLE_OpType.sleOT_syncNotify);
            lossOfLock.setLossOfFrameSync(Fixtures.time(c.providerUtil, Fixtures.T1), RAF_LockStatus.rafLS_inLock,
                    RAF_LockStatus.rafLS_outOfLock, RAF_LockStatus.rafLS_notInUse);
            buffer.append(lossOfLock);

            for (RAF_ProductionStatus status : Enums.valid(RAF_ProductionStatus.class))
            {
                IRAF_SyncNotify change = c.providerOp(IRAF_SyncNotify.class, SLE_OpType.sleOT_syncNotify);
                change.setProductionStatusChange(status);
                buffer.append(change);
            }

            IRAF_SyncNotify discarded = c.providerOp(IRAF_SyncNotify.class, SLE_OpType.sleOT_syncNotify);
            discarded.setDataDiscarded();
            buffer.append(discarded);

            IRAF_SyncNotify endOfData = c.providerOp(IRAF_SyncNotify.class, SLE_OpType.sleOT_syncNotify);
            endOfData.setEndOfData();
            buffer.append(endOfData);

            c.providerInvokes("TRANSFER-BUFFER", buffer);
        });
    }

    private static void statusReport(Conversation c)
    {
        c.section("STATUS-REPORT");
        c.attempt("STATUS-REPORT", () -> {
            IRAF_StatusReport report = c.providerOp(IRAF_StatusReport.class, SLE_OpType.sleOT_statusReport);
            report.setNumErrorFreeFrames(100);
            report.setNumFrames(120);
            report.setFrameSyncLock(RAF_LockStatus.rafLS_inLock);
            report.setCarrierDemodLock(RAF_LockStatus.rafLS_inLock);
            report.setSubCarrierDemodLock(RAF_LockStatus.rafLS_outOfLock);
            report.setSymbolSyncLock(RAF_LockStatus.rafLS_notInUse);
            report.setProductionStatus(RAF_ProductionStatus.rafPS_running);
            c.providerInvokes("STATUS-REPORT running", report);
        });
        c.attempt("STATUS-REPORT unknown", () -> {
            IRAF_StatusReport report = c.providerOp(IRAF_StatusReport.class, SLE_OpType.sleOT_statusReport);
            report.setNumErrorFreeFrames(0);
            report.setNumFrames(0);
            report.setFrameSyncLock(RAF_LockStatus.rafLS_unknown);
            report.setCarrierDemodLock(RAF_LockStatus.rafLS_unknown);
            report.setSubCarrierDemodLock(RAF_LockStatus.rafLS_unknown);
            report.setSymbolSyncLock(RAF_LockStatus.rafLS_unknown);
            report.setProductionStatus(RAF_ProductionStatus.rafPS_halted);
            c.providerInvokes("STATUS-REPORT halted", report);
        });
    }
}
