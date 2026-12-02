package esa.sle.verification.e2e;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import esa.sle.client.AssociationEvent;
import esa.sle.client.Authentication;
import esa.sle.client.BindRejection;
import esa.sle.client.DeliveryMode;
import esa.sle.client.Frame;
import esa.sle.client.InstanceConfig;
import esa.sle.client.InstanceState;
import esa.sle.client.RafParameter;
import esa.sle.client.RafProvider;
import esa.sle.client.RafProviderSettings;
import esa.sle.client.RafStart;
import esa.sle.client.RafUser;
import esa.sle.client.ResponderPort;
import esa.sle.client.ReturnEvent;
import esa.sle.client.Secret;
import esa.sle.client.SleConfig;
import esa.sle.client.SleException;
import esa.sle.client.SleProvider;
import esa.sle.client.SleUser;
import esa.sle.client.UnbindReason;

/** Phase 5: RAF with both sides written against the client API. */
@Timeout(120)
class ClientProviderRafTest
{
    private static final String SII = "sagr=3.spack=facility-PASS1.rsl-fg=1.raf=onlt1";

    private static final Duration WAIT = Duration.ofSeconds(10);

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

    private static Frame frame(int i)
    {
        byte[] data = new byte[64];
        for (int b = 0; b < data.length; b++)
        {
            data[b] = (byte) (i + b);
        }
        return new Frame(Instant.parse("2026-12-01T12:00:00Z").plusSeconds(i), "ANT-01", 0, Frame.Quality.GOOD, data,
                         new byte[] { (byte) i });
    }

    private static <T> T done(CompletableFuture<T> future) throws Exception
    {
        return future.get(WAIT.toMillis(), TimeUnit.MILLISECONDS);
    }

    private static void await(List<?> list, int size) throws InterruptedException
    {
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (list.size() < size && System.nanoTime() < deadline)
        {
            Thread.sleep(20);
        }
        assertEquals(size, list.size(), "received " + list);
    }

    @Test
    void timelyOnline() throws Exception
    {
        int port = ConfigFiles.freePort();
        try (SleProvider providerSide = SleProvider.start(providerConfig(port));
             SleUser userSide = SleUser.start(userConfig(port)))
        {
            RafProvider provider = providerSide.raf(InstanceConfig.of(SII),
                                                    RafProviderSettings.timelyOnline().transferBufferSize(2));
            List<AssociationEvent> association = new CopyOnWriteArrayList<>();
            AtomicReference<RafStart> started = new AtomicReference<>();
            List<String> stops = new CopyOnWriteArrayList<>();
            provider.onAssociationEvent(association::add);
            provider.onStart(start -> {
                started.set(start);
                return Optional.empty();
            });
            provider.onStop(() -> stops.add("stop"));

            RafUser user = userSide.raf(SII);
            List<Frame> frames = new CopyOnWriteArrayList<>();
            List<ReturnEvent> events = new CopyOnWriteArrayList<>();
            user.onData(frames::add);
            user.onEvent(events::add);

            done(user.bind());
            await(association, 1);
            assertEquals(new AssociationEvent.Bound(ConfigFiles.USER_ID, 5), association.getFirst());
            assertEquals(InstanceState.BOUND, provider.state());

            done(user.start(RafStart.goodFramesOnly()));
            assertEquals(RafStart.RequestedQuality.GOOD_FRAMES_ONLY, started.get().quality());
            assertEquals(InstanceState.ACTIVE, provider.state());

            for (int i = 0; i < 5; i++)
            {
                provider.transferData(frame(i));
            }
            // two full buffers at once, the fifth frame after the latency limit
            await(frames, 5);
            assertEquals(List.of(frame(0), frame(1), frame(2), frame(3), frame(4)), frames);

            assertEquals(DeliveryMode.TIMELY_ONLINE, done(user.getParameter(RafParameter.DELIVERY_MODE)));
            assertEquals(Long.valueOf(2), done(user.getParameter(RafParameter.BUFFER_SIZE)));

            Instant loss = Instant.parse("2026-12-01T12:00:10Z");
            provider.lossOfFrameSync(loss, ReturnEvent.LockStatus.IN_LOCK, ReturnEvent.LockStatus.IN_LOCK,
                                     ReturnEvent.LockStatus.OUT_OF_LOCK);
            await(events, 1);
            assertEquals(new ReturnEvent.LossOfFrameSync(loss, ReturnEvent.LockStatus.IN_LOCK,
                                                         ReturnEvent.LockStatus.IN_LOCK,
                                                         ReturnEvent.LockStatus.OUT_OF_LOCK),
                         events.getFirst());

            done(user.statusReportNow());
            await(events, 2);
            ReturnEvent.StatusReport report = assertInstanceOf(ReturnEvent.StatusReport.class, events.get(1));
            assertEquals(5, report.frames());
            assertEquals(OptionalLong.of(5), report.errorFreeFrames());
            assertEquals(ReturnEvent.LockStatus.OUT_OF_LOCK, report.frameSynchronisation());
            assertEquals(ReturnEvent.LockStatus.OUT_OF_LOCK, report.symbolSynchronisation());

            done(user.stop());
            assertEquals(List.of("stop"), stops);
            SleException notActive = assertThrows(SleException.class, () -> provider.transferData(frame(9)));
            assertEquals("TRANSFER-DATA", notActive.operation());

            done(user.unbind(UnbindReason.SUSPEND));
            await(association, 2);
            assertEquals(new AssociationEvent.Unbound(UnbindReason.SUSPEND), association.get(1));

            // and once more
            done(user.bind());
            done(user.start(RafStart.allFrames()));
            provider.transferData(frame(7));
            await(frames, 6);
            assertEquals(frame(7), frames.get(5));
            user.close();
        }
    }

