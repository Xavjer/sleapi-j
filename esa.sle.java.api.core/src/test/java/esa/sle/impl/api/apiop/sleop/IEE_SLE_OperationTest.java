package esa.sle.impl.api.apiop.sleop;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import org.junit.jupiter.api.Test;

import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;

/** F31: unlock() called itself. */
class IEE_SLE_OperationTest
{
    @Test
    void lockAndUnlock() throws SleApiException
    {
        EE_SLE_PeerAbort op = new EE_SLE_PeerAbort(SLE_ApplicationIdentifier.sleAI_rtnAllFrames, 5, null);
        op.lock();
        assertDoesNotThrow(op::unlock);
        op.tryLock();
        assertDoesNotThrow(op::unlock);
    }
}
