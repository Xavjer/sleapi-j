package esa.sle.client;

import java.lang.System.Logger.Level;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Function;

import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.iop.ISLE_Operation;
import ccsds.sle.api.isle.iop.ISLE_Stop;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.it.SLE_Result;
import ccsds.sle.api.isle.it.SLE_SlduStatusNotification;
import ccsds.sle.api.isle.it.SLE_YesNo;
import ccsds.sle.api.isle.iutl.ISLE_Time;
import ccsds.sle.api.isrv.ifsp.IFSP_FOPMonitor;
import ccsds.sle.api.isrv.ifsp.IFSP_InvokeDirective;
import ccsds.sle.api.isrv.ifsp.IFSP_SIAdmin;
import ccsds.sle.api.isrv.ifsp.IFSP_SIUpdate;
import ccsds.sle.api.isrv.ifsp.IFSP_Start;
import ccsds.sle.api.isrv.ifsp.IFSP_ThrowEvent;
import ccsds.sle.api.isrv.ifsp.IFSP_TransferData;
import ccsds.sle.api.isrv.ifsp.types.FSP_AbsolutePriority;
import ccsds.sle.api.isrv.ifsp.types.FSP_BlockingUsage;
import ccsds.sle.api.isrv.ifsp.types.FSP_ChannelType;
import ccsds.sle.api.isrv.ifsp.types.FSP_ClcwGvcId;
import ccsds.sle.api.isrv.ifsp.types.FSP_ClcwPhysicalChannel;
import ccsds.sle.api.isrv.ifsp.types.FSP_ConfType;
import ccsds.sle.api.isrv.ifsp.types.FSP_DirectiveTimeoutType;
import ccsds.sle.api.isrv.ifsp.types.FSP_EventResult;
import ccsds.sle.api.isrv.ifsp.types.FSP_Failure;
import ccsds.sle.api.isrv.ifsp.types.FSP_FopAlert;
import ccsds.sle.api.isrv.ifsp.types.FSP_FopState;
import ccsds.sle.api.isrv.ifsp.types.FSP_GvcId;
import ccsds.sle.api.isrv.ifsp.types.FSP_InvokeDirectiveDiagnostic;
import ccsds.sle.api.isrv.ifsp.types.FSP_MuxScheme;
import ccsds.sle.api.isrv.ifsp.types.FSP_PermittedTransmissionMode;
import ccsds.sle.api.isrv.ifsp.types.FSP_ProductionStatus;
import ccsds.sle.api.isrv.ifsp.types.FSP_StartDiagnostic;
import ccsds.sle.api.isrv.ifsp.types.FSP_ThrowEventDiagnostic;
import ccsds.sle.api.isrv.ifsp.types.FSP_TimeoutType;
import ccsds.sle.api.isrv.ifsp.types.FSP_TransferDataDiagnostic;
import ccsds.sle.api.isrv.ifsp.types.FSP_TransmissionMode;

import org.jspecify.annotations.Nullable;

/**
 * Forward Space Packet, provider side (CCSDS 912.3). The provider checks that packets come in
 * sequence, are TC space packets of a permitted APID and fit the buffer it accounts for; the
 * application decides on each packet ({@link #onPacket}), produces the accepted ones and reports
 * the progress ({@link #processingStarted}, {@link #radiated}, {@link #acknowledged},
 * {@link #notStarted}). Directives go to the application ({@link #onDirective}), which runs the
 * FOP and reports the outcome ({@link #directiveExecuted}, {@link #directiveFailed}). Created by
 * {@link SleProvider#fsp(InstanceConfig, FspProviderSettings)}.
 */
public final class FspProvider extends ProviderInstance
{
    public enum StartRejection implements Rejection
    {
        OUT_OF_SERVICE, UNABLE_TO_COMPLY, PRODUCTION_TIME_EXPIRED
    }

    public enum TransferRejection implements Rejection
    {
        UNABLE_TO_PROCESS, UNABLE_TO_STORE, OUT_OF_SEQUENCE, DUPLICATE_PACKET_ID, INCONSISTENT_TIME_RANGE,
        INVALID_TIME, CONFLICTING_PRODUCTION_TIME_INTERVALS, LATE_PACKET, INVALID_DELAY_TIME,
        INVALID_TRANSMISSION_MODE, INVALID_MAP, INVALID_NOTIFICATION_REQUEST, PACKET_TOO_LONG,
        UNSUPPORTED_PACKET_VERSION, INCORRECT_PACKET_TYPE, INVALID_PACKET_APID
    }

    public enum DirectiveRejection implements Rejection
    {
        NOT_ALLOWED, OUT_OF_SEQUENCE, DIRECTIVE_ERROR
    }

    public enum Failure
    {
        /** Not started before its latest production time. */
        EXPIRED,
        /** Production was interrupted or halted. */
        INTERRUPTED,
        /** Its transmission mode is not available (sequence controlled only). */
        MODE_MISMATCH
    }

    /** A packet as the user sent it, after the sequence, packet and buffer checks. */
    public record ReceivedPacket(long id, FspPacket packet)
    {
    }

    /** An INVOKE-DIRECTIVE of the user, in sequence. */
    public record ReceivedDirective(long id, FspDirective directive)
    {
    }

