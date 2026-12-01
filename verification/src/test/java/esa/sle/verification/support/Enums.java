package esa.sle.verification.support;

import java.util.Arrays;
import java.util.List;

public final class Enums
{
    private Enums()
    {
    }

    /** All constants except the API's "invalid" placeholders, in declaration order. */
    public static <E extends Enum<E>> List<E> valid(Class<E> type)
    {
        return Arrays.stream(type.getEnumConstants()).filter(e -> !e.name().endsWith("invalid")).toList();
    }
}
