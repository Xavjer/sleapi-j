package esa.sle.client;

import java.time.Duration;
import java.util.Optional;
import java.util.function.Function;

import ccsds.sle.api.isle.it.SLE_YesNo;
import ccsds.sle.api.isrv.icltu.ICLTU_GetParameter;
import ccsds.sle.api.isrv.icltu.types.CLTU_ClcwGvcId;
import ccsds.sle.api.isrv.icltu.types.CLTU_ClcwPhysicalChannel;
import ccsds.sle.api.isrv.icltu.types.CLTU_ConfType;
import ccsds.sle.api.isrv.icltu.types.CLTU_NotificationMode;
import ccsds.sle.api.isrv.icltu.types.CLTU_ParameterName;
import ccsds.sle.api.isrv.icltu.types.CLTU_PlopInEffect;
import ccsds.sle.api.isrv.icltu.types.CLTU_ProtocolAbortMode;

/**
 * A CLTU parameter for {@link CltuUser#getParameter(CltuParameter)}, with the Java type of its
 * value. Several exist from a version on only (the minimum reporting cycle from 5, the CLCW and
 * acquisition parameters from 4); earlier versions answer them with 'unknown parameter'.
 */
public final class CltuParameter<T>
{
    public enum Plop
    {
        PLOP_1, PLOP_2
    }

    public enum NotificationMode
    {
        DEFERRED, IMMEDIATE
    }

    public enum ProtocolAbortMode
    {
        /** Production stops when the association is lost. */
        ABORT,
        /** Radiation of the accepted CLTUs continues. */
        CONTINUE
    }

    public static final CltuParameter<Integer> ACQUISITION_SEQUENCE_LENGTH = new CltuParameter<>(
            CLTU_ParameterName.cltuPN_acquisitionSequenceLength, ICLTU_GetParameter::getAcquisitionSequenceLength);

    public static final CltuParameter<Boolean> BIT_LOCK_REQUIRED = new CltuParameter<>(
            CLTU_ParameterName.cltuPN_bitLockRequired, gp -> gp.getBitLockRequired() == SLE_YesNo.sleYN_Yes);

    /** Empty if the provider has no CLCW channel configured. */
    public static final CltuParameter<Optional<Gvcid>> CLCW_GLOBAL_VCID = new CltuParameter<>(
            CLTU_ParameterName.cltuPN_clcwGlobalVcid, gp -> {
                CLTU_ClcwGvcId id = gp.getClcwGlobalVcid();
                return id == null || id.getConfigType() != CLTU_ConfType.cltuCT_configured || id.getCltuGvcId() == null
                        ? Optional.empty() : Optional.of(CltuUser.gvcid(id.getCltuGvcId()));
            });

    /** Empty if the provider has no CLCW physical channel configured. */
    public static final CltuParameter<Optional<String>> CLCW_PHYSICAL_CHANNEL = new CltuParameter<>(
            CLTU_ParameterName.cltuPN_clcwPhysicalChannel, gp -> {
                CLTU_ClcwPhysicalChannel pc = gp.getClcwPhysicalChannel();
                return pc == null || pc.getConfigType() != CLTU_ConfType.cltuCT_configured
                        ? Optional.empty() : Optional.ofNullable(pc.getCltuPhyChannel());
            });

    public static final CltuParameter<Long> EXPECTED_CLTU_ID = new CltuParameter<>(
            CLTU_ParameterName.cltuPN_expectedSlduIdentification, ICLTU_GetParameter::getExpectedCltuId);

    public static final CltuParameter<Long> EXPECTED_EVENT_INVOCATION_ID = new CltuParameter<>(
            CLTU_ParameterName.cltuPN_expectedEventInvocationId, ICLTU_GetParameter::getExpectedEventInvocationId);

    /** Octets. */
    public static final CltuParameter<Long> MAXIMUM_CLTU_LENGTH = new CltuParameter<>(
            CLTU_ParameterName.cltuPN_maximumSlduLength, ICLTU_GetParameter::getMaximumSlduLength);

