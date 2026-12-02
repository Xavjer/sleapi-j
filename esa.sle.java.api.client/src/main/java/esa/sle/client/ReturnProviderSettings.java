package esa.sle.client;

import java.time.Duration;
import java.util.Objects;

/**
 * What a RAF, RCF or ROCF provider sets for a service instance besides {@link InstanceConfig}
 * and the service's own permissions.
 *
 * @param latencyLimit online delivery: how long data may wait for its TRANSFER-BUFFER to fill
 * @param transferBufferSize frames or control words per TRANSFER-BUFFER
 * @param minimumReportingCycle the shortest status report cycle a user may request (version 5)
 * @param initialProduction production status when the service instance starts
 * @param initialLock lock status of the frame synchroniser and the stages before it, at start
 */
public record ReturnProviderSettings(DeliveryMode deliveryMode, Duration latencyLimit, int transferBufferSize,
        Duration minimumReportingCycle, ReturnEvent.ProductionStatus initialProduction,
        ReturnEvent.LockStatus initialLock)
{
    public ReturnProviderSettings
    {
        Objects.requireNonNull(deliveryMode, "deliveryMode");
        Objects.requireNonNull(latencyLimit, "latencyLimit");
        Objects.requireNonNull(minimumReportingCycle, "minimumReportingCycle");
        Objects.requireNonNull(initialProduction, "initialProduction");
        Objects.requireNonNull(initialLock, "initialLock");
        if (transferBufferSize < 1)
        {
            throw new IllegalArgumentException("transfer buffer size " + transferBufferSize);
        }
        if (deliveryMode != DeliveryMode.OFFLINE && latencyLimit.toSeconds() < 1)
        {
            throw new IllegalArgumentException("online delivery needs a latency limit of at least a second");
        }
    }

    /** Timely online, one second latency, ten per buffer, running and in lock. */
    public static ReturnProviderSettings timelyOnline()
    {
        return new ReturnProviderSettings(DeliveryMode.TIMELY_ONLINE, Duration.ofSeconds(1), 10, Duration.ofSeconds(2),
                                          ReturnEvent.ProductionStatus.RUNNING, ReturnEvent.LockStatus.IN_LOCK);
    }

    public ReturnProviderSettings deliveryMode(DeliveryMode mode)
    {
        return new ReturnProviderSettings(mode, this.latencyLimit, this.transferBufferSize, this.minimumReportingCycle,
                                          this.initialProduction, this.initialLock);
    }

    public ReturnProviderSettings transferBufferSize(int size)
    {
        return new ReturnProviderSettings(this.deliveryMode, this.latencyLimit, size, this.minimumReportingCycle,
                                          this.initialProduction, this.initialLock);
    }

    public ReturnProviderSettings latencyLimit(Duration limit)
    {
        return new ReturnProviderSettings(this.deliveryMode, limit, this.transferBufferSize, this.minimumReportingCycle,
                                          this.initialProduction, this.initialLock);
    }

    int latencySeconds()
    {
        return Math.toIntExact(this.latencyLimit.toSeconds());
    }
}
