package esa.sle.verification.harness;

import java.time.Duration;
import java.time.LocalDateTime;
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
    private static final Pattern JDK_FRAME = Pattern.compile("^\\s+at (?:java|jdk)\\.[\\w.]+/");

    /** The API reporter stamps every message with the wall clock time. */
    private static final Pattern REPORT_TIME = Pattern.compile("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}");

    private Transcripts()
    {
    }

    /** Times taken from the harness clock, which starts at the pair's reference time. */
    private static final Pattern TIMESTAMP = Pattern.compile("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?Z?");

    /** A run takes a few minutes; this is how far after the reference time a clock reading is masked. */
    private static final Duration CLOCK_WINDOW = Duration.ofMinutes(15);

    static String normalise(String output)
    {
        return normalise(output, null);
    }

    /**
     * Standard output of a harness process. With a reference time, readings of the (shifted) harness
     * clock between one minute before and {@link #CLOCK_WINDOW} after it become {@code <clock>}.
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
            offsetFollows = l.equals("Offset:");
            out.add(l);
        }
        return String.join("\n", out) + "\n";
    }

    private static String maskClock(String line, LocalDateTime reference)
    {
        return TIMESTAMP.matcher(line).replaceAll(m -> {
            LocalDateTime t = LocalDateTime.parse(m.group().substring(0, 19));
            boolean fromClock = !t.isBefore(reference.minusMinutes(1)) && t.isBefore(reference.plus(CLOCK_WINDOW));
            return fromClock ? "<clock>" : Matcher.quoteReplacement(m.group());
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
                        // line numbers inside the JDK change with every JDK update
                        .replaceAll("\\(((?:java|jdk)\\.[\\w.]+/[\\w$]+\\.java):\\d+\\)", "($1)"));
            }
        }
        return out.isEmpty() ? "(no main thread in the dump)\n" : String.join("\n", out) + "\n";
    }

    /** Standard error: log records and API reports, without their time stamps. */
    static String normaliseStderr(String output)
    {
        List<String> out = new ArrayList<>();
        for (String l : (Iterable<String>) normalise(output).lines()::iterator)
        {
            Matcher header = LOG_HEADER.matcher(l);
            if (header.matches())
            {
                l = "<log> " + header.group(1);
            }
            else if (REPORT_TIME.matcher(l).matches())
            {
                l = "<time>";
            }
            else if (JDK_FRAME.matcher(l).find())
            {
                l = l.replaceAll(":\\d+\\)$", ")");
            }
            out.add(l);
        }
        return String.join("\n", out) + "\n";
    }
}
