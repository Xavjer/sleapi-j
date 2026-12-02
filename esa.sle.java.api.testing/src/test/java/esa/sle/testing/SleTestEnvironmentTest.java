package esa.sle.testing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import esa.sle.client.Frame;
import esa.sle.client.InstanceConfig;
import esa.sle.client.RafProvider;
import esa.sle.client.RafStart;
import esa.sle.client.RafUser;
import esa.sle.client.ReturnProviderSettings;

@Timeout(120)
class SleTestEnvironmentTest
{
    static final String SII = "sagr=1.spack=test.rsl-fg=1.raf=onlt1";

    static Frame frame(int i)
    {
        return new Frame(Instant.parse("2026-12-02T12:00:00Z").plusSeconds(i), "ANT-01", 0, Frame.Quality.GOOD,
                         new byte[] { 0x1a, (byte) 0xcf, (byte) i }, new byte[] { (byte) i });
    }

    /** RAF from BIND to UNBIND through the environment: what a downstream test does. */
    static void rafRoundTrip(SleTestEnvironment sle) throws Exception
    {
        try (RafProvider station = sle.provider().raf(InstanceConfig.of(SII),
                                                      ReturnProviderSettings.timelyOnline().transferBufferSize(1)))
        {
            RafUser client = sle.user().raf(SII);
            List<Frame> frames = new CopyOnWriteArrayList<>();
            client.onData(frames::add);
            client.bind().get(10, TimeUnit.SECONDS);
            client.start(RafStart.allFrames()).get(10, TimeUnit.SECONDS);
            station.transferData(frame(1));
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (frames.isEmpty() && System.nanoTime() < deadline)
            {
                Thread.sleep(20);
            }
            assertEquals(List.of(frame(1)), frames);
            client.stop().get(10, TimeUnit.SECONDS);
            client.unbind().get(10, TimeUnit.SECONDS);
            client.close();
        }
    }

    @Test
    void framesReachTheUser() throws Exception
    {
        try (SleTestEnvironment sle = SleTestEnvironment.start())
        {
            rafRoundTrip(sle);
            // the service instance is gone with its provider object, so the next test can have it
            rafRoundTrip(sle);
        }
    }

    @Test
    void closesTheUserItStarted()
    {
        SleTestEnvironment sle = SleTestEnvironment.start();
        sle.user();
        sle.close();
        sle.close();
        assertThrows(IllegalStateException.class, sle::user);
    }

    @Test
    void eachEnvironmentHasItsOwnPortAndPasswords()
    {
        try (SleTestEnvironment a = SleTestEnvironment.start(); SleTestEnvironment b = SleTestEnvironment.start())
        {
            assertNotEquals(a.port(), b.port());
            assertNotEquals(a.userConfig().localPassword(), b.userConfig().localPassword());
            assertEquals(SleTestEnvironment.USER_ID, a.userConfig().localId());
            assertEquals(a.port(), a.userConfig().responderPort(SleTestEnvironment.PORT_NAME).orElseThrow().port());
        }
    }
}
