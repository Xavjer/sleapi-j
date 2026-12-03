package esa.sle.client;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * A service instance as the provider agreed it: its identifier, the provider's peer id and
 * responder port (both from the {@link SleConfig}), the service version, the return timeout and
 * the provision period. Everything except the identifier has a default:
 *
 * <pre>{@code
 * sle.raf(InstanceConfig.of("sagr=3.spack=facility-PASS1.rsl-fg=1.raf=onlt1"))
 * }</pre>
 *
 * @param peer {@code null} for the only peer of the {@link SleConfig}
 * @param responderPort {@code null} for the only responder port of the {@link SleConfig}
 */
public record InstanceConfig(String sii, @Nullable String peer, @Nullable String responderPort, int version, Duration returnTimeout,
        Instant provisionStart, Instant provisionStop)
{
    public InstanceConfig
    {
        Objects.requireNonNull(sii, "sii");
        Objects.requireNonNull(returnTimeout, "returnTimeout");
        Objects.requireNonNull(provisionStart, "provisionStart");
        Objects.requireNonNull(provisionStop, "provisionStop");
        if (version < 1 || version > 5)
        {
            throw new IllegalArgumentException("version " + version + " (1 to 5)");
        }
        if (returnTimeout.isNegative() || returnTimeout.isZero())
        {
            throw new IllegalArgumentException("return timeout " + returnTimeout);
        }
        if (!provisionStart.isBefore(provisionStop))
        {
            throw new IllegalArgumentException("provision period ends before it starts");
        }
    }

    /** All defaults: the only peer and responder port, version 5. */
    public static InstanceConfig of(String sii)
    {
        return builder(sii).build();
    }

    public static Builder builder(String sii)
    {
        return new Builder(sii);
    }

    /** The peer and responder port filled in from the configuration. */
    InstanceConfig resolvedIn(SleConfig config)
    {
        String p = this.peer;
        if (p == null)
        {
            if (config.peers().size() != 1)
            {
                throw new IllegalArgumentException(this.sii + ": name the peer, the configuration has "
                                                   + config.peers().size());
            }
            p = config.peers().getFirst().id();
        }
        else if (config.peer(p).isEmpty())
        {
            throw new IllegalArgumentException("peer " + p + " is not in the configuration");
        }
        String r = this.responderPort;
        if (r == null)
        {
            if (config.responderPorts().size() != 1)
            {
                throw new IllegalArgumentException(this.sii + ": name the responder port, the configuration has "
                                                   + config.responderPorts().size());
            }
            r = config.responderPorts().getFirst().name();
        }
        else if (config.responderPort(r).isEmpty())
        {
            throw new IllegalArgumentException("responder port " + r + " is not in the configuration");
        }
        return new InstanceConfig(this.sii, p, r, this.version, this.returnTimeout, this.provisionStart,
                                  this.provisionStop);
    }

    public static final class Builder
    {
        private final String sii;

        private @Nullable String peer;

        private @Nullable String responderPort;

        private int version = 5;

        private Duration returnTimeout = Duration.ofSeconds(30);

        private @Nullable Instant provisionStart;

        private @Nullable Instant provisionStop;

        private Builder(String sii)
        {
            this.sii = sii;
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

        /** SLE version, 1 to 5 as the service has them; default 5. */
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

        /**
         * When the service instance may be bound; default from a minute ago for a year. A provider
         * times the end of the period: the API takes at most 50 000 000 seconds (about 578 days)
         * from now.
         */
        public Builder provisionPeriod(Instant start, Instant stop)
        {
            this.provisionStart = start;
            this.provisionStop = stop;
            return this;
        }

        /** When the provision period begins, the end left as it is; default a minute ago. */
        public Builder provisionStart(Instant start)
        {
            this.provisionStart = start;
            return this;
        }

        /** When the provision period ends, the beginning left as it is; default a year from now. */
        public Builder provisionStop(Instant stop)
        {
            this.provisionStop = stop;
            return this;
        }

        public InstanceConfig build()
        {
            Instant now = Instant.now();
            return new InstanceConfig(this.sii, this.peer, this.responderPort, this.version, this.returnTimeout,
                                      this.provisionStart != null ? this.provisionStart : now.minus(1, ChronoUnit.MINUTES),
                                      this.provisionStop != null ? this.provisionStop : now.plus(365, ChronoUnit.DAYS));
        }
    }
}
