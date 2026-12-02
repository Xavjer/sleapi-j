package esa.sle.client;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * A CLTU to radiate, with its radiation conditions. The client numbers the CLTUs itself.
 *
 * @param earliestRadiation not before this time, {@code null} for no limit
 * @param latestRadiation expires if not radiated by then, {@code null} for no limit
 * @param delay minimum gap after the radiation of the previous CLTU (microsecond resolution)
 * @param notifyRadiation whether the provider reports the radiation of this CLTU with
 *            {@link CltuEvent.Radiated}
 */
@SuppressWarnings("ArrayRecordComponent") // copied in and out, compared by content
public record Cltu(byte[] data, @Nullable Instant earliestRadiation, @Nullable Instant latestRadiation, Duration delay,
        boolean notifyRadiation)
{
    public Cltu
    {
        data = data.clone();
        Objects.requireNonNull(delay, "delay");
        if (delay.isNegative())
        {
            throw new IllegalArgumentException("negative delay");
        }
        if (earliestRadiation != null && latestRadiation != null && latestRadiation.isBefore(earliestRadiation))
        {
            throw new IllegalArgumentException("latest radiation before earliest radiation");
        }
    }

    /** Radiate as soon as possible, no delay, with radiation notification. */
    public static Cltu of(byte[] data)
    {
        return new Cltu(data, null, null, Duration.ZERO, true);
    }

    public Cltu radiateBetween(@Nullable Instant earliest, @Nullable Instant latest)
    {
        return new Cltu(this.data, earliest, latest, this.delay, this.notifyRadiation);
    }

    public Cltu delay(Duration minimumGap)
    {
        return new Cltu(this.data, this.earliestRadiation, this.latestRadiation, minimumGap, this.notifyRadiation);
    }

    public Cltu withoutRadiationNotification()
    {
        return new Cltu(this.data, this.earliestRadiation, this.latestRadiation, this.delay, false);
    }

    @Override
    public byte[] data()
    {
        return this.data.clone();
    }

    @Override
    public boolean equals(Object o)
    {
        return o instanceof Cltu c && Arrays.equals(this.data, c.data)
               && Objects.equals(this.earliestRadiation, c.earliestRadiation)
               && Objects.equals(this.latestRadiation, c.latestRadiation) && this.delay.equals(c.delay)
               && this.notifyRadiation == c.notifyRadiation;
    }

    @Override
    public int hashCode()
    {
        return Objects.hash(Arrays.hashCode(this.data), this.earliestRadiation, this.latestRadiation, this.delay,
                            this.notifyRadiation);
    }

    @Override
    public String toString()
    {
        return "Cltu[" + this.data.length + " bytes" + (this.earliestRadiation != null ? ", from " + this.earliestRadiation : "")
               + (this.latestRadiation != null ? ", until " + this.latestRadiation : "")
               + (this.delay.isZero() ? "" : ", delay " + this.delay) + (this.notifyRadiation ? "" : ", no notification")
               + "]";
    }
}
