package esa.sle.client;

import java.time.Duration;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/**
 * What a RAF provider sets for a service instance besides {@link InstanceConfig}.
 *
 * @param latencyLimit online delivery: how long a frame may wait for its TRANSFER-BUFFER to fill
 * @param transferBufferSize frames per TRANSFER-BUFFER
 * @param permittedQualities the frame qualities a user may request in START
 * @param minimumReportingCycle the shortest status report cycle a user may request (version 5)
 * @param initialProduction production status when the service instance starts
 * @param initialLock lock status of the frame synchroniser and the stages before it, at start
 */
public record RafProviderSettings(DeliveryMode deliveryMode, Duration latencyLimit, int transferBufferSize,
        Set<RafStart.RequestedQuality> permittedQualities, Duration minimumReportingCycle,
        ReturnEvent.ProductionStatus initialProduction, ReturnEvent.LockStatus initialLock)
{
    public RafProviderSettings
    {
        Objects.requireNonNull(deliveryMode, "deliveryMode");
        Objects.requireNonNull(latencyLimit, "latencyLimit");
        Objects.requireNonNull(minimumReportingCycle, "minimumReportingCycle");
        Objects.requireNonNull(initialProduction, "initialProduction");
        Objects.requireNonNull(initialLock, "initialLock");
        permittedQualities = Set.copyOf(EnumSet.copyOf(permittedQualities));
        if (transferBufferSize < 1)
        {
            throw new IllegalArgumentException("transfer buffer size " + transferBufferSize);
        }
        if (deliveryMode != DeliveryMode.OFFLINE && latencyLimit.toSeconds() < 1)
        {
            throw new IllegalArgumentException("online delivery needs a latency limit of at least a second");
        }
    }

    /** Timely online, one second latency, ten frames per buffer, all qualities, running and in lock. */
    public static RafProviderSettings timelyOnline()
    {
        return new RafProviderSettings(DeliveryMode.TIMELY_ONLINE, Duration.ofSeconds(1), 10,
                                       EnumSet.allOf(RafStart.RequestedQuality.class), Duration.ofSeconds(2),
                                       ReturnEvent.ProductionStatus.RUNNING, ReturnEvent.LockStatus.IN_LOCK);
    }

    public RafProviderSettings deliveryMode(DeliveryMode mode)
    {
        return new RafProviderSettings(mode, this.latencyLimit, this.transferBufferSize, this.permittedQualities,
                                       this.minimumReportingCycle, this.initialProduction, this.initialLock);
    }

    public RafProviderSettings transferBufferSize(int frames)
    {
        return new RafProviderSettings(this.deliveryMode, this.latencyLimit, frames, this.permittedQualities,
                                       this.minimumReportingCycle, this.initialProduction, this.initialLock);
    }

    public RafProviderSettings latencyLimit(Duration limit)
    {
        return new RafProviderSettings(this.deliveryMode, limit, this.transferBufferSize, this.permittedQualities,
                                       this.minimumReportingCycle, this.initialProduction, this.initialLock);
    }
}
