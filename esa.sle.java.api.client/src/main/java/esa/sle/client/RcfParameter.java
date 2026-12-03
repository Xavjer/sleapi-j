package esa.sle.client;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import ccsds.sle.api.isrv.ircf.IRCF_GetParameter;
import ccsds.sle.api.isrv.ircf.types.RCF_Gvcid;
import ccsds.sle.api.isrv.ircf.types.RCF_ParameterName;

/**
 * An RCF parameter for {@link RcfUser#getParameter(RcfParameter)}, with the Java type of its
 * value. The minimum reporting cycle exists from version 5; earlier versions answer it with
 * 'unknown parameter'.
 */
public final class RcfParameter<T>
{
    public static final RcfParameter<Long> BUFFER_SIZE = new RcfParameter<>(RCF_ParameterName.rcfPN_bufferSize,
            IRCF_GetParameter::getTransferBufferSize);

    public static final RcfParameter<DeliveryMode> DELIVERY_MODE = new RcfParameter<>(
            RCF_ParameterName.rcfPN_deliveryMode, gp -> ReturnUser.deliveryMode(gp.getDeliveryMode().getCode()));

    /** Zero for offline delivery. */
    public static final RcfParameter<Duration> LATENCY_LIMIT = new RcfParameter<>(RCF_ParameterName.rcfPN_latencyLimit,
            gp -> Duration.ofSeconds(gp.getLatencyLimit()));

    public static final RcfParameter<Set<Gvcid>> PERMITTED_GVCIDS = new RcfParameter<>(
            RCF_ParameterName.rcfPN_permittedGvcidSet, gp -> {
                Set<Gvcid> set = new LinkedHashSet<>();
                for (RCF_Gvcid id : gp.getPermittedGvcidSet())
                {
                    set.add(RcfUser.gvcid(id));
                }
                return Set.copyOf(set);
            });

    /** Zero when periodic reporting is off. */
    public static final RcfParameter<Duration> REPORTING_CYCLE = new RcfParameter<>(
            RCF_ParameterName.rcfPN_reportingCycle, gp -> Duration.ofSeconds(gp.getReportingCycle()));

    /** Before the first START: empty in versions 2 and 3, the first permitted channel in the others. */
    public static final RcfParameter<Optional<Gvcid>> REQUESTED_GVCID = new RcfParameter<>(
            RCF_ParameterName.rcfPN_requestedGvcid, gp -> Optional.ofNullable(gp.getRequestedGvcid()).map(RcfUser::gvcid));

    public static final RcfParameter<Duration> RETURN_TIMEOUT = new RcfParameter<>(
            RCF_ParameterName.rcfPN_returnTimeoutPeriod, gp -> Duration.ofSeconds(gp.getReturnTimeoutPeriod()));

    public static final RcfParameter<Duration> MINIMUM_REPORTING_CYCLE = new RcfParameter<>(
            RCF_ParameterName.rcfPN_minReportingCycle, gp -> Duration.ofSeconds(gp.getMinimumReportingCycle()));

    final RCF_ParameterName name;

    final Function<IRCF_GetParameter, T> value;

    private RcfParameter(RCF_ParameterName name, Function<IRCF_GetParameter, T> value)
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
