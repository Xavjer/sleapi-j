package esa.sle.client;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Everything a user application needs besides its service instances: its own identity, the peers
 * it talks to and the responder ports of the providers. Replaces the service element and proxy
 * configuration files of the API.
 */
public record SleConfig(String localId, Secret localPassword, List<Peer> peers, List<ResponderPort> responderPorts)
{
    public SleConfig
    {
        Objects.requireNonNull(localId, "localId");
        Objects.requireNonNull(localPassword, "localPassword");
        checkId(localId);
        peers = List.copyOf(peers);
        responderPorts = List.copyOf(responderPorts);
        if (peers.isEmpty())
        {
            throw new IllegalArgumentException("no peer");
        }
        if (responderPorts.isEmpty())
        {
            throw new IllegalArgumentException("no responder port");
        }
    }

    /** Identifiers of applications have 3 to 16 characters in the API's configuration. */
    static void checkId(String id)
    {
        if (id.length() < 3 || id.length() > 16)
        {
            throw new IllegalArgumentException("an identifier has 3 to 16 characters: '" + id + "'");
        }
    }

    public static Builder builder()
    {
        return new Builder();
    }

    /**
     * From flat properties, for example a properties file or Spring's environment:
     *
     * <pre>
     * sle.local.id                         = MCS
     * sle.local.password                   = 0011223344556677
     * sle.peer.GS1.password                = 8899aabbccddeeff
     * sle.peer.GS1.authentication          = BIND
     * sle.responder-port.GS1_TM.host       = gs1.example.org
     * sle.responder-port.GS1_TM.port       = 5100
     * sle.responder-port.GS1_TM.heartbeat  = 60
     * sle.responder-port.GS1_TM.dead-factor = 3
     * </pre>
     *
     * Passwords are hexadecimal; authentication is NONE, BIND or ALL; the heartbeat (seconds, 0
     * for none) and the dead factor are optional. Keys with other prefixes are ignored, unknown
     * keys under the prefix are an error.
     */
    public static SleConfig fromProperties(Map<String, String> properties)
    {
        return fromProperties(properties, "sle.");
    }

    /** As {@link #fromProperties(Map)}, with another prefix (including its final dot, or empty). */
    public static SleConfig fromProperties(Map<String, String> properties, String prefix)
    {
        Map<String, Map<String, String>> peers = new TreeMap<>();
        Map<String, Map<String, String>> ports = new TreeMap<>();
        String localId = null;
        String localPassword = null;
        for (Map.Entry<String, String> e : new TreeMap<>(properties).entrySet())
        {
            if (!e.getKey().startsWith(prefix))
            {
                continue;
            }
            String key = e.getKey().substring(prefix.length());
            String value = e.getValue().strip();
            if (key.equals("local.id"))
            {
                localId = value;
            }
            else if (key.equals("local.password"))
            {
                localPassword = value;
            }
            else if (key.startsWith("peer.") && key.lastIndexOf('.') > "peer.".length())
            {
                int dot = key.lastIndexOf('.');
                peers.computeIfAbsent(key.substring("peer.".length(), dot), k -> new TreeMap<>())
                        .put(key.substring(dot + 1), value);
            }
            else if (key.startsWith("responder-port.") && key.lastIndexOf('.') > "responder-port.".length())
            {
                int dot = key.lastIndexOf('.');
                ports.computeIfAbsent(key.substring("responder-port.".length(), dot), k -> new TreeMap<>())
                        .put(key.substring(dot + 1), value);
            }
            else
            {
                throw new IllegalArgumentException("unknown property " + e.getKey());
            }
        }
        if (localId == null || localPassword == null)
        {
            throw new IllegalArgumentException(prefix + "local.id and " + prefix + "local.password are required");
        }
        Builder b = builder().local(localId, Secret.hex(localPassword));
        peers.forEach((id, p) -> {
            only(prefix + "peer." + id, p, "password", "authentication");
            b.peer(id, Secret.hex(required(prefix + "peer." + id, p, "password")),
                   Authentication.valueOf(required(prefix + "peer." + id, p, "authentication")
                           .toUpperCase(java.util.Locale.ROOT)));
        });
        ports.forEach((name, p) -> {
            String where = prefix + "responder-port." + name;
            only(where, p, "host", "port", "heartbeat", "dead-factor");
            b.responderPort(new ResponderPort(name, required(where, p, "host"),
                                              Integer.parseInt(required(where, p, "port")),
                                              p.containsKey("heartbeat") ? Duration.ofSeconds(Long.parseLong(p.get("heartbeat")))
                                                      : ResponderPort.DEFAULT_HEARTBEAT,
                                              p.containsKey("dead-factor") ? Integer.parseInt(p.get("dead-factor"))
                                                      : ResponderPort.DEFAULT_DEAD_FACTOR));
        });
        return b.build();
    }

    private static String required(String where, Map<String, String> values, String name)
    {
        String value = values.get(name);
        if (value == null || value.isEmpty())
        {
            throw new IllegalArgumentException(where + "." + name + " is required");
        }
        return value;
    }

    private static void only(String where, Map<String, String> values, String... names)
    {
        for (String key : values.keySet())
        {
            if (!List.of(names).contains(key))
            {
                throw new IllegalArgumentException("unknown property " + where + "." + key);
            }
        }
    }

    public Optional<Peer> peer(String id)
    {
        return this.peers.stream().filter(p -> p.id().equals(id)).findFirst();
    }

    public Optional<ResponderPort> responderPort(String name)
    {
        return this.responderPorts.stream().filter(p -> p.name().equals(name)).findFirst();
    }

    public static final class Builder
    {
        private String localId;

        private Secret localPassword;

        private final List<Peer> peers = new ArrayList<>();

        private final List<ResponderPort> responderPorts = new ArrayList<>();

        private Builder()
        {
        }

        /** This application's identifier and password. */
        public Builder local(String id, Secret password)
        {
            this.localId = id;
            this.localPassword = password;
            return this;
        }

        public Builder peer(String id, Secret password, Authentication authentication)
        {
            this.peers.add(new Peer(id, password, authentication));
            return this;
        }

        public Builder responderPort(String name, String host, int port)
        {
            this.responderPorts.add(new ResponderPort(name, host, port));
            return this;
        }

        public Builder responderPort(ResponderPort port)
        {
            this.responderPorts.add(port);
            return this;
        }

        public SleConfig build()
        {
            return new SleConfig(this.localId, this.localPassword, this.peers, this.responderPorts);
        }
    }
}
