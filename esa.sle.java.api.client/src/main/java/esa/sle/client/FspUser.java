package esa.sle.client;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import ccsds.sle.api.isle.iop.ISLE_ConfirmedOperation;
import ccsds.sle.api.isle.iop.ISLE_Operation;
import ccsds.sle.api.isle.iop.ISLE_Stop;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.it.SLE_DiagnosticType;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isle.it.SLE_Result;
import ccsds.sle.api.isle.it.SLE_SlduStatusNotification;
import ccsds.sle.api.isle.it.SLE_YesNo;
import ccsds.sle.api.isle.iutl.ISLE_Time;
import ccsds.sle.api.isrv.ifsp.IFSP_AsyncNotify;
import ccsds.sle.api.isrv.ifsp.IFSP_GetParameter;
import ccsds.sle.api.isrv.ifsp.IFSP_InvokeDirective;
import ccsds.sle.api.isrv.ifsp.IFSP_Start;
import ccsds.sle.api.isrv.ifsp.IFSP_StatusReport;
import ccsds.sle.api.isrv.ifsp.IFSP_ThrowEvent;
import ccsds.sle.api.isrv.ifsp.IFSP_TransferData;
import ccsds.sle.api.isrv.ifsp.types.FSP_AbsolutePriority;
import ccsds.sle.api.isrv.ifsp.types.FSP_DirectiveTimeoutType;
import ccsds.sle.api.isrv.ifsp.types.FSP_FopAlert;
import ccsds.sle.api.isrv.ifsp.types.FSP_PacketStatus;
import ccsds.sle.api.isrv.ifsp.types.FSP_ProductionStatus;
import ccsds.sle.api.isrv.ifsp.types.FSP_TransmissionMode;

import org.jspecify.annotations.Nullable;

/**
 * Forward Space Packet, user side (CCSDS 912.3): BIND, START, packets with their progress
 * reported as {@link FspEvent}s, COP-1 directives, THROW-EVENT, STOP, UNBIND. Created by
 * {@link SleUser#fsp(InstanceConfig)}.
 * <p>
 * The client numbers packets, directives and thrown events itself, in the order of the calls;
 * calls from several threads are serialised. When the provider rejects one, numbering continues
 * from the identification it expects.
 */
public final class FspUser extends SleServiceInstance
{
    private final Object numbering = new Object();

    /** Guarded by {@link #numbering}. */
    private long nextPacketId;

    /** Guarded by {@link #numbering}. */
    private long nextDirectiveId;

    /** Guarded by {@link #numbering}. */
    private long nextEventInvocationId;

    private volatile Consumer<? super FspEvent> eventListener = event -> {
    };

    FspUser(SleUser owner, InstanceConfig config)
    {
        super(owner, SLE_ApplicationIdentifier.sleAI_fwdTcSpacePkt, config);
    }

    /** Receives notifications and status reports on the API's receiving thread, in order. */
    public void onEvent(Consumer<? super FspEvent> listener)
    {
        this.eventListener = Objects.requireNonNull(listener);
    }

    /** START, with the next packet identification of this client (0 at first) as the first one. */
    public CompletableFuture<Void> start()
    {
        synchronized (this.numbering)
        {
            return start(this.nextPacketId);
        }
    }

    public CompletableFuture<Void> start(long firstPacketId)
    {
        synchronized (this.numbering)
        {
            this.nextPacketId = firstPacketId;
            return invoke(IFSP_Start.class, SLE_OpType.sleOT_start, op -> op.setFirstPacketId(firstPacketId))
                    .thenApply(ret -> null);
        }
    }

    public CompletableFuture<Void> stop()
    {
        return invoke(ISLE_Stop.class, SLE_OpType.sleOT_stop, op -> {
        }).thenApply(ret -> null);
    }

    /** TRANSFER-DATA of a sequence controlled packet, see {@link FspPacket#of(byte[])}. */
    public CompletableFuture<FspReceipt> transferData(byte[] packet)
    {
        return transferData(FspPacket.of(packet));
    }