    private record Stored(FspPacket.TransmissionMode mode, int length, Set<FspPacket.Notification> notifications)
    {
        boolean wants(FspPacket.Notification stage)
        {
            return this.notifications.contains(stage);
        }

        boolean sequenceControlled()
        {
            return this.mode != FspPacket.TransmissionMode.EXPEDITED;
        }
    }

    private final FspProviderSettings settings;

    private final Object account = new Object();

    /** Reports about a packet wait until its TRANSFER-DATA return went out (F36). */
    private final DecisionGate packetDecisions = new DecisionGate(this.account);

    /** Reports about a directive wait until its INVOKE-DIRECTIVE return went out (F36). */
    private final DecisionGate directiveDecisions = new DecisionGate(this.account);

    /** Guarded by {@link #account}: accepted packets whose production has not started, in order. */
    private final Map<Long, Stored> stored = new LinkedHashMap<>();

    /** Guarded by {@link #account}: production started, not radiated yet. */
    private final Map<Long, Stored> started = new LinkedHashMap<>();

    /** Guarded by {@link #account}: sequence controlled, radiated, not acknowledged yet. */
    private final Map<Long, Stored> radiated = new LinkedHashMap<>();

    /** Guarded by {@link #account}: accepted directives, not completed yet. */
    private final Map<Long, FspDirective> directives = new HashMap<>();

    /** Guarded by {@link #account}. */
    private long bufferUsed;

    /** Guarded by {@link #account}. */
    private long expectedPacketId;

    /** Guarded by {@link #account}. */
    private long expectedDirectiveId;

    /** Guarded by {@link #account}. */
    private long expectedEventInvocationId;

    /** Guarded by {@link #account}. */
    private FspEvent.ProductionStatus production;

    private volatile Function<? super Long, Optional<StartRejection>> startPolicy = first -> Optional.empty();

    private volatile Function<? super ReceivedPacket, Optional<TransferRejection>> packetPolicy =
            packet -> Optional.empty();

    private volatile Function<? super ReceivedDirective, Optional<DirectiveRejection>> directivePolicy =
            directive -> Optional.of(DirectiveRejection.NOT_ALLOWED);

    private volatile Function<? super ThrownEvent, Optional<ThrowEventRejection>> eventPolicy =
            event -> Optional.of(ThrowEventRejection.NO_SUCH_EVENT);

    private volatile Runnable stopListener = () -> {
    };

    FspProvider(SleProvider owner, InstanceConfig config, FspProviderSettings settings)
    {
        super(owner, SLE_ApplicationIdentifier.sleAI_fwdTcSpacePkt, config, admin -> {
            IFSP_SIAdmin fsp = admin.queryInterface(IFSP_SIAdmin.class);
            fsp.setApIdList(settings.apids().stream().mapToLong(Integer::longValue).toArray());
            fsp.setSegmentHeaderPresent(yesNo(!settings.maps().isEmpty()));
            if (!settings.maps().isEmpty())
            {
                fsp.setMapList(settings.maps().stream().mapToLong(Integer::longValue).toArray());
            }
            fsp.setVirtualChannel(settings.virtualChannel());
            fsp.setMaximumFrameLength(settings.maximumFrameLength());
            fsp.setMaximumPacketLength(settings.maximumPacketLength());
            fsp.setMaximumBufferSize(settings.bufferSize());
            fsp.setPermittedTransmissionMode(switch (settings.permittedMode())
            {
            case SEQUENCE_CONTROLLED -> FSP_PermittedTransmissionMode.fspPTM_sequenceControlled;
            case EXPEDITED -> FSP_PermittedTransmissionMode.fspPTM_expedited;
            case ANY -> FSP_PermittedTransmissionMode.fspPTM_any;
            });
            fsp.setBlockingUsage(settings.blockingTimeout().isPresent() ? FSP_BlockingUsage.fspAU_permitted
                    : FSP_BlockingUsage.fspAU_notPermitted);
            settings.blockingTimeout().ifPresent(t -> fsp.setBlockingTimeout(t.toMillis()));
            fsp.setVcMuxScheme(scheme(settings.vcMux()));
            switch (settings.vcMux())
            {
            case MuxControl.AbsolutePriority p -> fsp.setVcPriorityList(priorities(p));
            case MuxControl.PollingVector v -> fsp.setVcPollingVector(vector(v));
            case MuxControl.Fifo f -> {
                // nothing more to set
            }
            }
            fsp.setDirectiveInvocationEnabled(yesNo(settings.directiveInvocation()));
            fsp.setInitialDirectiveInvocationOnline(yesNo(settings.directiveInvocationOnline()));
            fsp.setThrowEventOperation(yesNo(settings.throwEvent()));
            fsp.setInitialProductionStatus(production(settings.initialProduction()));
            fsp.setBitLockRequired(yesNo(settings.bitLockRequired()));
            fsp.setRfAvailableRequired(yesNo(settings.rfAvailableRequired()));
            fsp.setMinimumReportingCycle(settings.minimumReportingCycle().toSeconds());
            fsp.setCopCntrFramesRepetition(settings.copControlFramesRepetition());
            fsp.setSeqCntrFramesRepetition(settings.sequenceControlFramesRepetition());
            settings.clcwChannel().ifPresent(g -> fsp.setClcwGvcId(new FSP_ClcwGvcId(new FSP_GvcId(
                    g.spacecraftId(), g.frameVersion(), g.virtualChannel(), g.channel() == Gvcid.Channel.MASTER
                            ? FSP_ChannelType.fspCT_MasterChannel : FSP_ChannelType.fspCT_VirtualChannel),
                    FSP_ConfType.fspCT_configured)));
            settings.clcwPhysicalChannel().ifPresent(p -> fsp.setClcwPhysicalChannel(
                    new FSP_ClcwPhysicalChannel(p)));

            IFSP_FOPMonitor fop = admin.queryInterface(IFSP_FOPMonitor.class);
            FspProviderSettings.Fop f = settings.fop();
            fop.setFopState(apiFopState(f.state()));
            fop.setFopSlidingWindow(f.slidingWindow());
            fop.setTimerInitial(CltuUser.micros(f.t1Initial()));
            fop.setTransmissionLimit(f.transmissionLimit());
            fop.setTimeoutType(timeoutType(f.timeoutType()));
            fop.setTransmitterFrameSequenceNumber(f.transmitterFrameSequenceNumber());
            setMapMux(fop, settings.mapMux());
        });
        this.settings = settings;
        this.production = settings.initialProduction();
    }

