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
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import esa.sle.client.AssociationEvent;
import esa.sle.client.Authentication;
import esa.sle.client.BindRejection;
import esa.sle.client.DeliveryMode;
import esa.sle.client.ControlWord;
import esa.sle.client.Frame;
import esa.sle.client.Gvcid;
import esa.sle.client.InstanceConfig;
import esa.sle.client.InstanceState;
import esa.sle.client.RafParameter;
import esa.sle.client.RafProvider;
import esa.sle.client.ReturnProviderSettings;
import esa.sle.client.RafStart;
import esa.sle.client.RafUser;
import esa.sle.client.RcfProvider;
import esa.sle.client.RcfStart;
import esa.sle.client.RcfUser;
import esa.sle.client.RocfPermissions;
import esa.sle.client.RocfProvider;
import esa.sle.client.RocfStart;
import esa.sle.client.RocfUser;
import esa.sle.client.ResponderPort;
import esa.sle.client.ReturnEvent;
import esa.sle.client.Secret;
import esa.sle.client.SleConfig;
import esa.sle.client.SleException;
import esa.sle.client.SleProvider;
import esa.sle.client.SleUser;
import esa.sle.client.StartRejection;
import esa.sle.client.UnbindReason;

/** Phase 5: the return services with both sides written against the client API. */
@Timeout(120)
class ClientProviderReturnTest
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

    /**
     * The provider moves to its next state after it sent the return, so the user can see the
     * confirmation first: wait for the state rather than reading it once.
     */
    private static void awaitState(Supplier<InstanceState> state, InstanceState expected) throws InterruptedException
    {
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (state.get() != expected && System.nanoTime() < deadline)
        {
            Thread.sleep(5);
        }
        assertEquals(expected, state.get());
    }

    @Test
    void timelyOnline() throws Exception
    {
        int port = ConfigFiles.freePort();
        try (SleProvider providerSide = SleProvider.start(providerConfig(port));
             SleUser userSide = SleUser.start(userConfig(port)))
        {
            RafProvider provider = providerSide.raf(InstanceConfig.of(SII),
                                                    ReturnProviderSettings.timelyOnline().transferBufferSize(2));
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
            awaitState(provider::state, InstanceState.BOUND);

            done(user.start(RafStart.goodFramesOnly()));
            assertEquals(RafStart.RequestedQuality.GOOD_FRAMES_ONLY, started.get().quality());
            awaitState(provider::state, InstanceState.ACTIVE);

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

    /** A port with two addresses, the first without a station behind it: the user gets through. */
    @Test
    void redundantAddresses() throws Exception
    {
        int port = ConfigFiles.freePort();
        int nobody = ConfigFiles.freePort();
        SleConfig user = SleConfig.builder()
                .local(ConfigFiles.USER_ID, Secret.hex(ConfigFiles.USER_PASSWORD))
                .peer(ConfigFiles.PROVIDER_ID, Secret.hex(ConfigFiles.PROVIDER_PASSWORD), Authentication.ALL)
                .responderPort(new ResponderPort(ConfigFiles.PORT_NAME,
                                                 List.of(new ResponderPort.Address("127.0.0.1", nobody),
                                                         new ResponderPort.Address("127.0.0.1", port)),
                                                 ResponderPort.DEFAULT_HEARTBEAT, ResponderPort.DEFAULT_DEAD_FACTOR))
                .build();
        try (SleProvider providerSide = SleProvider.start(providerConfig(port));
             SleUser userSide = SleUser.start(user);
             RafProvider provider = providerSide.raf(InstanceConfig.of(SII), ReturnProviderSettings.timelyOnline()))
        {
            RafUser raf = userSide.raf(SII);
            done(raf.bind());
            awaitState(provider::state, InstanceState.BOUND);
            done(raf.unbind());
        }
    }

    @Test
    void completeOnlineLosesNothing() throws Exception
    {
        int port = ConfigFiles.freePort();
        try (SleProvider providerSide = SleProvider.start(providerConfig(port));
             SleUser userSide = SleUser.start(userConfig(port)))
        {
            RafProvider provider = providerSide.raf(InstanceConfig.of(SII), ReturnProviderSettings.timelyOnline()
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
            RafProvider provider = providerSide.raf(InstanceConfig.of(SII), ReturnProviderSettings.timelyOnline());
            provider.onBind(request -> request.version() < 5 ? Optional.of(BindRejection.VERSION_NOT_SUPPORTED)
                    : Optional.empty());
            provider.onStart(start -> start.startTime() == null ? Optional.empty()
                    : Optional.of(StartRejection.INVALID_START_TIME));

            RafUser old = userSide.raf(InstanceConfig.builder(SII).version(4).build());
            CompletionException e = assertThrows(CompletionException.class, () -> old.bind().orTimeout(10, TimeUnit.SECONDS).join());
            assertEquals("version not supported", assertInstanceOf(SleException.class, e.getCause()).diagnostic());
            assertEquals(Optional.of(BindRejection.VERSION_NOT_SUPPORTED),
                         assertInstanceOf(SleException.class, e.getCause()).rejection());
            old.close();

            RafUser user = userSide.raf(SII);
            done(user.bind());
            Instant now = Instant.now();
            CompletionException s = assertThrows(CompletionException.class,
                    () -> user.start(RafStart.allFrames().between(now.minusSeconds(60), now)).orTimeout(10, TimeUnit.SECONDS).join());
            assertTrue(assertInstanceOf(SleException.class, s.getCause()).diagnostic().contains("start time"),
                       s.getCause().getMessage());
            assertEquals(Optional.of(StartRejection.INVALID_START_TIME),
                         ((SleException) s.getCause()).rejection(StartRejection.class));
            done(user.start(RafStart.allFrames()));
            done(user.stop());
            done(user.unbind());
        }
    }

    @Test
    void rcf() throws Exception
    {
        int port = ConfigFiles.freePort();
        String sii = "sagr=3.spack=facility-PASS1.rsl-fg=1.rcf=onlt1";
        Gvcid vc1 = Gvcid.virtualChannel(100, 0, 1);
        try (SleProvider providerSide = SleProvider.start(providerConfig(port));
             SleUser userSide = SleUser.start(userConfig(port)))
        {
            RcfProvider provider = providerSide.rcf(InstanceConfig.of(sii), ReturnProviderSettings.timelyOnline()
                    .transferBufferSize(1), Set.of(Gvcid.masterChannel(100, 0), vc1));
            AtomicReference<RcfStart> started = new AtomicReference<>();
            provider.onStart(start -> {
                started.set(start);
                return Optional.empty();
            });
            RcfUser user = userSide.rcf(sii);
            List<Frame> frames = new CopyOnWriteArrayList<>();
            user.onData(frames::add);
            done(user.bind());
            assertEquals(Set.of(Gvcid.masterChannel(100, 0), vc1),
                         done(user.getParameter(esa.sle.client.RcfParameter.PERMITTED_GVCIDS)));
            // a channel that is not permitted: the API rejects it before the policy
            CompletionException e = assertThrows(CompletionException.class,
                    () -> user.start(RcfStart.of(Gvcid.virtualChannel(100, 0, 7))).orTimeout(10, TimeUnit.SECONDS).join());
            assertEquals("invalid GvcId", assertInstanceOf(SleException.class, e.getCause()).diagnostic());
            assertEquals(Optional.of(StartRejection.INVALID_GVCID), ((SleException) e.getCause()).rejection());
            assertEquals(InstanceState.BOUND, user.state());
            done(user.start(RcfStart.of(vc1)));
            assertEquals(vc1, started.get().gvcid());
            provider.transferData(frame(1));
            provider.transferData(frame(2));
            await(frames, 2);
            assertEquals(frame(2), frames.get(1));
            done(user.stop());
            done(user.unbind());
        }
    }

    /**
     * P8.1: one provider with TM and USLP channels. A version 6 user starts a USLP channel; a version
     * 5 user is offered the TM channel only and cannot name the USLP one.
     */
    @Test
    void rcfVersionSixUslp() throws Exception
    {
        int port = ConfigFiles.freePort();
        String sii = "sagr=3.spack=facility-PASS1.rsl-fg=1.rcf=onlt1";
        Gvcid tm = Gvcid.virtualChannel(100, 0, 1);
        Gvcid uslp = Gvcid.uslpVirtualChannel(40000, 1);
        try (SleProvider providerSide = SleProvider.start(providerConfig(port));
             SleUser userSide = SleUser.start(userConfig(port)))
        {
            RcfProvider provider = providerSide.rcf(InstanceConfig.of(sii), ReturnProviderSettings.timelyOnline()
                    .transferBufferSize(1), Set.of(uslp, tm));
            AtomicReference<RcfStart> started = new AtomicReference<>();
            provider.onStart(start -> {
                started.set(start);
                return Optional.empty();
            });

            RcfUser v6 = userSide.rcf(InstanceConfig.builder(sii).version(6).build());
            List<Frame> frames = new CopyOnWriteArrayList<>();
            v6.onData(frames::add);
            done(v6.bind());
            assertEquals(Set.of(uslp, tm), done(v6.getParameter(esa.sle.client.RcfParameter.PERMITTED_GVCIDS)));
            done(v6.start(RcfStart.of(uslp)));
            assertEquals(uslp, started.get().gvcid());
            provider.transferData(frame(1));
            await(frames, 1);
            assertEquals(frame(1), frames.getFirst());
            assertEquals(java.util.Optional.of(uslp), done(v6.getParameter(esa.sle.client.RcfParameter.REQUESTED_GVCID)));
            done(v6.stop());
            done(v6.unbind(esa.sle.client.UnbindReason.SUSPEND)); // the provider serves the next user
            v6.close();

            RcfUser v5 = userSide.rcf(InstanceConfig.builder(sii).version(5).build());
            done(v5.bind());
            assertEquals(Set.of(tm), done(v5.getParameter(esa.sle.client.RcfParameter.PERMITTED_GVCIDS)));
            IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                                                            () -> v5.start(RcfStart.of(uslp)));
            assertTrue(refused.getMessage().contains("needs version 6"), refused.getMessage());
            done(v5.unbind());
        }
    }

    @Test
    void rocf() throws Exception
    {
        int port = ConfigFiles.freePort();
        String sii = "sagr=3.spack=facility-PASS1.rsl-fg=1.rocf=onlt1";
        Gvcid vc1 = Gvcid.virtualChannel(100, 0, 1);
        try (SleProvider providerSide = SleProvider.start(providerConfig(port));
             SleUser userSide = SleUser.start(userConfig(port)))
        {
            RocfProvider provider = providerSide.rocf(InstanceConfig.of(sii), ReturnProviderSettings.timelyOnline()
                    .transferBufferSize(1), RocfPermissions.clcws(Set.of(vc1), Set.of(0, 1)));
            AtomicReference<RocfStart> started = new AtomicReference<>();
            provider.onStart(start -> {
                started.set(start);
                return start.updateMode() == RocfStart.UpdateMode.CHANGE_BASED
                        ? Optional.of(StartRejection.INVALID_UPDATE_MODE) : Optional.empty();
            });
            RocfUser user = userSide.rocf(sii);
            List<ControlWord> words = new CopyOnWriteArrayList<>();
            List<ReturnEvent> events = new CopyOnWriteArrayList<>();
            user.onData(words::add);
            user.onEvent(events::add);
            done(user.bind());
            CompletionException e = assertThrows(CompletionException.class,
                    () -> user.start(RocfStart.clcws(vc1, 1).changeBased()).orTimeout(10, TimeUnit.SECONDS).join());
            assertEquals("invalid update mode", assertInstanceOf(SleException.class, e.getCause()).diagnostic());
            assertEquals(Optional.of(StartRejection.INVALID_UPDATE_MODE), ((SleException) e.getCause()).rejection());
            done(user.start(RocfStart.clcws(vc1, 1)));
            assertEquals(OptionalInt.of(1), started.get().tcVirtualChannel());
            byte[] clcw = { 0x01, 0x04, 0x00, 0x11 };
            provider.framesProcessed(3);
            provider.transferData(new ControlWord(Instant.parse("2026-12-01T12:00:00Z"), "1.2.3.4", 0, clcw, null));
            await(words, 1);
            assertArrayEquals(clcw, words.getFirst().data());
            assertEquals("1.2.3.4", words.getFirst().antennaId());
            provider.productionStatus(ReturnEvent.ProductionStatus.INTERRUPTED);
            await(events, 1);
            assertEquals(new ReturnEvent.ProductionStatusChanged(ReturnEvent.ProductionStatus.INTERRUPTED),
                         events.getFirst());
            done(user.statusReportNow());
            await(events, 2);
            ReturnEvent.StatusReport report = assertInstanceOf(ReturnEvent.StatusReport.class, events.get(1));
            assertEquals(3, report.frames());
            assertEquals(OptionalLong.of(1), report.controlWords());
            assertEquals(ReturnEvent.ProductionStatus.INTERRUPTED, report.production());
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
