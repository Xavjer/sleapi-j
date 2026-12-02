package esa.sle.verification.harness;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Removes from harness output what legitimately differs between runs. */
final class Transcripts
{
    /** Credential contents: time of generation, random number, hash. */
    private static final List<String> VOLATILE = List.of("Generation Time", "Random Number", "Hash Code");

    /** The harness banner prints the wall clock time twice. */
    private static final Pattern CLOCK = Pattern.compile("######(\\d{4}-\\d{2}-\\d{2}T)?\\d{2}:\\d{2}:\\d{2}Z");

    /** The injected time offset depends on the day the test runs. */
    private static final Pattern OFFSET = Pattern.compile("\\d+");

    /** Object.toString() of classes without their own: {@code a.b.C@1b6d3586}. */
    private static final Pattern IDENTITY = Pattern.compile("([A-Za-z_$][\\w$]*(?:\\.[A-Za-z_$][\\w$]*)+)@[0-9a-f]+\\b");

    /** java.util.logging header line: {@code Dec 01, 2026 4:11:50 PM class method}. */
    private static final Pattern LOG_HEADER = Pattern
            .compile("[A-Z][a-z]{2} \\d{2}, \\d{4} \\d{1,2}:\\d{2}:\\d{2} [AP]M (.*)");

    /** A stack frame inside the JDK; its line number changes with every JDK update. */
    /** A stack frame with a line number: line numbers change with every edit of the code, the frames do not. */
    private static final Pattern NUMBERED_FRAME = Pattern.compile("^\\s+at .*\\.java:\\d+\\)$");

    private static final String SHUTDOWN_RACE = "Link disconnection detected";

    /** The API reporter stamps every message with the wall clock time. */
    private static final Pattern REPORT_TIME = Pattern.compile("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}");

    private Transcripts()
    {
    }

    /** Times taken from the harness clock, which starts at the pair's reference time. */
    private static final Pattern TIMESTAMP = Pattern
            .compile("\\d{4}-(\\d{2}-\\d{2}|\\d{3})T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?Z?");

    /** Times this close to the real date come from the system clock. */
    private static final int NEAR_TODAY_DAYS = 31;

    /** A date without time of day, such as the end of a provision period ({@code Stop Time : 2026-12-08}). */
    private static final Pattern DATE = Pattern.compile("(?<![\\d-])(\\d{4})-(\\d{2})-(\\d{2})(?![\\dT:-])");

    private static final DateTimeFormatter DAY_OF_YEAR = DateTimeFormatter.ofPattern("uuuu-DDD'T'HH:mm:ss");

    /** A run takes a few minutes; this is how far after the reference time a clock reading is masked. */
    private static final Duration CLOCK_WINDOW = Duration.ofMinutes(15);

    static String normalise(String output)
    {
        return normalise(output, null);
    }

    /**
     * Standard output of a harness process. With a reference time, readings of the (shifted) harness
     * clock between one minute before and {@link #CLOCK_WINDOW} after it become {@code <clock>}, and so
     * do times within {@link #NEAR_TODAY_DAYS} days of the real date. Dates without a time of day that
     * close to the real date become {@code <date>}.
     */
    static String normalise(String output, LocalDateTime reference)
    {
        List<String> out = new ArrayList<>();
        boolean offsetFollows = false;
        for (String line : (Iterable<String>) output.lines()::iterator)
        {
            String l = line.stripTrailing();
            if (l.startsWith("Picked up ") || VOLATILE.stream().anyMatch(l::contains))
            {
                continue;
            }
            if (CLOCK.matcher(l).matches())
            {
                l = "######<clock>";
            }
            else if (offsetFollows && OFFSET.matcher(l).matches())
            {
                l = "<offset>";
            }
            l = IDENTITY.matcher(l).replaceAll("$1@<hash>");
            if (reference != null)
            {
                l = maskClock(l, reference);
            }
            l = maskDate(l);
            offsetFollows = l.equals("Offset:");
            out.add(l);
        }
        return String.join("\n", out) + "\n";
    }

