package esa.sle.client;

import java.time.Instant;

/** Notifications and status reports of a RAF provider. */
public sealed interface RafEvent
{
    enum LockStatus
    {
        IN_LOCK, OUT_OF_LOCK, NOT_IN_USE, UNKNOWN
    }

    enum ProductionStatus
    {
        RUNNING, INTERRUPTED, HALTED
    }

    /** The frame synchroniser lost lock; with the lock states of the stages before it. */
    record LossOfFrameSync(Instant time, LockStatus carrierDemodulation, LockStatus subcarrierDemodulation,
            LockStatus symbolSynchronisation) implements RafEvent
    {
    }

    record ProductionStatusChanged(ProductionStatus status) implements RafEvent
    {
    }

    /** Timely online delivery: the provider discarded frames the user did not take in time. */
    record DataDiscarded() implements RafEvent
    {
    }

    /** Offline or stopped online delivery: there are no more frames. */
    record EndOfData() implements RafEvent
    {
    }

    record StatusReport(long framesDelivered, long errorFreeFramesDelivered, LockStatus frameSynchronisation,
            LockStatus carrierDemodulation, LockStatus subcarrierDemodulation, LockStatus symbolSynchronisation,
            ProductionStatus production) implements RafEvent
    {
    }
}
