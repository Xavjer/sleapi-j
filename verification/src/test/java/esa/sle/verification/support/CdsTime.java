package esa.sle.verification.support;

import java.nio.ByteBuffer;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/** CCSDS Day Segmented time code as used by {@code ISLE_Time} (UTC, epoch 1958-01-01). */
public final class CdsTime
{
    private static final LocalDate EPOCH = LocalDate.of(1958, 1, 1);

    private CdsTime()
    {
    }

    /** Level 1: days (2 octets), ms of day (4), microseconds of ms (2). */
    public static byte[] of(LocalDateTime utc)
    {
        long nanoOfDay = utc.toLocalTime().toNanoOfDay();
        ByteBuffer b = ByteBuffer.allocate(8);
        b.putShort((short) ChronoUnit.DAYS.between(EPOCH, utc.toLocalDate()));
        b.putInt((int) (nanoOfDay / 1_000_000L));
        b.putShort((short) ((nanoOfDay / 1_000L) % 1_000L));
        return b.array();
    }

    /** Picosecond resolution: days (2), ms of day (4), picoseconds of ms (4). */
    public static byte[] pico(LocalDateTime utc, long extraPicos)
    {
        long nanoOfDay = utc.toLocalTime().toNanoOfDay();
        ByteBuffer b = ByteBuffer.allocate(10);
        b.putShort((short) ChronoUnit.DAYS.between(EPOCH, utc.toLocalDate()));
        b.putInt((int) (nanoOfDay / 1_000_000L));
        b.putInt((int) ((nanoOfDay % 1_000_000L) * 1_000L + extraPicos));
        return b.array();
    }
}
