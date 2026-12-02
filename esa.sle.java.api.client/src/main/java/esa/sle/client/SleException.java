package esa.sle.client;

/**
 * An operation failed: the API refused it, the provider rejected it, or the association ended
 * before its return arrived. The message names the operation and the SLE diagnostic.
 */
public class SleException extends RuntimeException
{
    private static final long serialVersionUID = 1L;

    private final String operation;

    private final String diagnostic;

    public SleException(String operation, String diagnostic)
    {
        super(operation + ": " + diagnostic);
        this.operation = operation;
        this.diagnostic = diagnostic;
    }

    public SleException(String operation, String diagnostic, Throwable cause)
    {
        super(operation + ": " + diagnostic, cause);
        this.operation = operation;
        this.diagnostic = diagnostic;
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
}
