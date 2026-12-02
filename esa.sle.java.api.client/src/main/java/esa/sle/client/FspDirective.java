package esa.sle.client;

import java.time.Duration;
import java.util.Objects;

/** The COP-1 directives of FSP INVOKE-DIRECTIVE (CCSDS 912.3). */
public sealed interface FspDirective
{
    record InitiateAdWithoutClcw() implements FspDirective
    {
    }

    record InitiateAdWithClcw() implements FspDirective
    {
    }

    record InitiateAdWithUnlock() implements FspDirective
    {
    }

    record InitiateAdWithSetVr(int vr) implements FspDirective
    {
        public InitiateAdWithSetVr
        {
            check("V(R)", vr, 0, 255);
        }
    }

    record TerminateAd() implements FspDirective
    {
    }

    record ResumeAd() implements FspDirective
    {
    }

    record SetVs(int vs) implements FspDirective
    {
        public SetVs
        {
            check("V(S)", vs, 0, 255);
        }
    }

    record SetFopSlidingWindow(int width) implements FspDirective
    {
        public SetFopSlidingWindow
        {
            check("sliding window width", width, 1, 255);
        }
    }

    /** Microsecond resolution on the wire. */
    record SetT1Initial(Duration timer) implements FspDirective
    {
        public SetT1Initial
        {
            Objects.requireNonNull(timer, "timer");
            if (timer.isNegative() || timer.isZero())
            {
                throw new IllegalArgumentException("T1 " + timer);
            }
        }
    }

    record SetTransmissionLimit(int limit) implements FspDirective
    {
        public SetTransmissionLimit
        {
            check("transmission limit", limit, 1, 65535);
        }
    }

    record SetTimeoutType(TimeoutType type) implements FspDirective
    {
        public SetTimeoutType
        {
            Objects.requireNonNull(type, "type");
        }
    }

    /** What the FOP does when T1 expires after the last transmission. */
    enum TimeoutType
    {
        TERMINATE_AD, SUSPEND_AD
    }

    record AbortVc() implements FspDirective
    {
    }

    /** An absolute priority list or a polling vector for the MAPs of the virtual channel. */
    record ModifyMapMuxControl(MuxControl control) implements FspDirective
    {
        public ModifyMapMuxControl
        {
            if (control instanceof MuxControl.Fifo)
            {
                throw new IllegalArgumentException("FIFO cannot be set by directive");
            }
        }
    }

    private static void check(String what, int value, int min, int max)
    {
        if (value < min || value > max)
        {
            throw new IllegalArgumentException(what + " " + value + " (" + min + " to " + max + ")");
        }
    }
}
