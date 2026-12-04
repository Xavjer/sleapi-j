package esa.sle.verification.e2e;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import esa.sle.client.Authentication;
import esa.sle.client.CltuEvent;
import esa.sle.client.CltuParameter;
import esa.sle.client.CltuProvider;
import esa.sle.client.CltuProviderSettings;
import esa.sle.client.CltuReceipt;
import esa.sle.client.CltuUser;
import esa.sle.client.EventResult;
import esa.sle.client.Gvcid;
import esa.sle.client.InstanceConfig;
import esa.sle.client.ResponderPort;
import esa.sle.client.Secret;
import esa.sle.client.SleConfig;
import esa.sle.client.SleException;
import esa.sle.client.SleProvider;
import esa.sle.client.SleUser;
import esa.sle.client.ThrowEventRejection;

/** Phase 5: CLTU with both sides written against the client API. */
@Timeout(120)
class ClientProviderCltuTest
{
    private static final String SII = "sagr=3.spack=facility-PASS1.fsl-fg=1.cltu=cltu1";

    private static final Duration WAIT = Duration.ofSeconds(10);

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

    private static byte[] cltu(int i)
    {
        byte[] data = new byte[40];
        data[0] = (byte) 0xeb;
        data[1] = (byte) 0x90;
        data[2] = (byte) i;
        return data;
    }

    /**
     * F36: the policy hands the CLTU to the station at once, and the station reports radiation
     * before the policy returned. The reports wait for the TRANSFER-DATA return instead of failing
     * with "not stored", and reach the user after it.
     */
    @Test
    void radiationReportedBeforeThePolicyReturned() throws Exception
    {
        int port = ConfigFiles.freePort();
        SleConfig providerConfig = SleConfig.builder()
                .local(ConfigFiles.PROVIDER_ID, Secret.hex(ConfigFiles.PROVIDER_PASSWORD))
                .peer(ConfigFiles.USER_ID, Secret.hex(ConfigFiles.USER_PASSWORD), Authentication.ALL)
                .responderPort(new ResponderPort(ConfigFiles.PORT_NAME, "*", port))
                .build();
        SleConfig userConfig = SleConfig.builder()
                .local(ConfigFiles.USER_ID, Secret.hex(ConfigFiles.USER_PASSWORD))
                .peer(ConfigFiles.PROVIDER_ID, Secret.hex(ConfigFiles.PROVIDER_PASSWORD), Authentication.ALL)
                .responderPort(ConfigFiles.PORT_NAME, "127.0.0.1", port)
                .build();
        Instant t = Instant.parse("2026-12-02T15:00:00Z");
        List<Throwable> stationFailures = new CopyOnWriteArrayList<>();
        try (SleProvider providerSide = SleProvider.start(providerConfig);
             SleUser userSide = SleUser.start(userConfig))
        {
            CltuProvider provider = providerSide.cltu(InstanceConfig.of(SII), CltuProviderSettings.defaults());
            provider.onCltu(c -> {
                Thread station = Thread.ofPlatform().start(() -> {
                    try
                    {
                        provider.radiationStarted(c.id(), t);
                        provider.radiated(c.id(), t.plusMillis(10));
                    }
                    catch (RuntimeException e)
                    {
                        stationFailures.add(e);
                    }
                });
                try
                {
                    // the station is on it before the policy returns
                    station.join(200);
                }
                catch (InterruptedException e)
                {
                    Thread.currentThread().interrupt();
                }
                return Optional.empty();
            });
            CltuUser user = userSide.cltu(SII);
            List<CltuEvent> radiated = new CopyOnWriteArrayList<>();
            user.onEvent(e -> {
                if (e instanceof CltuEvent.Radiated)
                {
                    radiated.add(e);
                }
            });
            done(user.bind());
            done(user.start());
            for (int i = 0; i < 3; i++)
            {
                assertEquals(i, done(user.transferData(cltu(i))).cltuId());
            }
            await(radiated, 3);
            assertEquals(List.of(), stationFailures);
            for (int i = 0; i < 3; i++)
            {
                assertEquals(new CltuEvent.Radiated(i, t, t.plusMillis(10)), radiated.get(i));
            }
            done(user.stop());
            done(user.unbind());
        }
    }

