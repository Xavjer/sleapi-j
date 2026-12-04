package esa.sle.client;

import java.lang.System.Logger.Level;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.iop.ISLE_Operation;
import ccsds.sle.api.isle.iop.ISLE_Stop;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.it.SLE_Result;
import ccsds.sle.api.isle.it.SLE_SlduStatusNotification;
import ccsds.sle.api.isle.it.SLE_YesNo;
import ccsds.sle.api.isle.iutl.ISLE_Time;
import ccsds.sle.api.isrv.icltu.ICLTU_SIAdmin;
import ccsds.sle.api.isrv.icltu.ICLTU_SIUpdate;
import ccsds.sle.api.isrv.icltu.ICLTU_Start;
import ccsds.sle.api.isrv.icltu.ICLTU_ThrowEvent;
import ccsds.sle.api.isrv.icltu.ICLTU_TransferData;
import ccsds.sle.api.isrv.icltu.types.CLTU_ChannelType;
import ccsds.sle.api.isrv.icltu.types.CLTU_ClcwGvcId;
import ccsds.sle.api.isrv.icltu.types.CLTU_ClcwPhysicalChannel;
import ccsds.sle.api.isrv.icltu.types.CLTU_ConfType;
import ccsds.sle.api.isrv.icltu.types.CLTU_EventResult;
import ccsds.sle.api.isrv.icltu.types.CLTU_Failure;
import ccsds.sle.api.isrv.icltu.types.CLTU_GvcId;
import ccsds.sle.api.isrv.icltu.types.CLTU_NotificationMode;
import ccsds.sle.api.isrv.icltu.types.CLTU_PlopInEffect;
import ccsds.sle.api.isrv.icltu.types.CLTU_ProductionStatus;
import ccsds.sle.api.isrv.icltu.types.CLTU_ProtocolAbortMode;
import ccsds.sle.api.isrv.icltu.types.CLTU_StartDiagnostic;
import ccsds.sle.api.isrv.icltu.types.CLTU_ThrowEventDiagnostic;
import ccsds.sle.api.isrv.icltu.types.CLTU_TransferDataDiagnostic;
import ccsds.sle.api.isrv.icltu.types.CLTU_UplinkStatus;

import org.jspecify.annotations.Nullable;

/**
 * Forward CLTU, provider side (CCSDS 912.1). The provider checks the sequence of the CLTU
 * identifications and keeps account of its buffer; the application decides on each CLTU
 * ({@link #onCltu}), radiates the accepted ones in order and reports the progress
 * ({@link #radiationStarted}, {@link #radiated}, {@link #notRadiated}); notifications and status
 * reports follow from that. Created by {@link SleProvider#cltu(InstanceConfig, CltuProviderSettings)}.
 */
public final class CltuProvider extends ProviderInstance
{
    public enum StartRejection implements Rejection
    {
        OUT_OF_SERVICE, UNABLE_TO_COMPLY, PRODUCTION_TIME_EXPIRED, INVALID_CLTU_ID
    }

    public enum TransferRejection implements Rejection
    {
        UNABLE_TO_PROCESS, UNABLE_TO_STORE, OUT_OF_SEQUENCE, INCONSISTENT_TIME_RANGE, INVALID_TIME, LATE_CLTU,
        INVALID_DELAY_TIME, CLTU_ERROR
    }

    public enum Failure
    {
        /** Not radiated before its latest radiation time. */
        EXPIRED,
        /** Production was interrupted. */
        INTERRUPTED
    }

    /** A CLTU as the user sent it, after the sequence and buffer checks. */
    @SuppressWarnings("ArrayRecordComponent") // copied in and out, compared by content
    public record ReceivedCltu(long id, byte[] data, @Nullable Instant earliestRadiation, @Nullable Instant latestRadiation,
            Duration delay, boolean notifyRadiation)
    {
        public ReceivedCltu
        {
            data = data.clone();
        }

        @Override
        public byte[] data()
        {
            return this.data.clone();
        }

        @Override
        public boolean equals(Object o)
        {
            return o instanceof ReceivedCltu c && this.id == c.id && Arrays.equals(this.data, c.data)
                   && Objects.equals(this.earliestRadiation, c.earliestRadiation)
                   && Objects.equals(this.latestRadiation, c.latestRadiation) && this.delay.equals(c.delay)
                   && this.notifyRadiation == c.notifyRadiation;
        }

        @Override
        public int hashCode()
        {
            return Objects.hash(this.id, Arrays.hashCode(this.data), this.earliestRadiation, this.latestRadiation,
                                this.delay, this.notifyRadiation);
        }

        @Override
        public String toString()
        {
            return "ReceivedCltu[" + this.id + ", " + this.data.length + " bytes]";
        }
    }

