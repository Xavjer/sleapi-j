package esa.sle.client;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Function;

import ccsds.sle.api.isle.exception.HRESULT;
import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.iapl.ISLE_ServiceInform;
import ccsds.sle.api.isle.iop.ISLE_Bind;
import ccsds.sle.api.isle.iop.ISLE_ConfirmedOperation;
import ccsds.sle.api.isle.iop.ISLE_Operation;
import ccsds.sle.api.isle.iop.ISLE_PeerAbort;
import ccsds.sle.api.isle.iop.ISLE_ScheduleStatusReport;
import ccsds.sle.api.isle.iop.ISLE_Unbind;
import ccsds.sle.api.isle.iscm.IUnknown;
import ccsds.sle.api.isle.ise.ISLE_SIAdmin;
import ccsds.sle.api.isle.ise.ISLE_SIOpFactory;
import ccsds.sle.api.isle.ise.ISLE_ServiceInitiate;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.it.SLE_DiagnosticType;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isle.it.SLE_PeerAbortDiagnostic;
import ccsds.sle.api.isle.it.SLE_ReportRequestType;
import ccsds.sle.api.isle.it.SLE_Result;
import ccsds.sle.api.isle.it.SLE_UnbindReason;
import ccsds.sle.api.isle.iutl.ISLE_SII;
import ccsds.sle.api.isle.iutl.ISLE_UtilFactory;

import org.jspecify.annotations.Nullable;

/**
 * A service instance of the user side: the operations and events every service has. Operations
 * return futures that complete with the provider's positive return and fail with
 * {@link SleException} on a rejection or when the association ends first.
 * <p>
 * Threads: listeners are called on the API's receiving thread, in the order the provider sent;
 * a listener that blocks holds up the delivery of everything after it. Futures complete on that
 * thread too, so dependent actions should use the {@code ...Async} methods of
 * {@link CompletableFuture} if they block.
 */
public abstract sealed class SleServiceInstance implements AutoCloseable permits ReturnUser, CltuUser, FspUser
{
    private static final Logger LOG = System.getLogger("esa.sle.client");

    private final SleUser owner;

    private final InstanceConfig config;

    private final ISLE_SIAdmin admin;

    private final ISLE_ServiceInitiate initiate;

    private final ISLE_SIOpFactory ops;

    private final Object sequence = new Object();

    /** Guarded by {@link #sequence}. Counting restarts at 1 with every association. */
    private long nextSequenceCount = 1;

    private final List<Pending<?>> pending = new CopyOnWriteArrayList<>();

    private volatile Consumer<? super AssociationEvent> associationListener = event -> {
    };

    private record Pending<T extends ISLE_ConfirmedOperation>(T invoked, Class<T> type, CompletableFuture<T> future)
    {
        boolean answeredBy(ISLE_ConfirmedOperation ret)
        {
            if (ret.getOperationType() != this.invoked.getOperationType())
            {
                return false;
            }
            SLE_OpType type = ret.getOperationType();
            return type == SLE_OpType.sleOT_bind || type == SLE_OpType.sleOT_unbind
                   || ret.getInvokeId() == this.invoked.getInvokeId();
        }

        void complete(ISLE_ConfirmedOperation ret, Function<ISLE_ConfirmedOperation, Diagnosis> diagnosis)
        {
            if (ret.getResult() == SLE_Result.sleRES_positive)
            {
                T typed = ret.queryInterface(this.type);
                this.future.complete(typed != null ? typed : this.invoked);
            }
            else
            {
                Diagnosis why = diagnosis.apply(ret);
                this.future.completeExceptionally(new SleException(ret.getOperationType().toString(), why.text(),
                                                                   why.rejection()));
            }
        }
    }

    /** USLP channels exist from version 6 on (P8.1); refused here, with the reason, before the API does. */
    void requireVersionFor(Gvcid gvcid)
    {
        if (gvcid.isUslp() && this.config.version() < 6)
        {
            throw new IllegalArgumentException(gvcid + " is a USLP channel, which needs version 6; " + this.config.sii()
                                               + " is version " + this.config.version());
        }
    }

