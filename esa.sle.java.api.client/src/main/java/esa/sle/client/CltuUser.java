package esa.sle.client;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.iop.ISLE_ConfirmedOperation;
import ccsds.sle.api.isle.iop.ISLE_Operation;
import ccsds.sle.api.isle.iop.ISLE_Stop;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.it.SLE_DiagnosticType;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isle.it.SLE_Result;
import ccsds.sle.api.isle.it.SLE_SlduStatusNotification;
import ccsds.sle.api.isle.iutl.ISLE_Time;
import ccsds.sle.api.isrv.icltu.ICLTU_AsyncNotify;
import ccsds.sle.api.isrv.icltu.ICLTU_GetParameter;
import ccsds.sle.api.isrv.icltu.ICLTU_Start;
import ccsds.sle.api.isrv.icltu.ICLTU_StatusReport;
import ccsds.sle.api.isrv.icltu.ICLTU_ThrowEvent;
import ccsds.sle.api.isrv.icltu.ICLTU_TransferData;
import ccsds.sle.api.isrv.icltu.types.CLTU_ChannelType;
import ccsds.sle.api.isrv.icltu.types.CLTU_GvcId;
import ccsds.sle.api.isrv.icltu.types.CLTU_ProductionStatus;
import ccsds.sle.api.isrv.icltu.types.CLTU_Status;
import ccsds.sle.api.isrv.icltu.types.CLTU_UplinkStatus;

import org.jspecify.annotations.Nullable;

/**
 * Forward CLTU, user side (CCSDS 912.1): BIND, START, CLTUs with their radiation reported as
 * {@link CltuEvent}s, THROW-EVENT, STOP, UNBIND. Created by {@link SleUser#cltu(InstanceConfig)}.
 * <p>
 * The client numbers CLTUs and thrown events itself, in the order of the calls; calls from
 * several threads are serialised. When the provider rejects one, numbering continues from the
 * identification it expects, so later CLTUs already on their way are rejected too ('out of
 * sequence') and can be sent again.
 */
public final class CltuUser extends SleServiceInstance
{
    private final Object numbering = new Object();

    /** Guarded by {@link #numbering}. */
    private long nextCltuId;

    /** Guarded by {@link #numbering}. */
    private long nextEventInvocationId;

    private volatile Consumer<? super CltuEvent> eventListener = event -> {
    };

    CltuUser(SleUser owner, InstanceConfig config)
    {
        super(owner, SLE_ApplicationIdentifier.sleAI_fwdCltu, config);
    }

    /** Receives notifications and status reports on the API's receiving thread, in order. */
    public void onEvent(Consumer<? super CltuEvent> listener)
    {
        this.eventListener = Objects.requireNonNull(listener);
    }

    /** START, with the next CLTU identification of this client (0 at first) as the first one. */
    public CompletableFuture<Void> start()
    {
        synchronized (this.numbering)
        {
            return start(this.nextCltuId);
        }
    }

    /** START with the given first CLTU identification. */
    public CompletableFuture<Void> start(long firstCltuId)
    {
        synchronized (this.numbering)
        {
            this.nextCltuId = firstCltuId;
            return invoke(ICLTU_Start.class, SLE_OpType.sleOT_start, op -> op.setFirstCltuId(firstCltuId))
                    .thenApply(ret -> null);
        }
    }

    public CompletableFuture<Void> stop()
    {
        return invoke(ISLE_Stop.class, SLE_OpType.sleOT_stop, op -> {
        }).thenApply(ret -> null);
    }

    /** TRANSFER-DATA of a CLTU to radiate as soon as possible, with radiation notification. */
    public CompletableFuture<CltuReceipt> transferData(byte[] cltu)
    {
        return transferData(Cltu.of(cltu));
    }

