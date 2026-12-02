package esa.sle.testing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.RegisterExtension;

import esa.sle.client.SleProvider;
import esa.sle.client.SleUser;

/** One provider for the class, its nested class included, and parameters resolved from it. */
@Timeout(120)
class SleProviderExtensionTest
{
    @RegisterExtension
    static final SleProviderExtension SLE = SleProviderExtension.perClass();

    private static final AtomicReference<SleTestEnvironment> SEEN = new AtomicReference<>();

    private static void sameForAll(SleTestEnvironment environment)
    {
        SEEN.compareAndSet(null, environment);
        assertSame(SEEN.get(), environment);
    }

    @Test
    void resolvesParameters(SleTestEnvironment environment, SleProvider provider, SleUser user)
    {
        sameForAll(environment);
        assertSame(SLE.environment(), environment);
        assertSame(environment.provider(), provider);
        assertSame(environment.user(), user);
        assertSame(SLE.userConfig(), environment.userConfig());
    }

    @Test
    void runsRaf() throws Exception
    {
        sameForAll(SLE.environment());
        SleTestEnvironmentTest.rafRoundTrip(SLE.environment());
    }

    @Nested
    class Inner
    {
        @Test
        void sharesTheProvider(SleTestEnvironment environment)
        {
            sameForAll(environment);
            assertEquals(SLE.environment().port(), environment.port());
        }
    }
}
