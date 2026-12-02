package esa.sle.impl.ifs.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Proxy;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import ccsds.sle.api.isle.exception.HRESULT;
import ccsds.sle.api.isle.iop.ISLE_Operation;
import ccsds.sle.api.isle.it.SLE_OpType;

/** Finding F8: a sequence count left over from an ended association must not block for good. */
@Timeout(30)
class EE_APIOpSequencerTest
{
    private static ISLE_Operation op(SLE_OpType type)
    {
        return (ISLE_Operation) Proxy.newProxyInstance(ISLE_Operation.class.getClassLoader(),
                new Class<?>[] { ISLE_Operation.class },
                (proxy, method, args) -> switch (method.getName())
                {
                case "getOperationType" -> type;
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                case "toString" -> type.toString();
                default -> null;
                });
    }

    private static void pass(EE_APIOpSequencer sequencer, long count)
    {
        assertEquals(HRESULT.S_OK, sequencer.serialise(op(SLE_OpType.sleOT_transferData), count));
        sequencer.cont();
    }

    @Test
    void countsInOrderPass()
    {
        EE_APIOpSequencer sequencer = new EE_APIOpSequencer();
        for (long count = 1; count <= 20; count++)
        {
            pass(sequencer, count);
        }
    }

    @Test
    void anEarlyCountWaitsForTheOneBefore() throws Exception
    {
        EE_APIOpSequencer sequencer = new EE_APIOpSequencer();
        pass(sequencer, 1);
        CompletableFuture<HRESULT> third = CompletableFuture.supplyAsync(() -> {
            HRESULT rc = sequencer.serialise(op(SLE_OpType.sleOT_transferData), 3);
            sequencer.cont();
            return rc;
        });
        Thread.sleep(200);
        assertEquals(false, third.isDone());
        pass(sequencer, 2);
        assertEquals(HRESULT.S_OK, third.get(5, TimeUnit.SECONDS));
    }

    @Test
    void afterAResetALeftOverCountIsRejectedAtOnce()
    {
        EE_APIOpSequencer sequencer = new EE_APIOpSequencer();
        pass(sequencer, 1);
        pass(sequencer, 2);
        pass(sequencer, 3);
        pass(sequencer, 4);
        sequencer.reset(HRESULT.SLE_E_ABORTED);
        // control-v1/SPR-1262: the application went on with 5 and waited for 1 to 4 for good
        assertEquals(HRESULT.SLE_E_SEQUENCE, sequencer.serialise(op(SLE_OpType.sleOT_scheduleStatusReport), 5));
        pass(sequencer, 1);
        pass(sequencer, 2);
    }

    @Test
    void afterAPeerAbortCountingRestartsAtOne()
    {
        EE_APIOpSequencer sequencer = new EE_APIOpSequencer();
        pass(sequencer, 1);
        pass(sequencer, 2);
        assertEquals(HRESULT.S_OK, sequencer.serialise(op(SLE_OpType.sleOT_peerAbort), 3));
        sequencer.cont();
        assertEquals(HRESULT.SLE_E_SEQUENCE, sequencer.serialise(op(SLE_OpType.sleOT_bind), 4));
        pass(sequencer, 1);
    }
}