    /** TRANSFER-DATA; completes when the provider has accepted the packet. */
    public CompletableFuture<FspReceipt> transferData(FspPacket packet)
    {
        synchronized (this.numbering)
        {
            long id = this.nextPacketId++;
            return invoke(IFSP_TransferData.class, SLE_OpType.sleOT_transferData, op -> {
                op.setPacketId(id);
                if (packet.earliestProduction() != null)
                {
                    op.setEarliestProdTime(CdsTimes.toTime(util(), packet.earliestProduction()));
                }
                if (packet.latestProduction() != null)
                {
                    op.setLatestProdTime(CdsTimes.toTime(util(), packet.latestProduction()));
                }
                op.setDelayTime(CltuUser.micros(packet.delay()));
                op.setTransmissionMode(switch (packet.mode())
                {
                case SEQUENCE_CONTROLLED -> FSP_TransmissionMode.fspTM_sequenceControlled;
                case EXPEDITED -> FSP_TransmissionMode.fspTM_expedited;
                case SEQUENCE_CONTROLLED_UNBLOCK -> FSP_TransmissionMode.fspTM_sequenceControlledUnblock;
                });
                packet.mapId().ifPresent(op::setMapId);
                op.setBlocking(packet.blocking() ? SLE_YesNo.sleYN_Yes : SLE_YesNo.sleYN_No);
                op.setProcessingStartedNotification(notification(packet, FspPacket.Notification.PROCESSING_STARTED));
                op.setRadiatedNotification(notification(packet, FspPacket.Notification.RADIATED));
                op.setAcknowledgedNotification(notification(packet, FspPacket.Notification.ACKNOWLEDGED));
                op.setData(packet.data());
            }).thenApply(ret -> new FspReceipt(id, ret.getPacketBufferAvailable()));
        }
    }

    /**
     * INVOKE-DIRECTIVE; completes with the directive identification once accepted. Whether the
     * FOP executed it follows as {@link FspEvent.DirectiveConfirmed} or
     * {@link FspEvent.DirectiveRejected}.
     */
    public CompletableFuture<Long> invokeDirective(FspDirective directive)
    {
        Objects.requireNonNull(directive, "directive");
        synchronized (this.numbering)
        {
            long id = this.nextDirectiveId++;
            return invoke(IFSP_InvokeDirective.class, SLE_OpType.sleOT_invokeDirective, op -> {
                op.setDirectiveId(id);
                switch (directive)
                {
                case FspDirective.InitiateAdWithoutClcw d -> op.setInitiateADwithoutCLCW();
                case FspDirective.InitiateAdWithClcw d -> op.setInitiateADwithCLCW();
                case FspDirective.InitiateAdWithUnlock d -> op.setInitiateADwithUnlock();
                case FspDirective.InitiateAdWithSetVr d -> op.setInitiateADwithSetVR(d.vr());
                case FspDirective.TerminateAd d -> op.setTerminateAD();
                case FspDirective.ResumeAd d -> op.setResumeAD();
                case FspDirective.SetVs d -> op.setVS(d.vs());
                case FspDirective.SetFopSlidingWindow d -> op.setFopSlidingWindow(d.width());
                case FspDirective.SetT1Initial d -> op.setTimerInitial(CltuUser.micros(d.timer()));
                case FspDirective.SetTransmissionLimit d -> op.setTransmissionLimit(d.limit());
                case FspDirective.SetTimeoutType d -> op.setTimeoutType(
                        d.type() == FspDirective.TimeoutType.TERMINATE_AD ? FSP_DirectiveTimeoutType.fspDTT_terminateAD
                                : FSP_DirectiveTimeoutType.fspDTT_suspendAD);
                case FspDirective.AbortVc d -> op.setAbortVC();
                case FspDirective.ModifyMapMuxControl d -> {
                    switch (d.control())
                    {
                    case MuxControl.AbsolutePriority p -> op.setModifyMapPriorityList(p.priorities().stream()
                            .map(x -> new FSP_AbsolutePriority(x.channel(), x.priority()))
                            .toArray(FSP_AbsolutePriority[]::new));
                    case MuxControl.PollingVector v -> op.setModifyMapPollingVector(v.channels().stream()
                            .mapToLong(Integer::longValue).toArray());
                    case MuxControl.Fifo f -> throw new IllegalArgumentException("FIFO cannot be set by directive");
                    }
                }
                }
            }).thenApply(ret -> id);
        }
    }

    /** THROW-EVENT, as for CLTU: see {@link CltuUser#throwEvent(int, byte[])}. */
    public CompletableFuture<Long> throwEvent(int eventId, byte[] qualifier)
    {
        synchronized (this.numbering)
        {
            long id = this.nextEventInvocationId++;
            return invoke(IFSP_ThrowEvent.class, SLE_OpType.sleOT_throwEvent, op -> {
                op.setEventInvocationId(id);
                op.setEventId(eventId);
                op.setEventQualifier(qualifier.clone());
            }).thenApply(ret -> id);
        }
    }

    public <T> CompletableFuture<T> getParameter(FspParameter<T> parameter)
    {
        return invoke(IFSP_GetParameter.class, SLE_OpType.sleOT_getParameter,
                      op -> op.setRequestedParameter(parameter.name)).thenApply(parameter.value);
    }

