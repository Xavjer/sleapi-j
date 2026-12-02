package esa.sle.client;

import java.lang.System.Logger.Level;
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
import ccsds.sle.api.isle.it.SLE_DeliveryMode;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isle.iutl.ISLE_Time;

/**
 * Provider side of a return service (RAF, RCF, ROCF): START through a policy, STOP, data of type
 * {@code D} with {@link #transferData}, notifications and the status the API reports. The API
 * answers GET-PARAMETER and SCHEDULE-STATUS-REPORT itself.
 *
 * @param <S> the START request as the user side writes it ({@link RafStart} and siblings)
 */
public abstract sealed class ReturnProvider<D, S> extends ProviderInstance permits RafProvider, RcfProvider, RocfProvider
{
    private static final Pattern GLOBAL_FORM = Pattern.compile("\\d+(\\.\\d+)+");

    private final ReturnProviderSettings settings;

    private volatile Function<? super S, Optional<StartRejection>> startPolicy = start -> Optional.empty();

    private volatile Runnable stopListener = () -> {
    };

    /** Back pressure in complete online and offline delivery; see {@link #transferData}. */
    private final ReentrantLock flow = new ReentrantLock();

    private final Condition flowChanged = this.flow.newCondition();

    /** Guarded by {@link #flow}: incremented by every resume and every end of an association. */
    private long flowGeneration;

    ReturnProvider(SleProvider owner, SLE_ApplicationIdentifier service, InstanceConfig config,
                   ReturnProviderSettings settings, SetUp specific)
    {
        super(owner, service, config, specific);
        this.settings = settings;
    }

    public ReturnProviderSettings settings()
    {
        return this.settings;
    }

    /** Decides on a START; empty accepts. Default: accept every START. */
    public void onStart(Function<? super S, Optional<StartRejection>> policy)
    {
        this.startPolicy = Objects.requireNonNull(policy);
    }

    /** Told when a STOP arrives, before it is confirmed to the user; data is not accepted any more. */
    public void onStop(Runnable listener)
    {
        this.stopListener = Objects.requireNonNull(listener);
    }

    /**
     * Passes data to the user, between START and STOP. In timely online delivery the API sends
     * full buffers at once and discards what the user does not take in time (the user gets a
     * 'data discarded' notification). In complete online and offline delivery nothing is lost:
     * when the API's buffers are full, this method blocks until the user has taken data.
     *
     * @throws SleException if the service instance is not active or the association ended
     */
    public void transferData(D data)
    {
        ISLE_Operation op = transferOperation(Objects.requireNonNull(data, "data"));
        long generation = generation();
        if (invoke(op) == HRESULT.SLE_S_SUSPEND)
        {
            awaitFlow(generation);
        }
    }

    /**
     * The frame synchroniser lost lock: SYNC-NOTIFY to a started user, and the lock states for
     * status reports.
     */
    public void lossOfFrameSync(Instant time, ReturnEvent.LockStatus carrier, ReturnEvent.LockStatus subcarrier,
                                ReturnEvent.LockStatus symbol)
    {
        lockStatus(ReturnEvent.LockStatus.OUT_OF_LOCK, carrier, subcarrier, symbol);
        if (state() == InstanceState.ACTIVE)
        {
            invoke(lossOfFrameSyncOperation(time(time), carrier, subcarrier, symbol));
        }
    }

    /** Lock states for status reports and GET-PARAMETER, without a notification. */
    public abstract void lockStatus(ReturnEvent.LockStatus frameSync, ReturnEvent.LockStatus carrier,
                                    ReturnEvent.LockStatus subcarrier, ReturnEvent.LockStatus symbol);

    /** A new production status: kept for status reports and notified to a started user. */
    public void productionStatus(ReturnEvent.ProductionStatus status)
    {
        updateProduction(status);
        if (state() == InstanceState.ACTIVE)
        {
            invoke(productionChangeOperation(status));
        }
    }

    /** Offline delivery, or online delivery that ends: there is no more data. */
    public void endOfData()
    {
        ISLE_Operation op = endOfDataOperation();
        long generation = generation();
        if (invoke(op) == HRESULT.SLE_S_SUSPEND)
        {
            awaitFlow(generation);
        }
    }

    // ---------------------------------------------------------------- per service

    abstract ISLE_Operation transferOperation(D data);