    private record Stored(int length, boolean notification)
    {
    }

    private final CltuProviderSettings settings;

    private final Object account = new Object();

    /** Reports about a CLTU wait until its TRANSFER-DATA return went out (F36). */
    private final DecisionGate decisions = new DecisionGate(this.account);

    /** Guarded by {@link #account}: accepted CLTUs not yet started, in order. */
    private final Map<Long, Stored> stored = new LinkedHashMap<>();

    /** Guarded by {@link #account}. */
    private long bufferUsed;

    /** Guarded by {@link #account}. */
    private long expectedCltuId;

    /** Guarded by {@link #account}: the CLTU being radiated, -1 if none. */
    private long radiating = -1;

    /** Guarded by {@link #account}. */
    private boolean radiatingNotify;

    /** Guarded by {@link #account}. */
    private long expectedEventInvocationId;

    private volatile Function<? super Long, Optional<StartRejection>> startPolicy = first -> Optional.empty();

    private volatile Function<? super ReceivedCltu, Optional<TransferRejection>> cltuPolicy = cltu -> Optional.empty();

    private volatile Function<? super ThrownEvent, Optional<ThrowEventRejection>> eventPolicy =
            event -> Optional.of(ThrowEventRejection.NO_SUCH_EVENT);

    private volatile Runnable stopListener = () -> {
    };

    CltuProvider(SleProvider owner, InstanceConfig config, CltuProviderSettings settings)
    {
        super(owner, SLE_ApplicationIdentifier.sleAI_fwdCltu, config, admin -> {
            ICLTU_SIAdmin cltu = admin.queryInterface(ICLTU_SIAdmin.class);
            cltu.setMaximumSlduLength(settings.maximumCltuLength());
            cltu.setMaximumBufferSize(settings.bufferSize());
            cltu.setPlopInEffect(settings.plop() == CltuParameter.Plop.PLOP_1 ? CLTU_PlopInEffect.cltuPIE_plop1
                    : CLTU_PlopInEffect.cltuPIE_plop2);
            cltu.setModulationFrequency(settings.modulationFrequency());
            cltu.setModulationIndex(settings.modulationIndex());
            cltu.setSubcarrierToBitRateRatio(settings.subcarrierToBitRateRatio());
            cltu.setBitLockRequired(settings.bitLockRequired() ? SLE_YesNo.sleYN_Yes : SLE_YesNo.sleYN_No);
            cltu.setRfAvailableRequired(settings.rfAvailableRequired() ? SLE_YesNo.sleYN_Yes : SLE_YesNo.sleYN_No);
            cltu.setNotificationMode(settings.notificationMode() == CltuParameter.NotificationMode.IMMEDIATE
                    ? CLTU_NotificationMode.cltuNM_immediate : CLTU_NotificationMode.cltuNM_deferred);
            cltu.setProtocolAbortMode(settings.protocolAbortMode() == CltuParameter.ProtocolAbortMode.ABORT
                    ? CLTU_ProtocolAbortMode.cltuPAM_abort : CLTU_ProtocolAbortMode.cltuPAM_continue);
            cltu.setAcquisitionSequenceLength(settings.acquisitionSequenceLength());
            cltu.setPlop1IdleSequenceLength(settings.plop1IdleSequenceLength());
            cltu.setMinimumDelayTime(CltuUser.micros(settings.minimumDelayTime()));
            cltu.setMinimumReportingCycle(settings.minimumReportingCycle().toSeconds());
            cltu.setInitialProductionStatus(production(settings.initialProduction()));
            cltu.setInitialUplinkStatus(uplink(settings.initialUplink()));
            settings.clcwChannel().ifPresent(g -> cltu.setClcwGlobalVcid(new CLTU_ClcwGvcId(new CLTU_GvcId(
                    g.spacecraftId(), g.frameVersion(), g.virtualChannel(), g.channel() == Gvcid.Channel.MASTER
                            ? CLTU_ChannelType.cltuCT_MasterChannel : CLTU_ChannelType.cltuCT_VirtualChannel),
                    CLTU_ConfType.cltuCT_configured)));
            settings.clcwPhysicalChannel().ifPresent(p -> cltu.setClcwPhysicalChannel(
                    new CLTU_ClcwPhysicalChannel(p, CLTU_ConfType.cltuCT_configured)));
        });
        this.settings = settings;
    }

