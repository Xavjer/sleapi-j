package esa.sle.client;

import ccsds.sle.api.isle.it.SLE_BindDiagnostic;
import ccsds.sle.api.isle.it.SLE_Diagnostics;
import ccsds.sle.api.isle.it.SLE_ScheduleStatusReportDiagnostic;
import ccsds.sle.api.isrv.icltu.types.CLTU_GetParameterDiagnostic;
import ccsds.sle.api.isrv.icltu.types.CLTU_StartDiagnostic;
import ccsds.sle.api.isrv.icltu.types.CLTU_ThrowEventDiagnostic;
import ccsds.sle.api.isrv.icltu.types.CLTU_TransferDataDiagnostic;
import ccsds.sle.api.isrv.ifsp.types.FSP_GetParameterDiagnostic;
import ccsds.sle.api.isrv.ifsp.types.FSP_InvokeDirectiveDiagnostic;
import ccsds.sle.api.isrv.ifsp.types.FSP_StartDiagnostic;
import ccsds.sle.api.isrv.ifsp.types.FSP_ThrowEventDiagnostic;
import ccsds.sle.api.isrv.ifsp.types.FSP_TransferDataDiagnostic;
import ccsds.sle.api.isrv.iraf.types.RAF_GetParameterDiagnostic;
import ccsds.sle.api.isrv.iraf.types.RAF_StartDiagnostic;
import ccsds.sle.api.isrv.ircf.types.RCF_GetParameterDiagnostic;
import ccsds.sle.api.isrv.ircf.types.RCF_StartDiagnostic;
import ccsds.sle.api.isrv.irocf.types.ROCF_GetParameterDiagnostic;
import ccsds.sle.api.isrv.irocf.types.ROCF_StartDiagnostic;

import org.jspecify.annotations.Nullable;

/**
 * The diagnostic of a negative return: its text as the CCSDS API spells it and, when the provider
 * sent a known value, the {@link Rejection}. The 'invalid' values of the API (a diagnostic that could
 * not be decoded) have none.
 */
record Diagnosis(String text, @Nullable Rejection rejection)
{
    /** A negative return without a readable diagnostic. */
    static final Diagnosis REJECTED = new Diagnosis("rejected", null);

    static Diagnosis of(@Nullable Object diagnostic, @Nullable Rejection rejection)
    {
        return diagnostic == null ? REJECTED : new Diagnosis(String.valueOf(diagnostic), rejection);
    }

    static Diagnosis common(@Nullable SLE_Diagnostics d)
    {
        return of(d, d == null ? null : switch (d)
        {
        case sleD_duplicateInvokeId -> CommonRejection.DUPLICATE_INVOKE_ID;
        case sleD_otherReason -> CommonRejection.OTHER_REASON;
        default -> null;
        });
    }

    static Diagnosis bind(@Nullable SLE_BindDiagnostic d)
    {
        return of(d, d == null ? null : switch (d)
        {
        case sleBD_accessDenied -> BindRejection.ACCESS_DENIED;
        case sleBD_serviceTypeNotSupported -> BindRejection.SERVICE_TYPE_NOT_SUPPORTED;
        case sleBD_versionNotSupported -> BindRejection.VERSION_NOT_SUPPORTED;
        case sleBD_noSuchServiceInstance -> BindRejection.NO_SUCH_SERVICE_INSTANCE;
        case sleBD_alreadyBound -> BindRejection.ALREADY_BOUND;
        case sleBD_siNotAccessibleToThisInitiator -> BindRejection.NOT_ACCESSIBLE_TO_THIS_INITIATOR;
        case sleBD_inconsistentServiceType -> BindRejection.INCONSISTENT_SERVICE_TYPE;
        case sleBD_invalidTime -> BindRejection.INVALID_TIME;
        case sleBD_outOfService -> BindRejection.OUT_OF_SERVICE;
        case sleBD_otherReason -> BindRejection.OTHER_REASON;
        default -> null;
        });
    }

    static Diagnosis statusReport(@Nullable SLE_ScheduleStatusReportDiagnostic d)
    {
        return of(d, d == null ? null : switch (d)
        {
        case sleSSD_notSupportedInThisDeliveryMode -> StatusReportRejection.NOT_SUPPORTED_IN_THIS_DELIVERY_MODE;
        case sleSSD_alreadyStopped -> StatusReportRejection.ALREADY_STOPPED;
        case sleSSD_invalidReportingCycle -> StatusReportRejection.INVALID_REPORTING_CYCLE;
        default -> null;
        });
    }

    /** GET-PARAMETER has one specific diagnostic in every service. */
    static Diagnosis unknownParameter(@Nullable Object d, boolean known)
    {
        return of(d, known ? ParameterRejection.UNKNOWN_PARAMETER : null);
    }

