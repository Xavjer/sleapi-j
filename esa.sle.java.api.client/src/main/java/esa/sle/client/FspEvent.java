package esa.sle.client;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

import org.jspecify.annotations.Nullable;

/** Notifications and status reports of an FSP provider. */
public sealed interface FspEvent
{
    enum ProductionStatus
    {
        CONFIGURED, OPERATIONAL_BD, OPERATIONAL_AD_AND_BD, OPERATIONAL_AD_SUSPENDED, INTERRUPTED, HALTED
    }

    enum PacketStatus
    {
        PRODUCTION_NOT_STARTED, PRODUCTION_STARTED, RADIATED, ACKNOWLEDGED, EXPIRED, INTERRUPTED,
        UNSUPPORTED_TRANSMISSION_MODE
    }

    enum FopAlert
    {
        NO_ALERT, LIMIT, LOCKOUT_DETECTED, SYNCH, INVALID_NR, CLCW, LOWER_LAYER_OUT_OF_SYNC, TERMINATE_AD
    }

    record ProcessingStarted(long packetId, @Nullable Instant productionStart) implements FspEvent
    {
    }

    record Radiated(long packetId, @Nullable Instant productionStart) implements FspEvent
    {
    }

    /** The spacecraft acknowledged the packet (sequence controlled only). */
    record Acknowledged(long packetId, @Nullable Instant productionStart, @Nullable Instant productionStop) implements FspEvent
    {
    }

    /** Not started before their latest production time: the first is the expired one, the others were discarded. */
    record Expired(List<Long> packetIds) implements FspEvent
    {
        public Expired
        {
            packetIds = List.copyOf(packetIds);
        }
    }

    /** The transmission mode of these packets is not available any more; they were discarded. */
    record TransmissionModeMismatch(List<Long> packetIds) implements FspEvent
    {
        public TransmissionModeMismatch
        {
            packetIds = List.copyOf(packetIds);
        }
    }

    record TransmissionModeCapabilityChanged(ProductionStatus production, FopAlert fopAlert) implements FspEvent
    {
    }

    /** Production became interrupted, halted or operational; with the packets it affected. */
    record ProductionChanged(ProductionStatus production, List<Long> affectedPackets) implements FspEvent
    {
        public ProductionChanged
        {
            affectedPackets = List.copyOf(affectedPackets);
        }
    }

    /** The virtual channel was aborted; these packets were discarded. */
    record VcAborted(List<Long> packetIds) implements FspEvent
    {
        public VcAborted
        {
            packetIds = List.copyOf(packetIds);
        }
    }

    record BufferEmpty() implements FspEvent
    {
    }

    /** Whether INVOKE-DIRECTIVE is possible on this virtual channel now. */
    record DirectiveCapability(boolean available) implements FspEvent
    {
    }

    record DirectiveConfirmed(long directiveId) implements FspEvent
    {
    }

    record DirectiveRejected(long directiveId, FopAlert fopAlert) implements FspEvent
    {
    }

    record ActionListCompleted(long eventInvocationId) implements FspEvent
    {
    }

    record ActionListNotCompleted(long eventInvocationId) implements FspEvent
    {
    }

    record EventConditionFalse(long eventInvocationId) implements FspEvent
    {
    }

    /**
     * The answer to SCHEDULE-STATUS-REPORT.
     *
     * @param lastProcessed the packet processed last, empty if none yet
     * @param lastCompleted the packet completed (radiated or acknowledged) last, empty if none yet
     */
    record StatusReport(OptionalLong lastProcessed, Optional<PacketStatus> lastProcessedStatus,
            OptionalLong lastCompleted, ProductionStatus production, long adPacketsReceived, long bdPacketsReceived,
            long adPacketsProcessed, long bdPacketsProcessed, long adPacketsRadiated, long bdPacketsRadiated,
            long packetsAcknowledged, long bufferAvailable) implements FspEvent
    {
    }
}
