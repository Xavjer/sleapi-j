package esa.sle.testing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.RegisterExtension;

/** A new provider for each test, closed after it. */
@Timeout(120)
class SleProviderExtensionPerTestTest
{
    private static final Set<SleTestEnvironment> SEEN = ConcurrentHashMap.newKeySet();

    @RegisterExtension
    final SleProviderExtension sle = SleProviderExtension.perTest();

    @AfterAll
    static void eachTestHadItsOwn()
    {
        assertEquals(2, SEEN.size());
        // closed with their tests
        SEEN.forEach(e -> assertThrows(IllegalStateException.class, e::user));
    }

    @Test
    void first(SleTestEnvironment environment)
    {
        SEEN.add(environment);
        environment.user();
    }

    @Test
    void second() throws Exception
    {
        SEEN.add(this.sle.environment());
        SleTestEnvironmentTest.rafRoundTrip(this.sle.environment());
    }
}
