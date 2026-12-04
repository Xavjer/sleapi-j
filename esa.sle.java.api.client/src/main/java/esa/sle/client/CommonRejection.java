package esa.sle.client;

/** The diagnostics every confirmed operation can be rejected with (CCSDS 913.1 'common diagnostics'). */
public enum CommonRejection implements Rejection
{
    DUPLICATE_INVOKE_ID, OTHER_REASON
}
