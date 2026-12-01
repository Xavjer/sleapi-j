package esa.sle.verification.harness;

import java.util.ArrayList;
import java.util.List;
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

    private Transcripts()
    {
    }

    static String normalise(String output)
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
            offsetFollows = l.equals("Offset:");
            out.add(l);
        }
        return String.join("\n", out) + "\n";
    }
}
