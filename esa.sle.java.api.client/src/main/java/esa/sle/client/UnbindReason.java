package esa.sle.client;

/** Why the user releases an association. */
public enum UnbindReason
{
    /** Done with the service instance: the provider ends its provision period. */
    END,
    /** Coming back later: the service instance can be bound again. */
    SUSPEND,
    VERSION_NOT_SUPPORTED,
    OTHER
}
