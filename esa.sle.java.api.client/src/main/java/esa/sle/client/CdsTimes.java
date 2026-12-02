package esa.sle.client;

import java.nio.ByteBuffer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.iutl.ISLE_Time;
import ccsds.sle.api.isle.iutl.ISLE_UtilFactory;

import org.jspecify.annotations.Nullable;

/** {@link Instant} to and from the CCSDS day segmented times of the API (epoch 1958-01-01, UTC). */
final class CdsTimes
{
    private static final Instant EPOCH = LocalDate.of(1958, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC);

    private CdsTimes()
    {
    }

    static @Nullable Instant toInstantOrNull(@Nullable ISLE_Time time)
    {
        return time == null ? null : toInstant(time);
    }

    static Instant toInstant(ISLE_Time time)
    {
        boolean pico = time.getPicosecondsResUsed();
        ByteBuffer cds = ByteBuffer.wrap(pico ? time.getCDSToPicosecondsRes() : time.getCDS());
        long days = Short.toUnsignedLong(cds.getShort());
        long millisOfDay = Integer.toUnsignedLong(cds.getInt());
        long nanosOfMilli = pico ? Integer.toUnsignedLong(cds.getInt()) / 1_000 : Short.toUnsignedLong(cds.getShort()) * 1_000;
        return EPOCH.plus(days, ChronoUnit.DAYS).plusMillis(millisOfDay).plusNanos(nanosOfMilli);
    }

    /** Microsecond resolution, as the API sends times. */
    static ISLE_Time toTime(ISLE_UtilFactory util, Instant instant) throws SleApiException
    {
        long micros = ChronoUnit.MICROS.between(EPOCH, instant);
        if (micros < 0)
        {
            throw new IllegalArgumentException("before 1958: " + instant);
        }
        long days = micros / 86_400_000_000L;
        long microsOfDay = micros % 86_400_000_000L;
        if (days > 0xFFFF)
        {
            throw new IllegalArgumentException("beyond the CDS range: " + instant);
        }
        ByteBuffer cds = ByteBuffer.allocate(8);
        cds.putShort((short) days);
        cds.putInt((int) (microsOfDay / 1_000));
        cds.putShort((short) (microsOfDay % 1_000));
        ISLE_Time time = util.createTime(ISLE_Time.class);
        time.setCDS(cds.array());
        return time;
    }
}
