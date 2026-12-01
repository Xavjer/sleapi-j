package esa.sle.verification.golden;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;

import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.iutl.ISLE_SII;
import ccsds.sle.api.isle.iutl.ISLE_Time;
import ccsds.sle.api.isle.iutl.ISLE_UtilFactory;
import esa.sle.verification.support.CdsTime;
import esa.sle.verification.support.Sii;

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

    private Fixtures()
    {
    }

    static ISLE_Time time(ISLE_UtilFactory util, LocalDateTime t) throws SleApiException
    {
        ISLE_Time time = util.createTime(ISLE_Time.class);
        time.setCDS(CdsTime.of(t));
        return time;
    }

    static ISLE_Time picoTime(ISLE_UtilFactory util, LocalDateTime t) throws SleApiException
    {
        ISLE_Time time = util.createTime(ISLE_Time.class);
        time.setCDSToPicosecondsRes(CdsTime.pico(t, 789));
        return time;
    }

    /** Service instance identifier as the test harness builds it, see {@link Sii#forService}. */
    static ISLE_SII sii(ISLE_UtilFactory util, SLE_ApplicationIdentifier service, int version) throws SleApiException
    {
        return Sii.forService(util, service, version);
    }
}
