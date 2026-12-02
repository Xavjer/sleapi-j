package esa.sle.client;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * A responder port of a provider: the logical name service instances refer to, where it listens,
 * and the heartbeat this side proposes ({@code heartbeat} 0 means none) with its dead factor.
 * A user connects to all addresses at the same time and keeps the first connection that
 * succeeds, so a redundant station lists its alternatives. A provider listens on the port of the
 * first address on every interface; the API does not use the host there ({@code *} by
 * convention).
 */
public record ResponderPort(String name, List<Address> addresses, Duration heartbeat, int deadFactor)
{
    public static final Duration DEFAULT_HEARTBEAT = Duration.ofSeconds(60);

    public static final int DEFAULT_DEAD_FACTOR = 3;

    /** A TCP address. */
    public record Address(String host, int port)
    {
        public Address
        {
            Objects.requireNonNull(host, "host");
            if (host.isBlank())
            {
                throw new IllegalArgumentException("empty host");
            }
            if (port < 1 || port > 65535)
            {
                throw new IllegalArgumentException("port " + port);
            }
        }

        /** {@code host:port}; the port follows the last colon, so IPv6 addresses work. */
        public static Address parse(String address)
        {
            int colon = address.strip().lastIndexOf(':');
            if (colon < 1)
            {
                throw new IllegalArgumentException("not host:port: '" + address + "'");
            }
            String a = address.strip();
            return new Address(a.substring(0, colon), Integer.parseInt(a.substring(colon + 1)));
        }

        @Override
        public String toString()
        {
            return this.host + ":" + this.port;
        }
    }

    public ResponderPort
    {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(heartbeat, "heartbeat");
        addresses = List.copyOf(addresses);
        if (addresses.isEmpty())
        {
            throw new IllegalArgumentException("no address for port " + name);
        }
        if (heartbeat.isNegative())
        {
            throw new IllegalArgumentException("heartbeat " + heartbeat);
        }
        if (deadFactor < 2 || deadFactor > 10)
        {
            throw new IllegalArgumentException("dead factor " + deadFactor + " (2 to 10)");
        }
    }

    public ResponderPort(String name, String host, int port, Duration heartbeat, int deadFactor)
    {
        this(name, List.of(new Address(host, port)), heartbeat, deadFactor);
    }

    public ResponderPort(String name, String host, int port)
    {
        this(name, host, port, DEFAULT_HEARTBEAT, DEFAULT_DEAD_FACTOR);
    }

    /** The host of the first address. */
    public String host()
    {
        return this.addresses.getFirst().host();
    }

    /** The port of the first address. */
    public int port()
    {
        return this.addresses.getFirst().port();
    }
}
