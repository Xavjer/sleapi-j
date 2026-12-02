package esa.sle.client;

/** Which operations of a peer carry ISP1 credentials. */
public enum Authentication
{
    /** No credentials. */
    NONE,
    /** Credentials on BIND and its return only. */
    BIND,
    /** Credentials on every operation. */
    ALL
}
