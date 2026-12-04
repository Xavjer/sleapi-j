package esa.sle.client;

/** Why a provider rejects a SCHEDULE-STATUS-REPORT. */
public enum StatusReportRejection implements Rejection
{
    /** Periodic reports in offline delivery mode. */
    NOT_SUPPORTED_IN_THIS_DELIVERY_MODE,
    /** A stop when no periodic report is scheduled. */
    ALREADY_STOPPED,
    /** A reporting cycle outside the range the provider accepts. */
    INVALID_REPORTING_CYCLE
}
