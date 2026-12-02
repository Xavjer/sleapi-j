package esa.sle.testing;

import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionConfigurationException;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.ParameterContext;
import org.junit.jupiter.api.extension.ParameterResolutionException;
import org.junit.jupiter.api.extension.ParameterResolver;

import esa.sle.client.SleConfig;
import esa.sle.client.SleProvider;
import esa.sle.client.SleUser;

import org.jspecify.annotations.Nullable;

/**
 * JUnit extension around a {@link SleTestEnvironment}: an SLE provider in the test JVM on a free
 * port, for the test class or for each test.
 *
 * <pre>{@code
 * @RegisterExtension
 * static final SleProviderExtension SLE = SleProviderExtension.perClass();
 *
 * @Test
 * void receivesFrames() throws Exception
 * {
 *     RafProvider station = SLE.provider().raf(InstanceConfig.of(SII), ReturnProviderSettings.timelyOnline());
 *     try (MyGroundClient client = new MyGroundClient(SLE.userConfig(), SII)) { ... }
 * }
 * }</pre>
 *
 * Test and lifecycle methods may also declare parameters of type {@link SleTestEnvironment},
 * {@link SleProvider} and {@link SleUser}. A per-class extension belongs in a static field; a
 * per-test one may be static or not. The provider closes after the class or the test, with every
 * service instance it has and the user API {@link SleTestEnvironment#user()} started.
 */
public final class SleProviderExtension
        implements BeforeAllCallback, AfterAllCallback, BeforeEachCallback, AfterEachCallback, ParameterResolver
{
    private final boolean perClass;

    private volatile @Nullable SleTestEnvironment environment;

    /** Classes running, the outer one and its {@code @Nested} ones; guarded by {@code this}. */
    private int classes;

    private SleProviderExtension(boolean perClass)
    {
        this.perClass = perClass;
    }

    /** One provider for all tests of the class; register it in a static field. */
    public static SleProviderExtension perClass()
    {
        return new SleProviderExtension(true);
    }

    /** A new provider, with a new port, for each test. */
    public static SleProviderExtension perTest()
    {
        return new SleProviderExtension(false);
    }

    /** The environment of the running test. */
    public SleTestEnvironment environment()
    {
        SleTestEnvironment e = this.environment;
        if (e == null)
        {
            throw new IllegalStateException("no SLE provider outside a test");
        }
        return e;
    }

    public SleProvider provider()
    {
        return environment().provider();
    }

    public SleConfig userConfig()
    {
        return environment().userConfig();
    }

    /** See {@link SleTestEnvironment#user()}. */
    public SleUser user()
    {
        return environment().user();
    }

    @Override
    public synchronized void beforeAll(ExtensionContext context)
    {
        // @Nested classes share the provider of the class around them
        if (this.perClass && this.classes++ == 0)
        {
            this.environment = SleTestEnvironment.start();
        }
    }

    @Override
    public synchronized void afterAll(ExtensionContext context)
    {
        if (this.perClass && --this.classes == 0)
        {
            stop();
        }
    }

    @Override
    public void beforeEach(ExtensionContext context)
    {
        if (!this.perClass)
        {
            this.environment = SleTestEnvironment.start();
        }
        else if (this.environment == null)
        {
            throw new ExtensionConfigurationException(
                    "SleProviderExtension.perClass() must be registered in a static field");
        }
    }

    @Override
    public void afterEach(ExtensionContext context)
    {
        if (!this.perClass)
        {
            stop();
        }
    }

    @Override
    public boolean supportsParameter(ParameterContext parameter, ExtensionContext context)
    {
        Class<?> type = parameter.getParameter().getType();
        return type == SleTestEnvironment.class || type == SleProvider.class || type == SleUser.class;
    }

    @Override
    public Object resolveParameter(ParameterContext parameter, ExtensionContext context)
    {
        SleTestEnvironment e = this.environment;
        if (e == null)
        {
            // a per-test provider does not exist yet for a constructor or a @BeforeAll method
            throw new ParameterResolutionException("no SLE provider yet for " + parameter.getParameter());
        }
        Class<?> type = parameter.getParameter().getType();
        return type == SleProvider.class ? e.provider() : type == SleUser.class ? e.user() : e;
    }

    private void stop()
    {
        SleTestEnvironment e = this.environment;
        this.environment = null;
        if (e != null)
        {
            e.close();
        }
    }
}
