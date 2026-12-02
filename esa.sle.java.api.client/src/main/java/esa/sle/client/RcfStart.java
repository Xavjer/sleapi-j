package esa.sle.client;

import java.time.Instant;
import java.util.Objects;

/**
 * Arguments of an RCF START: the channel wanted and, for offline delivery (online optional), the
 * period of earth receive times; {@code null} leaves an end open.
 */
public record RcfStart(Instant startTime, Instant stopTime, Gvcid gvcid)
{
    public RcfStart
    {
        Objects.requireNonNull(gvcid, "gvcid");
        if (startTime != null && stopTime != null && !startTime.isBefore(stopTime))
        {
            throw new IllegalArgumentException("stop time before start time");
        }
    }

    public static RcfStart of(Gvcid gvcid)
    {
        return new RcfStart(null, null, gvcid);
    }

    public RcfStart between(Instant start, Instant stop)
    {
        return new RcfStart(start, stop, this.gvcid);
    }
}
