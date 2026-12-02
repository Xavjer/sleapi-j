package esa.sle.client;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;

import org.jspecify.annotations.Nullable;

/**
 * A space packet to transfer with FSP, with how and when. The client numbers the packets itself.
 *
 * @param mapId the MAP channel, empty if the virtual channel has no MAPs
 * @param blocking whether the provider may block this packet with the next ones into one frame
 * @param earliestProduction not before this time, {@code null} for no limit
 * @param latestProduction expires if not started by then, {@code null} for no limit
 * @param delay minimum gap after the previous packet (microsecond resolution)
 * @param notifications which stages the provider reports with {@link FspEvent}s
 */
@SuppressWarnings("ArrayRecordComponent") // copied in and out, compared by content
public record FspPacket(byte[] data, TransmissionMode mode, OptionalInt mapId, boolean blocking,
        @Nullable Instant earliestProduction, @Nullable Instant latestProduction, Duration delay, Set<Notification> notifications)
{
    public enum TransmissionMode
    {
        /** AD service, with COP-1 retransmission. */
        SEQUENCE_CONTROLLED,
        /** BD service, no retransmission. */
        EXPEDITED,
        /** AD service; the provider may lift a lockout first. */
        SEQUENCE_CONTROLLED_UNBLOCK
    }

    public enum Notification
    {
        PROCESSING_STARTED, RADIATED, ACKNOWLEDGED
    }

    public FspPacket
    {
        data = data.clone();
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(mapId, "mapId");
        Objects.requireNonNull(delay, "delay");
        notifications = notifications.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(notifications));
        if (delay.isNegative())
        {
            throw new IllegalArgumentException("negative delay");
        }
        if (earliestProduction != null && latestProduction != null && latestProduction.isBefore(earliestProduction))
        {
            throw new IllegalArgumentException("latest production before earliest production");
        }
    }

    /** Sequence controlled (AD), reported when acknowledged by the spacecraft. */
    public static FspPacket of(byte[] data)
    {
        return new FspPacket(data, TransmissionMode.SEQUENCE_CONTROLLED, OptionalInt.empty(), false, null, null,
                             Duration.ZERO, Set.of(Notification.ACKNOWLEDGED));
    }

    /** Expedited (BD), reported when radiated. */
    public static FspPacket expedited(byte[] data)
    {
        return new FspPacket(data, TransmissionMode.EXPEDITED, OptionalInt.empty(), false, null, null, Duration.ZERO,
                             Set.of(Notification.RADIATED));
    }

    public FspPacket mode(TransmissionMode transmissionMode)
    {
        return new FspPacket(this.data, transmissionMode, this.mapId, this.blocking, this.earliestProduction,
                             this.latestProduction, this.delay, this.notifications);
    }

    public FspPacket map(int map)
    {
        return new FspPacket(this.data, this.mode, OptionalInt.of(map), this.blocking, this.earliestProduction,
                             this.latestProduction, this.delay, this.notifications);
    }

    public FspPacket blocking(boolean allowed)
    {
        return new FspPacket(this.data, this.mode, this.mapId, allowed, this.earliestProduction, this.latestProduction,
                             this.delay, this.notifications);
    }

    public FspPacket produceBetween(Instant earliest, Instant latest)
    {
        return new FspPacket(this.data, this.mode, this.mapId, this.blocking, earliest, latest, this.delay,
                             this.notifications);
    }

    public FspPacket delay(Duration minimumGap)
    {
        return new FspPacket(this.data, this.mode, this.mapId, this.blocking, this.earliestProduction,
                             this.latestProduction, minimumGap, this.notifications);
    }

    public FspPacket notifyOn(Notification... stages)
    {
        return new FspPacket(this.data, this.mode, this.mapId, this.blocking, this.earliestProduction,
                             this.latestProduction, this.delay, Set.of(stages));
    }

    @Override
    public byte[] data()
    {
        return this.data.clone();
    }

    @Override
    public boolean equals(Object o)
    {
        return o instanceof FspPacket p && Arrays.equals(this.data, p.data) && this.mode == p.mode
               && this.mapId.equals(p.mapId) && this.blocking == p.blocking
               && Objects.equals(this.earliestProduction, p.earliestProduction)
               && Objects.equals(this.latestProduction, p.latestProduction) && this.delay.equals(p.delay)
               && this.notifications.equals(p.notifications);
    }

    @Override
    public int hashCode()
    {
        return Objects.hash(Arrays.hashCode(this.data), this.mode, this.mapId, this.blocking, this.earliestProduction,
                            this.latestProduction, this.delay, this.notifications);
    }

    @Override
    public String toString()
    {
        return "FspPacket[" + this.data.length + " bytes, " + this.mode
               + (this.mapId.isPresent() ? ", map " + this.mapId.getAsInt() : "") + (this.blocking ? ", blocking" : "")
               + ", notify " + this.notifications + "]";
    }
}
