package esa.sle.impl.api.apiop.cltuop;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import ccsds.sle.api.isle.exception.HRESULT;
import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isrv.icltu.types.CLTU_ChannelType;
import ccsds.sle.api.isrv.icltu.types.CLTU_ClcwGvcId;
import ccsds.sle.api.isrv.icltu.types.CLTU_ConfType;
import ccsds.sle.api.isrv.icltu.types.CLTU_GvcId;
import ccsds.sle.api.isrv.icltu.types.CLTU_ParameterName;

class EE_CLTU_GetParameterTest
{
    /**
     * F38: a minimum delay time of 0 was rejected as if no value had been set; the user aborted the
     * association when a provider (jsle) returned it, and a provider could not return it.
     */
    @ParameterizedTest
    @ValueSource(longs = { 0, 1, 4294967295L })
    void everyMinimumDelayTimeOfTheTypeIsAccepted(long microseconds)
    {
        EE_CLTU_GetParameter op = minimumDelayTimeReturn();
        op.setMinimumDelayTime(microseconds);
        assertDoesNotThrow(op::verifyReturnArguments);
    }

    @Test
    void aMinimumDelayTimeOutsideTheTypeIsRejected()
    {
        EE_CLTU_GetParameter op = minimumDelayTimeReturn();
        op.setMinimumDelayTime(-1);
        SleApiException e = assertThrows(SleApiException.class, op::verifyReturnArguments);
        assertEquals(HRESULT.SLE_E_RANGE, e.getHResult());
    }

    @Test
    void aReturnWithoutTheValueIsStillRejected()
    {
        EE_CLTU_GetParameter op = minimumDelayTimeReturn();
        SleApiException e = assertThrows(SleApiException.class, op::verifyReturnArguments);
        assertEquals(HRESULT.SLE_E_INCONSISTENT, e.getHResult());
    }

    /**
     * F40: 'not configured' (version 5 on) names no channel; the check asked for one, so the user
     * aborted on the answer and a provider without a CLCW channel could not answer at all.
     */
    @ParameterizedTest
    @ValueSource(ints = { 5, 6 })
    void aClcwChannelNotConfiguredIsAcceptedFromVersionFive(int version)
    {
        EE_CLTU_GetParameter op = clcwReturn(version, new CLTU_ClcwGvcId());
        assertDoesNotThrow(op::verifyReturnArguments);
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 4 })
    void aClcwChannelNotConfiguredIsRejectedBeforeVersionFive(int version)
    {
        EE_CLTU_GetParameter op = clcwReturn(version, new CLTU_ClcwGvcId());
        SleApiException e = assertThrows(SleApiException.class, op::verifyReturnArguments);
        assertEquals(HRESULT.SLE_E_INCONSISTENT, e.getHResult());
    }

    /** P8.1: a USLP channel (frame version 12, 16-bit spacecraft ID) from version 6 on. */
    @Test
    void aUslpClcwChannelIsAcceptedInVersionSix()
    {
        EE_CLTU_GetParameter op = clcwReturn(6, configured(uslpChannel(65535, 63)));
        assertDoesNotThrow(op::verifyReturnArguments);
    }

    @Test
    void aUslpClcwChannelIsRejectedInVersionFive()
    {
        EE_CLTU_GetParameter op = clcwReturn(5, configured(uslpChannel(40000, 1)));
        SleApiException e = assertThrows(SleApiException.class, op::verifyReturnArguments);
        assertEquals(HRESULT.SLE_E_INVALIDID, e.getHResult());
    }

    @Test
    void aTmClcwChannelKeepsItsTenBitSpacecraftIdInVersionSix()
    {
        CLTU_GvcId tm = uslpChannel(1024, 1);
        tm.setVersion(0);
        EE_CLTU_GetParameter op = clcwReturn(6, configured(tm));
        SleApiException e = assertThrows(SleApiException.class, op::verifyReturnArguments);
        assertEquals(HRESULT.SLE_E_RANGE, e.getHResult());
    }

    private static CLTU_GvcId uslpChannel(int scid, int vcid)
    {
        CLTU_GvcId id = new CLTU_GvcId();
        id.setVersion(12);
        id.setScid(scid);
        id.setType(CLTU_ChannelType.cltuCT_VirtualChannel);
        id.setVcid(vcid);
        return id;
    }

    private static CLTU_ClcwGvcId configured(CLTU_GvcId id)
    {
        return new CLTU_ClcwGvcId(id, CLTU_ConfType.cltuCT_configured);
    }

    private static EE_CLTU_GetParameter clcwReturn(int version, CLTU_ClcwGvcId value)
    {
        EE_CLTU_GetParameter op = new EE_CLTU_GetParameter(version, null);
        op.setRequestedParameter(CLTU_ParameterName.cltuPN_clcwGlobalVcid);
        op.setClcwGlobalVcid(value);
        op.setPositiveResult();
        return op;
    }

    private static EE_CLTU_GetParameter minimumDelayTimeReturn()
    {
        EE_CLTU_GetParameter op = new EE_CLTU_GetParameter(5, null);
        op.setRequestedParameter(CLTU_ParameterName.cltuPN_minimumDelayTime);
        op.setPositiveResult();
        return op;
    }
}
