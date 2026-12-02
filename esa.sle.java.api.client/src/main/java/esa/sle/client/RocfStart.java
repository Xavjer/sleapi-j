package esa.sle.client;

import java.time.Instant;
import java.util.Objects;
import java.util.OptionalInt;

import org.jspecify.annotations.Nullable;

/**
 * Arguments of a ROCF START: the channel, which control words, for CLCWs optionally the TC
 * virtual channel they report on, and whether every control word or only changes are delivered.
 * For offline delivery (online optional) the period of earth receive times; {@code null} leaves
 * an end open.
 */
public record RocfStart(@Nullable Instant startTime, @Nullable Instant stopTime, Gvcid gvcid, ControlWords controlWords,
        OptionalInt tcVirtualChannel, UpdateMode updateMode)
{
    public enum ControlWords
    {
        ALL, CLCW, NOT_CLCW
    }

    public enum UpdateMode
    {
        /** Every control word received. */
        CONTINUOUS,
        /** Only control words that differ from the one delivered before. */
        CHANGE_BASED
    }

    public RocfStart
    {
        Objects.requireNonNull(gvcid, "gvcid");
        Objects.requireNonNull(controlWords, "controlWords");
        Objects.requireNonNull(tcVirtualChannel, "tcVirtualChannel");
        Objects.requireNonNull(updateMode, "updateMode");
        if (tcVirtualChannel.isPresent() && controlWords != ControlWords.CLCW)
        {
            throw new IllegalArgumentException("a TC virtual channel needs control words CLCW");
        }
        if (startTime != null && stopTime != null && !startTime.isBefore(stopTime))
        {
            throw new IllegalArgumentException("stop time before start time");
        }
    }

    /** All control words of the channel, continuous. */
    public static RocfStart allControlWords(Gvcid gvcid)
    {
        return new RocfStart(null, null, gvcid, ControlWords.ALL, OptionalInt.empty(), UpdateMode.CONTINUOUS);
    }

    /** CLCWs of the channel, for any TC virtual channel, continuous. */
    public static RocfStart clcws(Gvcid gvcid)
    {
        return new RocfStart(null, null, gvcid, ControlWords.CLCW, OptionalInt.empty(), UpdateMode.CONTINUOUS);
    }

    /** CLCWs of the channel that report on one TC virtual channel, continuous. */
    public static RocfStart clcws(Gvcid gvcid, int tcVirtualChannel)
    {
        return new RocfStart(null, null, gvcid, ControlWords.CLCW, OptionalInt.of(tcVirtualChannel),
                             UpdateMode.CONTINUOUS);
    }

    public RocfStart changeBased()
    {
        return new RocfStart(this.startTime, this.stopTime, this.gvcid, this.controlWords, this.tcVirtualChannel,
                             UpdateMode.CHANGE_BASED);
    }

    public RocfStart between(@Nullable Instant start, @Nullable Instant stop)
    {
        return new RocfStart(start, stop, this.gvcid, this.controlWords, this.tcVirtualChannel, this.updateMode);
    }
}