    private static String maskClock(String line, LocalDateTime reference)
    {
        return TIMESTAMP.matcher(line).replaceAll(m -> {
            String text = m.group();
            LocalDateTime t = m.group(1).length() == 3 ? LocalDateTime.parse(text.substring(0, 17), DAY_OF_YEAR)
                    : LocalDateTime.parse(text.substring(0, 19));
            boolean fromClock = !t.isBefore(reference.minusMinutes(1)) && t.isBefore(reference.plus(CLOCK_WINDOW));
            // some values come from the unshifted system clock (earth receive times in raf-st, provision
            // periods a week ahead in control-v4/fsp*); the procedures' own dates are years in the past
            long daysFromToday = ChronoUnit.DAYS.between(t.toLocalDate(), LocalDate.now(ZoneOffset.UTC));
            boolean today = Math.abs(daysFromToday) <= NEAR_TODAY_DAYS;
            return fromClock || today ? "<clock>" : Matcher.quoteReplacement(m.group());
        });
    }

    /**
     * Dates near the real date come from the system clock: the provision periods in control-v4/fsp* and
     * control-v51 end a week after the day the procedure runs. Masked so the transcripts do not change
     * at midnight.
     */
    private static String maskDate(String line)
    {
        return DATE.matcher(line).replaceAll(m -> {
            LocalDate date;
            try
            {
                date = LocalDate.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
            }
            catch (DateTimeException e)
            {
                return Matcher.quoteReplacement(m.group());
            }
            long daysFromToday = ChronoUnit.DAYS.between(date, LocalDate.now(ZoneOffset.UTC));
            return Math.abs(daysFromToday) <= NEAR_TODAY_DAYS ? "<date>" : Matcher.quoteReplacement(m.group());
        });
    }

    /**
     * The stack of the {@code main} thread from a {@code jcmd Thread.print} dump, without addresses,
     * thread ids and JDK versions.
     */
    static String mainThread(String dump)
    {
        List<String> out = new ArrayList<>();
        boolean inMain = false;
        for (String l : (Iterable<String>) dump.lines()::iterator)
        {
            if (l.startsWith("\"main\" "))
            {
                inMain = true;
                out.add("\"main\"");
                continue;
            }
            if (inMain)
            {
                if (l.isBlank())
                {
                    break;
                }
                out.add(l.stripTrailing()
                        .replaceAll("<0x[0-9a-f]+>", "<addr>")
                        .replaceAll("\\(([\\w.]+)@[^/)]+/", "($1/")
                        // hidden classes (lambda forms) carry their address in the name
                        .replaceAll("/0x[0-9a-f]+", "/<addr>")
                        // line numbers change with every JDK update and every edit of the code
                        .replaceAll("\\(([^():\\s]+\\.java):\\d+\\)", "($1)"));
            }
        }
        return out.isEmpty() ? "(no main thread in the dump)\n" : String.join("\n", out) + "\n";
    }

    /**
     * Standard error: log records and API reports, without their time stamps. Log records about the
     * local link noticing its own shutdown ("Link disconnection detected") appear or not depending on
     * which thread gets there first; they are left out with their stack traces.
     */
    static String normaliseStderr(String output, LocalDateTime reference)
    {
        List<String> out = new ArrayList<>();
        List<String> lines = normalise(output, reference).lines().toList();
        boolean skipping = false;
        for (int i = 0; i < lines.size(); i++)
        {
            String l = lines.get(i);
            if (l.startsWith("<log> ") || LOG_HEADER.matcher(l).matches())
            {
                skipping = i + 1 < lines.size() && lines.get(i + 1).contains(SHUTDOWN_RACE);
            }
            else if (skipping && !(l.isBlank() || l.startsWith("\t") || l.startsWith("SEVERE: ")
                                   || l.startsWith("Caused by: ") || l.matches("[\\w.$]+(Exception|Error)\\b.*")))
            {
                skipping = false;
            }
            if (skipping)
            {
                continue;
            }
            Matcher header = LOG_HEADER.matcher(l);
            if (header.matches())
            {
                l = "<log> " + header.group(1);
            }
            else if (REPORT_TIME.matcher(l).matches() || l.equals("<clock>"))
            {
                // the stamp line of an API report; normalise() may have masked it already
                l = "<time>";
            }
            else if (NUMBERED_FRAME.matcher(l).matches())
            {
                l = l.replaceAll(":\\d+\\)$", ")");
            }
            out.add(l);
        }
        return String.join("\n", out) + "\n";
    }
}
