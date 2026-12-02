package esa.sle.client;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.regex.Pattern;

import ccsds.sle.api.isle.exception.HRESULT;
import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.iop.ISLE_Operation;
import ccsds.sle.api.isle.iop.ISLE_Stop;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isrv.iraf.IRAF_SIAdmin;
import ccsds.sle.api.isrv.iraf.IRAF_SIUpdate;
import ccsds.sle.api.isrv.iraf.IRAF_Start;
import ccsds.sle.api.isrv.iraf.IRAF_SyncNotify;
import ccsds.sle.api.isrv.iraf.IRAF_TransferData;
import ccsds.sle.api.isrv.iraf.types.RAF_DeliveryMode;
import ccsds.sle.api.isrv.iraf.types.RAF_FrameQuality;
import ccsds.sle.api.isrv.iraf.types.RAF_LockStatus;
import ccsds.sle.api.isrv.iraf.types.RAF_ParFrameQuality;
import ccsds.sle.api.isrv.iraf.types.RAF_ProductionStatus;
import ccsds.sle.api.isrv.iraf.types.RAF_StartDiagnostic;

/**
 * Return All Frames, provider side (CCSDS 911.1). Accepts BIND, START, STOP and UNBIND (START
 * through {@link #onStart}), takes frames with {@link #transferData(Frame)} and passes them on as
 * the delivery mode says: GET-PARAMETER and STATUS-REPORT are the API's own. Created by
 * {@link SleProvider#raf(InstanceConfig, RafProviderSettings)}.
 */
public final class RafProvider extends ProviderInstance
{
    /** Why a provider rejects a RAF START. */
    public enum StartRejection
    {
        OUT_OF_SERVICE, UNABLE_TO_COMPLY, INVALID_START_TIME, INVALID_STOP_TIME, MISSING_TIME_VALUE
    }

    private static final Pattern GLOBAL_FORM = Pattern.compile("\\d+(\\.\\d+)+");

    private final RafProviderSettings settings;

    private volatile Function<? super RafStart, Optional<StartRejection>> startPolicy = start -> Optional.empty();

    private volatile Runnable stopListener = () -> {
    };

    /** Back pressure in complete online and offline delivery; see {@link #transferData(Frame)}. */
    private final ReentrantLock flow = new ReentrantLock();

    private final Condition flowChanged = this.flow.newCondition();

    /** Guarded by {@link #flow}: incremented by every resume and every end of an association. */
    private long flowGeneration;

    RafProvider(SleProvider owner, InstanceConfig config, RafProviderSettings settings)
    {
        super(owner, SLE_ApplicationIdentifier.sleAI_rtnAllFrames, config, admin -> {
            IRAF_SIAdmin raf = admin.queryInterface(IRAF_SIAdmin.class);
            raf.setDeliveryMode(switch (settings.deliveryMode())
            {
            case TIMELY_ONLINE -> RAF_DeliveryMode.rafDM_timelyOnline;
            case COMPLETE_ONLINE -> RAF_DeliveryMode.rafDM_completeOnline;
            case OFFLINE -> RAF_DeliveryMode.rafDM_offline;
            });
            if (settings.deliveryMode() != DeliveryMode.OFFLINE)
            {
                raf.setLatencyLimit(Math.toIntExact(settings.latencyLimit().toSeconds()));
            }
            raf.setTransferBufferSize(settings.transferBufferSize());
            raf.setPermittedFrameQuality(settings.permittedQualities().stream().map(q -> switch (q)
            {
            case GOOD_FRAMES_ONLY -> RAF_ParFrameQuality.rafPQ_goodFramesOnly;
            case ERRED_FRAMES_ONLY -> RAF_ParFrameQuality.rafPQ_erredFramesOnly;
            case ALL_FRAMES -> RAF_ParFrameQuality.rafPQ_allFrames;
            }).toArray(RAF_ParFrameQuality[]::new));
            raf.setMinimumReportCycle(settings.minimumReportingCycle().toSeconds());
            raf.setInitialProductionStatus(production(settings.initialProduction()));
            RAF_LockStatus lock = lock(settings.initialLock());
            raf.setInitialFrameSyncLock(lock);
            raf.setInitialCarrierDemodLock(lock);
            raf.setInitialSubCarrierDemodLock(lock);
            raf.setInitialSymbolSyncLock(lock);
        });
        this.settings = settings;
    }