    public FspProviderSettings settings()
    {
        return this.settings;
    }

    /** Decides on a START with its first packet identification; empty accepts. Default: accept. */
    public void onStart(Function<? super Long, Optional<StartRejection>> policy)
    {
        this.startPolicy = Objects.requireNonNull(policy);
    }

    /**
     * Decides on each packet that passed the provider's checks; empty accepts, and the
     * application then produces it. Default: accept.
     */
    public void onPacket(Function<? super ReceivedPacket, Optional<TransferRejection>> policy)
    {
        this.packetPolicy = Objects.requireNonNull(policy);
    }

    /**
     * Decides on each directive in sequence; empty accepts, and the application then reports
     * {@link #directiveExecuted} or {@link #directiveFailed}. Default: not allowed.
     */
    public void onDirective(Function<? super ReceivedDirective, Optional<DirectiveRejection>> policy)
    {
        this.directivePolicy = Objects.requireNonNull(policy);
    }

    /**
     * Decides on a THROW-EVENT in sequence; empty accepts. Default: 'no such event'. Without
     * {@link FspProviderSettings#throwEvent()} every event is 'operation not supported'.
     */
    public void onThrowEvent(Function<? super ThrownEvent, Optional<ThrowEventRejection>> policy)
    {
        this.eventPolicy = Objects.requireNonNull(policy);
    }

    /** Told when a STOP arrives, before it is confirmed; the stored packets are dropped. */
    public void onStop(Runnable listener)
    {
        this.stopListener = Objects.requireNonNull(listener);
    }

    /** Production of a stored packet started; it leaves the buffer. */
    public void processingStarted(long id, Instant time)
    {
        Stored s;
        long available;
        synchronized (this.account)
        {
            this.packetDecisions.awaitDecided(id, "packet");
            s = this.stored.remove(id);
            if (s == null)
            {
                throw new IllegalStateException("packet " + id + " is not stored");
            }
            this.bufferUsed -= s.length();
            this.started.put(id, s);
            available = available();
        }
        ISLE_Time t = time(time);
        update().packetStarted(id, mode(s.mode()), t, available, s.wants(FspPacket.Notification.PROCESSING_STARTED));
    }

    /**
     * A started packet is radiated. An expedited packet is done with that; a sequence
     * controlled one waits for {@link #acknowledged}. Buffer empty follows when nothing is left
     * to radiate.
     */
    public void radiated(long id, Instant time)
    {
        Stored s;
        boolean empty;
        synchronized (this.account)
        {
            s = this.started.remove(id);
            if (s == null)
            {
                throw new IllegalStateException("production of packet " + id + " has not started");
            }
            if (s.sequenceControlled())
            {
                this.radiated.put(id, s);
            }
            empty = this.stored.isEmpty() && this.started.isEmpty();
        }
        update().packetRadiated(id, mode(s.mode()), time(time), s.wants(FspPacket.Notification.RADIATED));
        if (empty)
        {
            update().bufferEmpty(true);
        }
    }

    /** The spacecraft acknowledged a radiated sequence controlled packet. */
    public void acknowledged(long id, Instant time)
    {
        Stored s;
        synchronized (this.account)
        {
            s = this.radiated.remove(id);
            if (s == null)
            {
                throw new IllegalStateException("packet " + id + " is not waiting for an acknowledgement");
            }
        }
        update().packetAcknowledged(id, time(time), s.wants(FspPacket.Notification.ACKNOWLEDGED));
    }

