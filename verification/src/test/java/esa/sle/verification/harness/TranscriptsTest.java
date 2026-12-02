package esa.sle.verification.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.LocalDate;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

/** The parts of {@link Transcripts} that depend on the day the harness runs. */
class TranscriptsTest
{
    private static final LocalDate TODAY = LocalDate.now(ZoneOffset.UTC);

    @Test
    void datesNearTodayAreMasked()
    {
        assertEquals("Stop Time      : <date>\n", Transcripts.normalise("Stop Time      : " + TODAY.plusDays(7)));
        assertEquals("Stop Time      : <date>\n", Transcripts.normalise("Stop Time      : " + TODAY.minusDays(1)));
    }

    @Test
    void datesOfTheProceduresStay()
    {
        assertEquals("Start Time     : 2019-01-01\n", Transcripts.normalise("Start Time     : 2019-01-01"));
        assertEquals("time 2019-01-01T10:00:00Z\n", Transcripts.normalise("time 2019-01-01T10:00:00Z"));
        assertEquals("not a date 2026-13-45\n", Transcripts.normalise("not a date 2026-13-45"));
        assertEquals("Stop Time      : " + TODAY.plusDays(40) + "\n",
                     Transcripts.normalise("Stop Time      : " + TODAY.plusDays(40)));
    }
}