    public static final CltuParameter<Duration> MINIMUM_DELAY_TIME = new CltuParameter<>(
            CLTU_ParameterName.cltuPN_minimumDelayTime, gp -> Duration.ofNanos(gp.getMinimumDelayTime() * 1_000L));

    public static final CltuParameter<Duration> MINIMUM_REPORTING_CYCLE = new CltuParameter<>(
            CLTU_ParameterName.cltuPN_minimumReportingCycle, gp -> Duration.ofSeconds(gp.getMinimumReportingCycle()));

    /** Subcarrier frequency or, with direct modulation, bit rate; in tenths of Hz. */
    public static final CltuParameter<Long> MODULATION_FREQUENCY = new CltuParameter<>(
            CLTU_ParameterName.cltuPN_modulationFrequency, ICLTU_GetParameter::getModulationFrequency);

    /** Milliradians. */
    public static final CltuParameter<Integer> MODULATION_INDEX = new CltuParameter<>(
            CLTU_ParameterName.cltuPN_modulationIndex, ICLTU_GetParameter::getModulationIndex);

    public static final CltuParameter<NotificationMode> NOTIFICATION_MODE = new CltuParameter<>(
            CLTU_ParameterName.cltuPN_notificationMode,
            gp -> gp.getNotificationMode() == CLTU_NotificationMode.cltuNM_immediate ? NotificationMode.IMMEDIATE
                    : NotificationMode.DEFERRED);

    public static final CltuParameter<Integer> PLOP1_IDLE_SEQUENCE_LENGTH = new CltuParameter<>(
            CLTU_ParameterName.cltuPN_plop1IdleSequenceLength, ICLTU_GetParameter::getPlop1IdleSequenceLength);

    public static final CltuParameter<Plop> PLOP_IN_EFFECT = new CltuParameter<>(CLTU_ParameterName.cltuPN_plopInEffect,
            gp -> gp.getPlopInEffect() == CLTU_PlopInEffect.cltuPIE_plop2 ? Plop.PLOP_2 : Plop.PLOP_1);

    public static final CltuParameter<ProtocolAbortMode> PROTOCOL_ABORT_MODE = new CltuParameter<>(
            CLTU_ParameterName.cltuPN_protocolAbortMode,
            gp -> gp.getProtocolAbortMode() == CLTU_ProtocolAbortMode.cltuPAM_continue ? ProtocolAbortMode.CONTINUE
                    : ProtocolAbortMode.ABORT);

    /** Zero when periodic reporting is off. */
    public static final CltuParameter<Duration> REPORTING_CYCLE = new CltuParameter<>(
            CLTU_ParameterName.cltuPN_reportingCycle, gp -> Duration.ofSeconds(gp.getReportingCycle()));

    public static final CltuParameter<Duration> RETURN_TIMEOUT = new CltuParameter<>(
            CLTU_ParameterName.cltuPN_returnTimeoutPeriod, gp -> Duration.ofSeconds(gp.getReturnTimeoutPeriod()));

    public static final CltuParameter<Boolean> RF_AVAILABLE_REQUIRED = new CltuParameter<>(
            CLTU_ParameterName.cltuPN_rfAvailableRequired, gp -> gp.getRfAvailableRequired() == SLE_YesNo.sleYN_Yes);

    public static final CltuParameter<Integer> SUBCARRIER_TO_BIT_RATE_RATIO = new CltuParameter<>(
            CLTU_ParameterName.cltuPN_subcarrierToBitRateRatio, ICLTU_GetParameter::getSubcarrierToBitRateRatio);

    final CLTU_ParameterName name;

    final Function<ICLTU_GetParameter, T> value;

    private CltuParameter(CLTU_ParameterName name, Function<ICLTU_GetParameter, T> value)
    {
        this.name = name;
        this.value = value;
    }

    @Override
    public String toString()
    {
        return this.name.toString();
    }
}
