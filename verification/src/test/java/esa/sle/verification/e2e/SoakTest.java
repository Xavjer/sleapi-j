package esa.sle.verification.e2e;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import esa.sle.client.Authentication;
import esa.sle.client.CltuProvider;
import esa.sle.client.CltuProviderSettings;
import esa.sle.client.CltuUser;
import esa.sle.client.DeliveryMode;
import esa.sle.client.Frame;
import esa.sle.client.InstanceConfig;
import esa.sle.client.RafProvider;
import esa.sle.client.RafStart;
import esa.sle.client.RafUser;
import esa.sle.client.ResponderPort;
import esa.sle.client.ReturnProviderSettings;
import esa.sle.client.Secret;
import esa.sle.client.SleConfig;
import esa.sle.client.SleProvider;
import esa.sle.client.SleUser;
import esa.sle.client.UnbindReason;

/**
 * Roadmap P3.2: RAF frames as fast as the user takes them and CLTUs radiated as fast as they
 * come, side by side for {@code soak.minutes} (60 in the nightly run), with both associations
 * ended and bound again at every sample. Threads and the heap after a collection must not grow,
 * and both sessions must make progress in every interval. Tagged {@code soak}: the normal test
 * run leaves it out, {@code ./gradlew :verification:soak -Psoak.minutes=60} runs it.
 */
@Tag("soak")
class SoakTest
{
    private static final String RAF_SII = "sagr=3.spack=facility-PASS1.rsl-fg=1.raf=onlt1";

    private static final String CLTU_SII = "sagr=3.spack=facility-PASS1.fsl-fg=1.cltu=cltu1";

    private static final Duration DURATION = Duration.ofMinutes(Long.getLong("soak.minutes", 2));

    private static final int SAMPLES = 12;

    private static final Duration WAIT = Duration.ofSeconds(30);

    /** Threads the API may still be ending when a sample is taken. */
    private static final int THREAD_SLACK = 4;

    private static final long HEAP_SLACK = 64L * 1024 * 1024;

    private record Sample(Duration at, long frames, long cltus, int threads, long heap)
    {
        @Override
        public String toString()
        {
            return String.format("%8s %12d frames %10d CLTUs %4d threads %6d MB heap", this.at, this.frames,
                                 this.cltus, this.threads, this.heap / (1024 * 1024));
        }
    }

    private static SleConfig providerConfig(int port)
    {
        return SleConfig.builder()
                .local(ConfigFiles.PROVIDER_ID, Secret.hex(ConfigFiles.PROVIDER_PASSWORD))
                .peer(ConfigFiles.USER_ID, Secret.hex(ConfigFiles.USER_PASSWORD), Authentication.ALL)
                .responderPort(new ResponderPort(ConfigFiles.PORT_NAME, "*", port))
                .build();
    }

    private static SleConfig userConfig(int port)
    {
        return SleConfig.builder()
                .local(ConfigFiles.USER_ID, Secret.hex(ConfigFiles.USER_PASSWORD))
                .peer(ConfigFiles.PROVIDER_ID, Secret.hex(ConfigFiles.PROVIDER_PASSWORD), Authentication.ALL)
                .responderPort(ConfigFiles.PORT_NAME, "127.0.0.1", port)
                .build();
    }

    private static <T> T done(CompletableFuture<T> future) throws Exception
    {
        return future.get(WAIT.toMillis(), TimeUnit.MILLISECONDS);
    }