    /**
     * Creates the service instance in the API and configures it; on failure it is released again.
     * The user side has nothing service specific to configure.
     */
    SleServiceInstance(SleUser owner, SLE_ApplicationIdentifier service, InstanceConfig config)
    {
        this.owner = owner;
        this.config = config;
        this.admin = owner.createServiceInstance(service, config.version(), this.inform);
        this.initiate = this.admin.queryInterface(ISLE_ServiceInitiate.class);
        this.ops = this.admin.queryInterface(ISLE_SIOpFactory.class);
        try
        {
            ISLE_SII id = util().createSII(ISLE_SII.class);
            id.setAsciiForm(config.sii());
            this.admin.setServiceInstanceId(id);
            this.admin.setPeerIdentifier(config.peer());
            this.admin.setResponderPortIdentifier(config.responderPort());
            this.admin.setReturnTimeout(Math.toIntExact(Math.max(1, config.returnTimeout().toSeconds())));
            this.admin.setProvisionPeriod(CdsTimes.toTime(util(), config.provisionStart()),
                                          CdsTimes.toTime(util(), config.provisionStop()));
            this.admin.configCompleted();
        }
        catch (SleApiException | RuntimeException e)
        {
            this.owner.release(this, this.admin);
            throw failure("configuration of " + config.sii(), e);
        }
    }

    /** The configuration, with the peer and responder port resolved. */
    public InstanceConfig config()
    {
        return this.config;
    }

    /** What the API calls back; kept apart so the public type does not expose the interface. */
    final ISLE_ServiceInform inform = new ISLE_ServiceInform()
    {
        @Override
        public void informOpInvoke(ISLE_Operation op, long seqCount)
        {
            guarded(op, () -> onInvoke(op));
        }

        @Override
        public void informOpReturn(ISLE_ConfirmedOperation op, long seqCount)
        {
            guarded(op, () -> onReturn(op));
        }

        @Override
        public void resumeDataTransfer()
        {
            // a user side has no data transfer to resume
        }

        @Override
        public void provisionPeriodEnds()
        {
            deliver(SleServiceInstance.this.associationListener, new AssociationEvent.ProvisionPeriodEnded());
        }

        @Override
        public void protocolAbort(byte[] diagnostic)
        {
            String text = diagnostic == null ? "unknown" : java.util.HexFormat.of().formatHex(diagnostic);
            associationEnded("PROTOCOL-ABORT", text);
            deliver(SleServiceInstance.this.associationListener, new AssociationEvent.ProtocolAborted(text));
        }

        @SuppressWarnings("unchecked")
        @Override
        public <T extends IUnknown> @Nullable T queryInterface(Class<T> iid)
        {
            return iid == ISLE_ServiceInform.class || iid == IUnknown.class ? (T) this : null;
        }
    };

    // ---------------------------------------------------------------- operations

    /** BIND; completes when the provider accepted it. */
    public CompletableFuture<Void> bind()
    {
        return invoke(ISLE_Bind.class, SLE_OpType.sleOT_bind, op -> {
        }).thenApply(ret -> null);
    }

    /** UNBIND with reason {@link UnbindReason#END}: the service instance cannot be bound again. */
    public CompletableFuture<Void> unbind()
    {
        return unbind(UnbindReason.END);
    }

    public CompletableFuture<Void> unbind(UnbindReason reason)
    {
        SLE_UnbindReason apiReason = switch (reason)
        {
        case END -> SLE_UnbindReason.sleUBR_end;
        case SUSPEND -> SLE_UnbindReason.sleUBR_suspend;
        case VERSION_NOT_SUPPORTED -> SLE_UnbindReason.sleUBR_versionNotSupported;
        case OTHER -> SLE_UnbindReason.sleUBR_otherReason;
        };
        return invoke(ISLE_Unbind.class, SLE_OpType.sleOT_unbind, op -> op.setUnbindReason(apiReason))
                .thenApply(ret -> null);
    }

    /** One STATUS-REPORT now. */
    public CompletableFuture<Void> statusReportNow()
    {
        return scheduleStatusReport(SLE_ReportRequestType.sleRRT_immediately, 0);
    }

    /** STATUS-REPORTs every {@code cycle}, until {@link #stopStatusReports()}. */
    public CompletableFuture<Void> statusReportsEvery(Duration cycle)
    {
        return scheduleStatusReport(SLE_ReportRequestType.sleRRT_periodically, Math.toIntExact(cycle.toSeconds()));
    }

    public CompletableFuture<Void> stopStatusReports()
    {
        return scheduleStatusReport(SLE_ReportRequestType.sleRRT_stop, 0);
    }