    public RafProviderSettings settings()
    {
        return this.settings;
    }

    /** Decides on a START; empty accepts. Default: accept every START. */
    public void onStart(Function<? super RafStart, Optional<StartRejection>> policy)
    {
        this.startPolicy = Objects.requireNonNull(policy);
    }

    /** Told after a STOP was accepted. */
    public void onStop(Runnable listener)
    {
        this.stopListener = Objects.requireNonNull(listener);
    }

    /**
     * Passes a frame to the user, between START and STOP. In timely online delivery the API sends
     * full buffers at once and discards what the user does not take in time (the user gets a
     * 'data discarded' notification). In complete online and offline delivery nothing is lost:
     * when the API's buffers are full, this method blocks until the user has taken data.
     *
     * @throws SleException if the service instance is not active or the association ended
     */
    public void transferData(Frame frame)
    {
        IRAF_TransferData td = operation(IRAF_TransferData.class, SLE_OpType.sleOT_transferData);
        try
        {
            td.setEarthReceiveTime(CdsTimes.toTime(util(), frame.earthReceiveTime()));
        }
        catch (SleApiException e)
        {
            throw new SleException("TRANSFER-DATA", "earth receive time " + frame.earthReceiveTime(), e);
        }
        String antenna = frame.antennaId() == null ? "" : frame.antennaId();
        if (GLOBAL_FORM.matcher(antenna).matches())
        {
            td.setAntennaIdGFString(antenna);
        }
        else
        {
            td.setAntennaIdLF(antenna.getBytes(StandardCharsets.ISO_8859_1));
        }
        td.setDataLinkContinuity(frame.dataLinkContinuity());
        td.setFrameQuality(switch (frame.quality())
        {
        case GOOD -> RAF_FrameQuality.rafFQ_good;
        case ERRED -> RAF_FrameQuality.rafFQ_erred;
        case UNDETERMINED -> RAF_FrameQuality.rafFQ_undetermined;
        });
        td.setData(frame.data());
        if (frame.privateAnnotation().length > 0)
        {
            td.setPrivateAnnotation(frame.privateAnnotation());
        }
        long generation = generation();
        if (invoke(td) == HRESULT.SLE_S_SUSPEND)
        {
            awaitFlow(generation);
        }
    }

    /**
     * The frame synchroniser lost lock: SYNC-NOTIFY to the user, and the lock states for status
     * reports.
     */
    public void lossOfFrameSync(Instant time, ReturnEvent.LockStatus carrier, ReturnEvent.LockStatus subcarrier,
                                ReturnEvent.LockStatus symbol)
    {
        lockStatus(ReturnEvent.LockStatus.OUT_OF_LOCK, carrier, subcarrier, symbol);
        IRAF_SyncNotify sn = operation(IRAF_SyncNotify.class, SLE_OpType.sleOT_syncNotify);
        try
        {
            // the API takes symbol, subcarrier and carrier, in that order
            sn.setLossOfFrameSync(CdsTimes.toTime(util(), time), lock(symbol), lock(subcarrier), lock(carrier));
        }
        catch (SleApiException e)
        {
            throw new SleException("SYNC-NOTIFY", "time " + time, e);
        }
        invoke(sn);
    }

    /** Lock states for status reports and GET-PARAMETER, without a notification. */
    public void lockStatus(ReturnEvent.LockStatus frameSync, ReturnEvent.LockStatus carrier,
                           ReturnEvent.LockStatus subcarrier, ReturnEvent.LockStatus symbol)
    {
        IRAF_SIUpdate update = unwrap(IRAF_SIUpdate.class);
        update.setFrameSyncLock(lock(frameSync));
        update.setCarrierDemodLock(lock(carrier));
        update.setSubCarrierDemodLock(lock(subcarrier));
        update.setSymbolSyncLock(lock(symbol));
    }

    /** A new production status: kept for status reports and notified to a started user. */
    public void productionStatus(ReturnEvent.ProductionStatus status)
    {
        unwrap(IRAF_SIUpdate.class).setProductionStatus(production(status));
        if (state() == InstanceState.ACTIVE)
        {
            IRAF_SyncNotify sn = operation(IRAF_SyncNotify.class, SLE_OpType.sleOT_syncNotify);
            sn.setProductionStatusChange(production(status));
            invoke(sn);
        }
    }

