package esa.sle.verification.support;

import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.iutl.ISLE_SII;
import ccsds.sle.api.isle.iutl.ISLE_UtilFactory;

/** Service instance identifiers built the way the test harness builds them. */
public final class Sii
{
    private static final String FORWARD = "sagr=3.spack=facility-PASS1.fsl-fg=1";

    private static final String RETURN = "sagr=3.spack=facility-PASS1.rsl-fg=1";

    private Sii()
    {
    }

    /** Initial format for version 1 of RAF, RCF and CLTU, ASCII form otherwise. */
    public static ISLE_SII forService(ISLE_UtilFactory util, SLE_ApplicationIdentifier service, int version)
            throws SleApiException
    {
        ISLE_SII sii = util.createSII(ISLE_SII.class);
        switch (service)
        {
        case sleAI_rtnAllFrames -> init(sii, version == 1, 22, RETURN + ".raf=onlt1");
        case sleAI_rtnChFrames -> init(sii, version == 1, 46, RETURN + ".rcf=onlt1");
        case sleAI_rtnChOcf -> init(sii, false, 49, RETURN + ".rocf=onlt1");
        case sleAI_fwdCltu -> init(sii, version == 1, 7, FORWARD + ".cltu=cltu1");
        case sleAI_fwdTcSpacePkt -> init(sii, false, 10, FORWARD + ".fsp=fsp1");
        default -> throw new IllegalArgumentException(service.toString());
        }
        return sii;
    }

    private static void init(ISLE_SII sii, boolean initialFormat, int objectId, String ascii) throws SleApiException
    {
        if (initialFormat)
        {
            sii.setInitialFormat();
            sii.addLocalRDN(objectId, ascii.substring(ascii.lastIndexOf('=') + 1));
        }
        else
        {
            sii.setAsciiForm(ascii);
        }
    }
}
