package esa.sle.client;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * A RAF service instance as the provider agreed it: its identifier, the provider's peer id and
 * responder port (both in the {@link SleConfig}) and the service version. The delivery mode and
 * the buffer are the provider's; {@link RafParameter#DELIVERY_MODE} and the other parameters tell
 * them.
 */
public record RafInstance(String sii, String peer, String responderPort, int version, Duration returnTimeout,
        Instant provisionStart, Instant provisionStop)
{
    public enum DeliveryMode
    {
        TIMELY_ONLINE, COMPLETE_ONLINE, OFFLINE
    }

    public RafInstance
    {
        Objects.requireNonNull(sii, "sii");
        Objects.requireNonNull(peer, "peer");
        Objects.requireNonNull(responderPort, "responderPort");
        Objects.requireNonNull(returnTimeout, "returnTimeout");
        Objects.requireNonNull(provisionStart, "provisionStart");
        Objects.requireNonNull(provisionStop, "provisionStop");
        if (version < 1 || version > 5)
        {
            throw new IllegalArgumentException("RAF version " + version + " (1 to 5)");
        }
        if (!provisionStart.isBefore(provisionStop))
        {
            throw new IllegalArgumentException("provision period ends before it starts");
        }
    }

    public static Builder builder()
    {
        return new Builder();
    }

    public static final class Builder
    {
        private String sii;

        private String peer;

        private String responderPort;

        private int version = 5;

        private Duration returnTimeout = Duration.ofSeconds(30);

        private Instant provisionStart;

        private Instant provisionStop;

        private Builder()
        {
        }

        /** Service instance identifier, for example {@code sagr=3.spack=facility-PASS1.rsl-fg=1.raf=onlt1}. */
        public Builder sii(String sii)
        {
            this.sii = sii;
            return this;
        }

        /** Identifier of the provider, one of the peers of the {@link SleConfig}. */
        public Builder peer(String peer)
        {
            this.peer = peer;
            return this;
        }

        /** Name of the provider's responder port, one of those of the {@link SleConfig}. */
        public Builder responderPort(String responderPort)
        {
            this.responderPort = responderPort;
            return this;
        }

        /** SLE version, 1 to 5; default 5. */
        public Builder version(int version)
        {
            this.version = version;
            return this;
        }

        /** How long to wait for a return before aborting; default 30 s. */
        public Builder returnTimeout(Duration returnTimeout)
        {
            this.returnTimeout = returnTimeout;
            return this;
        }

        /** When the service instance may be bound; default from a minute ago for ten years. */
        public Builder provisionPeriod(Instant start, Instant stop)
        {
            this.provisionStart = start;
            this.provisionStop = stop;
            return this;
        }

        public RafInstance build()
        {
            Instant now = Instant.now();
            return new RafInstance(this.sii, this.peer, this.responderPort, this.version, this.returnTimeout,
                                   this.provisionStart != null ? this.provisionStart : now.minus(1, ChronoUnit.MINUTES),
                                   this.provisionStop != null ? this.provisionStop : now.plus(3653, ChronoUnit.DAYS));
        }
    }
}