    /** TRANSFER-DATA; completes when the provider has accepted the CLTU, not when it is radiated. */
    public CompletableFuture<CltuReceipt> transferData(Cltu cltu)
    {
        synchronized (this.numbering)
        {
            long id = this.nextCltuId++;
            return invoke(ICLTU_TransferData.class, SLE_OpType.sleOT_transferData, op -> {
                op.setCltuId(id);
                if (cltu.earliestRadiation() != null)
                {
                    op.setEarliestRadTime(CdsTimes.toTime(util(), cltu.earliestRadiation()));
                }
                if (cltu.latestRadiation() != null)
                {
                    op.setLatestRadTime(CdsTimes.toTime(util(), cltu.latestRadiation()));
                }
                op.setDelayTime(micros(cltu.delay()));
                op.setRadiationNotification(cltu.notifyRadiation() ? SLE_SlduStatusNotification.sleSN_produceNotification
                        : SLE_SlduStatusNotification.sleSN_doNotProduceNotification);
                op.setData(cltu.data());
            }).thenApply(ret -> new CltuReceipt(id, ret.getCltuBufferAvailable()));
        }
    }

    /**
     * THROW-EVENT: asks the provider to run the actions it defines for {@code eventId} (a mission
     * agreement). Completes with the event invocation identification once accepted; the outcome
     * follows as {@link CltuEvent.ActionListCompleted} or a sibling with that identification.
     */
    public CompletableFuture<Long> throwEvent(int eventId, byte[] qualifier)
    {
        synchronized (this.numbering)
        {
            long id = this.nextEventInvocationId++;
            return invoke(ICLTU_ThrowEvent.class, SLE_OpType.sleOT_throwEvent, op -> {
                op.setEventInvocationId(id);
                op.setEventId(eventId);
                op.setEventQualifier(qualifier.clone());
            }).thenApply(ret -> id);
        }
    }

    public <T> CompletableFuture<T> getParameter(CltuParameter<T> parameter)
    {
        return invoke(ICLTU_GetParameter.class, SLE_OpType.sleOT_getParameter,
                      op -> op.setRequestedParameter(parameter.name)).thenApply(parameter.value);
    }

    @Override
    void returned(ISLE_ConfirmedOperation ret)
    {
        if (ret.getResult() != SLE_Result.sleRES_negative)
        {
            return;
        }
        // numbering continues where the provider expects it
        ICLTU_TransferData td = ret.queryInterface(ICLTU_TransferData.class);
        if (td != null)
        {
            synchronized (this.numbering)
            {
                this.nextCltuId = td.getExpectedCltuId();
            }
            return;
        }
        ICLTU_ThrowEvent te = ret.queryInterface(ICLTU_ThrowEvent.class);
        if (te != null)
        {
            synchronized (this.numbering)
            {
                this.nextEventInvocationId = te.getExpectedEventInvocationId();
            }
        }
    }

    @Override
    void onServiceInvoke(ISLE_Operation op)
    {
        switch (op.getOperationType())
        {
        case sleOT_asyncNotify -> deliver(this.eventListener, notification(op.queryInterface(ICLTU_AsyncNotify.class)));
        case sleOT_statusReport -> deliver(this.eventListener, statusReport(op.queryInterface(ICLTU_StatusReport.class)));
        default -> {
            // nothing else comes from a CLTU provider
        }
        }
    }

    @Override
    Diagnosis diagnosis(ISLE_ConfirmedOperation ret)
    {
        if (ret.getDiagnosticType() == SLE_DiagnosticType.sleDT_specificDiagnostics)
        {
            try
            {
                @Nullable Diagnosis specific = switch (ret.getOperationType())
                {
                case sleOT_start -> Diagnosis.cltuStart(ret.queryInterface(ICLTU_Start.class).getStartDiagnostic());
                case sleOT_transferData -> Diagnosis.cltuTransfer(ret.queryInterface(ICLTU_TransferData.class)
                        .getTransferDataDiagnostic());
                case sleOT_throwEvent -> Diagnosis.cltuThrowEvent(ret.queryInterface(ICLTU_ThrowEvent.class)
                        .getThrowEventDiagnostic());
                case sleOT_getParameter -> Diagnosis.cltuParameter(ret.queryInterface(ICLTU_GetParameter.class)
                        .getGetParameterDiagnostic());
                default -> null;
                };
                if (specific != null)
                {
                    return specific;
                }
            }
            catch (SleApiException e)
            {
                return Diagnosis.REJECTED;
            }
        }
        return super.diagnosis(ret);
    }

    // ---------------------------------------------------------------- conversions

