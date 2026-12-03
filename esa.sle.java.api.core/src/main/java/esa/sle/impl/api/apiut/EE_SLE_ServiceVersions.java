package esa.sle.impl.api.apiut;

import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;

/**
 * The service versions this API implements (P8.1). Version 6 is defined by the 2023 issues of
 * RAF (CCSDS 911.1-B-5), RCF (911.2-B-4), ROCF (911.5-B-4) and CLTU (912.1-B-5); it adds USLP
 * transfer frames. FSP stays at version 5 (912.3-B-3). ROCF and FSP have no version 3.
 */
public final class EE_SLE_ServiceVersions
{
    /** The first version with USLP channels (transfer frame version number 12). */
    public static final int USLP = 6;

    /** Transfer frame version number of a USLP channel ('1100'B, CCSDS 732.1-B-3). */
    public static final int USLP_FRAME_VERSION = 12;

    /** Highest USLP spacecraft identifier (16 bits). */
    public static final long USLP_MAX_SCID = 65535;

    private EE_SLE_ServiceVersions()
    {
    }

    /** Whether the API implements this version of the service. */
    public static boolean isSupported(SLE_ApplicationIdentifier service, int version)
    {
        return switch (service)
        {
        case sleAI_rtnAllFrames, sleAI_rtnChFrames, sleAI_fwdCltu -> version >= 1 && version <= 6;
        case sleAI_rtnChOcf -> version == 1 || version == 2 || version == 4 || version == 5 || version == 6;
        case sleAI_fwdTcSpacePkt -> version == 1 || version == 2 || version == 4 || version == 5;
        default -> false;
        };
    }

    /** The highest version of the service this API implements; 5 for services it does not know. */
    public static int highest(SLE_ApplicationIdentifier service)
    {
        return switch (service)
        {
        case sleAI_rtnAllFrames, sleAI_rtnChFrames, sleAI_rtnChOcf, sleAI_fwdCltu -> 6;
        default -> 5;
        };
    }

    /** Whether a service instance of this version may name USLP channels. */
    public static boolean hasUslp(int version)
    {
        return version >= USLP;
    }

    /** Whether a global VCID with this transfer frame version number is a USLP channel. */
    public static boolean isUslpChannel(long frameVersion)
    {
        return frameVersion == USLP_FRAME_VERSION;
    }
}
