package esa.sle.verification.golden;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.iutl.ISLE_SII;
import ccsds.sle.api.isle.iutl.ISLE_Time;
import ccsds.sle.api.isle.iutl.ISLE_UtilFactory;

/**
 * Fixed values used by the golden conversations. Changing anything here changes every transcript.
 */
final class Fixtures
{
    static final String INITIATOR_ID = "tester1";

    static final String RESPONDER_ID = "provider1";

    static final String RESPONDER_PORT = "Harness_Port_1";

    static final LocalDateTime T0 = LocalDateTime.of(2019, 9, 1, 10, 42, 0, 500_000_000);

    static final LocalDateTime T1 = LocalDateTime.of(2020, 9, 1, 11, 42, 0, 500_123_000);

    static final byte[] ANTENNA_LF = "ANT-01".getBytes(StandardCharsets.US_ASCII);

    static final int[] ANTENNA_GF = { 1, 3, 112, 4, 7, 0 };

    private static final LocalDate CDS_EPOCH = LocalDate.of(1958, 1, 1);

    private Fixtures()
    {
    }

    /** CCSDS CDS level 1 (days, ms of day, us of ms). */
    static byte[] cds(LocalDateTime t)
    {
        long nanoOfDay = t.toLocalTime().toNanoOfDay();
        ByteBuffer b = ByteBuffer.allocate(8);
        b.putShort((short) ChronoUnit.DAYS.between(CDS_EPOCH, t.toLocalDate()));
        b.putInt((int) (nanoOfDay / 1_000_000L));
        b.putShort((short) ((nanoOfDay / 1_000L) % 1_000L));
        return b.array();
    }

    /** CCSDS CDS with picosecond resolution (days, ms of day, ps of ms). */
    static byte[] cdsPico(LocalDateTime t, long extraPicos)
    {
        long nanoOfDay = t.toLocalTime().toNanoOfDay();
        ByteBuffer b = ByteBuffer.allocate(10);
        b.putShort((short) ChronoUnit.DAYS.between(CDS_EPOCH, t.toLocalDate()));
        b.putInt((int) (nanoOfDay / 1_000_000L));
        b.putInt((int) ((nanoOfDay % 1_000_000L) * 1_000L + extraPicos));
        return b.array();
    }

    static ISLE_Time time(ISLE_UtilFactory util, LocalDateTime t) throws SleApiException
    {
        ISLE_Time time = util.createTime(ISLE_Time.class);
        time.setCDS(cds(t));
        return time;
    }

    static ISLE_Time picoTime(ISLE_UtilFactory util, LocalDateTime t) throws SleApiException
    {
        ISLE_Time time = util.createTime(ISLE_Time.class);
        time.setCDSToPicosecondsRes(cdsPico(t, 789));
        return time;
    }

    /**
     * Service instance identifier as the test harness builds it: initial format for version 1 of
     * RAF, RCF and CLTU, ASCII form otherwise.
     */
    static ISLE_SII sii(ISLE_UtilFactory util, SLE_ApplicationIdentifier service, int version) throws SleApiException
    {
        ISLE_SII sii = util.createSII(ISLE_SII.class);
        String forward = "sagr=3.spack=facility-PASS1.fsl-fg=1";
        String rtn = "sagr=3.spack=facility-PASS1.rsl-fg=1";
        switch (service)
        {
        case sleAI_rtnAllFrames -> init(sii, version == 1, 22, rtn + ".raf=onlt1");
        case sleAI_rtnChFrames -> init(sii, version == 1, 46, rtn + ".rcf=onlt1");
        case sleAI_rtnChOcf -> init(sii, false, 49, rtn + ".rocf=onlt1");
        case sleAI_fwdCltu -> init(sii, version == 1, 7, forward + ".cltu=cltu1");
        case sleAI_fwdTcSpacePkt -> init(sii, false, 10, forward + ".fsp=fsp1");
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
