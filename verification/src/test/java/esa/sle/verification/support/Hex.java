package esa.sle.verification.support;

import java.util.HexFormat;

public final class Hex
{
    private static final HexFormat FORMAT = HexFormat.of();

    private Hex()
    {
    }

    public static String of(byte[] bytes)
    {
        return bytes == null ? "<null>" : FORMAT.formatHex(bytes);
    }

    public static byte[] parse(String hex)
    {
        return FORMAT.parseHex(hex);
    }

    /** Deterministic test payload 00 01 02 ... of the given length. */
    public static byte[] pattern(int length)
    {
        byte[] data = new byte[length];
        for (int i = 0; i < length; i++)
        {
            data[i] = (byte) i;
        }
        return data;
    }
}
