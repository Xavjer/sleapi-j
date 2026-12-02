package esa.sle.testing;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.security.SecureRandom;

import esa.sle.client.Authentication;
import esa.sle.client.ResponderPort;
import esa.sle.client.Secret;
import esa.sle.client.SleConfig;
import esa.sle.client.SleProvider;
import esa.sle.client.SleUser;

import org.jspecify.annotations.Nullable;

/**
 * An SLE provider in this JVM on a free port, and the configuration a user needs to reach it on
 * 127.0.0.1. (The API listens on every interface; the generated passwords and authentication of
 * every operation keep strangers out.) Tests create the service instances they need on {@link #provider()}
 * and run their client against them with {@link #userConfig()}, or with {@link #user()}, which
 * this environment starts on first use and closes with it.
 *
 * <pre>{@code
 * try (SleTestEnvironment sle = SleTestEnvironment.start())
 * {
 *     RafProvider station = sle.provider().raf(InstanceConfig.of(SII), ReturnProviderSettings.timelyOnline());
 *     RafUser client = sle.user().raf(SII);
 *     ...
 * }
 * }</pre>
 *
 * Both sides authenticate every operation with passwords generated for this environment. Without
 * JUnit, or with another test framework, this class is all it takes; {@link SleProviderExtension}
 * manages it for JUnit.
 */
public final class SleTestEnvironment implements AutoCloseable
{
    /** The provider's identifier, as the user sees it. */
    public static final String PROVIDER_ID = "TEST-PROVIDER";

    /** The user's identifier, as the provider sees it. */
    public static final String USER_ID = "TEST-USER";

    /** The name of the responder port. */
    public static final String PORT_NAME = "SLE_TEST";

    private static final SecureRandom RANDOM = new SecureRandom();

    private final int port;

    private final SleConfig providerConfig;

    private final SleConfig userConfig;

    private final SleProvider provider;

    private final Object lock = new Object();

    /** Guarded by {@link #lock}. */
    private @Nullable SleUser user;

    /** Guarded by {@link #lock}. */
    private boolean closed;

    private SleTestEnvironment(int port, SleConfig providerConfig, SleConfig userConfig)
    {
        this.port = port;
        this.providerConfig = providerConfig;
        this.userConfig = userConfig;
        this.provider = SleProvider.start(providerConfig);
    }

    /** Starts a provider on a free port. */
    public static SleTestEnvironment start()
    {
        int port = freePort();
        Secret providerPassword = password();
        Secret userPassword = password();
        SleConfig providerConfig = SleConfig.builder()
                .local(PROVIDER_ID, providerPassword)
                .peer(USER_ID, userPassword, Authentication.ALL)
                .responderPort(new ResponderPort(PORT_NAME, "*", port))
                .build();
        SleConfig userConfig = SleConfig.builder()
                .local(USER_ID, userPassword)
                .peer(PROVIDER_ID, providerPassword, Authentication.ALL)
                .responderPort(PORT_NAME, "127.0.0.1", port)
                .build();
        return new SleTestEnvironment(port, providerConfig, userConfig);
    }

    /** The provider; its service instances take the defaults of {@code InstanceConfig.of(sii)}. */
    public SleProvider provider()
    {
        return this.provider;
    }

    /** What a user needs to reach the provider: identifiers, passwords and the responder port. */
    public SleConfig userConfig()
    {
        return this.userConfig;
    }

    public SleConfig providerConfig()
    {
        return this.providerConfig;
    }

    /** A user API with {@link #userConfig()}, started on first call and closed with this environment. */
    public SleUser user()
    {
        synchronized (this.lock)
        {
            if (this.closed)
            {
                throw new IllegalStateException("closed");
            }
            if (this.user == null)
            {
                this.user = SleUser.start(this.userConfig);
            }
            return this.user;
        }
    }

    /** The TCP port of the provider. */
    public int port()
    {
        return this.port;
    }

    /** Closes the user API if {@link #user()} started it, then the provider with its service instances. */
    @Override
    public void close()
    {
        SleUser started;
        synchronized (this.lock)
        {
            if (this.closed)
            {
                return;
            }
            this.closed = true;
            started = this.user;
        }
        try
        {
            if (started != null)
            {
                started.close();
            }
        }
        finally
        {
            this.provider.close();
        }
    }

    private static int freePort()
    {
        try (ServerSocket socket = new ServerSocket(0))
        {
            socket.setReuseAddress(true);
            return socket.getLocalPort();
        }
        catch (IOException e)
        {
            throw new UncheckedIOException("no free port", e);
        }
    }

    private static Secret password()
    {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return Secret.of(bytes);
    }
}
