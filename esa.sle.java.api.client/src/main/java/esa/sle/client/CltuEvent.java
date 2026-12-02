package esa.sle.client;

import java.time.Instant;
import java.util.Optional;
import java.util.OptionalLong;

import org.jspecify.annotations.Nullable;

/** Notifications and status reports of a CLTU provider. */
public sealed interface CltuEvent
{
    enum ProductionStatus
    {
        OPERATIONAL, CONFIGURED, INTERRUPTED, HALTED
    }

    enum UplinkStatus
    {
        NOT_AVAILABLE, NO_RF_AVAILABLE, NO_BIT_LOCK, NOMINAL
    }

    enum CltuStatus
    {
        RADIATION_NOT_STARTED, RADIATION_STARTED, RADIATED, EXPIRED, INTERRUPTED
    }

    /**
     * A CLTU sent with radiation notification was radiated.
     *
     * @param radiationStart {@code null} if the provider did not give it
     */
    record Radiated(long cltuId, @Nullable Instant radiationStart, @Nullable Instant radiationStop) implements CltuEvent
    {
    }

    /** The CLTU was not radiated before its latest radiation time; later CLTUs are discarded. */
    record Expired(long cltuId) implements CltuEvent
    {
    }

    /** Production became interrupted, halted or operational again. */
    record ProductionChanged(ProductionStatus production, UplinkStatus uplink) implements CltuEvent
    {
    }

    /** Everything accepted so far has been processed. */
    record BufferEmpty() implements CltuEvent
    {
    }

    /** The event of a {@link CltuUser#throwEvent THROW-EVENT} completed its actions. */
    record ActionListCompleted(long eventInvocationId) implements CltuEvent
    {
    }

    record ActionListNotCompleted(long eventInvocationId) implements CltuEvent
    {
    }

    /** The condition of the thrown event was false; nothing was done. */
    record EventConditionFalse(long eventInvocationId) implements CltuEvent
    {
    }

    /**
     * The answer to SCHEDULE-STATUS-REPORT.
     *
     * @param lastProcessed the CLTU processed last, empty if none yet
     * @param lastProcessedStatus its status
     * @param lastRadiated the CLTU radiated last, empty if none yet
     */
    record StatusReport(OptionalLong lastProcessed, Optional<CltuStatus> lastProcessedStatus,
            OptionalLong lastRadiated, ProductionStatus production, UplinkStatus uplink, long received,
            long processed, long radiated, long bufferAvailable) implements CltuEvent
    {
    }
}