    private CompletableFuture<Void> scheduleStatusReport(SLE_ReportRequestType type, int cycle)
    {
        return invoke(ISLE_ScheduleStatusReport.class, SLE_OpType.sleOT_scheduleStatusReport, op -> {
            op.setReportRequestType(type);
            if (type == SLE_ReportRequestType.sleRRT_periodically)
            {
                op.setReportingCycle(cycle);
            }
        }).thenApply(ret -> null);
    }

    /** PEER-ABORT; the association ends at once, pending operations fail. */
    public void abort()
    {
        if (state() == InstanceState.UNBOUND)
        {
            return;
        }
        try
        {
            ISLE_PeerAbort op = this.ops.createOperation(ISLE_PeerAbort.class, SLE_OpType.sleOT_peerAbort);
            op.setPeerAbortDiagnostic(SLE_PeerAbortDiagnostic.slePAD_operationalRequirement);
            send(op);
        }
        catch (SleApiException e)
        {
            // the association is gone already
        }
        associationEnded("PEER-ABORT", "aborted by this application");
    }

    public InstanceState state()
    {
        return state(this.initiate.getSIState());
    }

    static InstanceState state(ccsds.sle.api.isle.it.SLE_SIState state)
    {
        return switch (state)
        {
        case sleSIS_bindPending -> InstanceState.BIND_PENDING;
        case sleSIS_bound -> InstanceState.BOUND;
        case sleSIS_unbindPending -> InstanceState.UNBIND_PENDING;
        case sleSIS_startPending -> InstanceState.START_PENDING;
        case sleSIS_active -> InstanceState.ACTIVE;
        case sleSIS_stopPending -> InstanceState.STOP_PENDING;
        default -> InstanceState.UNBOUND;
        };
    }

    /** Association events: aborts, protocol aborts, end of the provision period. */
    public void onAssociationEvent(Consumer<? super AssociationEvent> listener)
    {
        this.associationListener = Objects.requireNonNull(listener);
    }

    /**
     * The API interfaces of this service instance ({@code ISLE_SIAdmin}, {@code ISLE_ServiceInitiate},
     * the service specific {@code ..._SIAdmin} and so on), for what this class does not cover.
     */
    public <T extends IUnknown> T unwrap(Class<T> iid)
    {
        T found = this.admin.queryInterface(iid);
        if (found == null)
        {
            throw new IllegalArgumentException(iid.getName() + " not available");
        }
        return found;
    }

    /** Aborts the association if there is one and releases the service instance. */
    @Override
    public void close()
    {
        abort();
        this.owner.release(this, this.admin);
    }

    // ---------------------------------------------------------------- for the services

    final ISLE_UtilFactory util()
    {
        return this.owner.util();
    }

    /** Creates, sets up and invokes a confirmed operation. */
    final <T extends ISLE_ConfirmedOperation> CompletableFuture<T> invoke(Class<T> type, SLE_OpType opType,
                                                                       SetUp<T> setUp)
    {
        T op;
        try
        {
            op = this.ops.createOperation(type, opType);
            setUp.apply(op);
        }
        catch (SleApiException | RuntimeException e)
        {
            return CompletableFuture.failedFuture(failure(opType.toString(), e));
        }
        Pending<T> entry = new Pending<>(op, type, new CompletableFuture<>());
        // registered before the invocation leaves: the return can arrive before send() comes back
        this.pending.add(entry);
        try
        {
            send(op);
        }
        catch (SleApiException e)
        {
            this.pending.remove(entry);
            if (opType == SLE_OpType.sleOT_bind)
            {
                // the API resets its sequence check after a failed BIND
                restartCounting();
            }
            entry.future().completeExceptionally(failure(opType.toString(), e));
        }
        return entry.future();
    }

    @FunctionalInterface
    interface SetUp<T>
    {
        void apply(T op) throws SleApiException;
    }

    private void send(ISLE_Operation op) throws SleApiException
    {
        synchronized (this.sequence)
        {
            try
            {
                this.initiate.initiateOpInvoke(op, this.nextSequenceCount);
            }
            catch (SleApiException e)
            {
                if (countUsed(e.getHResult()))
                {
                    this.nextSequenceCount++;
                }
                throw e;
            }
            this.nextSequenceCount++;
        }
    }

    /**
     * Whether the API used the sequence count of a failed call: its sequencer rejects with these
     * codes before taking the count; every later failure leaves the count used.
     */
    static boolean countUsed(HRESULT rc)
    {
        return rc != HRESULT.SLE_E_SEQUENCE && rc != HRESULT.SLE_E_ABORTED && rc != HRESULT.SLE_E_UNBINDING;
    }

