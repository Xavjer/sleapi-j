package esa.sle.verification.harness;

import java.util.List;
import java.util.stream.Collectors;

/** Removes from harness output what legitimately differs between runs. */
final class Transcripts
{
    /** Credential contents: time of generation, random number, hash. */
    private static final List<String> VOLATILE = List.of("Generation Time", "Random Number", "Hash Code");

    private Transcripts()
    {
    }

    static String normalise(String output)
    {
        return output.lines()
                .map(String::stripTrailing)
                .filter(l -> !l.startsWith("Picked up "))
                .filter(l -> VOLATILE.stream().noneMatch(l::contains))
                .collect(Collectors.joining("\n", "", "\n"));
    }
}