    static Diagnosis rafParameter(@Nullable RAF_GetParameterDiagnostic d)
    {
        return unknownParameter(d, d == RAF_GetParameterDiagnostic.rafGP_unknownParameter);
    }

    static Diagnosis rcfParameter(@Nullable RCF_GetParameterDiagnostic d)
    {
        return unknownParameter(d, d == RCF_GetParameterDiagnostic.rcfGP_unknownParameter);
    }

    static Diagnosis rocfParameter(@Nullable ROCF_GetParameterDiagnostic d)
    {
        return unknownParameter(d, d == ROCF_GetParameterDiagnostic.rocfGP_unknownParameter);
    }

    static Diagnosis cltuParameter(@Nullable CLTU_GetParameterDiagnostic d)
    {
        return unknownParameter(d, d == CLTU_GetParameterDiagnostic.cltuGP_unknownParameter);
    }

    static Diagnosis fspParameter(@Nullable FSP_GetParameterDiagnostic d)
    {
        return unknownParameter(d, d == FSP_GetParameterDiagnostic.fspGP_unknownParameter);
    }

    static Diagnosis rafStart(@Nullable RAF_StartDiagnostic d)
    {
        return of(d, d == null ? null : switch (d)
        {
        case rafSD_outOfService -> StartRejection.OUT_OF_SERVICE;
        case rafSD_unableToComply -> StartRejection.UNABLE_TO_COMPLY;
        case rafSD_invalidStartTime -> StartRejection.INVALID_START_TIME;
        case rafSD_invalidStopTime -> StartRejection.INVALID_STOP_TIME;
        case rafSD_missingTimeValue -> StartRejection.MISSING_TIME_VALUE;
        default -> null;
        });
    }

    static Diagnosis rcfStart(@Nullable RCF_StartDiagnostic d)
    {
        return of(d, d == null ? null : switch (d)
        {
        case rcfSD_outOfService -> StartRejection.OUT_OF_SERVICE;
        case rcfSD_unableToComply -> StartRejection.UNABLE_TO_COMPLY;
        case rcfSD_invalidStartTime -> StartRejection.INVALID_START_TIME;
        case rcfSD_invalidStopTime -> StartRejection.INVALID_STOP_TIME;
        case rcfSD_missingTimeValue -> StartRejection.MISSING_TIME_VALUE;
        case rcfSD_invalidGvcId -> StartRejection.INVALID_GVCID;
        default -> null;
        });
    }

    static Diagnosis rocfStart(@Nullable ROCF_StartDiagnostic d)
    {
        return of(d, d == null ? null : switch (d)
        {
        case rocfSD_outOfService -> StartRejection.OUT_OF_SERVICE;
        case rocfSD_unableToComply -> StartRejection.UNABLE_TO_COMPLY;
        case rocfSD_invalidStartTime -> StartRejection.INVALID_START_TIME;
        case rocfSD_invalidStopTime -> StartRejection.INVALID_STOP_TIME;
        case rocfSD_missingTimeValue -> StartRejection.MISSING_TIME_VALUE;
        case rocfSD_invalidGvcId -> StartRejection.INVALID_GVCID;
        case rocfSD_invalidControlWordType -> StartRejection.INVALID_CONTROL_WORD_TYPE;
        case rocfSD_invalidTcVcid -> StartRejection.INVALID_TC_VCID;
        case rocfSD_invalidUpdateMode -> StartRejection.INVALID_UPDATE_MODE;
        default -> null;
        });
    }

    static Diagnosis cltuStart(@Nullable CLTU_StartDiagnostic d)
    {
        return of(d, d == null ? null : switch (d)
        {
        case cltuSTD_outOfService -> CltuProvider.StartRejection.OUT_OF_SERVICE;
        case cltuSTD_unableToComply -> CltuProvider.StartRejection.UNABLE_TO_COMPLY;
        case cltuSTD_productionTimeExpired -> CltuProvider.StartRejection.PRODUCTION_TIME_EXPIRED;
        case cltuSTD_invalidCltuId -> CltuProvider.StartRejection.INVALID_CLTU_ID;
        default -> null;
        });
    }

    static Diagnosis cltuTransfer(@Nullable CLTU_TransferDataDiagnostic d)
    {
        return of(d, d == null ? null : switch (d)
        {
        case cltuXFD_unableToProcess -> CltuProvider.TransferRejection.UNABLE_TO_PROCESS;
        case cltuXFD_unableToStore -> CltuProvider.TransferRejection.UNABLE_TO_STORE;
        case cltuXFD_outOfSequence -> CltuProvider.TransferRejection.OUT_OF_SEQUENCE;
        case cltuXFD_inconsistenceTimeRange -> CltuProvider.TransferRejection.INCONSISTENT_TIME_RANGE;
        case cltuXFD_invalidTime -> CltuProvider.TransferRejection.INVALID_TIME;
        case cltuXFD_lateSldu -> CltuProvider.TransferRejection.LATE_CLTU;
        case cltuXFD_invalidDelayTime -> CltuProvider.TransferRejection.INVALID_DELAY_TIME;
        case cltuXFD_cltuError -> CltuProvider.TransferRejection.CLTU_ERROR;
        default -> null;
        });
    }