    /**
     * A stored packet could not be produced: it and every packet stored after it are discarded
     * and the user is notified with all of them. Status reports name it as processed now.
     */
    public void notStarted(long id, Failure reason)
    {
        ISLE_Time now = time(Instant.now());
        Stored s;
        long[] others;
        long available;
        synchronized (this.account)
        {
            this.packetDecisions.awaitDecided(id, "packet");
            s = this.stored.get(id);
            if (s == null)
            {
                throw new IllegalStateException("packet " + id + " is not stored");
            }
            List<Long> discarded = new ArrayList<>();
            boolean drop = false;
            for (Iterator<Map.Entry<Long, Stored>> i = this.stored.entrySet().iterator(); i.hasNext();)
            {
                Map.Entry<Long, Stored> e = i.next();
                drop |= e.getKey() == id;
                if (drop)
                {
                    this.bufferUsed -= e.getValue().length();
                    i.remove();
                    if (e.getKey() != id)
                    {
                        discarded.add(e.getKey());
                    }
                }
            }
            others = discarded.isEmpty() ? null : discarded.stream().mapToLong(Long::longValue).toArray();
            available = available();
        }
        FSP_Failure failure = switch (reason)
        {
        case EXPIRED -> FSP_Failure.fspF_expired;
        case INTERRUPTED -> FSP_Failure.fspF_interrupted;
        case MODE_MISMATCH -> FSP_Failure.fspF_modeMismatch;
        };
        update("not started", () -> update().packetNotStarted(id, mode(s.mode()), now, failure, available, true,
                                                               others));
    }

    /** A new production status, without a FOP alert; see {@link #productionStatus(FspEvent.ProductionStatus, FspEvent.FopAlert)}. */
    public void productionStatus(FspEvent.ProductionStatus status)
    {
        productionStatus(status, FspEvent.FopAlert.NO_ALERT);
    }

    /**
     * A new production status; the user is notified as CCSDS 912.3 has it. From an operational
     * status, interrupted and halted discard every packet not radiated yet, and operational BD
     * or AD suspended discard the sequence controlled packets not acknowledged yet; the
     * notification names them.
     */
    public void productionStatus(FspEvent.ProductionStatus status, FspEvent.FopAlert alert)
    {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(alert, "alert");
        long[] affected;
        long available;
        synchronized (this.account)
        {
            if (status == this.production)
            {
                return;
            }
            List<Long> discarded = new ArrayList<>();
            if (operational(this.production))
            {
                switch (status)
                {
                case INTERRUPTED, HALTED -> {
                    discarded.addAll(this.started.keySet());
                    discarded.addAll(this.stored.keySet());
                }
                case OPERATIONAL_BD, OPERATIONAL_AD_SUSPENDED -> {
                    // without AD service the sequence controlled packets are lost; from AD
                    // suspended to BD they already are
                    if (this.production == FspEvent.ProductionStatus.OPERATIONAL_AD_SUSPENDED)
                    {
                        break;
                    }
                    collect(this.started, discarded);
                    collect(this.radiated, discarded);
                    collect(this.stored, discarded);
                }
                default -> {
                    // nothing is lost
                }
                }
            }
            affected = discarded.isEmpty() ? null : discarded.stream().mapToLong(Long::longValue).toArray();
            available = available(discarded);
        }
        update("production status", () -> update().productionStatusChange(production(status), affected,
                                                                          fopAlert(alert), available, true));
        synchronized (this.account)
        {
            this.production = status;
            if (affected != null)
            {
                for (long id : affected)
                {
                    discard(id);
                }
            }
        }
    }

    /**
     * The virtual channel was aborted (ABORT-VC or a lockout): every packet not done is
     * discarded and production goes to operational BD.
     */
    public void vcAborted()
    {
        long[] affected;
        synchronized (this.account)
        {
            List<Long> discarded = new ArrayList<>(this.started.keySet());
            discarded.addAll(this.radiated.keySet());
            discarded.addAll(this.stored.keySet());
            affected = discarded.isEmpty() ? null : discarded.stream().mapToLong(Long::longValue).toArray();
        }
        update("VC aborted", () -> update().vcAborted(affected, this.settings.bufferSize(), true));
        synchronized (this.account)
        {
            this.stored.clear();
            this.started.clear();
            this.radiated.clear();
            this.bufferUsed = 0;
            this.production = FspEvent.ProductionStatus.OPERATIONAL_BD;
        }
    }

    /**
     * For a user without directive invocation: whether the user who has it is online. Ignored
     * for the user who has it.
     */
    public void directiveCapability(boolean online)
    {
        update("directive capability", () -> {
            if (online)
            {
                update().directiveCapabilityOnline(true);
            }
            else
            {
                update().noDirectiveCapability(true);
            }
        });
    }

    /**
     * The FOP executed an accepted directive; the user is notified. If it sets one of the FOP's
     * parameters, the value the user reads with GET-PARAMETER changes with it.
     */
    public void directiveExecuted(long directiveId)
    {
        FspDirective directive = pendingDirective(directiveId);
        IFSP_FOPMonitor fop = unwrap(IFSP_FOPMonitor.class);
        switch (directive)
        {
        case FspDirective.SetVs d -> fop.setTransmitterFrameSequenceNumber(d.vs());
        case FspDirective.SetFopSlidingWindow d -> fop.setFopSlidingWindow(d.width());
        case FspDirective.SetT1Initial d -> fop.setTimerInitial(CltuUser.micros(d.timer()));
        case FspDirective.SetTransmissionLimit d -> fop.setTransmissionLimit(d.limit());
        case FspDirective.SetTimeoutType d -> fop.setTimeoutType(timeoutType(d.type()));
        case FspDirective.ModifyMapMuxControl d -> setMapMux(fop, d.control());
        default -> {
            // the FOP state is the application's to report
        }
        }
        // a positive confirmation carries no FOP alert
        update("directive executed", () -> update().directiveCompleted(directiveId, SLE_Result.sleRES_positive,
                                                                       FSP_FopAlert.fspFA_invalid, true));
    }