    public CltuProviderSettings settings()
    {
        return this.settings;
    }

    /** Decides on a START with its first CLTU identification; empty accepts. Default: accept. */
    public void onStart(Function<? super Long, Optional<StartRejection>> policy)
    {
        this.startPolicy = Objects.requireNonNull(policy);
    }

    /**
     * Decides on each CLTU that is in sequence and fits the buffer; empty accepts, and the
     * application then radiates it. Default: accept.
     */
    public void onCltu(Function<? super ReceivedCltu, Optional<TransferRejection>> policy)
    {
        this.cltuPolicy = Objects.requireNonNull(policy);
    }

    /** Decides on a THROW-EVENT in sequence; empty accepts. Default: 'no such event'. */
    public void onThrowEvent(Function<? super ThrownEvent, Optional<ThrowEventRejection>> policy)
    {
        this.eventPolicy = Objects.requireNonNull(policy);
    }

    /** Told when a STOP arrives, before it is confirmed; the stored CLTUs are dropped. */
    public void onStop(Runnable listener)
    {
        this.stopListener = Objects.requireNonNull(listener);
    }

    /** Radiation of the oldest stored CLTU started; it leaves the buffer. */
    public void radiationStarted(long id, Instant time)
    {
        long available;
        synchronized (this.account)
        {
            this.decisions.awaitDecided(id, "CLTU");
            Stored s = this.stored.remove(id);
            if (s == null)
            {
                throw new IllegalStateException("CLTU " + id + " is not stored");
            }
            this.bufferUsed -= s.length();
            this.radiating = id;
            this.radiatingNotify = s.notification();
            available = available();
        }
        update().cltuStarted(id, time(time), available);
    }

    /** Radiation of the CLTU started last is complete; notified if the user asked for it. */
    public void radiated(long id, Instant stopTime)
    {
        boolean notify;
        boolean empty;
        synchronized (this.account)
        {
            if (this.radiating != id)
            {
                throw new IllegalStateException("CLTU " + id + " is not being radiated");
            }
            notify = this.radiatingNotify;
            this.radiating = -1;
            empty = this.stored.isEmpty();
        }
        update().cltuRadiated(time(stopTime), null, notify);
        if (empty)
        {
            update().bufferEmpty(true);
        }
    }

    /**
     * A CLTU could not be radiated: it and every CLTU stored after it are discarded and the user
     * is notified.
     */
    public void notRadiated(long id, Failure reason)
    {
        boolean notify;
        long available;
        synchronized (this.account)
        {
            this.decisions.awaitDecided(id, "CLTU");
            Stored s = this.stored.get(id);
            notify = s == null ? this.radiatingNotify : s.notification();
            boolean drop = false;
            for (Iterator<Map.Entry<Long, Stored>> i = this.stored.entrySet().iterator(); i.hasNext();)
            {
                Map.Entry<Long, Stored> e = i.next();
                drop |= e.getKey() == id;
                if (drop)
                {
                    this.bufferUsed -= e.getValue().length();
                    i.remove();
                }
            }
            if (this.radiating == id)
            {
                this.radiating = -1;
            }
            available = available();
        }
        update("not radiated", () -> update().cltuNotStarted(id, reason == Failure.EXPIRED ? CLTU_Failure.cltuF_expired
                : CLTU_Failure.cltuF_interrupted, available, notify));
    }

    /** A new production status; the user is notified. */
    public void productionStatus(CltuEvent.ProductionStatus status)
    {
        long available;
        synchronized (this.account)
        {
            available = available();
        }
        update("production status", () -> update().productionStatusChange(production(status), available, true));
    }

    /** The uplink status, for status reports and notifications that follow. */
    public void uplinkStatus(CltuEvent.UplinkStatus status)
    {
        update().setUplinkStatus(uplink(status));
    }

