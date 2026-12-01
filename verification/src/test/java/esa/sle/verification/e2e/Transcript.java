package esa.sle.verification.e2e;

import ccsds.sle.api.isle.iop.ISLE_Operation;

/**
 * Text record of an end-to-end run. Credentials are left out: they contain the current time
 * and a random number by design.
 */
final class Transcript
{
    private static final int DUMP_LENGTH = 256;

    /** Credential headers and their content (time, random number, hash) change on every run. */
    private static final java.util.List<String> VOLATILE = java.util.List.of(
            "Credentials", "Random Number", "Generation Time", "Hash Code");

    private final StringBuilder out = new StringBuilder();

    void section(String title)
    {
        line("");
        line("== " + title);
    }

    void line(String text)
    {
        this.out.append(text).append('\n');
    }

    void op(String label, ISLE_Operation op)
    {
        line(label + ":");
        op.print(DUMP_LENGTH).lines()
                .filter(l -> !l.isBlank())
                .filter(l -> VOLATILE.stream().noneMatch(l::contains))
                .forEach(l -> line("   " + l.stripTrailing()));
    }

    @Override
    public String toString()
    {
        return this.out.toString();
    }
}