    @Test
    void completeOnlineLosesNothing() throws Exception
    {
        int port = ConfigFiles.freePort();
        try (SleProvider providerSide = SleProvider.start(providerConfig(port));
             SleUser userSide = SleUser.start(userConfig(port)))
        {
            RafProvider provider = providerSide.raf(InstanceConfig.of(SII), RafProviderSettings.timelyOnline()
                    .deliveryMode(DeliveryMode.COMPLETE_ONLINE).transferBufferSize(3));
            RafUser user = userSide.raf(SII);
            List<Frame> frames = new CopyOnWriteArrayList<>();
            user.onData(frame -> {
                frames.add(frame);
                if (frames.size() % 50 == 0)
                {
                    // a slow user now and then: the provider has to wait
                    sleep(20);
                }
            });
            done(user.bind());
            done(user.start(RafStart.allFrames()));
            int count = 300;
            for (int i = 0; i < count; i++)
            {
                provider.transferData(frame(i));
            }
            long deadline = System.nanoTime() + WAIT.toNanos();
            while (frames.size() < count && System.nanoTime() < deadline)
            {
                Thread.sleep(20);
            }
            assertEquals(count, frames.size());
            for (int i = 0; i < count; i++)
            {
                assertArrayEquals(frame(i).data(), frames.get(i).data(), "frame " + i);
            }
            done(user.stop());
            done(user.unbind());
        }
    }

    @Test
    void policiesReject() throws Exception
    {
        int port = ConfigFiles.freePort();
        try (SleProvider providerSide = SleProvider.start(providerConfig(port));
             SleUser userSide = SleUser.start(userConfig(port)))
        {
            RafProvider provider = providerSide.raf(InstanceConfig.of(SII), RafProviderSettings.timelyOnline());
            provider.onBind(request -> request.version() < 5 ? Optional.of(BindRejection.VERSION_NOT_SUPPORTED)
                    : Optional.empty());
            provider.onStart(start -> start.startTime() == null ? Optional.empty()
                    : Optional.of(RafProvider.StartRejection.INVALID_START_TIME));

            RafUser old = userSide.raf(InstanceConfig.builder(SII).version(4).build());
            CompletionException e = assertThrows(CompletionException.class, () -> old.bind().join());
            assertEquals("version not supported", assertInstanceOf(SleException.class, e.getCause()).diagnostic());
            old.close();

            RafUser user = userSide.raf(SII);
            done(user.bind());
            Instant now = Instant.now();
            CompletionException s = assertThrows(CompletionException.class,
                    () -> user.start(RafStart.allFrames().between(now.minusSeconds(60), now)).join());
            assertTrue(assertInstanceOf(SleException.class, s.getCause()).diagnostic().contains("start time"),
                       s.getCause().getMessage());
            done(user.start(RafStart.allFrames()));
            done(user.stop());
            done(user.unbind());
        }
    }

    private static void sleep(long millis)
    {
        try
        {
            Thread.sleep(millis);
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
        }
    }
}
