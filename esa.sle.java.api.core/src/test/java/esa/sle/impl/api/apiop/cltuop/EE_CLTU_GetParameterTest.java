package esa.sle.impl.api.apiop.cltuop;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import ccsds.sle.api.isle.exception.HRESULT;
import ccsds.sle.api.isle.exception.SleApiException;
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

    private static EE_CLTU_GetParameter minimumDelayTimeReturn()
    {
        EE_CLTU_GetParameter op = new EE_CLTU_GetParameter(5, null);
        op.setRequestedParameter(CLTU_ParameterName.cltuPN_minimumDelayTime);
        op.setPositiveResult();
        return op;
    }
}