    abstract ISLE_Operation lossOfFrameSyncOperation(ISLE_Time time, ReturnEvent.LockStatus carrier,
                                                     ReturnEvent.LockStatus subcarrier, ReturnEvent.LockStatus symbol);

    abstract ISLE_Operation productionChangeOperation(ReturnEvent.ProductionStatus status);

    abstract ISLE_Operation endOfDataOperation();

    abstract void updateProduction(ReturnEvent.ProductionStatus status);

    /** The START of the user, as the user side wrote it. */
    abstract S startRequest(ISLE_Operation start);

    /** Sets the result of the START: positive, or the diagnostic. */
    abstract void startResult(ISLE_Operation start, Optional<StartRejection> rejection);

    // ---------------------------------------------------------------- common

    @Override
    final void onServiceInvoke(ISLE_Operation op)
    {
        switch (op.getOperationType())
        {
        case sleOT_start -> {
            S request = startRequest(op);
            Optional<StartRejection> rejection;
            try
            {
                rejection = Objects.requireNonNull(this.startPolicy.apply(request), "policy result");
            }
            catch (RuntimeException e)
            {
                System.getLogger("esa.sle.client").log(Level.WARNING, "start policy failed on " + request, e);
                rejection = Optional.of(StartRejection.UNABLE_TO_COMPLY);
            }
            startResult(op, rejection);
            respond(op.queryInterface(ccsds.sle.api.isle.iop.ISLE_ConfirmedOperation.class));
        }
        case sleOT_stop -> {
            // the application learns of it before the user does, so it can stop feeding data
            wakeUp();
            SleServiceInstance.deliver(Runnable::run, this.stopListener);
            ISLE_Stop stop = op.queryInterface(ISLE_Stop.class);
            stop.setPositiveResult();
            respond(stop);
        }
        default -> {
            // GET-PARAMETER and SCHEDULE-STATUS-REPORT are answered by the API itself
        }
        }
    }

    @Override
    final void resumed()
    {
        wakeUp();
    }

    @Override
    final void associationEnded()
    {
        wakeUp();
    }

    final <T extends ISLE_Operation> T operation(Class<T> type, SLE_OpType opType)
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

    final ISLE_Time time(Instant instant)
    {
        try
        {
            return CdsTimes.toTime(util(), instant);
        }
        catch (SleApiException e)
        {
            throw new SleException("time", instant + ": " + e.getHResult(), e);
        }
    }

    static boolean isGlobalForm(String antennaId)
    {
        return GLOBAL_FORM.matcher(antennaId).matches();
    }

    static byte[] localForm(String antennaId)
    {
        return antennaId.getBytes(StandardCharsets.ISO_8859_1);
    }

    static SLE_DeliveryMode apiDeliveryMode(DeliveryMode mode)
    {
        return switch (mode)
        {
        case TIMELY_ONLINE -> SLE_DeliveryMode.sleDM_rtnTimelyOnline;
        case COMPLETE_ONLINE -> SLE_DeliveryMode.sleDM_rtnCompleteOnline;
        case OFFLINE -> SLE_DeliveryMode.sleDM_rtnOffline;
        };
    }

    /** The codes of lock and production status are the same in the three services. */
    static int lockCode(ReturnEvent.LockStatus s)
    {
        return switch (s)
        {
        case IN_LOCK -> 0;
        case OUT_OF_LOCK -> 1;
        case NOT_IN_USE -> 2;
        case UNKNOWN -> 3;
        };
    }

    static int productionCode(ReturnEvent.ProductionStatus s)
    {
        return switch (s)
        {
        case RUNNING -> 0;
        case INTERRUPTED -> 1;
        case HALTED -> 2;
        };
    }

    /** The codes of the START diagnostics are the same in the three services, as far as they go. */
    static int startDiagnosticCode(StartRejection r, int highest)
    {
        int code = switch (r)
        {
        case OUT_OF_SERVICE -> 0;
        case UNABLE_TO_COMPLY -> 1;
        case INVALID_START_TIME -> 2;
        case INVALID_STOP_TIME -> 3;
        case MISSING_TIME_VALUE -> 4;
        case INVALID_GVCID -> 5;
        case INVALID_CONTROL_WORD_TYPE -> 6;
        case INVALID_TC_VCID -> 7;
        case INVALID_UPDATE_MODE -> 8;
        };
        return code <= highest ? code : 1;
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
}