    /** The FOP could not execute an accepted directive; the user is notified with the alert. */
    public void directiveFailed(long directiveId, FspEvent.FopAlert alert)
    {
        Objects.requireNonNull(alert, "alert");
        pendingDirective(directiveId);
        update("directive failed", () -> update().directiveCompleted(directiveId, SLE_Result.sleRES_negative,
                                                                     fopAlert(alert), true));
    }

    /** The state of the FOP, for GET-PARAMETER. */
    public void fopState(FspParameter.FopState state)
    {
        unwrap(IFSP_FOPMonitor.class).setFopState(apiFopState(state));
    }

    /** The actions of an accepted THROW-EVENT are done; the user is notified. */
    public void eventCompleted(long invocationId, EventResult result)
    {
        FSP_EventResult r = switch (result)
        {
        case COMPLETED -> FSP_EventResult.fspER_completed;
        case NOT_COMPLETED -> FSP_EventResult.fspER_notCompleted;
        case CONDITION_FALSE -> FSP_EventResult.fspER_conditionFalse;
        };
        update("event completed", () -> update().eventProcCompleted(invocationId, r, true));
    }

    @Override
    void onServiceInvoke(ISLE_Operation op)
    {
        switch (op.getOperationType())
        {
        case sleOT_start -> start(op.queryInterface(IFSP_Start.class));
        case sleOT_transferData -> transferData(op.queryInterface(IFSP_TransferData.class));
        case sleOT_invokeDirective -> invokeDirective(op.queryInterface(IFSP_InvokeDirective.class));
        case sleOT_throwEvent -> throwEvent(op.queryInterface(IFSP_ThrowEvent.class));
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

    private void start(IFSP_Start start)
    {
        long first = start.getFirstPacketId();
        Optional<StartRejection> rejection = decide(this.startPolicy, first, StartRejection.UNABLE_TO_COMPLY);
        if (rejection.isPresent())
        {
            start.setStartDiagnostic(switch (rejection.get())
            {
            case OUT_OF_SERVICE -> FSP_StartDiagnostic.fspSTD_outOfService;
            case UNABLE_TO_COMPLY -> FSP_StartDiagnostic.fspSTD_unableToComply;
            case PRODUCTION_TIME_EXPIRED -> FSP_StartDiagnostic.fspSTD_productionTimeExpired;
            });
        }
        else
        {
            synchronized (this.account)
            {
                clear();
                this.expectedPacketId = first;
            }
            start.setStartProductionTime(time(Instant.now()));
            start.setPositiveResult();
        }
        respond(start);
    }

    private void transferData(IFSP_TransferData td)
    {
        byte[] data = td.getData();
        long id = td.getPacketId();
        boolean refused = td.getResult() == SLE_Result.sleRES_negative;
        Optional<TransferRejection> rejection = Optional.empty();
        if (!refused)
        {
            synchronized (this.account)
            {
                rejection = id != this.expectedPacketId ? Optional.of(TransferRejection.OUT_OF_SEQUENCE)
                        : packetCheck(data);
                if (rejection.isEmpty() && data.length > available())
                {
                    rejection = Optional.of(TransferRejection.UNABLE_TO_STORE);
                }
            }
        }
        boolean gated = !refused && rejection.isEmpty();
        if (gated)
        {
            synchronized (this.account)
            {
                this.packetDecisions.begin(id);
            }
        }
        try
        {
            @Nullable FspPacket packet = null;
            if (!refused && rejection.isEmpty())
            {
                packet = packet(td, data);
                rejection = decide(this.packetPolicy, new ReceivedPacket(id, packet), TransferRejection.UNABLE_TO_PROCESS);
            }
            synchronized (this.account)
            {
                // packet is set exactly when the API and the checks above let it through
                if (packet != null && rejection.isEmpty())
                {
                    this.stored.put(id, new Stored(packet.mode(), data.length, packet.notifications()));
                    this.bufferUsed += data.length;
                    this.expectedPacketId++;
                    td.setPositiveResult();
                }
                else if (!refused)
                {
                    td.setTransferDataDiagnostic(diagnostic(rejection.get()));
                }
                td.setExpectedPacketId(this.expectedPacketId);
                td.setPacketBufferAvailable(available());
            }
            respond(td);
        }
        finally
        {
            if (gated)
            {
                synchronized (this.account)
                {
                    this.packetDecisions.end();
                }
            }
        }
    }

    private void invokeDirective(IFSP_InvokeDirective op)
    {
        long id = op.getDirectiveId();
        Optional<DirectiveRejection> rejection;
        synchronized (this.account)
        {
            rejection = id != this.expectedDirectiveId ? Optional.of(DirectiveRejection.OUT_OF_SEQUENCE)
                    : Optional.empty();
        }
        boolean gated = rejection.isEmpty();
        if (gated)
        {
            synchronized (this.account)
            {
                this.directiveDecisions.begin(id);
            }
        }
        try
        {
            @Nullable FspDirective directive = null;
            if (rejection.isEmpty())
            {
                try
                {
                    directive = directive(op);
                }
                catch (IllegalArgumentException e)
                {
                    rejection = Optional.of(DirectiveRejection.DIRECTIVE_ERROR);
                }
            }
            if (rejection.isEmpty())
            {
                rejection = directive == null ? Optional.of(DirectiveRejection.DIRECTIVE_ERROR)
                        : decide(this.directivePolicy, new ReceivedDirective(id, directive), DirectiveRejection.DIRECTIVE_ERROR);
            }
            synchronized (this.account)
            {
                if (directive != null && rejection.isEmpty())
                {
                    this.directives.put(id, directive);
                    this.expectedDirectiveId++;
                    op.setPositiveResult();
                }
                else
                {
                    op.setInvokeDirectiveDiagnostic(switch (rejection.get())
                    {
                    case NOT_ALLOWED -> FSP_InvokeDirectiveDiagnostic.fspID_directiveInvocationNotAllowed;
                    case OUT_OF_SEQUENCE -> FSP_InvokeDirectiveDiagnostic.fspID_directiveIdentificationOutOfSequence;
                    case DIRECTIVE_ERROR -> FSP_InvokeDirectiveDiagnostic.fspID_directiveError;
                    });
                }
                op.setExpectedDirectiveId(this.expectedDirectiveId);
            }
            respond(op);
        }
        finally
        {
            if (gated)
            {
                synchronized (this.account)
                {
                    this.directiveDecisions.end();
                }
            }
        }
    }

    private void throwEvent(IFSP_ThrowEvent te)
    {
        Optional<ThrowEventRejection> rejection;
        synchronized (this.account)
        {
            rejection = !this.settings.throwEvent() ? Optional.of(ThrowEventRejection.OPERATION_NOT_SUPPORTED)
                    : te.getEventInvocationId() != this.expectedEventInvocationId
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
                case OPERATION_NOT_SUPPORTED -> FSP_ThrowEventDiagnostic.fspTED_operationNotSupported;
                case OUT_OF_SEQUENCE -> FSP_ThrowEventDiagnostic.fspTED_outOfSequence;
                case NO_SUCH_EVENT -> FSP_ThrowEventDiagnostic.fspTED_noSuchEvent;
                });
            }
            te.setExpectedEventInvocationId(this.expectedEventInvocationId);
        }
        respond(te);
    }

    /** Guarded by {@link #account}: a whole TC space packet of a permitted APID (CCSDS 133.0). */
    private Optional<TransferRejection> packetCheck(byte[] data)
    {
        if (data.length < 7 || (((data[4] & 0xFF) << 8) | (data[5] & 0xFF)) + 7 != data.length)
        {
            return Optional.of(TransferRejection.UNABLE_TO_PROCESS);
        }
        if ((data[0] & 0xE0) != 0)
        {
            return Optional.of(TransferRejection.UNSUPPORTED_PACKET_VERSION);
        }
        if ((data[0] & 0x10) == 0)
        {
            return Optional.of(TransferRejection.INCORRECT_PACKET_TYPE);
        }
        int apid = ((data[0] & 0x07) << 8) | (data[1] & 0xFF);
        if (!this.settings.apids().contains(apid))
        {
            return Optional.of(TransferRejection.INVALID_PACKET_APID);
        }
        return Optional.empty();
    }

    private FspDirective pendingDirective(long directiveId)
    {
        FspDirective directive;
        synchronized (this.account)
        {
            this.directiveDecisions.awaitDecided(directiveId, "directive");
            directive = this.directives.remove(directiveId);
        }
        if (directive == null)
        {
            throw new IllegalStateException("directive " + directiveId + " is not pending");
        }
        return directive;
    }

    /** Guarded by {@link #account}. */
    private long available()
    {
        return this.settings.bufferSize() - this.bufferUsed;
    }

    /** Guarded by {@link #account}: what is available once these packets are gone. */
    private long available(List<Long> discarded)
    {
        long freed = 0;
        for (long id : discarded)
        {
            Stored s = this.stored.get(id);
            freed += s == null ? 0 : s.length();
        }
        return available() + freed;
    }

    /** Guarded by {@link #account}. */
    private void discard(long id)
    {
        Stored s = this.stored.remove(id);
        if (s != null)
        {
            this.bufferUsed -= s.length();
        }
        this.started.remove(id);
        this.radiated.remove(id);
    }

    /** Guarded by {@link #account}. */
    private void clear()
    {
        this.stored.clear();
        this.started.clear();
        this.radiated.clear();
        this.directives.clear();
        this.bufferUsed = 0;
    }

    private static void collect(Map<Long, Stored> packets, List<Long> sequenceControlled)
    {
        packets.forEach((id, s) -> {
            if (s.sequenceControlled())
            {
                sequenceControlled.add(id);
            }
        });
    }

    private static boolean operational(FspEvent.ProductionStatus s)
    {
        return s == FspEvent.ProductionStatus.OPERATIONAL_BD || s == FspEvent.ProductionStatus.OPERATIONAL_AD_AND_BD
               || s == FspEvent.ProductionStatus.OPERATIONAL_AD_SUSPENDED;
    }

    private IFSP_SIUpdate update()
    {
        return unwrap(IFSP_SIUpdate.class);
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

    private static FSP_TransferDataDiagnostic diagnostic(TransferRejection r)
    {
        return switch (r)
        {
        case UNABLE_TO_PROCESS -> FSP_TransferDataDiagnostic.fspXFD_unableToProcess;
        case UNABLE_TO_STORE -> FSP_TransferDataDiagnostic.fspXFD_unableToStore;
        case OUT_OF_SEQUENCE -> FSP_TransferDataDiagnostic.fspXFD_packetIdOutOfSequence;
        case DUPLICATE_PACKET_ID -> FSP_TransferDataDiagnostic.fspXFD_duplicatePacketIdentification;
        case INCONSISTENT_TIME_RANGE -> FSP_TransferDataDiagnostic.fspXFD_inconsistentTimeRange;
        case INVALID_TIME -> FSP_TransferDataDiagnostic.fspXFD_invalidTime;
        case CONFLICTING_PRODUCTION_TIME_INTERVALS -> FSP_TransferDataDiagnostic.fspXFD_conflictingProductionTimeIntervals;
        case LATE_PACKET -> FSP_TransferDataDiagnostic.fspXFD_lateSldu;
        case INVALID_DELAY_TIME -> FSP_TransferDataDiagnostic.fspXFD_invalidDelayTime;
        case INVALID_TRANSMISSION_MODE -> FSP_TransferDataDiagnostic.fspXFD_invalidTransmissionMode;
        case INVALID_MAP -> FSP_TransferDataDiagnostic.fspXFD_invalidMap;
        case INVALID_NOTIFICATION_REQUEST -> FSP_TransferDataDiagnostic.fspXFD_invalidNotificationRequest;
        case PACKET_TOO_LONG -> FSP_TransferDataDiagnostic.fspXFD_packetTooLong;
        case UNSUPPORTED_PACKET_VERSION -> FSP_TransferDataDiagnostic.fspXFD_unsupportedPacketVersion;
        case INCORRECT_PACKET_TYPE -> FSP_TransferDataDiagnostic.fspXFD_incorrectPacketType;
        case INVALID_PACKET_APID -> FSP_TransferDataDiagnostic.fspXFD_invalidPacketApid;
        };
    }

    private static FspPacket packet(IFSP_TransferData td, byte[] data)
    {
        FspPacket.TransmissionMode mode = switch (td.getTransmissionMode())
        {
        case fspTM_expedited -> FspPacket.TransmissionMode.EXPEDITED;
        case fspTM_sequenceControlledUnblock -> FspPacket.TransmissionMode.SEQUENCE_CONTROLLED_UNBLOCK;
        default -> FspPacket.TransmissionMode.SEQUENCE_CONTROLLED;
        };
        Set<FspPacket.Notification> notifications = EnumSet.noneOf(FspPacket.Notification.class);
        if (td.getProcessingStartedNotification() == SLE_SlduStatusNotification.sleSN_produceNotification)
        {
            notifications.add(FspPacket.Notification.PROCESSING_STARTED);
        }
        if (td.getRadiatedNotification() == SLE_SlduStatusNotification.sleSN_produceNotification)
        {
            notifications.add(FspPacket.Notification.RADIATED);
        }
        if (td.getAcknowledgedNotification() == SLE_SlduStatusNotification.sleSN_produceNotification)
        {
            notifications.add(FspPacket.Notification.ACKNOWLEDGED);
        }
        @Nullable Instant earliest = instant(td.getEarliestProdTime());
        @Nullable Instant latest = instant(td.getLatestProdTime());
        return new FspPacket(data, mode, td.getMapIdUsed() ? OptionalInt.of((int) td.getMapId()) : OptionalInt.empty(),
                             td.getBlocking() == SLE_YesNo.sleYN_Yes, earliest, latest,
                             Duration.ofNanos(Math.multiplyExact(td.getDelayTime(), 1_000L)), notifications);
    }

    private static FspDirective directive(IFSP_InvokeDirective op)
    {
        return switch (op.getDirective())
        {
        case fspDV_initiateADwithoutCLCW -> new FspDirective.InitiateAdWithoutClcw();
        case fspDV_initiateADwithCLCW -> new FspDirective.InitiateAdWithClcw();
        case fspDV_initiateADwithUnlock -> new FspDirective.InitiateAdWithUnlock();
        case fspDV_initiateADwithSetVR -> new FspDirective.InitiateAdWithSetVr(Math.toIntExact(op.getVR()));
        case fspDV_terminateAD -> new FspDirective.TerminateAd();
        case fspDV_resumeAD -> new FspDirective.ResumeAd();
        case fspDV_setVS -> new FspDirective.SetVs(Math.toIntExact(op.getVS()));
        case fspDV_setFopSlidingWindow -> new FspDirective.SetFopSlidingWindow(
                Math.toIntExact(op.getFopSlidingWindowWidth()));
        case fspDV_setT1Initial -> new FspDirective.SetT1Initial(Duration.ofNanos(Math.multiplyExact(op.getTimerInitial(),
                                                                                             1_000L)));
        case fspDV_setTransmissionLimit -> new FspDirective.SetTransmissionLimit(
                Math.toIntExact(op.getTransmissionLimit()));
        case fspDV_setTimeoutType -> new FspDirective.SetTimeoutType(
                op.getTimeoutType() == FSP_DirectiveTimeoutType.fspDTT_suspendAD ? FspDirective.TimeoutType.SUSPEND_AD
                        : FspDirective.TimeoutType.TERMINATE_AD);
        case fspDV_abortVC -> new FspDirective.AbortVc();
        case fspDV_modifyMapMuxControl -> new FspDirective.ModifyMapMuxControl(op.getPriority() != null
                ? new MuxControl.AbsolutePriority(java.util.Arrays.stream(op.getPriority())
                        .map(p -> new MuxControl.Priority(p.getMapOrVc(), p.getPriority())).toList())
                : new MuxControl.PollingVector(java.util.Arrays.stream(op.getPollingVector())
                        .mapToObj(c -> Math.toIntExact(c)).toList()));
        default -> throw new IllegalArgumentException("directive " + op.getDirective());
        };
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

    private static void setMapMux(IFSP_FOPMonitor fop, MuxControl control)
    {
        fop.setMapMuxScheme(scheme(control));
        switch (control)
        {
        case MuxControl.AbsolutePriority p -> fop.setMapPriorityList(priorities(p));
        case MuxControl.PollingVector v -> fop.setMapPollingVector(vector(v));
        case MuxControl.Fifo f -> {
            // nothing more to set
        }
        }
    }

    private static FSP_MuxScheme scheme(MuxControl control)
    {
        return switch (control)
        {
        case MuxControl.Fifo f -> FSP_MuxScheme.fspMS_fifo;
        case MuxControl.AbsolutePriority p -> FSP_MuxScheme.fspMS_absolutePriority;
        case MuxControl.PollingVector v -> FSP_MuxScheme.fspMS_pollingVector;
        };
    }

    private static FSP_AbsolutePriority[] priorities(MuxControl.AbsolutePriority p)
    {
        return p.priorities().stream().map(x -> new FSP_AbsolutePriority(x.channel(), x.priority()))
                .toArray(FSP_AbsolutePriority[]::new);
    }

    private static long[] vector(MuxControl.PollingVector v)
    {
        return v.channels().stream().mapToLong(Integer::longValue).toArray();
    }

    private static SLE_YesNo yesNo(boolean b)
    {
        return b ? SLE_YesNo.sleYN_Yes : SLE_YesNo.sleYN_No;
    }

    private static FSP_TransmissionMode mode(FspPacket.TransmissionMode mode)
    {
        // the API counts AD and BD packets by this mode and knows no 'unblock' there
        return mode == FspPacket.TransmissionMode.EXPEDITED ? FSP_TransmissionMode.fspTM_expedited
                : FSP_TransmissionMode.fspTM_sequenceControlled;
    }

    private static FSP_TimeoutType timeoutType(FspDirective.TimeoutType type)
    {
        return type == FspDirective.TimeoutType.SUSPEND_AD ? FSP_TimeoutType.fspTT_suspendAD
                : FSP_TimeoutType.fspTT_generateAlert;
    }

    private static FSP_FopState apiFopState(FspParameter.FopState state)
    {
        return switch (state)
        {
        case ACTIVE -> FSP_FopState.fspFS_active;
        case RETRANSMIT_WITHOUT_WAIT -> FSP_FopState.fspFS_retransmitWithoutWait;
        case RETRANSMIT_WITH_WAIT -> FSP_FopState.fspFS_retransmitWithWait;
        case INITIALISING_WITHOUT_BC_FRAME -> FSP_FopState.fspFS_initialisingWithoutBCFrame;
        case INITIALISING_WITH_BC_FRAME -> FSP_FopState.fspFS_initialisingWithBCFrame;
        case INITIAL -> FSP_FopState.fspFS_initial;
        };
    }

    private static FSP_ProductionStatus production(FspEvent.ProductionStatus s)
    {
        return switch (s)
        {
        case CONFIGURED -> FSP_ProductionStatus.fspPS_configured;
        case OPERATIONAL_BD -> FSP_ProductionStatus.fspPS_operationalBd;
        case OPERATIONAL_AD_AND_BD -> FSP_ProductionStatus.fspPS_operationalAdAndBd;
        case OPERATIONAL_AD_SUSPENDED -> FSP_ProductionStatus.fspPS_operationalAdSuspended;
        case INTERRUPTED -> FSP_ProductionStatus.fspPS_interrupted;
        case HALTED -> FSP_ProductionStatus.fspPS_halted;
        };
    }

    private static FSP_FopAlert fopAlert(FspEvent.FopAlert a)
    {
        return switch (a)
        {
        case NO_ALERT -> FSP_FopAlert.fspFA_noAlert;
        case LIMIT -> FSP_FopAlert.fspFA_limit;
        case LOCKOUT_DETECTED -> FSP_FopAlert.fspFA_lockOutDetected;
        case SYNCH -> FSP_FopAlert.fspFA_synch;
        case INVALID_NR -> FSP_FopAlert.fspFA_invalidNR;
        case CLCW -> FSP_FopAlert.fspFA_Clcw;
        case LOWER_LAYER_OUT_OF_SYNC -> FSP_FopAlert.fspFA_lowerLayerOutOfSync;
        case TERMINATE_AD -> FSP_FopAlert.fspFA_terminateAD;
        };
    }
}
