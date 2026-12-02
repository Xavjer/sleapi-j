package esa.sle.client;

import java.util.Objects;

/**
 * A remote party: its identifier, the password it authenticates with and the authentication mode
 * agreed with it.
 */
public record Peer(String id, Secret password, Authentication authentication)
{
    public Peer
    {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(password, "password");
        Objects.requireNonNull(authentication, "authentication");
        SleConfig.checkId(id);
    }
}
