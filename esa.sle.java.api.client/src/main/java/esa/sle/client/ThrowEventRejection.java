package esa.sle.client;

/** Why a CLTU or FSP provider rejects a THROW-EVENT. */
public enum ThrowEventRejection implements Rejection
{
    OPERATION_NOT_SUPPORTED, OUT_OF_SEQUENCE, NO_SUCH_EVENT
}
