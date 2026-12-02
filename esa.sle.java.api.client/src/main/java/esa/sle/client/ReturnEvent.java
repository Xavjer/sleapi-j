package esa.sle.client;

import java.time.Instant;
import java.util.OptionalLong;

/** Notifications and status reports of a RAF, RCF or ROCF provider. */
public sealed interface ReturnEvent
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
            LockStatus symbolSynchronisation) implements ReturnEvent
    {
    }

    record ProductionStatusChanged(ProductionStatus status) implements ReturnEvent
    {
    }

    /** Timely online delivery: the provider discarded data the user did not take in time. */
    record DataDiscarded() implements ReturnEvent
    {
    }

    /** Offline or stopped online delivery: there is no more data. */
    record EndOfData() implements ReturnEvent
    {
    }

    /**
     * The answer to SCHEDULE-STATUS-REPORT.
     *
     * @param frames frames delivered (RAF, RCF) or processed (ROCF)
     * @param errorFreeFrames RAF only: error free frames delivered
     * @param controlWords ROCF only: control words delivered
     */
    record StatusReport(long frames, OptionalLong errorFreeFrames, OptionalLong controlWords,
            LockStatus frameSynchronisation, LockStatus carrierDemodulation, LockStatus subcarrierDemodulation,
            LockStatus symbolSynchronisation, ProductionStatus production) implements ReturnEvent
    {
    }
}
