package esa.sle.client;

import java.util.Optional;

import org.jspecify.annotations.Nullable;

/**
 * An operation failed: the API refused it, the provider rejected it, or the association ended
 * before its return arrived. The message names the operation and the SLE diagnostic. When the
 * provider rejected it, {@link #rejection()} has the diagnostic as a value to act on.
 */
public class SleException extends RuntimeException
{
    private static final long serialVersionUID = 1L;

    private final String operation;

    private final String diagnostic;

    private final @Nullable Rejection rejection;

    public SleException(String operation, String diagnostic)
    {
        this(operation, diagnostic, (Rejection) null);
    }

    public SleException(String operation, String diagnostic, Throwable cause)
    {
        super(operation + ": " + diagnostic, cause);
        this.operation = operation;
        this.diagnostic = diagnostic;
        this.rejection = null;
    }

    /**
     * The provider rejected the operation.
     *
     * @param operation  the operation
     * @param diagnostic the diagnostic as text
     * @param rejection  the diagnostic as a value, null when the provider sent none this API knows
     */
    public SleException(String operation, String diagnostic, @Nullable Rejection rejection)
    {
        super(operation + ": " + diagnostic);
        this.operation = operation;
        this.diagnostic = diagnostic;
        this.rejection = rejection;
    }

    /** The operation, as the API names it (for example {@code BIND}, {@code START}). */
    public String operation()
    {
        return this.operation;
    }

    /** The diagnostic of the rejection or the reason of the failure. */
    public String diagnostic()
    {
        return this.diagnostic;
    }

    /**
     * Why the provider rejected the operation. Empty when the API refused it, the association ended
     * before the return, or the provider's diagnostic could not be decoded.
     */
    public Optional<Rejection> rejection()
    {
        return Optional.ofNullable(this.rejection);
    }

    /**
     * The rejection, if the provider rejected the operation with a diagnostic of this type.
     *
     * @param type for example {@code BindRejection.class}
     */
    public <T extends Rejection> Optional<T> rejection(Class<T> type)
    {
        return type.isInstance(this.rejection) ? Optional.of(type.cast(this.rejection)) : Optional.empty();
    }
}
