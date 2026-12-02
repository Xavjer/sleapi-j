package esa.sle.impl.ifs.time;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import ccsds.sle.api.isle.exception.HRESULT;
import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.icc.ISLE_TimeoutProcessor;
import ccsds.sle.api.isle.iscm.IUnknown;

/** P3.2: elapsed timers on a shared scheduler behave as their own timer threads did. */
@Timeout(30)
class EE_ElapsedTimerTest
{
    private static final class Recorder implements ISLE_TimeoutProcessor
    {
        final List<Integer> expired = new CopyOnWriteArrayList<>();

        final CountDownLatch latch;

        Recorder(int expected)
        {
            this.latch = new CountDownLatch(expected);
        }

        @Override
        public void processTimeout(Object timer, int invocationId)
        {
            this.expired.add(invocationId);
            this.latch.countDown();
        }

        @Override
        public void handlerAbort(Object timer)
        {
        }

        @Override
        public <T extends IUnknown> T queryInterface(Class<T> iid)
        {
            return null;
        }
    }

    @Test
    void expiresOnceWithItsInvocationId() throws Exception
    {
        Recorder recorder = new Recorder(1);
        EE_ElapsedTimer timer = new EE_ElapsedTimer();
        timer.start(new EE_Duration(1), recorder, 7);
        assertTrue(recorder.latch.await(5, TimeUnit.SECONDS));
        Thread.sleep(200);
        assertEquals(List.of(7), recorder.expired);
    }

    @Test
    void oneExpiryPendingAtATime() throws Exception
    {
        EE_ElapsedTimer timer = new EE_ElapsedTimer();
        timer.start(new EE_Duration(60), new Recorder(1), 1);
        SleApiException e = assertThrows(SleApiException.class, () -> timer.start(new EE_Duration(60), new Recorder(1), 2));
        assertEquals(HRESULT.SLE_E_TIME, e.getHResult());
        timer.cancel();
    }

    @Test
    void restartReplacesThePendingExpiry() throws Exception
    {
        Recorder recorder = new Recorder(1);
        EE_ElapsedTimer timer = new EE_ElapsedTimer();
        timer.start(new EE_Duration(60), recorder, 1);
        timer.restart(new EE_Duration(1), 2);
        assertTrue(recorder.latch.await(5, TimeUnit.SECONDS));
        assertEquals(List.of(2), recorder.expired);
    }

    @Test
    void aCancelledTimerNeitherExpiresNorStartsAgain() throws Exception
    {
        Recorder recorder = new Recorder(1);
        EE_ElapsedTimer timer = new EE_ElapsedTimer();
        timer.start(new EE_Duration(1), recorder, 1);
        timer.cancel();
        assertThrows(IllegalStateException.class, () -> timer.start(new EE_Duration(1), recorder, 2));
        Thread.sleep(1500);
        assertTrue(recorder.expired.isEmpty());
    }

    @Test
    void manyTimersStartNoThreads() throws Exception
    {
        int before = Thread.activeCount();
        Recorder recorder = new Recorder(500);
        for (int i = 0; i < 500; i++)
        {
            new EE_ElapsedTimer().start(new EE_Duration(1), recorder, i);
        }
        assertTrue(Thread.activeCount() < before + 5, "threads: " + before + " -> " + Thread.activeCount());
        assertTrue(recorder.latch.await(10, TimeUnit.SECONDS));
    }
}
