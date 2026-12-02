package esa.sle.client;

import org.jspecify.annotations.Nullable;

/**
 * Holds back a report of the station about an invocation until the return to that invocation
 * went out (F36). A policy that accepts a CLTU, a packet or a directive may hand it to another
 * thread at once, and that thread may report on it before the acceptance is recorded and
 * confirmed to the user; such a report waits here. A report from inside the policy cannot wait
 * for the policy to return and fails.
 *
 * <p>Every method is called with the lock given to the constructor held.
 */
final class DecisionGate
{
    private final Object lock;

    /** The invocation whose decision and return are under way, -1 if none. */
    private long deciding = -1;

    private @Nullable Thread decider;

    DecisionGate(Object lock)
    {
        this.lock = lock;
    }

    /** The decision about invocation {@code id} starts on the calling thread. */
    void begin(long id)
    {
        this.deciding = id;
        this.decider = Thread.currentThread();
    }

    /** The return went out: reports about the invocation may go ahead. */
    void end()
    {
        this.deciding = -1;
        this.decider = null;
        this.lock.notifyAll();
    }

    /** Waits until no decision about invocation {@code id} is under way. */
    void awaitDecided(long id, String what)
    {
        if (this.deciding == id && this.decider == Thread.currentThread())
        {
            throw new IllegalStateException(what + " " + id + " is reported from its own policy; report after it returned");
        }
        boolean interrupted = false;
        while (this.deciding == id)
        {
            try
            {
                this.lock.wait();
            }
            catch (InterruptedException e)
            {
                interrupted = true;
            }
        }
        if (interrupted)
        {
            Thread.currentThread().interrupt();
        }
    }
}
