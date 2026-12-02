package esa.sle.client;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/**
 * What a CLTU provider sets for a service instance besides {@link InstanceConfig}: the uplink as
 * the user sees it through GET-PARAMETER, the buffer and the initial status.
 *
 * @param maximumCltuLength octets
 * @param bufferSize octets the provider stores before radiation
 * @param modulationFrequency subcarrier frequency or, with direct modulation, bit rate, in
 *            tenths of Hz
 * @param modulationIndex milliradians
 * @param clcwChannel where the CLCWs of this uplink come down, if configured
 * @param clcwPhysicalChannel the physical channel of the CLCWs, if configured
 */
public record CltuProviderSettings(long maximumCltuLength, long bufferSize, CltuParameter.Plop plop,
        long modulationFrequency, int modulationIndex, int subcarrierToBitRateRatio, boolean bitLockRequired,
        boolean rfAvailableRequired, CltuParameter.NotificationMode notificationMode,
        CltuParameter.ProtocolAbortMode protocolAbortMode, int acquisitionSequenceLength,
        int plop1IdleSequenceLength, Duration minimumDelayTime, Duration minimumReportingCycle,
        CltuEvent.ProductionStatus initialProduction, CltuEvent.UplinkStatus initialUplink,
        Optional<Gvcid> clcwChannel, Optional<String> clcwPhysicalChannel)
{
    public CltuProviderSettings
    {
        Objects.requireNonNull(plop, "plop");
        Objects.requireNonNull(notificationMode, "notificationMode");
        Objects.requireNonNull(protocolAbortMode, "protocolAbortMode");
        Objects.requireNonNull(minimumDelayTime, "minimumDelayTime");
        Objects.requireNonNull(minimumReportingCycle, "minimumReportingCycle");
        Objects.requireNonNull(initialProduction, "initialProduction");
        Objects.requireNonNull(initialUplink, "initialUplink");
        Objects.requireNonNull(clcwChannel, "clcwChannel");
        Objects.requireNonNull(clcwPhysicalChannel, "clcwPhysicalChannel");
        if (maximumCltuLength < 1 || bufferSize < maximumCltuLength)
        {
            throw new IllegalArgumentException("CLTU length " + maximumCltuLength + ", buffer " + bufferSize);
        }
        if (modulationFrequency < 1 || modulationIndex < 1 || subcarrierToBitRateRatio < 1)
        {
            throw new IllegalArgumentException("modulation frequency, index and ratio must be positive");
        }
    }

    /**
     * PLOP-2, CLTUs up to 2048 octets, a buffer of 64 KiB, 16 kHz subcarrier, 1 rad, ratio 1,
     * immediate notification, abort on protocol abort, operational and nominal; no CLCW channel.
     */
    public static CltuProviderSettings defaults()
    {
        return new CltuProviderSettings(2048, 65536, CltuParameter.Plop.PLOP_2, 160_000, 1000, 1, false, false,
                                        CltuParameter.NotificationMode.IMMEDIATE, CltuParameter.ProtocolAbortMode.ABORT,
                                        0, 0, Duration.ZERO, Duration.ofSeconds(2),
                                        CltuEvent.ProductionStatus.OPERATIONAL, CltuEvent.UplinkStatus.NOMINAL,
                                        Optional.empty(), Optional.empty());
    }

    public CltuProviderSettings buffer(long maximumCltu, long buffer)
    {
        return new CltuProviderSettings(maximumCltu, buffer, this.plop, this.modulationFrequency, this.modulationIndex,
                                        this.subcarrierToBitRateRatio, this.bitLockRequired, this.rfAvailableRequired,
                                        this.notificationMode, this.protocolAbortMode, this.acquisitionSequenceLength,
                                        this.plop1IdleSequenceLength, this.minimumDelayTime, this.minimumReportingCycle,
                                        this.initialProduction, this.initialUplink, this.clcwChannel,
                                        this.clcwPhysicalChannel);
    }

    public CltuProviderSettings clcw(Gvcid channel, String physicalChannel)
    {
        return new CltuProviderSettings(this.maximumCltuLength, this.bufferSize, this.plop, this.modulationFrequency,
                                        this.modulationIndex, this.subcarrierToBitRateRatio, this.bitLockRequired,
                                        this.rfAvailableRequired, this.notificationMode, this.protocolAbortMode,
                                        this.acquisitionSequenceLength, this.plop1IdleSequenceLength,
                                        this.minimumDelayTime, this.minimumReportingCycle, this.initialProduction,
                                        this.initialUplink, Optional.of(channel), Optional.of(physicalChannel));
    }
}
