package esa.sle.client;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Function;

import ccsds.sle.api.isrv.irocf.IROCF_GetParameter;
import ccsds.sle.api.isrv.irocf.types.ROCF_ControlWordType;
import ccsds.sle.api.isrv.irocf.types.ROCF_Gvcid;
import ccsds.sle.api.isrv.irocf.types.ROCF_ParameterName;
import ccsds.sle.api.isrv.irocf.types.ROCF_UpdateMode;

/**
 * A ROCF parameter for {@link RocfUser#getParameter(RocfParameter)}, with the Java type of its
 * value. The minimum reporting cycle exists from version 5; earlier versions answer it with
 * 'unknown parameter'.
 */
public final class RocfParameter<T>
{
    public static final RocfParameter<Long> BUFFER_SIZE = new RocfParameter<>(ROCF_ParameterName.rocfPN_bufferSize,
            IROCF_GetParameter::getTransferBufferSize);

    public static final RocfParameter<DeliveryMode> DELIVERY_MODE = new RocfParameter<>(
            ROCF_ParameterName.rocfPN_deliveryMode, gp -> ReturnUser.deliveryMode(gp.getDeliveryMode().getCode()));

    /** Zero for offline delivery. */
    public static final RocfParameter<Duration> LATENCY_LIMIT = new RocfParameter<>(
            ROCF_ParameterName.rocfPN_latencyLimit, gp -> Duration.ofSeconds(gp.getLatencyLimit()));

    public static final RocfParameter<Set<Gvcid>> PERMITTED_GVCIDS = new RocfParameter<>(
            ROCF_ParameterName.rocfPN_permittedGvcidSet, gp -> {
                Set<Gvcid> set = new LinkedHashSet<>();
                for (ROCF_Gvcid id : gp.getPermittedGvcidSet())
                {
                    set.add(RocfUser.gvcid(id));
                }
                return Set.copyOf(set);
            });

    public static final RocfParameter<Set<RocfStart.ControlWords>> PERMITTED_CONTROL_WORDS = new RocfParameter<>(
            ROCF_ParameterName.rocfPN_permittedControlWordTypeSet, gp -> {
                Set<RocfStart.ControlWords> set = new LinkedHashSet<>();
                for (ROCF_ControlWordType t : gp.getPermittedControlWordTypeSet())
                {
                    RocfUser.controlWords(t).ifPresent(set::add);
                }
                return Set.copyOf(set);
            });

    public static final RocfParameter<Set<Integer>> PERMITTED_TC_VIRTUAL_CHANNELS = new RocfParameter<>(
            ROCF_ParameterName.rocfPN_permittedTcVcidSet, gp -> {
                Set<Integer> set = new LinkedHashSet<>();
                for (long vc : gp.getPermittedTcVcidSet())
                {
                    set.add(Math.toIntExact(vc));
                }
                return Set.copyOf(set);
            });

    public static final RocfParameter<Set<RocfStart.UpdateMode>> PERMITTED_UPDATE_MODES = new RocfParameter<>(
            ROCF_ParameterName.rocfPN_permittedUpdateModeSet, gp -> {
                Set<RocfStart.UpdateMode> set = new LinkedHashSet<>();
                for (ROCF_UpdateMode m : gp.getPermittedUpdateModeSet())
                {
                    RocfUser.updateMode(m).ifPresent(set::add);
                }
                return Set.copyOf(set);
            });

    /** Zero when periodic reporting is off. */
    public static final RocfParameter<Duration> REPORTING_CYCLE = new RocfParameter<>(
            ROCF_ParameterName.rocfPN_reportingCycle, gp -> Duration.ofSeconds(gp.getReportingCycle()));

    /**
     * Before the first START: empty in versions 1 to 4, the first permitted channel from version 5
     * on (the provider reports it so).
     */
    public static final RocfParameter<Optional<Gvcid>> REQUESTED_GVCID = new RocfParameter<>(
            ROCF_ParameterName.rocfPN_requestedGvcid,
            gp -> Optional.ofNullable(gp.getRequestedGvcid()).map(RocfUser::gvcid));

    /** Before the first START: empty in versions 1 to 4, the first permitted type from version 5 on. */
    public static final RocfParameter<Optional<RocfStart.ControlWords>> REQUESTED_CONTROL_WORDS = new RocfParameter<>(
            ROCF_ParameterName.rocfPN_requestedControlWordType,
            gp -> RocfUser.controlWords(gp.getRequestedControlWordType()));

    /**
     * Empty when no TC virtual channel was requested; before the first START also in versions 1 to
     * 4, the first permitted one from version 5 on.
     */
    public static final RocfParameter<OptionalInt> REQUESTED_TC_VIRTUAL_CHANNEL = new RocfParameter<>(
            ROCF_ParameterName.rocfPN_requestedTcVcid,
            gp -> gp.getTcVcidUsed() ? OptionalInt.of(Math.toIntExact(gp.getRequestedTcVcid())) : OptionalInt.empty());

    /** Before the first START: empty in versions 1 to 4, the first permitted mode from version 5 on. */
    public static final RocfParameter<Optional<RocfStart.UpdateMode>> REQUESTED_UPDATE_MODE = new RocfParameter<>(
            ROCF_ParameterName.rocfPN_requestedUpdateMode, gp -> RocfUser.updateMode(gp.getRequestedUpdateMode()));

    public static final RocfParameter<Duration> RETURN_TIMEOUT = new RocfParameter<>(
            ROCF_ParameterName.rocfPN_returnTimeoutPeriod, gp -> Duration.ofSeconds(gp.getReturnTimeoutPeriod()));

    public static final RocfParameter<Duration> MINIMUM_REPORTING_CYCLE = new RocfParameter<>(
            ROCF_ParameterName.rocfPN_minReportingCycle, gp -> Duration.ofSeconds(gp.getMinimumReportingCycle()));

    final ROCF_ParameterName name;

    final Function<IROCF_GetParameter, T> value;

    private RocfParameter(ROCF_ParameterName name, Function<IROCF_GetParameter, T> value)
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