    @Override
    void returned(ISLE_ConfirmedOperation ret)
    {
        if (ret.getResult() != SLE_Result.sleRES_negative)
        {
            return;
        }
        synchronized (this.numbering)
        {
            switch (ret.getOperationType())
            {
            case sleOT_transferData -> this.nextPacketId = ret.queryInterface(IFSP_TransferData.class)
                    .getExpectedPacketId();
            case sleOT_invokeDirective -> this.nextDirectiveId = ret.queryInterface(IFSP_InvokeDirective.class)
                    .getExpectedDirectiveId();
            case sleOT_throwEvent -> this.nextEventInvocationId = ret.queryInterface(IFSP_ThrowEvent.class)
                    .getExpectedEventInvocationId();
            default -> {
                // nothing numbered
            }
            }
        }
    }

    @Override
    void onServiceInvoke(ISLE_Operation op)
    {
        switch (op.getOperationType())
        {
        case sleOT_asyncNotify -> deliver(this.eventListener, notification(op.queryInterface(IFSP_AsyncNotify.class)));
        case sleOT_statusReport -> deliver(this.eventListener, statusReport(op.queryInterface(IFSP_StatusReport.class)));
        default -> {
            // nothing else comes from an FSP provider
        }
        }
    }

    @Override
    Diagnosis diagnosis(ISLE_ConfirmedOperation ret)
    {
        if (ret.getDiagnosticType() == SLE_DiagnosticType.sleDT_specificDiagnostics)
        {
            @Nullable Diagnosis specific = switch (ret.getOperationType())
            {
            case sleOT_start -> Diagnosis.fspStart(ret.queryInterface(IFSP_Start.class).getStartDiagnostic());
            case sleOT_transferData -> Diagnosis.fspTransfer(ret.queryInterface(IFSP_TransferData.class)
                    .getTransferDataDiagnostic());
            case sleOT_invokeDirective -> Diagnosis.fspDirective(ret.queryInterface(IFSP_InvokeDirective.class)
                    .getInvokeDirectiveDiagnostic());
            case sleOT_throwEvent -> Diagnosis.fspThrowEvent(ret.queryInterface(IFSP_ThrowEvent.class)
                    .getThrowEventDiagnostic());
            case sleOT_getParameter -> Diagnosis.fspParameter(ret.queryInterface(IFSP_GetParameter.class)
                    .getGetParameterDiagnostic());
            default -> null;
            };
            if (specific != null)
            {
                return specific;
            }
        }
        return super.diagnosis(ret);
    }

    // ---------------------------------------------------------------- conversions

    private static SLE_SlduStatusNotification notification(FspPacket packet, FspPacket.Notification stage)
    {
        return packet.notifications().contains(stage) ? SLE_SlduStatusNotification.sleSN_produceNotification
                : SLE_SlduStatusNotification.sleSN_doNotProduceNotification;
    }

    private static FspEvent notification(IFSP_AsyncNotify an)
    {
        return switch (an.getNotificationType())
        {
        case fspNT_packetProcessingStarted -> new FspEvent.ProcessingStarted(an.getPacketLastProcessed(),
                                                                             instant(an.getProductionStartTime()));
        case fspNT_packetRadiated -> new FspEvent.Radiated(an.getPacketLastProcessed(),
                                                           instant(an.getProductionStartTime()));
        case fspNT_packetAcknowledged -> new FspEvent.Acknowledged(an.getPacketLastOk(),
                                                                   instant(an.getProductionStartTime()),
                                                                   instant(an.getProductionStopTime()));
        case fspNT_slduExpired -> new FspEvent.Expired(ids(an));
        case fspNT_packetTransmissionModeMismatch -> new FspEvent.TransmissionModeMismatch(ids(an));
        case fspNT_transmissionModeCapabilityChange -> new FspEvent.TransmissionModeCapabilityChanged(
                production(an.getProductionStatus()), fopAlert(an.getFopAlert()));
        case fspNT_bufferEmpty -> new FspEvent.BufferEmpty();
        case fspNT_noInvokeDirectiveCapabilityOnThisVc -> new FspEvent.DirectiveCapability(false);
        case fspNT_invokeDirectiveCapabilityOnThisVC -> new FspEvent.DirectiveCapability(true);
        case fspNT_positiveConfirmResponseToDirective -> new FspEvent.DirectiveConfirmed(an.getDirectiveExecutedId());
        case fspNT_negativeConfirmResponseToDirective -> new FspEvent.DirectiveRejected(an.getDirectiveExecutedId(),
                                                                                        fopAlert(an.getFopAlert()));
        case fspNT_vcAborted -> new FspEvent.VcAborted(ids(an));
        case fspNT_productionInterrupted, fspNT_productionHalted -> new FspEvent.ProductionChanged(
                production(an.getProductionStatus()), ids(an));
        case fspNT_productionOperational -> new FspEvent.ProductionChanged(production(an.getProductionStatus()),
                                                                           List.of());
        case fspNT_actionListCompleted -> new FspEvent.ActionListCompleted(an.getEventThrownId());
        case fspNT_actionListNotCompleted -> new FspEvent.ActionListNotCompleted(an.getEventThrownId());
        case fspNT_eventConditionEvFalse -> new FspEvent.EventConditionFalse(an.getEventThrownId());
        default -> throw new IllegalStateException("notification " + an.getNotificationType());
        };
    }