    @Test
    void radiation() throws Exception
    {
        int port = ConfigFiles.freePort();
        SleConfig providerConfig = SleConfig.builder()
                .local(ConfigFiles.PROVIDER_ID, Secret.hex(ConfigFiles.PROVIDER_PASSWORD))
                .peer(ConfigFiles.USER_ID, Secret.hex(ConfigFiles.USER_PASSWORD), Authentication.ALL)
                .responderPort(new ResponderPort(ConfigFiles.PORT_NAME, "*", port))
                .build();
        SleConfig userConfig = SleConfig.builder()
                .local(ConfigFiles.USER_ID, Secret.hex(ConfigFiles.USER_PASSWORD))
                .peer(ConfigFiles.PROVIDER_ID, Secret.hex(ConfigFiles.PROVIDER_PASSWORD), Authentication.ALL)
                .responderPort(ConfigFiles.PORT_NAME, "127.0.0.1", port)
                .build();
        Gvcid clcw = Gvcid.virtualChannel(100, 0, 1);
        try (SleProvider providerSide = SleProvider.start(providerConfig);
             SleUser userSide = SleUser.start(userConfig))
        {
            CltuProvider provider = providerSide.cltu(InstanceConfig.of(SII), CltuProviderSettings.defaults()
                    .buffer(64, 100).clcw(clcw, "S-band"));
            List<CltuProvider.ReceivedCltu> received = new CopyOnWriteArrayList<>();
            provider.onCltu(c -> {
                received.add(c);
                return Optional.empty();
            });
            provider.onThrowEvent(e -> e.eventId() == 5 ? Optional.empty()
                    : Optional.of(ThrowEventRejection.NO_SUCH_EVENT));

            CltuUser user = userSide.cltu(SII);
            List<CltuEvent> events = new CopyOnWriteArrayList<>();
            user.onEvent(events::add);
            done(user.bind());
            done(user.start());

            CompletableFuture<CltuReceipt> first = user.transferData(cltu(0));
            CompletableFuture<CltuReceipt> second = user.transferData(cltu(1));
            CompletableFuture<CltuReceipt> third = user.transferData(cltu(2));
            assertEquals(new CltuReceipt(0, 60), done(first));
            assertEquals(new CltuReceipt(1, 20), done(second));
            CompletionException full = assertThrows(CompletionException.class, () -> third.orTimeout(10, TimeUnit.SECONDS).join());
            assertEquals("unable to store", assertInstanceOf(SleException.class, full.getCause()).diagnostic());
            assertEquals(Optional.of(CltuProvider.TransferRejection.UNABLE_TO_STORE),
                         ((SleException) full.getCause()).rejection());
            await(received, 2);
            assertArrayEquals(cltu(1), received.get(1).data());

            Instant t = Instant.parse("2026-12-01T15:00:00Z");
            provider.radiationStarted(0, t);
            provider.radiated(0, t.plusMillis(250));
            await(events, 1);
            assertEquals(new CltuEvent.Radiated(0, t, t.plusMillis(250)), events.getFirst());

            // room again: sent once more with the number the provider expects
            CltuReceipt again = done(user.transferData(cltu(2)));
            assertEquals(2, again.cltuId());
            assertEquals(20, again.bufferAvailable());

            provider.radiationStarted(1, t.plusSeconds(1));
            provider.radiated(1, t.plusSeconds(2));
            provider.radiationStarted(2, t.plusSeconds(3));
            provider.radiated(2, t.plusSeconds(4));
            await(events, 4);
            assertEquals(new CltuEvent.BufferEmpty(), events.get(3));

            done(user.transferData(cltu(3)));
            provider.notRadiated(3, CltuProvider.Failure.EXPIRED);
            await(events, 5);
            assertEquals(new CltuEvent.Expired(3), events.get(4));

            assertEquals(Long.valueOf(0), done(user.throwEvent(5, new byte[] { 9 })));
            CompletionException noEvent = assertThrows(CompletionException.class,
                    () -> user.throwEvent(6, new byte[] { 1 }).orTimeout(10, TimeUnit.SECONDS).join());
            assertEquals("no such Event", assertInstanceOf(SleException.class, noEvent.getCause()).diagnostic());
            assertEquals(Optional.of(ThrowEventRejection.NO_SUCH_EVENT),
                         ((SleException) noEvent.getCause()).rejection(ThrowEventRejection.class));
            provider.eventCompleted(0, EventResult.COMPLETED);
            await(events, 6);
            assertEquals(new CltuEvent.ActionListCompleted(0), events.get(5));

            assertEquals(Long.valueOf(64), done(user.getParameter(CltuParameter.MAXIMUM_CLTU_LENGTH)));
            assertEquals(CltuParameter.Plop.PLOP_2, done(user.getParameter(CltuParameter.PLOP_IN_EFFECT)));
            assertEquals(Optional.of(clcw), done(user.getParameter(CltuParameter.CLCW_GLOBAL_VCID)));
            assertEquals(Optional.of("S-band"), done(user.getParameter(CltuParameter.CLCW_PHYSICAL_CHANNEL)));

            done(user.statusReportNow());
            await(events, 7);
            CltuEvent.StatusReport report = assertInstanceOf(CltuEvent.StatusReport.class, events.get(6));
            assertEquals(OptionalLong.of(2), report.lastRadiated());
            assertEquals(4, report.received());
            assertEquals(3, report.radiated());

            done(user.stop());
            done(user.unbind());
        }
    }
}
