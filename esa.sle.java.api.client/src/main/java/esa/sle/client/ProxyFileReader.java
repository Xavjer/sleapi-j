package esa.sle.client;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.jspecify.annotations.Nullable;

/**
 * Reads the identities, peers and ports of a proxy configuration file of the API (the
 * {@code PROXY_ROLE}, {@code LOCAL_ID} ... {@code REMOTE_PEERS} format of the reference manual).
 * Everything else in the file is the API's own tuning, which the client sets itself.
 */
final class ProxyFileReader
{
    /** {@code KEY = value}, {@code KEY = { ... }} or, inside a list, a bare value. */
    private record Entry(@Nullable String key, @Nullable String value, @Nullable List<Entry> block)
    {
    }

    private final Path file;

    private final List<String> tokens = new ArrayList<>();

    private int next;

    private ProxyFileReader(Path file)
    {
        this.file = file;
    }

    static SleConfig read(Path file) throws IOException
    {
        ProxyFileReader reader = new ProxyFileReader(file);
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8))
        {
            int comment = line.indexOf('#');
            reader.tokenize(comment < 0 ? line : line.substring(0, comment));
        }
        return reader.config(reader.block(false));
    }

    private void tokenize(String line)
    {
        StringBuilder word = new StringBuilder();
        for (int i = 0; i < line.length(); i++)
        {
            char c = line.charAt(i);
            if (Character.isWhitespace(c) || c == '=' || c == '{' || c == '}')
            {
                if (!word.isEmpty())
                {
                    this.tokens.add(word.toString());
                    word.setLength(0);
                }
                if (!Character.isWhitespace(c))
                {
                    this.tokens.add(String.valueOf(c));
                }
            }
            else
            {
                word.append(c);
            }
        }
        if (!word.isEmpty())
        {
            this.tokens.add(word.toString());
        }
    }

    private List<Entry> block(boolean nested)
    {
        List<Entry> entries = new ArrayList<>();
        while (this.next < this.tokens.size())
        {
            String token = this.tokens.get(this.next++);
            if (token.equals("}"))
            {
                if (!nested)
                {
                    throw error("'}' without '{'");
                }
                return entries;
            }
            if (token.equals("=") || token.equals("{"))
            {
                throw error("'" + token + "' where a name belongs");
            }
            if (this.next < this.tokens.size() && this.tokens.get(this.next).equals("="))
            {
                this.next++;
                if (this.next >= this.tokens.size())
                {
                    throw error("no value for " + token);
                }
                String value = this.tokens.get(this.next++);
                if (value.equals("{"))
                {
                    entries.add(new Entry(token, null, block(true)));
                }
                else if (value.equals("}") || value.equals("="))
                {
                    throw error("no value for " + token);
                }
                else
                {
                    entries.add(new Entry(token, value, null));
                }
            }
            else
            {
                entries.add(new Entry(null, token, null));
            }
        }
        if (nested)
        {
            throw error("a '{' is not closed");
        }
        return entries;
    }

    private SleConfig config(List<Entry> file)
    {
        String role = value(file, "PROXY_ROLE");
        String localId = value(file, "LOCAL_ID");
        String localPassword = value(file, "LOCAL_PASSWORD");
        if (localId == null || localPassword == null)
        {
            throw error("LOCAL_ID and LOCAL_PASSWORD are required");
        }
        SleConfig.Builder b = SleConfig.builder().local(localId, Secret.hex(localPassword));
        peers(block(file, "REMOTE_PEERS"), b);
        boolean responder = role == null ? block(file, "FOREIGN_LOGICAL_PORTS").isEmpty()
                : role.equalsIgnoreCase("RESPONDER");
        ports(block(file, responder ? "LOCAL_LOGICAL_PORTS" : "FOREIGN_LOGICAL_PORTS"), b);
        try
        {
            return b.build();
        }
        catch (IllegalArgumentException e)
        {
            throw error(String.valueOf(e.getMessage()));
        }
    }

    private void peers(List<Entry> entries, SleConfig.Builder b)
    {
        @Nullable String id = null;
        @Nullable String password = null;
        @Nullable String mode = null;
        for (Entry e : entries)
        {
            switch (e.key() == null ? "" : e.key())
            {
            case "ID" -> {
                peer(id, password, mode, b);
                id = text(e);
                password = null;
                mode = null;
            }
            case "PASSWORD" -> password = text(e);
            case "AUTHENTICATION_MODE" -> mode = text(e);
            default -> throw error("unexpected in REMOTE_PEERS: " + e);
            }
        }
        peer(id, password, mode, b);
    }

    private void peer(@Nullable String id, @Nullable String password, @Nullable String mode, SleConfig.Builder b)
    {
        if (id == null)
        {
            return;
        }
        if (password == null || mode == null)
        {
            throw error("peer " + id + " needs PASSWORD and AUTHENTICATION_MODE");
        }
        b.peer(id, Secret.hex(password), Authentication.valueOf(mode.toUpperCase(Locale.ROOT)));
    }

    private void ports(List<Entry> entries, SleConfig.Builder b)
    {
        @Nullable String name = null;
        List<ResponderPort.Address> addresses = new ArrayList<>();
        Duration heartbeat = ResponderPort.DEFAULT_HEARTBEAT;
        int deadFactor = ResponderPort.DEFAULT_DEAD_FACTOR;
        for (Entry e : entries)
        {
            switch (e.key() == null ? "" : e.key())
            {
            case "PORT_NAME" -> {
                port(name, addresses, heartbeat, deadFactor, b);
                name = text(e);
                addresses = new ArrayList<>();
                heartbeat = ResponderPort.DEFAULT_HEARTBEAT;
                deadFactor = ResponderPort.DEFAULT_DEAD_FACTOR;
            }
            case "PORT_HEARTBEAT_TIMER" -> heartbeat = Duration.ofSeconds(Long.parseLong(text(e)));
            case "PORT_DEAD_FACTOR" -> deadFactor = Integer.parseInt(text(e));
            case "IP_ADDRESS" -> {
                List<Entry> list = e.block();
                if (list == null)
                {
                    addresses.add(ResponderPort.Address.parse(text(e)));
                }
                else
                {
                    for (Entry a : list)
                    {
                        addresses.add(ResponderPort.Address.parse(text(a)));
                    }
                }
            }
            case "TCP_XMIT_BUFFER_SIZE", "TCP_RECV_BUFFER_SIZE" -> {
                // socket tuning of the API
            }
            default -> throw error("unexpected in the logical ports: " + e);
            }
        }
        port(name, addresses, heartbeat, deadFactor, b);
    }

    private static void port(@Nullable String name, List<ResponderPort.Address> addresses, Duration heartbeat, int deadFactor,
            SleConfig.Builder b)
    {
        if (name != null)
        {
            b.responderPort(new ResponderPort(name, addresses, heartbeat, deadFactor));
        }
    }

    private static @Nullable String value(List<Entry> entries, String key)
    {
        return entries.stream().filter(e -> key.equals(e.key()) && e.value() != null).map(Entry::value).findFirst()
                .orElse(null);
    }

    private static List<Entry> block(List<Entry> entries, String key)
    {
        return entries.stream().filter(e -> key.equals(e.key()) && e.block() != null).map(Entry::block).findFirst()
                .orElse(List.of());
    }

    private String text(Entry e)
    {
        String v = e.value();
        if (v == null)
        {
            throw error((e.key() == null ? "a value" : e.key()) + " needs a value, not a list");
        }
        return v;
    }

    private IllegalArgumentException error(String message)
    {
        return new IllegalArgumentException(this.file + ": " + message);
    }
}
