/*
 * @(#) EE_ElapsedTimer.java
 */

package esa.sle.impl.ifs.time;

import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

import ccsds.sle.api.isle.exception.HRESULT;
import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.icc.ISLE_TimeoutProcessor;

/**
 * Elapsed time timer: when it expires, it calls {@link ISLE_TimeoutProcessor#processTimeout} with
 * the invocation id it was started with. At most one expiry is pending at a time. After
 * {@link #cancel()} the timer cannot be started again, as with the {@code java.util.Timer} it was
 * built on before.
 * <p>
 * P3.2: every timer had a {@code java.util.Timer}, that is a thread of its own, and a confirmed
 * operation creates one for its return timeout, so every CLTU or FSP TRANSFER-DATA started and
 * ended a thread. All timers now share one scheduler thread; each expiry runs on a virtual
 * thread, so a slow timeout handler delays no other timer. The expiries of one timer still run
 * one after the other, as on its own thread before.
 */
public class EE_ElapsedTimer
{
    private static final ScheduledThreadPoolExecutor SCHEDULER = createScheduler();

    /** Guards {@link #currentTask} and {@link #cancelled}. */
    private final Object lock = new Object();

    /** Serialises the expiries of this timer. */
    private final ReentrantLock expiryLock = new ReentrantLock();

    private RemindTask currentTask;

    private boolean cancelled;

    private ISLE_TimeoutProcessor gtp;

    private static ScheduledThreadPoolExecutor createScheduler()
    {
        ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(1, runnable -> {
            Thread thread = new Thread(runnable, "SLE EE_ElapsedTimer");
            thread.setDaemon(true);
            return thread;
        });
        scheduler.setRemoveOnCancelPolicy(true);
        return scheduler;
    }

    public void start(EE_Duration argexpiry, ISLE_TimeoutProcessor argtimeoutproc, int invocationId) throws SleApiException
    {
        this.gtp = argtimeoutproc;
        if (argexpiry.getSeconds() > 50000000)
        {
            throw new SleApiException(HRESULT.SLE_E_TIME);
        }
        synchronized (this.lock)
        {
            if (this.cancelled)
            {
                throw new IllegalStateException("Timer already cancelled.");
            }
            if (this.currentTask != null)
            {
                throw new SleApiException(HRESULT.SLE_E_TIME);
            }
            RemindTask rt = new RemindTask(argtimeoutproc, invocationId);
            rt.future = SCHEDULER.schedule(rt::expire, argexpiry.getSeconds() * 1000, TimeUnit.MILLISECONDS);
            this.currentTask = rt;
        }
    }

    public void restart(EE_Duration argexpiry, int invocationId) throws SleApiException
    {
        synchronized (this.lock)
        {
            if (this.currentTask != null)
            {
                this.currentTask.cancelTask();
                this.currentTask = null;
            }
            start(argexpiry, this.gtp, invocationId);
        }
    }

    public void cancel()
    {
        synchronized (this.lock)
        {
            this.cancelled = true;
            if (this.currentTask != null)
            {
                this.currentTask.cancelTask();
                this.currentTask = null;
            }
        }
    }

    private final class RemindTask
    {
        private final int localInvocationId;

        private final ISLE_TimeoutProcessor localTimeoutProcessor;

        /** Guarded by {@link EE_ElapsedTimer#lock}. */
        private boolean mustRun = true;

        private ScheduledFuture<?> future;

        RemindTask(ISLE_TimeoutProcessor argtimeoutproc, int invocationId)
        {
            this.localInvocationId = invocationId;
            this.localTimeoutProcessor = argtimeoutproc;
        }

        /** Called with {@link EE_ElapsedTimer#lock} held. */
        void cancelTask()
        {
            this.mustRun = false;
            if (this.future != null)
            {
                this.future.cancel(false);
            }
        }

        /** On the scheduler thread: hands the expiry to a virtual thread. */
        void expire()
        {
            Thread.ofVirtual().name("SLE EE_ElapsedTimer expiry").start(this::run);
        }

        private void run()
        {
            EE_ElapsedTimer.this.expiryLock.lock();
            try
            {
                synchronized (EE_ElapsedTimer.this.lock)
                {
                    if (!this.mustRun)
                    {
                        return;
                    }
                    EE_ElapsedTimer.this.currentTask = null;
                }
                this.localTimeoutProcessor.processTimeout(EE_ElapsedTimer.this, this.localInvocationId);
            }
            finally
            {
                EE_ElapsedTimer.this.expiryLock.unlock();
            }
        }
    }
}
