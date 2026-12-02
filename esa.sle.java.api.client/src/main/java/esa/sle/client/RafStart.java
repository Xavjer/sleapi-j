package esa.sle.client;

import java.time.Instant;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * Arguments of a RAF START: the frame quality wanted and, for offline delivery (online optional),
 * the period of earth receive times; {@code null} leaves an end open.
 */
public record RafStart(@Nullable Instant startTime, @Nullable Instant stopTime, RequestedQuality quality)
{
    public enum RequestedQuality
    {
        GOOD_FRAMES_ONLY, ERRED_FRAMES_ONLY, ALL_FRAMES
    }

    public RafStart
    {
        Objects.requireNonNull(quality, "quality");
        if (startTime != null && stopTime != null && !startTime.isBefore(stopTime))
        {
            throw new IllegalArgumentException("stop time before start time");
        }
    }

    public static RafStart allFrames()
    {
        return new RafStart(null, null, RequestedQuality.ALL_FRAMES);
    }

    public static RafStart goodFramesOnly()
    {
        return new RafStart(null, null, RequestedQuality.GOOD_FRAMES_ONLY);
    }

    public RafStart between(@Nullable Instant start, @Nullable Instant stop)
    {
        return new RafStart(start, stop, this.quality);
    }
}
