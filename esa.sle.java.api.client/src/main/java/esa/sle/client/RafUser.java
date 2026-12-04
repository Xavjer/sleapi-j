package esa.sle.client;

import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;

import ccsds.sle.api.isle.iop.ISLE_ConfirmedOperation;
import ccsds.sle.api.isle.iop.ISLE_Operation;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.it.SLE_DiagnosticType;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isrv.iraf.IRAF_GetParameter;
import ccsds.sle.api.isrv.iraf.IRAF_Start;
import ccsds.sle.api.isrv.iraf.IRAF_StatusReport;
import ccsds.sle.api.isrv.iraf.IRAF_SyncNotify;
import ccsds.sle.api.isrv.iraf.IRAF_TransferData;
import ccsds.sle.api.isrv.iraf.types.RAF_AntennaIdFormat;
import ccsds.sle.api.isrv.iraf.types.RAF_FrameQuality;
import ccsds.sle.api.isrv.iraf.types.RAF_RequestedFrameQuality;

/**
 * Return All Frames, user side (CCSDS 911.1): BIND, START, frames and notifications, STOP,
 * UNBIND. Created by {@link SleUser#raf(InstanceConfig)}.
 */
public final class RafUser extends ReturnUser<Frame>
{
    RafUser(SleUser owner, InstanceConfig config)
    {
        super(owner, SLE_ApplicationIdentifier.sleAI_rtnAllFrames, config);
    }

    public CompletableFuture<Void> start(RafStart start)
    {
        return invoke(IRAF_Start.class, SLE_OpType.sleOT_start, op -> {
            if (start.startTime() != null)
            {
                op.setStartTime(CdsTimes.toTime(util(), start.startTime()));
            }
            if (start.stopTime() != null)
            {
                op.setStopTime(CdsTimes.toTime(util(), start.stopTime()));
            }
            op.setRequestedFrameQuality(switch (start.quality())
            {
            case GOOD_FRAMES_ONLY -> RAF_RequestedFrameQuality.rafRQ_goodFramesOnly;
            case ERRED_FRAMES_ONLY -> RAF_RequestedFrameQuality.rafRQ_erredFramesOnly;
            case ALL_FRAMES -> RAF_RequestedFrameQuality.rafRQ_allFrames;
            });
        }).thenApply(ret -> null);
    }

    public <T> CompletableFuture<T> getParameter(RafParameter<T> parameter)
    {
        return invoke(IRAF_GetParameter.class, SLE_OpType.sleOT_getParameter,
                      op -> op.setRequestedParameter(parameter.name)).thenApply(parameter.value);
    }

    @Override
    Frame data(ISLE_Operation op)
    {
        IRAF_TransferData td = op.queryInterface(IRAF_TransferData.class);
        boolean global = td.getAntennaIdFormat() == RAF_AntennaIdFormat.rafAF_global;
        return new Frame(CdsTimes.toInstant(td.getEarthReceiveTime()),
                         global ? td.getAntennaIdGFString() : localAntenna(td.getAntennaIdLF()),
                         td.getDataLinkContinuity(), quality(td.getFrameQuality()), td.getData(),
                         td.getPrivateAnnotation());
    }

    @Override
    ReturnEvent notification(ISLE_Operation op)
    {
        IRAF_SyncNotify sn = op.queryInterface(IRAF_SyncNotify.class);
        return switch (sn.getNotificationType())
        {
        case rafNT_lossFrameSync -> lossOfFrameSync(sn.getLossOfLockTime(), sn.getCarrierDemodLock().getCode(),
                                                    sn.getSubCarrierDemodLock().getCode(),
                                                    sn.getSymbolSyncLock().getCode());
        case rafNT_productionStatusChange -> new ReturnEvent.ProductionStatusChanged(production(sn.getProductionStatus()
                .getCode()));
        case rafNT_excessiveDataBacklog -> new ReturnEvent.DataDiscarded();
        case rafNT_endOfData -> new ReturnEvent.EndOfData();
        default -> throw new IllegalStateException("notification " + sn.getNotificationType());
        };
    }

    @Override
    ReturnEvent statusReport(ISLE_Operation op)
    {
        IRAF_StatusReport sr = op.queryInterface(IRAF_StatusReport.class);
        return new ReturnEvent.StatusReport(sr.getNumFrames(), OptionalLong.of(sr.getNumErrorFreeFrames()),
                                            OptionalLong.empty(), lock(sr.getFrameSyncLock().getCode()),
                                            lock(sr.getCarrierDemodLock().getCode()),
                                            lock(sr.getSubCarrierDemodLock().getCode()),
                                            lock(sr.getSymbolSyncLock().getCode()),
                                            production(sr.getProductionStatus().getCode()));
    }

    @Override
    Diagnosis diagnosis(ISLE_ConfirmedOperation ret)
    {
        if (ret.getDiagnosticType() == SLE_DiagnosticType.sleDT_specificDiagnostics)
        {
            if (ret.getOperationType() == SLE_OpType.sleOT_start)
            {
                return Diagnosis.rafStart(ret.queryInterface(IRAF_Start.class).getStartDiagnostic());
            }
            if (ret.getOperationType() == SLE_OpType.sleOT_getParameter)
            {
                return Diagnosis.rafParameter(ret.queryInterface(IRAF_GetParameter.class).getGetParameterDiagnostic());
            }
        }
        return super.diagnosis(ret);
    }

    private static Frame.Quality quality(RAF_FrameQuality q)
    {
        return switch (q)
        {
        case rafFQ_good -> Frame.Quality.GOOD;
        case rafFQ_erred -> Frame.Quality.ERRED;
        default -> Frame.Quality.UNDETERMINED;
        };
    }

    /** By code: the API has two enums for the same values (requested and permitted quality). */
    static RafStart.RequestedQuality requestedQuality(int code)
    {
        if (code == RAF_RequestedFrameQuality.rafRQ_goodFramesOnly.getCode())
        {
            return RafStart.RequestedQuality.GOOD_FRAMES_ONLY;
        }
        if (code == RAF_RequestedFrameQuality.rafRQ_erredFramesOnly.getCode())
        {
            return RafStart.RequestedQuality.ERRED_FRAMES_ONLY;
        }
        return RafStart.RequestedQuality.ALL_FRAMES;
    }
}