    @Test
    void rafAndCltuWithoutLeaks() throws Exception
    {
        int port = ConfigFiles.freePort();
        AtomicLong frames = new AtomicLong();
        AtomicLong cltus = new AtomicLong();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        BlockingQueue<Long> toRadiate = new LinkedBlockingQueue<>();
        List<Sample> samples = new ArrayList<>();
        try (SleProvider providerSide = SleProvider.start(providerConfig(port));
             SleUser userSide = SleUser.start(userConfig(port)))
        {
            RafProvider rafProvider = providerSide.raf(InstanceConfig.of(RAF_SII), ReturnProviderSettings.timelyOnline()
                    .deliveryMode(DeliveryMode.COMPLETE_ONLINE).transferBufferSize(10));
            CltuProvider cltuProvider = providerSide.cltu(InstanceConfig.of(CLTU_SII),
                                                          CltuProviderSettings.defaults().buffer(64, 6400));
            cltuProvider.onCltu(cltu -> {
                toRadiate.add(cltu.id());
                return Optional.empty();
            });
            RafUser raf = userSide.raf(RAF_SII);
            raf.onData(frame -> frames.incrementAndGet());
            CltuUser cltu = userSide.cltu(CLTU_SII);

            Duration interval = DURATION.dividedBy(SAMPLES);
            Instant start = Instant.now();
            for (int i = 0; i < SAMPLES && failure.get() == null; i++)
            {
                done(raf.bind());
                done(raf.start(RafStart.allFrames()));
                done(cltu.bind());
                done(cltu.start());
                Instant until = Instant.now().plus(interval);
                Thread station = Thread.ofPlatform().name("soak station").start(() -> {
                    try
                    {
                        radiate(cltuProvider, toRadiate, until);
                    }
                    catch (Throwable t)
                    {
                        failure.compareAndSet(null, t);
                    }
                });
                Thread uplink = Thread.ofPlatform().name("soak uplink").start(() -> {
                    try
                    {
                        while (Instant.now().isBefore(until))
                        {
                            done(cltu.transferData(new byte[] { (byte) 0xeb, (byte) 0x90, 1, 2, 3, 4, 5, 6 }));
                            cltus.incrementAndGet();
                        }
                    }
                    catch (Throwable t)
                    {
                        failure.compareAndSet(null, t);
                    }
                });
                byte[] data = new byte[1115];
                long n = 0;
                while (Instant.now().isBefore(until) && failure.get() == null)
                {
                    // COMPLETE_ONLINE: blocks while the user is behind, so this is as fast as it takes them
                    rafProvider.transferData(new Frame(Instant.now(), "ANT-01", 0, Frame.Quality.GOOD, data,
                                                       new byte[] { (byte) n++ }));
                }
                uplink.join();
                station.join();
                done(cltu.stop());
                done(cltu.unbind(UnbindReason.SUSPEND));
                done(raf.stop());
                done(raf.unbind(UnbindReason.SUSPEND));
                toRadiate.clear();
                samples.add(sample(Duration.between(start, Instant.now()), frames.get(), cltus.get()));
                System.out.println("soak " + samples.getLast());
            }
        }
        if (failure.get() != null)
        {
            throw new AssertionError("a session failed", failure.get());
        }
        check(samples);
    }

    /** Reports every CLTU the provider accepted as radiated, which frees its buffer. */
    private static void radiate(CltuProvider provider, BlockingQueue<Long> toRadiate, Instant until)
            throws InterruptedException
    {
        while (Instant.now().isBefore(until))
        {
            Long id = toRadiate.poll(100, TimeUnit.MILLISECONDS);
            if (id != null)
            {
                Instant now = Instant.now();
                provider.radiationStarted(id, now);
                provider.radiated(id, now);
            }
        }
    }

    private static Sample sample(Duration at, long frames, long cltus)
    {
        System.gc();
        System.gc();
        return new Sample(at, frames, cltus, ManagementFactory.getThreadMXBean().getThreadCount(),
                          ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed());
    }

    private static void check(List<Sample> samples)
    {
        assertTrue(samples.size() >= 3, "samples: " + samples);
        // the first interval warms up the JIT and the pools; it is the reference
        Sample reference = samples.getFirst();
        Sample last = samples.getLast();
        for (int i = 1; i < samples.size(); i++)
        {
            Sample before = samples.get(i - 1);
            Sample now = samples.get(i);
            assertTrue(now.frames() > before.frames() && now.cltus() > before.cltus(),
                       "no progress between " + before + " and " + now);
        }
        assertTrue(last.threads() <= reference.threads() + THREAD_SLACK,
                   "threads grew: " + reference + " -> " + last + "\n" + samples);
        assertTrue(last.heap() <= reference.heap() + HEAP_SLACK,
                   "heap grew: " + reference + " -> " + last + "\n" + samples);
    }
}
