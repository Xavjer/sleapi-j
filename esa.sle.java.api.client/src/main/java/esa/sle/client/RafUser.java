package esa.sle.client;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import ccsds.sle.api.isle.iop.ISLE_ConfirmedOperation;
import ccsds.sle.api.isle.iop.ISLE_Operation;
import ccsds.sle.api.isle.iop.ISLE_Stop;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isrv.iraf.IRAF_GetParameter;
import ccsds.sle.api.isrv.iraf.IRAF_Start;
import ccsds.sle.api.isrv.iraf.IRAF_StatusReport;
import ccsds.sle.api.isrv.iraf.IRAF_SyncNotify;
import ccsds.sle.api.isrv.iraf.IRAF_TransferData;
import ccsds.sle.api.isrv.iraf.types.RAF_AntennaIdFormat;
import ccsds.sle.api.isrv.iraf.types.RAF_DeliveryMode;
import ccsds.sle.api.isrv.iraf.types.RAF_FrameQuality;
import ccsds.sle.api.isrv.iraf.types.RAF_LockStatus;
import ccsds.sle.api.isrv.iraf.types.RAF_ProductionStatus;
import ccsds.sle.api.isrv.iraf.types.RAF_RequestedFrameQuality;

/**
 * Return All Frames, user side (CCSDS 911.1): BIND, START, frames and notifications, STOP,
 * UNBIND. Created by {@link SleUser#raf(RafInstance)}.
 */
public final class RafUser extends SleServiceInstance
{
    private volatile Consumer<Frame> frameListener = frame -> {
    };

    private volatile Consumer<RafEvent> eventListener = event -> {
    };

    RafUser(SleUser owner, RafInstance instance)
    {
        super(owner, SLE_ApplicationIdentifier.sleAI_rtnAllFrames, instance.version());
        configure(instance.sii(), instance.peer(), instance.responderPort(), instance.returnTimeout(),
                  instance.provisionStart(), instance.provisionStop(), admin -> {
                      // nothing RAF specific on the user side
                  });
    }

    /** Receives every frame, on the API's receiving thread, in the order of delivery. */
    public void onFrame(Consumer<Frame> listener)
    {
        this.frameListener = Objects.requireNonNull(listener);
    }