    /** The actions of an accepted THROW-EVENT are done; the user is notified. */
    public void eventCompleted(long invocationId, EventResult result)
    {
        CLTU_EventResult r = switch (result)
        {
        case COMPLETED -> CLTU_EventResult.cltuER_completed;
        case NOT_COMPLETED -> CLTU_EventResult.cltuER_notCompleted;
        case CONDITION_FALSE -> CLTU_EventResult.cltuER_conditionFalse;
        };
        update("event completed", () -> update().eventProcCompleted(invocationId, r, true));
    }

    @Override
    void onServiceInvoke(ISLE_Operation op)
    {
        switch (op.getOperationType())
        {
        case sleOT_start -> start(op.queryInterface(ICLTU_Start.class));
        case sleOT_transferData -> transferData(op.queryInterface(ICLTU_TransferData.class));
        case sleOT_throwEvent -> throwEvent(op.queryInterface(ICLTU_ThrowEvent.class));
        case sleOT_stop -> {
            synchronized (this.account)
            {
                clear();
            }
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
    void associationEnded()
    {
        synchronized (this.account)
        {
            clear();
        }
    }

    private void start(ICLTU_Start start)
    {
        long first;
        try
        {
            first = start.getFirstCltuId();
        }
        catch (SleApiException e)
        {
            first = 0;
        }
        Optional<StartRejection> rejection = decide(this.startPolicy, first, StartRejection.UNABLE_TO_COMPLY);
        if (rejection.isPresent())
        {
            start.setStartDiagnostic(switch (rejection.get())
            {
            case OUT_OF_SERVICE -> CLTU_StartDiagnostic.cltuSTD_outOfService;
            case UNABLE_TO_COMPLY -> CLTU_StartDiagnostic.cltuSTD_unableToComply;
            case PRODUCTION_TIME_EXPIRED -> CLTU_StartDiagnostic.cltuSTD_productionTimeExpired;
            case INVALID_CLTU_ID -> CLTU_StartDiagnostic.cltuSTD_invalidCltuId;
            });
        }
        else
        {
            synchronized (this.account)
            {
                clear();
                this.expectedCltuId = first;
            }
            start.setStartProductionTime(time(Instant.now()));
            start.setPositiveResult();
        }
        respond(start);
    }

    private void transferData(ICLTU_TransferData td)
    {
        byte[] data = td.getData();
        Optional<TransferRejection> rejection = Optional.empty();
        synchronized (this.account)
        {
            if (td.getResult() == SLE_Result.sleRES_negative)
            {
                // the API's own checks (time range, length) already rejected it
                rejection = Optional.of(TransferRejection.UNABLE_TO_PROCESS);
            }
            else if (td.getCltuId() != this.expectedCltuId)
            {
                rejection = Optional.of(TransferRejection.OUT_OF_SEQUENCE);
            }
            else if (data.length > available())
            {
                rejection = Optional.of(TransferRejection.UNABLE_TO_STORE);
            }
        }
        boolean notify = td.getRadiationNotification() == SLE_SlduStatusNotification.sleSN_produceNotification;
        boolean gated = rejection.isEmpty();
        if (gated)
        {
            synchronized (this.account)
            {
                this.decisions.begin(td.getCltuId());
            }
        }
        try
        {
            if (rejection.isEmpty())
            {
                ReceivedCltu cltu = new ReceivedCltu(td.getCltuId(), data, instant(td.getEarliestRadTime()),
                                                     instant(td.getLatestRadTime()),
                                                     Duration.ofNanos(td.getDelayTime() * 1_000L), notify);
                rejection = decide(this.cltuPolicy, cltu, TransferRejection.UNABLE_TO_PROCESS);
            }
            synchronized (this.account)
            {
                if (rejection.isEmpty())
                {
                    this.stored.put(td.getCltuId(), new Stored(data.length, notify));
                    this.bufferUsed += data.length;
                    this.expectedCltuId++;
                    td.setPositiveResult();
                }
                else if (td.getResult() != SLE_Result.sleRES_negative)
                {
                    td.setTransferDataDiagnostic(switch (rejection.get())
                    {
                    case UNABLE_TO_PROCESS -> CLTU_TransferDataDiagnostic.cltuXFD_unableToProcess;
                    case UNABLE_TO_STORE -> CLTU_TransferDataDiagnostic.cltuXFD_unableToStore;
                    case OUT_OF_SEQUENCE -> CLTU_TransferDataDiagnostic.cltuXFD_outOfSequence;
                    case INCONSISTENT_TIME_RANGE -> CLTU_TransferDataDiagnostic.cltuXFD_inconsistenceTimeRange;
                    case INVALID_TIME -> CLTU_TransferDataDiagnostic.cltuXFD_invalidTime;
                    case LATE_CLTU -> CLTU_TransferDataDiagnostic.cltuXFD_lateSldu;
                    case INVALID_DELAY_TIME -> CLTU_TransferDataDiagnostic.cltuXFD_invalidDelayTime;
                    case CLTU_ERROR -> CLTU_TransferDataDiagnostic.cltuXFD_cltuError;
                    });
                }
                td.setExpectedCltuId(this.expectedCltuId);
                td.setCltuBufferAvailable(available());
            }
            respond(td);
        }
        finally
        {
            if (gated)
            {
                synchronized (this.account)
                {
                    this.decisions.end();
                }
            }
        }
    }

    private void throwEvent(ICLTU_ThrowEvent te)
    {
        Optional<ThrowEventRejection> rejection;
        synchronized (this.account)
        {
            rejection = te.getEventInvocationId() != this.expectedEventInvocationId
                    ? Optional.of(ThrowEventRejection.OUT_OF_SEQUENCE) : Optional.empty();
        }
        if (rejection.isEmpty())
        {
            rejection = decide(this.eventPolicy, new ThrownEvent(te.getEventInvocationId(), te.getEventId(),
                                                                 te.getEventQualifier()),
                               ThrowEventRejection.OPERATION_NOT_SUPPORTED);
        }
        synchronized (this.account)
        {
            if (rejection.isEmpty())
            {
                this.expectedEventInvocationId++;
                te.setPositiveResult();
            }
            else
            {
                te.setThrowEventDiagnostic(switch (rejection.get())
                {
                case OPERATION_NOT_SUPPORTED -> CLTU_ThrowEventDiagnostic.cltuTED_operationNotSupported;
                case OUT_OF_SEQUENCE -> CLTU_ThrowEventDiagnostic.cltuTED_outOfSequence;
                case NO_SUCH_EVENT -> CLTU_ThrowEventDiagnostic.cltuTED_noSuchEvent;
                });
            }
            te.setExpectedEventInvocationId(this.expectedEventInvocationId);
        }
        respond(te);
    }

    /** Guarded by {@link #account}. */
    private long available()
    {
        return this.settings.bufferSize() - this.bufferUsed;
    }

    /** Guarded by {@link #account}. */
    private void clear()
    {
        this.stored.clear();
        this.bufferUsed = 0;
        this.radiating = -1;
    }

    private ICLTU_SIUpdate update()
    {
        return unwrap(ICLTU_SIUpdate.class);
    }

    private ISLE_Time time(Instant instant)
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

    private static @Nullable Instant instant(@Nullable ISLE_Time time)
    {
        return CdsTimes.toInstantOrNull(time);
    }

    private static <R, D> Optional<D> decide(Function<? super R, Optional<D>> policy, R request, D onFailure)
    {
        try
        {
            return Objects.requireNonNull(policy.apply(request), "policy result");
        }
        catch (RuntimeException e)
        {
            System.getLogger("esa.sle.client").log(Level.WARNING, "policy failed on " + request, e);
            return Optional.of(onFailure);
        }
    }

    private static CLTU_ProductionStatus production(CltuEvent.ProductionStatus s)
    {
        return switch (s)
        {
        case OPERATIONAL -> CLTU_ProductionStatus.cltuPS_operational;
        case CONFIGURED -> CLTU_ProductionStatus.cltuPS_configured;
        case INTERRUPTED -> CLTU_ProductionStatus.cltuPS_interrupted;
        case HALTED -> CLTU_ProductionStatus.cltuPS_halted;
        };
    }

    private static CLTU_UplinkStatus uplink(CltuEvent.UplinkStatus s)
    {
        return switch (s)
        {
        case NOT_AVAILABLE -> CLTU_UplinkStatus.cltuUS_notAvailable;
        case NO_RF_AVAILABLE -> CLTU_UplinkStatus.cltuUS_noRfAvailable;
        case NO_BIT_LOCK -> CLTU_UplinkStatus.cltuUS_noBitLock;
        case NOMINAL -> CLTU_UplinkStatus.cltuUS_nominal;
        };
    }
}
