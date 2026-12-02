package esa.sle.client;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;

import ccsds.sle.api.isle.exception.HRESULT;
import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.iapl.ISLE_ServiceInform;
import ccsds.sle.api.isle.iop.ISLE_Bind;
import ccsds.sle.api.isle.iop.ISLE_ConfirmedOperation;
import ccsds.sle.api.isle.iop.ISLE_Operation;
import ccsds.sle.api.isle.iop.ISLE_PeerAbort;
import ccsds.sle.api.isle.iop.ISLE_Unbind;
import ccsds.sle.api.isle.iscm.IUnknown;
import ccsds.sle.api.isle.ise.ISLE_SIAdmin;
import ccsds.sle.api.isle.ise.ISLE_SIOpFactory;
import ccsds.sle.api.isle.ise.ISLE_ServiceInitiate;
import ccsds.sle.api.isle.it.SLE_AppRole;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.it.SLE_BindDiagnostic;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isle.it.SLE_PeerAbortDiagnostic;
import ccsds.sle.api.isle.iutl.ISLE_SII;
import ccsds.sle.api.isle.iutl.ISLE_UtilFactory;

import org.jspecify.annotations.Nullable;

/**
 * A service instance of the provider side: what every service has. The API checks a BIND
 * (identity, service instance, version, authentication) before the application sees it; the
 * application may still reject it with {@link #onBind}. UNBIND is always accepted. Handlers and
 * listeners run on the API's receiving thread, the return is sent when they return.
 */
public abstract sealed class ProviderInstance implements AutoCloseable permits ReturnProvider, CltuProvider, FspProvider
{
    private static final Logger LOG = System.getLogger("esa.sle.client");

    /** Longest duration the API's elapsed timers take ({@code EE_ElapsedTimer}). */
    private static final long MAX_TIMER_SECONDS = 50_000_000;

    private final SleProvider owner;

    private final InstanceConfig config;

    private final ISLE_SIAdmin admin;

    private final ISLE_ServiceInitiate initiate;

    private final ISLE_SIOpFactory ops;

    private final Object sequence = new Object();

    /** Guarded by {@link #sequence}: counts invocations and returns towards the API, from 1 per association. */
    private long nextSequenceCount = 1;

    private volatile Function<? super BindRequest, Optional<BindRejection>> bindPolicy = request -> Optional.empty();

    private volatile Consumer<? super AssociationEvent> associationListener = event -> {
    };

    @FunctionalInterface
    interface SetUp
    {
        void apply(ISLE_SIAdmin admin) throws SleApiException;
    }