    /** Receives notifications and status reports, in order with the frames. */
    public void onEvent(Consumer<RafEvent> listener)
    {
        this.eventListener = Objects.requireNonNull(listener);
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
            op.setRequestedFrameQuality(apiQuality(start.quality()));
        }).thenApply(ret -> null);
    }

    public CompletableFuture<Void> stop()
    {
        return invoke(ISLE_Stop.class, SLE_OpType.sleOT_stop, op -> {
        }).thenApply(ret -> null);
    }

    public <T> CompletableFuture<T> getParameter(RafParameter<T> parameter)
    {
        return invoke(IRAF_GetParameter.class, SLE_OpType.sleOT_getParameter,
                      op -> op.setRequestedParameter(parameter.name)).thenApply(parameter.value);
    }

    @Override
    void onServiceInvoke(ISLE_Operation op)
    {
        switch (op.getOperationType())
        {
        case sleOT_transferData -> this.frameListener.accept(frame(op.queryInterface(IRAF_TransferData.class)));
        case sleOT_syncNotify -> this.eventListener.accept(notification(op.queryInterface(IRAF_SyncNotify.class)));
        case sleOT_statusReport -> this.eventListener.accept(statusReport(op.queryInterface(IRAF_StatusReport.class)));
        default -> {
            // nothing else comes from a RAF provider
        }
        }
    }

    @Override
    String diagnostic(ISLE_ConfirmedOperation ret)
    {
        if (ret.getDiagnosticType() == ccsds.sle.api.isle.it.SLE_DiagnosticType.sleDT_specificDiagnostics)
        {
            IRAF_Start start = ret.queryInterface(IRAF_Start.class);
            if (start != null)
            {
                return String.valueOf(start.getStartDiagnostic());
            }
            IRAF_GetParameter gp = ret.queryInterface(IRAF_GetParameter.class);
            if (gp != null)
            {
                return String.valueOf(gp.getGetParameterDiagnostic());
            }
        }
        return super.diagnostic(ret);
    }

    // ---------------------------------------------------------------- conversions

    private static Frame frame(IRAF_TransferData td)
    {
        String antenna = td.getAntennaIdFormat() == RAF_AntennaIdFormat.rafAF_global ? td.getAntennaIdGFString()
                : new String(td.getAntennaIdLF(), java.nio.charset.StandardCharsets.ISO_8859_1);
        return new Frame(CdsTimes.toInstant(td.getEarthReceiveTime()), antenna, td.getDataLinkContinuity(),
                         quality(td.getFrameQuality()), td.getData(), td.getPrivateAnnotation());
    }

    private static RafEvent notification(IRAF_SyncNotify sn)
    {
        return switch (sn.getNotificationType())
        {
        case rafNT_lossFrameSync -> new RafEvent.LossOfFrameSync(CdsTimes.toInstant(sn.getLossOfLockTime()),
                                                                 lock(sn.getCarrierDemodLock()),
                                                                 lock(sn.getSubCarrierDemodLock()),
                                                                 lock(sn.getSymbolSyncLock()));
        case rafNT_productionStatusChange -> new RafEvent.ProductionStatusChanged(production(sn.getProductionStatus()));
        case rafNT_excessiveDataBacklog -> new RafEvent.DataDiscarded();
        case rafNT_endOfData -> new RafEvent.EndOfData();
        default -> throw new IllegalStateException("notification " + sn.getNotificationType());
        };
    }

    private static RafEvent statusReport(IRAF_StatusReport sr)
    {
        return new RafEvent.StatusReport(sr.getNumFrames(), sr.getNumErrorFreeFrames(), lock(sr.getFrameSyncLock()),
                                         lock(sr.getCarrierDemodLock()), lock(sr.getSubCarrierDemodLock()),
                                         lock(sr.getSymbolSyncLock()), production(sr.getProductionStatus()));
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

    private static RafEvent.LockStatus lock(RAF_LockStatus s)
    {
        return switch (s)
        {
        case rafLS_inLock -> RafEvent.LockStatus.IN_LOCK;
        case rafLS_outOfLock -> RafEvent.LockStatus.OUT_OF_LOCK;
        case rafLS_notInUse -> RafEvent.LockStatus.NOT_IN_USE;
        default -> RafEvent.LockStatus.UNKNOWN;
        };
    }

    private static RafEvent.ProductionStatus production(RAF_ProductionStatus s)
    {
        return switch (s)
        {
        case rafPS_running -> RafEvent.ProductionStatus.RUNNING;
        case rafPS_interrupted -> RafEvent.ProductionStatus.INTERRUPTED;
        default -> RafEvent.ProductionStatus.HALTED;
        };
    }

    static RafInstance.DeliveryMode deliveryMode(RAF_DeliveryMode mode)
    {
        return switch (mode)
        {
        case rafDM_timelyOnline -> RafInstance.DeliveryMode.TIMELY_ONLINE;
        case rafDM_completeOnline -> RafInstance.DeliveryMode.COMPLETE_ONLINE;
        case rafDM_offline -> RafInstance.DeliveryMode.OFFLINE;
        default -> throw new IllegalStateException("delivery mode " + mode);
        };
    }

    private static RAF_RequestedFrameQuality apiQuality(RafStart.RequestedQuality quality)
    {
        return switch (quality)
        {
        case GOOD_FRAMES_ONLY -> RAF_RequestedFrameQuality.rafRQ_goodFramesOnly;
        case ERRED_FRAMES_ONLY -> RAF_RequestedFrameQuality.rafRQ_erredFramesOnly;
        case ALL_FRAMES -> RAF_RequestedFrameQuality.rafRQ_allFrames;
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