    private static CltuEvent notification(ICLTU_AsyncNotify an)
    {
        return switch (an.getNotificationType())
        {
        case cltuNT_cltuRadiated -> new CltuEvent.Radiated(an.getCltuLastOk(), instant(an.getRadiationStartTime()),
                                                           instant(an.getRadiationStopTime()));
        case cltuNT_slduExpired -> new CltuEvent.Expired(an.getCltuLastProcessed());
        case cltuNT_productionInterrupted, cltuNT_productionHalted, cltuNT_productionOperational ->
            new CltuEvent.ProductionChanged(production(an.getProductionStatus()), uplink(an.getUplinkStatus()));
        case cltuNT_bufferEmpty -> new CltuEvent.BufferEmpty();
        case cltuNT_actionListCompleted -> new CltuEvent.ActionListCompleted(an.getEventThrownId());
        case cltuNT_actionListNotCompleted -> new CltuEvent.ActionListNotCompleted(an.getEventThrownId());
        case cltuNT_eventConditionEvFalse -> new CltuEvent.EventConditionFalse(an.getEventThrownId());
        default -> throw new IllegalStateException("notification " + an.getNotificationType());
        };
    }

    private static CltuEvent statusReport(ICLTU_StatusReport sr)
    {
        boolean processed = sr.getNumberOfCltusProcessed() > 0;
        boolean radiated = sr.getNumberOfCltusRadiated() > 0;
        return new CltuEvent.StatusReport(processed ? OptionalLong.of(sr.getCltuLastProcessed()) : OptionalLong.empty(),
                                          processed ? Optional.of(status(sr.getCltuStatus())) : Optional.empty(),
                                          radiated ? OptionalLong.of(sr.getCltuLastOk()) : OptionalLong.empty(),
                                          production(sr.getProductionStatus()), uplink(sr.getUplinkStatus()),
                                          sr.getNumberOfCltusReceived(), sr.getNumberOfCltusProcessed(),
                                          sr.getNumberOfCltusRadiated(), sr.getCltuBufferAvailable());
    }

    private static java.time.@Nullable Instant instant(@Nullable ISLE_Time time)
    {
        return CdsTimes.toInstantOrNull(time);
    }

    static CltuEvent.ProductionStatus production(CLTU_ProductionStatus s)
    {
        return switch (s)
        {
        case cltuPS_operational -> CltuEvent.ProductionStatus.OPERATIONAL;
        case cltuPS_configured -> CltuEvent.ProductionStatus.CONFIGURED;
        case cltuPS_interrupted -> CltuEvent.ProductionStatus.INTERRUPTED;
        default -> CltuEvent.ProductionStatus.HALTED;
        };
    }

    static CltuEvent.UplinkStatus uplink(CLTU_UplinkStatus s)
    {
        return switch (s)
        {
        case cltuUS_noRfAvailable -> CltuEvent.UplinkStatus.NO_RF_AVAILABLE;
        case cltuUS_noBitLock -> CltuEvent.UplinkStatus.NO_BIT_LOCK;
        case cltuUS_nominal -> CltuEvent.UplinkStatus.NOMINAL;
        default -> CltuEvent.UplinkStatus.NOT_AVAILABLE;
        };
    }

    private static CltuEvent.CltuStatus status(CLTU_Status s)
    {
        return switch (s)
        {
        case cltuST_radiationStarted -> CltuEvent.CltuStatus.RADIATION_STARTED;
        case cltuST_radiated -> CltuEvent.CltuStatus.RADIATED;
        case cltuST_expired -> CltuEvent.CltuStatus.EXPIRED;
        case cltuST_interrupted -> CltuEvent.CltuStatus.INTERRUPTED;
        default -> CltuEvent.CltuStatus.RADIATION_NOT_STARTED;
        };
    }

    static Gvcid gvcid(CLTU_GvcId id)
    {
        return id.getType() == CLTU_ChannelType.cltuCT_MasterChannel ? Gvcid.masterChannel(id.getScid(), id.getVersion())
                : Gvcid.virtualChannel(id.getScid(), id.getVersion(), id.getVcid());
    }

    static long micros(Duration d)
    {
        return Math.addExact(Math.multiplyExact(d.getSeconds(), 1_000_000L), d.getNano() / 1_000);
    }
}
