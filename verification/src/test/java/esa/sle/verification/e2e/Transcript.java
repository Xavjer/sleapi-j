package esa.sle.verification.e2e;

import ccsds.sle.api.isle.iop.ISLE_Operation;

/**
 * Text record of an end-to-end run. Credentials are left out: they contain the current time
 * and a random number by design.
 */
final class Transcript
{
    private static final int DUMP_LENGTH = 256;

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
                .filter(l -> !l.contains("Credentials"))
                .forEach(l -> line("   " + l.stripTrailing()));
    }

    @Override
    public String toString()
    {
        return this.out.toString();
    }
}