    private void restartCounting()
    {
        synchronized (this.sequence)
        {
            this.nextSequenceCount = 1;
        }
    }

    private static SleException failure(String operation, Exception e)
    {
        String reason = e instanceof SleApiException sle ? describe(sle.getHResult()) : e.toString();
        return new SleException(operation, reason, e);
    }

    private static String describe(HRESULT result)
    {
        return switch (result)
        {
        case SLE_E_STATE -> "not allowed in the current state of the service instance";
        case SLE_E_SEQUENCE -> "out of sequence";
        default -> result.toString();
        };
    }

    private void onReturn(ISLE_ConfirmedOperation ret)
    {
        // the API starts counting again after any UNBIND return and after a rejected BIND
        if (ret.getOperationType() == SLE_OpType.sleOT_unbind
            || (ret.getOperationType() == SLE_OpType.sleOT_bind && ret.getResult() != SLE_Result.sleRES_positive))
        {
            restartCounting();
        }
        returned(ret);
        for (Pending<?> entry : this.pending)
        {
            if (entry.answeredBy(ret))
            {
                this.pending.remove(entry);
                entry.complete(ret, this::diagnosis);
                return;
            }
        }
    }

    private void onInvoke(ISLE_Operation op)
    {
        if (op.getOperationType() == SLE_OpType.sleOT_peerAbort)
        {
            ISLE_PeerAbort abort = op.queryInterface(ISLE_PeerAbort.class);
            String originator = abort == null ? "peer" : String.valueOf(abort.getAbortOriginator());
            String diagnostic = abort == null ? "unknown" : String.valueOf(abort.getPeerAbortDiagnostic());
            associationEnded("PEER-ABORT", originator + ", " + diagnostic);
            deliver(this.associationListener, new AssociationEvent.Aborted(originator, diagnostic));
            return;
        }
        onServiceInvoke(op);
    }

    /** The association is gone: pending operations fail, counting restarts. */
    private void associationEnded(String how, String detail)
    {
        restartCounting();
        List<Pending<?>> ended = List.copyOf(this.pending);
        this.pending.removeAll(ended);
        for (Pending<?> entry : ended)
        {
            entry.future().completeExceptionally(new SleException(entry.invoked().getOperationType().toString(),
                                                                  how + " (" + detail + ")"));
        }
    }

    /**
     * Runs the handling of what the API delivers. Nothing may escape into the API's receiving
     * thread: before F32 an exception there left the service instance locked for good.
     */
    static void guarded(ISLE_Operation op, Runnable handling)
    {
        try
        {
            handling.run();
        }
        catch (RuntimeException | AssertionError e)
        {
            // AssertionError: the core checks its arguments with assert (CI runs with -ea)
            LOG.log(Level.WARNING, "handling " + op.getOperationType() + " failed", e);
        }
    }

    /**
     * Calls an application listener. What it throws is logged and dropped: it must not reach the
     * API's receiving thread.
     */
    static <T> void deliver(Consumer<? super T> listener, T value)
    {
        try
        {
            listener.accept(value);
        }
        catch (RuntimeException e)
        {
            LOG.log(Level.WARNING, "listener failed on " + value, e);
        }
    }

    /** Every return, before its future completes: for services that track identifiers. */
    void returned(ISLE_ConfirmedOperation ret)
    {
        // nothing by default
    }

    /** Invocations of the provider other than PEER-ABORT: data, notifications, status reports. */
    abstract void onServiceInvoke(ISLE_Operation op);

    /** The diagnostic of a negative return, service specific ones included. */
    Diagnosis diagnosis(ISLE_ConfirmedOperation ret)
    {
        if (ret.getDiagnosticType() == SLE_DiagnosticType.sleDT_commonDiagnostics)
        {
            return Diagnosis.common(ret.getDiagnostics());
        }
        if (ret.getOperationType() == SLE_OpType.sleOT_bind)
        {
            ISLE_Bind bind = ret.queryInterface(ISLE_Bind.class);
            return bind == null ? Diagnosis.REJECTED : Diagnosis.bind(bind.getBindDiagnostic());
        }
        if (ret.getOperationType() == SLE_OpType.sleOT_scheduleStatusReport)
        {
            ISLE_ScheduleStatusReport ssr = ret.queryInterface(ISLE_ScheduleStatusReport.class);
            return ssr == null ? Diagnosis.REJECTED : Diagnosis.statusReport(ssr.getSSRDiagnostic());
        }
        return Diagnosis.REJECTED;
    }
}
