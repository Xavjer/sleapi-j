package esa.sle.verification.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

/** The parts of {@link Transcripts} that depend on the day the harness runs or on the code version. */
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

    /** Line numbers change with every edit of the code; the frames of a stack stay. */
    @Test
    void stackFramesHaveNoLineNumbers()
    {
        String dump = """
                "main" #1 [12] prio=5 os_prio=0 cpu=1.00ms elapsed=2.00s tid=0x00007f nid=12 waiting on condition
                \tat java.lang.Thread.sleep(java.base@25.0.1/Thread.java:509)
                \tat esa.sle.impl.eapi.dcw.EE_DCW_DownCallWrapper.nextEvent(EE_DCW_DownCallWrapper.java:507)
                \tat esa.sle.impl.tst.systst.THApiexe.main(THApiexe.java:205)

                "other"
                """;
        assertEquals("""
                "main"
                \tat java.lang.Thread.sleep(java.base/Thread.java)
                \tat esa.sle.impl.eapi.dcw.EE_DCW_DownCallWrapper.nextEvent(EE_DCW_DownCallWrapper.java)
                \tat esa.sle.impl.tst.systst.THApiexe.main(THApiexe.java)
                """, Transcripts.mainThread(dump));
        assertEquals("""
                java.lang.IllegalStateException: gone
                \tat esa.sle.impl.api.apipx.pxcs.EE_APIPX_Binder.getInstance(EE_APIPX_Binder.java)
                \tat java.base/java.lang.Thread.run(Thread.java)
                """, Transcripts.normaliseStderr("""
                java.lang.IllegalStateException: gone
                \tat esa.sle.impl.api.apipx.pxcs.EE_APIPX_Binder.getInstance(EE_APIPX_Binder.java:135)
                \tat java.base/java.lang.Thread.run(Thread.java:1583)
                """, LocalDateTime.of(2026, 12, 2, 12, 0)));
    }
}
