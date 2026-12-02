package esa.sle.client;

import java.time.Duration;
import java.util.Objects;

/**
 * A responder port of a provider: the logical name service instances refer to, where it listens,
 * and the heartbeat this side proposes ({@code heartbeat} 0 means none) with its dead factor.
 */
public record ResponderPort(String name, String host, int port, Duration heartbeat, int deadFactor)
{
    public static final Duration DEFAULT_HEARTBEAT = Duration.ofSeconds(60);

    public static final int DEFAULT_DEAD_FACTOR = 3;

    public ResponderPort
    {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(heartbeat, "heartbeat");
        if (port < 1 || port > 65535)
        {
            throw new IllegalArgumentException("port " + port);
        }
        if (deadFactor < 2 || deadFactor > 10)
        {
            throw new IllegalArgumentException("dead factor " + deadFactor + " (2 to 10)");
        }
    }

    public ResponderPort(String name, String host, int port)
    {
        this(name, host, port, DEFAULT_HEARTBEAT, DEFAULT_DEAD_FACTOR);
    }
}
