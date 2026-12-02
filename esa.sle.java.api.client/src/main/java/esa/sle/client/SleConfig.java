package esa.sle.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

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

    public static Builder builder()
    {
        return new Builder();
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