    /** Offline delivery, or online delivery that ends: there are no more frames. */
    public void endOfData()
    {
        IRAF_SyncNotify sn = operation(IRAF_SyncNotify.class, SLE_OpType.sleOT_syncNotify);
        sn.setEndOfData();
        long generation = generation();
        if (invoke(sn) == HRESULT.SLE_S_SUSPEND)
        {
            awaitFlow(generation);
        }
    }

    @Override
    void onServiceInvoke(ISLE_Operation op)
    {
        switch (op.getOperationType())
        {
        case sleOT_start -> {
            IRAF_Start start = op.queryInterface(IRAF_Start.class);
            RafStart request = new RafStart(start.getStartTime() == null ? null : CdsTimes.toInstant(start.getStartTime()),
                                            start.getStopTime() == null ? null : CdsTimes.toInstant(start.getStopTime()),
                                            RafUser.requestedQuality(start.getRequestedFrameQuality().getCode()));
            Optional<StartRejection> rejection = decide(this.startPolicy, request);
            if (rejection.isPresent())
            {
                start.setStartDiagnostic(switch (rejection.get())
                {
                case OUT_OF_SERVICE -> RAF_StartDiagnostic.rafSD_outOfService;
                case UNABLE_TO_COMPLY -> RAF_StartDiagnostic.rafSD_unableToComply;
                case INVALID_START_TIME -> RAF_StartDiagnostic.rafSD_invalidStartTime;
                case INVALID_STOP_TIME -> RAF_StartDiagnostic.rafSD_invalidStopTime;
                case MISSING_TIME_VALUE -> RAF_StartDiagnostic.rafSD_missingTimeValue;
                });
            }
            else
            {
                start.setPositiveResult();
            }
            respond(start);
        }
        case sleOT_stop -> {
            ISLE_Stop stop = op.queryInterface(ISLE_Stop.class);
            stop.setPositiveResult();
            respond(stop);
            wakeUp();
            SleServiceInstance.deliver(r -> r.run(), this.stopListener);
        }
        default -> {
            // GET-PARAMETER and SCHEDULE-STATUS-REPORT are answered by the API itself
        }
        }
    }

    @Override
    void resumed()
    {
        wakeUp();
    }

    @Override
    void associationEnded()
    {
        wakeUp();
    }

    private <T extends ISLE_Operation> T operation(Class<T> type, SLE_OpType opType)
    {
        try
        {
            return create(type, opType);
        }
        catch (SleApiException e)
        {
            throw new SleException(opType.toString(), e.getHResult().toString(), e);
        }
    }

    private static <R, D> Optional<D> decide(Function<? super R, Optional<D>> policy, R request)
    {
        try
        {
            return Objects.requireNonNull(policy.apply(request), "policy result");
        }
        catch (RuntimeException e)
        {
            System.getLogger("esa.sle.client").log(System.Logger.Level.WARNING, "policy failed on " + request, e);
            return Optional.empty();
        }
    }

    private long generation()
    {
        this.flow.lock();
        try
        {
            return this.flowGeneration;
        }
        finally
        {
            this.flow.unlock();
        }
    }

    private void wakeUp()
    {
        this.flow.lock();
        try
        {
            this.flowGeneration++;
            this.flowChanged.signalAll();
        }
        finally
        {
            this.flow.unlock();
        }
    }

    /** Waits until the API resumes (or the association ends) after the given generation. */
    private void awaitFlow(long generation)
    {
        this.flow.lock();
        try
        {
            while (this.flowGeneration == generation)
            {
                this.flowChanged.awaitUninterruptibly();
            }
        }
        finally
        {
            this.flow.unlock();
        }
    }

    static RAF_LockStatus lock(ReturnEvent.LockStatus s)
    {
        return switch (s)
        {
        case IN_LOCK -> RAF_LockStatus.rafLS_inLock;
        case OUT_OF_LOCK -> RAF_LockStatus.rafLS_outOfLock;
        case NOT_IN_USE -> RAF_LockStatus.rafLS_notInUse;
        case UNKNOWN -> RAF_LockStatus.rafLS_unknown;
        };
    }

    static RAF_ProductionStatus production(ReturnEvent.ProductionStatus s)
    {
        return switch (s)
        {
        case RUNNING -> RAF_ProductionStatus.rafPS_running;
        case INTERRUPTED -> RAF_ProductionStatus.rafPS_interrupted;
        case HALTED -> RAF_ProductionStatus.rafPS_halted;
        };
    }
}