    private static List<Long> ids(IFSP_AsyncNotify an)
    {
        long[] ids = an.getPacketIdentificationList();
        return ids == null ? List.of() : Arrays.stream(ids).boxed().toList();
    }

    private static FspEvent statusReport(IFSP_StatusReport sr)
    {
        boolean processed = sr.getPacketsProcessed();
        boolean completed = sr.getPacketsCompleted();
        return new FspEvent.StatusReport(processed ? OptionalLong.of(sr.getPacketLastProcessed()) : OptionalLong.empty(),
                                         processed ? Optional.of(status(sr.getPacketStatus())) : Optional.empty(),
                                         completed ? OptionalLong.of(sr.getPacketLastOk()) : OptionalLong.empty(),
                                         production(sr.getProductionStatus()), sr.getNumberOfADPacketsReceived(),
                                         sr.getNumberOfBDPacketsReceived(), sr.getNumberOfADPacketsProcessed(),
                                         sr.getNumberOfBDPacketsProcessed(), sr.getNumberOfADPacketsRadiated(),
                                         sr.getNumberOfBDPacketsRadiated(), sr.getNumberOfPacketsAcknowledged(),
                                         sr.getPacketBufferAvailable());
    }

    private static java.time.@Nullable Instant instant(@Nullable ISLE_Time time)
    {
        return CdsTimes.toInstantOrNull(time);
    }

    static FspEvent.ProductionStatus production(FSP_ProductionStatus s)
    {
        return switch (s)
        {
        case fspPS_configured -> FspEvent.ProductionStatus.CONFIGURED;
        case fspPS_operationalBd -> FspEvent.ProductionStatus.OPERATIONAL_BD;
        case fspPS_operationalAdAndBd -> FspEvent.ProductionStatus.OPERATIONAL_AD_AND_BD;
        case fspPS_operationalAdSuspended -> FspEvent.ProductionStatus.OPERATIONAL_AD_SUSPENDED;
        case fspPS_interrupted -> FspEvent.ProductionStatus.INTERRUPTED;
        default -> FspEvent.ProductionStatus.HALTED;
        };
    }

    private static FspEvent.PacketStatus status(FSP_PacketStatus s)
    {
        return switch (s)
        {
        case fspST_acknowledged -> FspEvent.PacketStatus.ACKNOWLEDGED;
        case fspST_radiated -> FspEvent.PacketStatus.RADIATED;
        case fspST_productionStarted -> FspEvent.PacketStatus.PRODUCTION_STARTED;
        case fspST_expired -> FspEvent.PacketStatus.EXPIRED;
        case fspST_unsupportedTransmissionMode -> FspEvent.PacketStatus.UNSUPPORTED_TRANSMISSION_MODE;
        case fspST_interrupted -> FspEvent.PacketStatus.INTERRUPTED;
        default -> FspEvent.PacketStatus.PRODUCTION_NOT_STARTED;
        };
    }

    private static FspEvent.FopAlert fopAlert(FSP_FopAlert a)
    {
        return switch (a)
        {
        case fspFA_limit -> FspEvent.FopAlert.LIMIT;
        case fspFA_lockOutDetected -> FspEvent.FopAlert.LOCKOUT_DETECTED;
        case fspFA_synch -> FspEvent.FopAlert.SYNCH;
        case fspFA_invalidNR -> FspEvent.FopAlert.INVALID_NR;
        case fspFA_Clcw -> FspEvent.FopAlert.CLCW;
        case fspFA_lowerLayerOutOfSync -> FspEvent.FopAlert.LOWER_LAYER_OUT_OF_SYNC;
        case fspFA_terminateAD -> FspEvent.FopAlert.TERMINATE_AD;
        default -> FspEvent.FopAlert.NO_ALERT;
        };
    }
}