    static Diagnosis cltuThrowEvent(@Nullable CLTU_ThrowEventDiagnostic d)
    {
        return of(d, d == null ? null : switch (d)
        {
        case cltuTED_operationNotSupported -> ThrowEventRejection.OPERATION_NOT_SUPPORTED;
        case cltuTED_outOfSequence -> ThrowEventRejection.OUT_OF_SEQUENCE;
        case cltuTED_noSuchEvent -> ThrowEventRejection.NO_SUCH_EVENT;
        default -> null;
        });
    }

    static Diagnosis fspStart(@Nullable FSP_StartDiagnostic d)
    {
        return of(d, d == null ? null : switch (d)
        {
        case fspSTD_outOfService -> FspProvider.StartRejection.OUT_OF_SERVICE;
        case fspSTD_unableToComply -> FspProvider.StartRejection.UNABLE_TO_COMPLY;
        case fspSTD_productionTimeExpired -> FspProvider.StartRejection.PRODUCTION_TIME_EXPIRED;
        default -> null;
        });
    }

    static Diagnosis fspTransfer(@Nullable FSP_TransferDataDiagnostic d)
    {
        return of(d, d == null ? null : switch (d)
        {
        case fspXFD_unableToProcess -> FspProvider.TransferRejection.UNABLE_TO_PROCESS;
        case fspXFD_unableToStore -> FspProvider.TransferRejection.UNABLE_TO_STORE;
        case fspXFD_packetIdOutOfSequence -> FspProvider.TransferRejection.OUT_OF_SEQUENCE;
        case fspXFD_duplicatePacketIdentification -> FspProvider.TransferRejection.DUPLICATE_PACKET_ID;
        case fspXFD_inconsistentTimeRange -> FspProvider.TransferRejection.INCONSISTENT_TIME_RANGE;
        case fspXFD_invalidTime -> FspProvider.TransferRejection.INVALID_TIME;
        case fspXFD_conflictingProductionTimeIntervals ->
            FspProvider.TransferRejection.CONFLICTING_PRODUCTION_TIME_INTERVALS;
        case fspXFD_lateSldu -> FspProvider.TransferRejection.LATE_PACKET;
        case fspXFD_invalidDelayTime -> FspProvider.TransferRejection.INVALID_DELAY_TIME;
        case fspXFD_invalidTransmissionMode -> FspProvider.TransferRejection.INVALID_TRANSMISSION_MODE;
        case fspXFD_invalidMap -> FspProvider.TransferRejection.INVALID_MAP;
        case fspXFD_invalidNotificationRequest -> FspProvider.TransferRejection.INVALID_NOTIFICATION_REQUEST;
        case fspXFD_packetTooLong -> FspProvider.TransferRejection.PACKET_TOO_LONG;
        case fspXFD_unsupportedPacketVersion -> FspProvider.TransferRejection.UNSUPPORTED_PACKET_VERSION;
        case fspXFD_incorrectPacketType -> FspProvider.TransferRejection.INCORRECT_PACKET_TYPE;
        case fspXFD_invalidPacketApid -> FspProvider.TransferRejection.INVALID_PACKET_APID;
        default -> null;
        });
    }

    static Diagnosis fspDirective(@Nullable FSP_InvokeDirectiveDiagnostic d)
    {
        return of(d, d == null ? null : switch (d)
        {
        case fspID_directiveInvocationNotAllowed -> FspProvider.DirectiveRejection.NOT_ALLOWED;
        case fspID_directiveIdentificationOutOfSequence -> FspProvider.DirectiveRejection.OUT_OF_SEQUENCE;
        case fspID_directiveError -> FspProvider.DirectiveRejection.DIRECTIVE_ERROR;
        default -> null;
        });
    }

    static Diagnosis fspThrowEvent(@Nullable FSP_ThrowEventDiagnostic d)
    {
        return of(d, d == null ? null : switch (d)
        {
        case fspTED_operationNotSupported -> ThrowEventRejection.OPERATION_NOT_SUPPORTED;
        case fspTED_outOfSequence -> ThrowEventRejection.OUT_OF_SEQUENCE;
        case fspTED_noSuchEvent -> ThrowEventRejection.NO_SUCH_EVENT;
        default -> null;
        });
    }
}
