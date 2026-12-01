package esa.sle.verification.e2e;

import static org.junit.jupiter.api.Assertions.fail;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import ccsds.sle.api.isle.iapl.ISLE_ServiceInform;
import ccsds.sle.api.isle.iop.ISLE_ConfirmedOperation;
import ccsds.sle.api.isle.iop.ISLE_Operation;
import ccsds.sle.api.isle.iscm.IUnknown;
import ccsds.sle.api.isle.it.SLE_OpType;

/**
 * Service inform callback that only queues. The test thread drives both sides by taking events
 * from the queues, so no test logic runs on API threads and the order of actions is fixed.
 */
final class EventSink implements ISLE_ServiceInform
{
    static final Duration TIMEOUT = Duration.ofSeconds(20);

    sealed interface Event permits Invoke, Return, Resume, ProvisionPeriodEnd, ProtocolAbort
    {
    }

    record Invoke(ISLE_Operation op, long seq) implements Event
    {
    }

    record Return(ISLE_ConfirmedOperation op, long seq) implements Event
    {
    }

    record Resume() implements Event
    {
    }

    record ProvisionPeriodEnd() implements Event
    {
    }

    record ProtocolAbort(byte[] diagnostic) implements Event
    {
        @Override
        public String toString()
        {
            return "ProtocolAbort[" + (this.diagnostic == null ? "null" : HexFormat.of().formatHex(this.diagnostic)) + "]";
        }
    }

    private final String side;

    private final BlockingQueue<Event> events = new LinkedBlockingQueue<>();

    EventSink(String side)
    {
        this.side = side;
    }

    @Override
    public void informOpInvoke(ISLE_Operation op, long seqCount)
    {
        this.events.add(new Invoke(op, seqCount));
    }

    @Override
    public void informOpReturn(ISLE_ConfirmedOperation op, long seqCount)
    {
        this.events.add(new Return(op, seqCount));
    }

    @Override
    public void resumeDataTransfer()
    {
        this.events.add(new Resume());
    }

    @Override
    public void provisionPeriodEnds()
    {
        this.events.add(new ProvisionPeriodEnd());
    }

    @Override
    public void protocolAbort(byte[] diagnostic)
    {
        this.events.add(new ProtocolAbort(diagnostic == null ? null : diagnostic.clone()));
    }

    /** The event handed out most recently, for failure messages. */
    private volatile Event last;

    Event next(Duration timeout)
    {
        try
        {
            Event event = this.events.poll(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (event == null)
            {
                fail("no event on " + this.side + " side within " + timeout + "; the one before was "
                     + (this.last == null ? "none" : describe(this.last)) + "; API reports:" + SleNode.reports());
            }
            this.last = event;
            return event;
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    Event next()
    {
        return next(TIMEOUT);
    }

    /** The next event, or empty if nothing arrives in time. */
    java.util.Optional<Event> poll(Duration timeout)
    {
        try
        {
            return java.util.Optional.ofNullable(this.events.poll(timeout.toMillis(), TimeUnit.MILLISECONDS));
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
            return java.util.Optional.empty();
        }
    }

    /** Waits for an invoke of the given type, failing on anything else. */
    <T extends ISLE_Operation> T expectInvoke(Class<T> iid, SLE_OpType type)
    {
        Event event = next();
        if (event instanceof Invoke(ISLE_Operation op, long seq) && op.getOperationType() == type)
        {
            T typed = op.queryInterface(iid);
            if (typed == null)
            {
                fail(this.side + ": " + type + " does not implement " + iid.getSimpleName());
            }
            return typed;
        }
        return fail(this.side + ": expected " + type + " invoke, got " + details(event));
    }

    /** Waits for the return of the given operation type, failing on anything else. */
    ISLE_ConfirmedOperation expectReturn(SLE_OpType type)
    {
        Event event = next();
        if (event instanceof Return(ISLE_ConfirmedOperation op, long seq) && op.getOperationType() == type)
        {
            return op;
        }
        return fail(this.side + ": expected " + type + " return, got " + details(event));
    }

    /** Everything that arrives within the given time. */
    List<Event> drain(Duration window)
    {
        List<Event> drained = new ArrayList<>();
        long end = System.nanoTime() + window.toNanos();
        while (true)
        {
            long left = end - System.nanoTime();
            if (left <= 0)
            {
                return drained;
            }
            try
            {
                Event event = this.events.poll(left, TimeUnit.NANOSECONDS);
                if (event != null)
                {
                    drained.add(event);
                }
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
                return drained;
            }
        }
    }

    /** {@link #describe(Event)} plus the printed operation, for failure messages. */
    static String details(Event event)
    {
        return switch (event)
        {
        case Invoke(ISLE_Operation op, long seq) -> describe(event) + "\n" + op.print(256);
        case Return(ISLE_ConfirmedOperation op, long seq) -> describe(event) + "\n" + op.print(256);
        default -> describe(event);
        };
    }

    static String describe(Event event)
    {
        return switch (event)
        {
        case Invoke(ISLE_Operation op, long seq) -> "invoke " + op.getOperationType();
        case Return(ISLE_ConfirmedOperation op, long seq) -> "return " + op.getOperationType() + " " + op.getResult()
                                                             + " " + op.getDiagnosticType();
        default -> event.toString();
        };
    }

    @SuppressWarnings("unchecked")
    @Override
    public <T extends IUnknown> T queryInterface(Class<T> iid)
    {
        if (iid == ISLE_ServiceInform.class || iid == IUnknown.class)
        {
            return (T) this;
        }
        return null;
    }
}