    ProviderInstance(SleProvider owner, SLE_ApplicationIdentifier service, InstanceConfig config, SetUp specific)
    {
        this.owner = owner;
        this.config = config;
        if (java.time.Duration.between(java.time.Instant.now(), config.provisionStop()).toSeconds() > MAX_TIMER_SECONDS)
        {
            throw new IllegalArgumentException("provision period of " + config.sii() + " ends after "
                                               + config.provisionStop() + ": the API times at most "
                                               + MAX_TIMER_SECONDS + " seconds ahead");
        }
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
            this.admin.setBindInitiative(SLE_AppRole.sleAR_user);
            this.admin.setReturnTimeout(Math.toIntExact(Math.max(1, config.returnTimeout().toSeconds())));
            this.admin.setProvisionPeriod(CdsTimes.toTime(util(), config.provisionStart()),
                                          CdsTimes.toTime(util(), config.provisionStop()));
            specific.apply(this.admin);
            this.admin.configCompleted();
        }
        catch (SleApiException | RuntimeException e)
        {
            owner.release(this, this.admin);
            throw new SleException("configuration of " + config.sii(),
                                   e instanceof SleApiException s ? s.getHResult().toString() : e.toString(), e);
        }
    }

    /** What the API calls back. */
    final ISLE_ServiceInform inform = new ISLE_ServiceInform()
    {
        @Override
        public void informOpInvoke(ISLE_Operation op, long seqCount)
        {
            SleServiceInstance.guarded(op, () -> onInvoke(op));
        }

        @Override
        public void informOpReturn(ISLE_ConfirmedOperation op, long seqCount)
        {
            // a provider invokes no confirmed operation
        }

        @Override
        public void resumeDataTransfer()
        {
            resumed();
        }

        @Override
        public void provisionPeriodEnds()
        {
            SleServiceInstance.deliver(ProviderInstance.this.associationListener, new AssociationEvent.ProvisionPeriodEnded());
        }

        @Override
        public void protocolAbort(byte[] diagnostic)
        {
            restartCounting();
            associationEnded();
            SleServiceInstance.deliver(ProviderInstance.this.associationListener, new AssociationEvent.ProtocolAborted(
                    diagnostic == null ? "unknown" : HexFormat.of().formatHex(diagnostic)));
        }

        @SuppressWarnings("unchecked")
        @Override
        public <T extends IUnknown> @Nullable T queryInterface(Class<T> iid)
        {
            return iid == ISLE_ServiceInform.class || iid == IUnknown.class ? (T) this : null;
        }
    };

    /** The configuration, with the peer and responder port resolved. */
    public InstanceConfig config()
    {
        return this.config;
    }

    public InstanceState state()
    {
        return SleServiceInstance.state(this.initiate.getSIState());
    }

    /** Decides on a BIND the API has accepted; empty accepts. Default: accept. */
    public void onBind(Function<? super BindRequest, Optional<BindRejection>> policy)
    {
        this.bindPolicy = Objects.requireNonNull(policy);
    }

    /** Bound, unbound, aborts, end of the provision period. */
    public void onAssociationEvent(Consumer<? super AssociationEvent> listener)
    {
        this.associationListener = Objects.requireNonNull(listener);
    }

    /** PEER-ABORT, if bound. */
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
            synchronized (this.sequence)
            {
                this.initiate.initiateOpInvoke(op, this.nextSequenceCount++);
                this.nextSequenceCount = 1;
            }
        }
        catch (SleApiException e)
        {
            // gone already
        }
        associationEnded();
    }

    /** The API interfaces of this service instance, for what this class does not cover. */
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

    final <T extends ISLE_Operation> T create(Class<T> type, SLE_OpType opType) throws SleApiException
    {
        return this.ops.createOperation(type, opType);
    }

    /**
     * Invokes an operation of the provider (data, notification). Success codes of the API
     * ({@code SLE_S_...}) come back as the result; failures as SleException.
     */
    final HRESULT invoke(ISLE_Operation op)
    {
        try
        {
            synchronized (this.sequence)
            {
                long count = this.nextSequenceCount++;
                try
                {
                    this.initiate.initiateOpInvoke(op, count);
                }
                catch (SleApiException e)
                {
                    if (!SleServiceInstance.countUsed(e.getHResult()))
                    {
                        this.nextSequenceCount = count;
                    }
                    throw e;
                }
            }
            return HRESULT.S_OK;
        }
        catch (SleApiException e)
        {
            if (isSuccess(e.getHResult()))
            {
                return e.getHResult();
            }
            throw new SleException(op.getOperationType().toString(), describe(e.getHResult()), e);
        }
    }

    /** Sends the return of an invocation of the user. */
    final void respond(ISLE_ConfirmedOperation op)
    {
        try
        {
            synchronized (this.sequence)
            {
                long count = this.nextSequenceCount++;
                try
                {
                    this.initiate.initiateOpReturn(op, count);
                }
                catch (SleApiException e)
                {
                    if (!SleServiceInstance.countUsed(e.getHResult()))
                    {
                        this.nextSequenceCount = count;
                    }
                    throw e;
                }
                SLE_OpType type = op.getOperationType();
                if (type == SLE_OpType.sleOT_unbind
                    || (type == SLE_OpType.sleOT_bind && op.getResult() != ccsds.sle.api.isle.it.SLE_Result.sleRES_positive))
                {
                    // the API starts counting again for the next association
                    this.nextSequenceCount = 1;
                }
            }
        }
        catch (SleApiException e)
        {
            LOG.log(Level.WARNING, "return of " + op.getOperationType() + " not sent: " + e.getHResult());
        }
    }

    /** Invocations of the user other than BIND, UNBIND and PEER-ABORT. */
    abstract void onServiceInvoke(ISLE_Operation op);

    /** The API can take data again (complete online and offline delivery). */
    void resumed()
    {
        // by default nothing waits
    }

    /** The association is gone (UNBIND, abort): wake up whatever waits for it. */
    void associationEnded()
    {
        // by default nothing waits
    }

    /** A call of the API's update interface. */
    @FunctionalInterface
    interface UpdateCall
    {
        void run() throws SleApiException;
    }

    /**
     * Calls the API's update interface. Success codes pass, and so does 'state': the API applies
     * an update while no user is bound and only has nobody to notify.
     */
    static void update(String what, UpdateCall call)
    {
        try
        {
            call.run();
        }
        catch (SleApiException e)
        {
            if (!isSuccess(e.getHResult()) && e.getHResult() != HRESULT.SLE_E_STATE)
            {
                throw new SleException(what, describe(e.getHResult()), e);
            }
        }
    }

    static boolean isSuccess(HRESULT rc)
    {
        return rc == HRESULT.S_OK || rc.name().startsWith("SLE_S_");
    }

    static String describe(HRESULT result)
    {
        return switch (result)
        {
        case SLE_E_STATE -> "not allowed in the current state of the service instance";
        case SLE_E_SEQUENCE -> "out of sequence";
        case SLE_E_INCONSISTENT -> "inconsistent with the production status";
        default -> result.toString();
        };
    }

    private void restartCounting()
    {
        synchronized (this.sequence)
        {
            this.nextSequenceCount = 1;
        }
    }

    private void onInvoke(ISLE_Operation op)
    {
        switch (op.getOperationType())
        {
        case sleOT_bind -> {
            ISLE_Bind bind = op.queryInterface(ISLE_Bind.class);
            BindRequest request = new BindRequest(bind.getInitiatorIdentifier(), bind.getVersionNumber());
            Optional<BindRejection> rejection;
            try
            {
                rejection = this.bindPolicy.apply(request);
            }
            catch (RuntimeException e)
            {
                LOG.log(Level.WARNING, "bind policy failed, rejecting " + request, e);
                rejection = Optional.of(BindRejection.OTHER_REASON);
            }
            if (rejection.isPresent())
            {
                bind.setBindDiagnostic(bindDiagnostic(rejection.get()));
                respond(bind);
            }
            else
            {
                bind.setPositiveResult();
                respond(bind);
                SleServiceInstance.deliver(this.associationListener, new AssociationEvent.Bound(request.initiator(),
                                                                                               request.version()));
            }
        }
        case sleOT_unbind -> {
            ISLE_Unbind unbind = op.queryInterface(ISLE_Unbind.class);
            UnbindReason reason = switch (unbind.getUnbindReason())
            {
            case sleUBR_end -> UnbindReason.END;
            case sleUBR_suspend -> UnbindReason.SUSPEND;
            case sleUBR_versionNotSupported -> UnbindReason.VERSION_NOT_SUPPORTED;
            default -> UnbindReason.OTHER;
            };
            unbind.setPositiveResult();
            respond(unbind);
            associationEnded();
            SleServiceInstance.deliver(this.associationListener, new AssociationEvent.Unbound(reason));
        }
        case sleOT_peerAbort -> {
            restartCounting();
            associationEnded();
            ISLE_PeerAbort abort = op.queryInterface(ISLE_PeerAbort.class);
            SleServiceInstance.deliver(this.associationListener, new AssociationEvent.Aborted(
                    String.valueOf(abort.getAbortOriginator()), String.valueOf(abort.getPeerAbortDiagnostic())));
        }
        default -> onServiceInvoke(op);
        }
    }

    private static SLE_BindDiagnostic bindDiagnostic(BindRejection rejection)
    {
        return switch (rejection)
        {
        case ACCESS_DENIED -> SLE_BindDiagnostic.sleBD_accessDenied;
        case SERVICE_TYPE_NOT_SUPPORTED -> SLE_BindDiagnostic.sleBD_serviceTypeNotSupported;
        case VERSION_NOT_SUPPORTED -> SLE_BindDiagnostic.sleBD_versionNotSupported;
        case NO_SUCH_SERVICE_INSTANCE -> SLE_BindDiagnostic.sleBD_noSuchServiceInstance;
        case ALREADY_BOUND -> SLE_BindDiagnostic.sleBD_alreadyBound;
        case NOT_ACCESSIBLE_TO_THIS_INITIATOR -> SLE_BindDiagnostic.sleBD_siNotAccessibleToThisInitiator;
        case INCONSISTENT_SERVICE_TYPE -> SLE_BindDiagnostic.sleBD_inconsistentServiceType;
        case INVALID_TIME -> SLE_BindDiagnostic.sleBD_invalidTime;
        case OUT_OF_SERVICE -> SLE_BindDiagnostic.sleBD_outOfService;
        case OTHER_REASON -> SLE_BindDiagnostic.sleBD_otherReason;
        };
    }
}
