package esa.sle.verification.e2e;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import esa.sle.client.Authentication;
import esa.sle.client.EventResult;
import esa.sle.client.FspDirective;
import esa.sle.client.FspEvent;
import esa.sle.client.FspPacket;
import esa.sle.client.FspParameter;
import esa.sle.client.FspProvider;
import esa.sle.client.FspProviderSettings;
import esa.sle.client.FspReceipt;
import esa.sle.client.FspUser;
import esa.sle.client.Gvcid;
import esa.sle.client.InstanceConfig;
import esa.sle.client.ResponderPort;
import esa.sle.client.Secret;
import esa.sle.client.SleConfig;
import esa.sle.client.SleException;
import esa.sle.client.SleProvider;
import esa.sle.client.SleUser;
import esa.sle.client.ThrowEventRejection;

/** Phase 5: FSP with both sides written against the client API. */
@Timeout(120)
class ClientProviderFspTest
{
    private static final String SII = "sagr=3.spack=facility-PASS1.fsl-fg=1.fsp=fsp1";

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

    private static String rejection(Supplier<CompletableFuture<?>> call)
    {
        CompletionException e = assertThrows(CompletionException.class, () -> call.get().orTimeout(10, TimeUnit.SECONDS).join());
        return assertInstanceOf(SleException.class, e.getCause()).diagnostic();
    }

