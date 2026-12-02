package esa.sle.impl.api.apise.slese;

import java.util.EnumSet;
import java.util.Set;

import ccsds.sle.api.isrv.icltu.types.CLTU_ParameterName;
import ccsds.sle.api.isrv.ifsp.types.FSP_ParameterName;
import ccsds.sle.api.isrv.iraf.types.RAF_ParameterName;
import ccsds.sle.api.isrv.ircf.types.RCF_ParameterName;
import ccsds.sle.api.isrv.irocf.types.ROCF_ParameterName;

/**
 * Which GET-PARAMETER parameters a service version has (finding F3). A provider answers a
 * request for any other parameter with the diagnostic 'unknown parameter', because the return
 * of that version cannot carry its value.
 * <p>
 * The sets follow the GET-PARAMETER return types of the versions: minimum reporting cycle came
 * with version 5 of every service, permitted frame quality with RAF version 5; FSP version 2
 * added bit lock required and RF available required, version 5 the CLCW, repetition and throw
 * event parameters.
 */
public final class EE_APISE_ParameterVersions
{
    private static final Set<FSP_ParameterName> FSP_SINCE_V5 = EnumSet.of(FSP_ParameterName.fspPN_clcwGlobalVcId,
                                                                          FSP_ParameterName.fspPN_clcwPhysicalChannel,
                                                                          FSP_ParameterName.fspPN_copCntrFramesRepetion,
                                                                          FSP_ParameterName.fspPN_minReportingCycle,
                                                                          FSP_ParameterName.fspPN_seqCntrFramesRepetition,
                                                                          FSP_ParameterName.fspPN_throwEventOperation);

    private static final Set<FSP_ParameterName> FSP_SINCE_V2 = EnumSet.of(FSP_ParameterName.fspPN_bitLockRequired,
                                                                          FSP_ParameterName.fspPN_rfAvailableRequired);

    private EE_APISE_ParameterVersions()
    {
    }

    public static boolean isDefined(RAF_ParameterName name, int version)
    {
        return switch (name)
        {
        case rafPN_invalid -> false;
        case rafPN_minReportingCycle, rafPN_permittedFrameQuality -> version >= 5;
        default -> true;
        };
    }

    public static boolean isDefined(RCF_ParameterName name, int version)
    {
        return switch (name)
        {
        case rcfPN_invalid -> false;
        case rcfPN_minReportingCycle -> version >= 5;
        default -> true;
        };
    }

    public static boolean isDefined(ROCF_ParameterName name, int version)
    {
        return switch (name)
        {
        case rocfPN_invalid -> false;
        case rocfPN_minReportingCycle -> version >= 5;
        default -> true;
        };
    }

    public static boolean isDefined(CLTU_ParameterName name, int version)
    {
        return switch (name)
        {
        case cltuPN_invalid -> false;
        case cltuPN_minimumReportingCycle -> version >= 5;
        default -> true;
        };
    }

    public static boolean isDefined(FSP_ParameterName name, int version)
    {
        if (name == FSP_ParameterName.fspPN_invalid)
        {
            return false;
        }
        if (FSP_SINCE_V5.contains(name))
        {
            return version >= 5;
        }
        if (FSP_SINCE_V2.contains(name))
        {
            return version >= 2;
        }
        return true;
    }
}
