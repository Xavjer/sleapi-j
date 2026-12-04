package esa.sle.client;

/**
 * Why a RAF, RCF or ROCF provider rejects a START. The last four exist for the services that
 * have the parameter (GVCID: RCF and ROCF; the others: ROCF); for any other service they are
 * sent as {@link #UNABLE_TO_COMPLY}.
 */
public enum StartRejection implements Rejection
{
    OUT_OF_SERVICE, UNABLE_TO_COMPLY, INVALID_START_TIME, INVALID_STOP_TIME, MISSING_TIME_VALUE, INVALID_GVCID,
    INVALID_CONTROL_WORD_TYPE, INVALID_TC_VCID, INVALID_UPDATE_MODE
}