    @Test
    void packetsDirectivesAndEvents() throws Exception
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
        FspProviderSettings settings = FspProviderSettings.builder(List.of(1, 2))
                .maps(List.of(1, 2))
                .buffer(32, 40)
                .clcw(clcw, "S-band")
                .build();
        try (SleProvider providerSide = SleProvider.start(providerConfig);
             SleUser userSide = SleUser.start(userConfig))
        {
            FspProvider provider = providerSide.fsp(InstanceConfig.of(SII), settings);
            List<FspProvider.ReceivedPacket> received = new CopyOnWriteArrayList<>();
            provider.onPacket(p -> {
                received.add(p);
                return Optional.empty();
            });
            List<FspProvider.ReceivedDirective> directives = new CopyOnWriteArrayList<>();
            provider.onDirective(d -> {
                directives.add(d);
                return Optional.empty();
            });
            provider.onThrowEvent(e -> e.eventId() == 5 ? Optional.empty()
                    : Optional.of(ThrowEventRejection.NO_SUCH_EVENT));

            FspUser user = userSide.fsp(SII);
            List<FspEvent> events = new CopyOnWriteArrayList<>();
            user.onEvent(events::add);
            done(user.bind());
            done(user.start());

            // notified before any packet was processed (found F27)
            assertEquals(Long.valueOf(0), done(user.throwEvent(5, new byte[] { 9 })));
            assertEquals("no such event", rejection(() -> user.throwEvent(6, new byte[] { 1 })));
            provider.eventCompleted(0, EventResult.COMPLETED);
            await(events, 1);
            assertEquals(new FspEvent.ActionListCompleted(0), events.remove(0));

            // sequence controlled on MAP 1, expedited on MAP 2; 16 octets each in a buffer of 40
            FspPacket ad = FspPacket.of(FspEndToEndTest.packet(1, 0)).map(1);
            FspPacket bd = FspPacket.expedited(FspEndToEndTest.packet(2, 1)).map(2);
            assertEquals(new FspReceipt(0, 24), done(user.transferData(ad)));
            assertEquals(new FspReceipt(1, 8), done(user.transferData(bd)));
            assertEquals("invalid packet APID",
                         rejection(() -> user.transferData(FspPacket.expedited(FspEndToEndTest.packet(3, 2)).map(2))));
            assertEquals("unable to store", rejection(() -> user.transferData(bd)));
            assertEquals("invalid map", rejection(() -> user.transferData(FspPacket.expedited(
                    FspEndToEndTest.packet(2, 3)).map(3))));
            await(received, 2);
            assertEquals(new FspProvider.ReceivedPacket(0, ad).id(), received.get(0).id());
            assertArrayEquals(ad.data(), received.get(0).packet().data());
            assertEquals(FspPacket.TransmissionMode.SEQUENCE_CONTROLLED, received.get(0).packet().mode());
            assertEquals(OptionalInt.of(2), received.get(1).packet().mapId());
            assertEquals(bd.notifications(), received.get(1).packet().notifications());

            Instant t = Instant.parse("2026-12-02T09:00:00Z");
            provider.processingStarted(0, t);
            provider.radiated(0, t.plusMillis(100));
            provider.processingStarted(1, t.plusSeconds(1));
            provider.radiated(1, t.plusSeconds(2));
            await(events, 2);
            assertEquals(new FspEvent.Radiated(1, t.plusSeconds(1)), events.get(0));
            assertEquals(new FspEvent.BufferEmpty(), events.get(1));
            provider.acknowledged(0, t.plusSeconds(3));
            await(events, 3);
            assertEquals(0, assertInstanceOf(FspEvent.Acknowledged.class, events.get(2)).packetId());

            // a packet that expires
            assertEquals(new FspReceipt(2, 24), done(user.transferData(bd)));
            provider.notStarted(2, FspProvider.Failure.EXPIRED);
            await(events, 4);
            assertEquals(new FspEvent.Expired(List.of(2L)), events.get(3));

            // directives: the provider application runs the FOP
            assertEquals(Long.valueOf(0), done(user.invokeDirective(new FspDirective.SetVs(5))));
            assertEquals(Long.valueOf(1), done(user.invokeDirective(new FspDirective.SetFopSlidingWindow(4))));
            await(directives, 2);
            assertEquals(new FspProvider.ReceivedDirective(0, new FspDirective.SetVs(5)), directives.get(0));
            provider.directiveExecuted(0);
            provider.directiveFailed(1, FspEvent.FopAlert.LIMIT);
            await(events, 6);
            assertEquals(new FspEvent.DirectiveConfirmed(0), events.get(4));
            assertEquals(new FspEvent.DirectiveRejected(1, FspEvent.FopAlert.LIMIT), events.get(5));
            assertEquals(Long.valueOf(5), done(user.getParameter(FspParameter.TRANSMITTER_FRAME_SEQUENCE_NUMBER)));
            assertEquals(Long.valueOf(10), done(user.getParameter(FspParameter.FOP_SLIDING_WINDOW)));

            // AD service lost while a sequence controlled packet waits
            assertEquals(new FspReceipt(3, 24), done(user.transferData(ad)));
            provider.productionStatus(FspEvent.ProductionStatus.OPERATIONAL_BD, FspEvent.FopAlert.LOCKOUT_DETECTED);
            await(events, 8);
            assertEquals(new FspEvent.TransmissionModeCapabilityChanged(FspEvent.ProductionStatus.OPERATIONAL_BD,
                                                                        FspEvent.FopAlert.LOCKOUT_DETECTED),
                         events.get(6));
            assertEquals(new FspEvent.TransmissionModeMismatch(List.of(3L)), events.get(7));

            assertEquals(List.of(1, 2), done(user.getParameter(FspParameter.APID_LIST)));
            assertEquals(List.of(1, 2), done(user.getParameter(FspParameter.MAP_LIST)));
            assertEquals(Long.valueOf(32), done(user.getParameter(FspParameter.MAXIMUM_PACKET_LENGTH)));
            assertEquals(Optional.of(clcw), done(user.getParameter(FspParameter.CLCW_GLOBAL_VCID)));
            assertEquals(Optional.of("S-band"), done(user.getParameter(FspParameter.CLCW_PHYSICAL_CHANNEL)));
            assertEquals(Boolean.FALSE, done(user.getParameter(FspParameter.BLOCKING_PERMITTED)));
            assertEquals(Duration.ofSeconds(2), done(user.getParameter(FspParameter.T1_INITIAL)));
            assertEquals(Long.valueOf(4), done(user.getParameter(FspParameter.EXPECTED_PACKET_ID)));
            assertEquals(Long.valueOf(2), done(user.getParameter(FspParameter.EXPECTED_DIRECTIVE_ID)));

            done(user.statusReportNow());
            await(events, 9);
            FspEvent.StatusReport report = assertInstanceOf(FspEvent.StatusReport.class, events.get(8));
            assertEquals(FspEvent.ProductionStatus.OPERATIONAL_BD, report.production(), report.toString());
            assertEquals(2, report.adPacketsReceived(), report.toString());
            assertEquals(2, report.bdPacketsReceived(), report.toString());
            assertEquals(1, report.packetsAcknowledged(), report.toString());
            assertEquals(40, report.bufferAvailable(), report.toString());

            done(user.stop());
            done(user.unbind());
        }
    }
}
