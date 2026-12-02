package esa.sle.client;

import java.util.Arrays;
import java.util.HexFormat;

/**
 * A password of the ISP1 authentication, 6 to 16 octets. {@link #toString()} never shows it.
 */
public final class Secret
{
    private final byte[] bytes;

    private Secret(byte[] bytes)
    {
        // what the API's configuration takes, checked here so the error names the cause
        if (bytes.length < 6 || bytes.length > 16)
        {
            throw new IllegalArgumentException("a password has 6 to 16 octets, not " + bytes.length);
        }
        this.bytes = bytes.clone();
    }

    /** From hexadecimal digits, as the configuration files of the API write passwords. */
    public static Secret hex(String hex)
    {
        return new Secret(HexFormat.of().parseHex(hex));
    }

    public static Secret of(byte[] bytes)
    {
        return new Secret(bytes);
    }

    byte[] bytes()
    {
        return this.bytes.clone();
    }

    String toHex()
    {
        return HexFormat.of().formatHex(this.bytes);
    }

    @Override
    public boolean equals(Object o)
    {
        return o instanceof Secret other && Arrays.equals(this.bytes, other.bytes);
    }

    @Override
    public int hashCode()
    {
        return Arrays.hashCode(this.bytes);
    }

    @Override
    public String toString()
    {
        return "Secret[***]";
    }
}
