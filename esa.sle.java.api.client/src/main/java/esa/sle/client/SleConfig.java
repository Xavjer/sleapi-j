package esa.sle.client;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

import org.jspecify.annotations.Nullable;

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
     * sle.responder-port.GS2_TM.addresses  = gs2a.example.org:5100, gs2b.example.org:5100
     * </pre>
     *
     * Passwords are hexadecimal; authentication is NONE, BIND or ALL; a port has host and port or
     * a list of addresses to try in order; the heartbeat (seconds, 0 for none) and the dead factor
     * are optional. Keys with other prefixes are ignored, unknown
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
            only(where, p, "host", "port", "addresses", "heartbeat", "dead-factor");
            List<ResponderPort.Address> addresses;
            if (p.containsKey("addresses"))
            {
                if (p.containsKey("host") || p.containsKey("port"))
                {
                    throw new IllegalArgumentException(where + ": either addresses or host and port");
                }
                addresses = java.util.Arrays.stream(p.get("addresses").split(",")).map(String::strip)
                        .filter(a -> !a.isEmpty()).map(ResponderPort.Address::parse).toList();
            }
            else
            {
                addresses = List.of(new ResponderPort.Address(required(where, p, "host"),
                                                              Integer.parseInt(required(where, p, "port"))));
            }
            b.responderPort(new ResponderPort(name, addresses,
                                              p.containsKey("heartbeat") ? Duration.ofSeconds(Long.parseLong(p.get("heartbeat")))
                                                      : ResponderPort.DEFAULT_HEARTBEAT,
                                              p.containsKey("dead-factor") ? Integer.parseInt(p.get("dead-factor"))
                                                      : ResponderPort.DEFAULT_DEAD_FACTOR));
        });
        return b.build();
    }

    /**
     * From a proxy configuration file of the API, as applications of the ESA API have them: the
     * local identity, the peers ({@code REMOTE_PEERS}) and the ports, foreign ones for an
     * initiator and local ones for a responder ({@code PROXY_ROLE}). The API's tuning values in
     * the file (queue sizes, heartbeat limits, the communication server address) are not taken;
     * the client sets its own.
     *
     * @throws IllegalArgumentException if the file is malformed or a value out of range
     */
    public static SleConfig fromProxyFile(Path file) throws IOException
    {
        return ProxyFileReader.read(file);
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
        private @Nullable String localId;

        private @Nullable Secret localPassword;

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
            if (this.localId == null || this.localPassword == null)
            {
                throw new IllegalStateException("local(id, password) is required");
            }
            return new SleConfig(this.localId, this.localPassword, this.peers, this.responderPorts);
        }
    }
}
