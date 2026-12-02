package esa.sle.client;

import java.time.Duration;
import java.util.EnumSet;
import java.util.Set;
import java.util.function.Function;

import ccsds.sle.api.isrv.iraf.IRAF_GetParameter;
import ccsds.sle.api.isrv.iraf.types.RAF_ParameterName;
import ccsds.sle.api.isrv.iraf.types.RAF_RequestedFrameQuality;

/**
 * A RAF parameter for {@link RafUser#getParameter(RafParameter)}, with the Java type of its value.
 * Minimum reporting cycle and permitted frame quality exist from version 5; earlier versions
 * answer them with 'unknown parameter'.
 */
public final class RafParameter<T>
{
    public static final RafParameter<Long> BUFFER_SIZE = new RafParameter<>(RAF_ParameterName.rafPN_bufferSize,
            IRAF_GetParameter::getTransferBufferSize);

    public static final RafParameter<DeliveryMode> DELIVERY_MODE = new RafParameter<>(
            RAF_ParameterName.rafPN_deliveryMode, gp -> ReturnUser.deliveryMode(gp.getDeliveryMode().getCode()));

    /** Zero for offline delivery. */
    public static final RafParameter<Duration> LATENCY_LIMIT = new RafParameter<>(RAF_ParameterName.rafPN_latencyLimit,
            gp -> Duration.ofSeconds(gp.getLatencyLimit()));

    /** Zero when periodic reporting is off. */
    public static final RafParameter<Duration> REPORTING_CYCLE = new RafParameter<>(
            RAF_ParameterName.rafPN_reportingCycle, gp -> Duration.ofSeconds(gp.getReportingCycle()));

    public static final RafParameter<RafStart.RequestedQuality> REQUESTED_FRAME_QUALITY = new RafParameter<>(
            RAF_ParameterName.rafPN_requestFrameQuality,
            gp -> RafUser.requestedQuality(gp.getRequestedFrameQuality().getCode()));

    public static final RafParameter<Duration> RETURN_TIMEOUT = new RafParameter<>(
            RAF_ParameterName.rafPN_returnTimeoutPeriod, gp -> Duration.ofSeconds(gp.getReturnTimeoutPeriod()));

    public static final RafParameter<Duration> MINIMUM_REPORTING_CYCLE = new RafParameter<>(
            RAF_ParameterName.rafPN_minReportingCycle, gp -> Duration.ofSeconds(gp.getMinimumReportingCycle()));

    public static final RafParameter<Set<RafStart.RequestedQuality>> PERMITTED_FRAME_QUALITY = new RafParameter<>(
            RAF_ParameterName.rafPN_permittedFrameQuality, gp -> {
                Set<RafStart.RequestedQuality> set = EnumSet.noneOf(RafStart.RequestedQuality.class);
                for (RAF_RequestedFrameQuality q : gp.getPermittedFrameQuality())
                {
                    set.add(RafUser.requestedQuality(q.getCode()));
                }
                return Set.copyOf(set);
            });

    final RAF_ParameterName name;

    final Function<IRAF_GetParameter, T> value;

    private RafParameter(RAF_ParameterName name, Function<IRAF_GetParameter, T> value)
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
