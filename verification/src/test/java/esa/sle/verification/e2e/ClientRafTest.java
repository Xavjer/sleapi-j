package esa.sle.verification.e2e;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import ccsds.sle.api.isle.iop.ISLE_Bind;
import ccsds.sle.api.isle.iop.ISLE_Stop;
import ccsds.sle.api.isle.iop.ISLE_Unbind;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isle.it.SLE_SIState;
import ccsds.sle.api.isle.iutl.ISLE_Time;
import ccsds.sle.api.isrv.iraf.IRAF_Start;
import ccsds.sle.api.isrv.iraf.IRAF_TransferData;
import ccsds.sle.api.isrv.iraf.types.RAF_FrameQuality;
import ccsds.sle.api.isrv.iraf.types.RAF_StartDiagnostic;
import esa.sle.client.Authentication;
import esa.sle.client.Frame;
import esa.sle.client.RafEvent;
import esa.sle.client.RafInstance;
import esa.sle.client.RafParameter;
import esa.sle.client.RafStart;
import esa.sle.client.RafUser;
import esa.sle.client.Secret;
import esa.sle.client.SleConfig;
import esa.sle.client.SleException;
import esa.sle.client.SleUser;
import esa.sle.client.UnbindReason;
import esa.sle.verification.support.CdsTime;

/**
 * Phase 4: the RAF lifecycle of {@link RafEndToEndTest}, with the user written against the client
 * API ({@code esa.sle.client}) and the provider against the core.
 */
@Timeout(120)
class ClientRafTest
{
    private static final int FRAMES = 5;

    @TempDir
    Path dir;

    private static SleConfig config(int port)
    {
        return SleConfig.builder()
                .local(ConfigFiles.USER_ID, Secret.hex(ConfigFiles.USER_PASSWORD))
                .peer(ConfigFiles.PROVIDER_ID, Secret.hex(ConfigFiles.PROVIDER_PASSWORD), Authentication.ALL)
                .responderPort(ConfigFiles.PORT_NAME, "127.0.0.1", port)
                .build();
    }

    private static byte[] frame(int i)
    {
        byte[] data = new byte[32];
        for (int b = 0; b < data.length; b++)
        {
            data[b] = (byte) (i * 16 + b);
        }
        return data;
    }

    @Test
    void lifecycle() throws Exception
    {
        int port = ConfigFiles.freePort();
        try (SleNode providerNode = SleNode.provider(this.dir, port);
             SleUser sle = SleUser.start(config(port)))
        {
            SleNode.ServiceInstance provider = RafEndToEndTest.providerInstance(providerNode, 5);
            RafUser raf = sle.raf(RafInstance.builder()
                    .sii(provider.sii())
                    .peer(ConfigFiles.PROVIDER_ID)
                    .responderPort(ConfigFiles.PORT_NAME)
                    .build());
            List<Frame> frames = new CopyOnWriteArrayList<>();
            List<RafEvent> events = new CopyOnWriteArrayList<>();
            raf.onFrame(frames::add);
            raf.onEvent(events::add);

            CompletableFuture<Void> bound = raf.bind();
            ISLE_Bind bind = provider.events.expectInvoke(ISLE_Bind.class, SLE_OpType.sleOT_bind);
            bind.setPositiveResult();
            provider.respond(bind);
            bound.get(10, TimeUnit.SECONDS);
            assertEquals(SLE_SIState.sleSIS_bound, raf.state());

            CompletableFuture<Void> started = raf.start(RafStart.allFrames());
            IRAF_Start start = provider.events.expectInvoke(IRAF_Start.class, SLE_OpType.sleOT_start);
            start.setPositiveResult();
            provider.respond(start);
            started.get(10, TimeUnit.SECONDS);

            for (int i = 0; i < FRAMES; i++)
            {
                IRAF_TransferData td = provider.op(IRAF_TransferData.class, SLE_OpType.sleOT_transferData);
                ISLE_Time ert = providerNode.util().createTime(ISLE_Time.class);
                ert.setCDS(CdsTime.of(LocalDateTime.of(2026, 12, 1, 12, 0, i)));
                td.setEarthReceiveTime(ert);
                td.setAntennaIdLF("ANT-01".getBytes(StandardCharsets.US_ASCII));
                td.setDataLinkContinuity(0);
                td.setFrameQuality(RAF_FrameQuality.rafFQ_good);
                td.setData(frame(i));
                provider.invoke(td);
            }
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (frames.size() < FRAMES && System.nanoTime() < deadline)
            {
                Thread.sleep(20);
            }
            assertEquals(FRAMES, frames.size());
            for (int i = 0; i < FRAMES; i++)
            {
                Frame f = frames.get(i);
                assertArrayEquals(frame(i), f.data());
                assertEquals(LocalDateTime.of(2026, 12, 1, 12, 0, i).toInstant(ZoneOffset.UTC), f.earthReceiveTime());
                assertEquals("ANT-01", f.antennaId());
                assertEquals(Frame.Quality.GOOD, f.quality());
            }

            // answered by the provider API itself
            assertEquals(Long.valueOf(3), raf.getParameter(RafParameter.BUFFER_SIZE).get(10, TimeUnit.SECONDS));
            assertEquals(RafInstance.DeliveryMode.TIMELY_ONLINE, raf.getParameter(RafParameter.DELIVERY_MODE).get(10, TimeUnit.SECONDS));
            assertEquals(Duration.ofSeconds(8), raf.getParameter(RafParameter.MINIMUM_REPORTING_CYCLE).get(10, TimeUnit.SECONDS));

            raf.statusReportNow().get(10, TimeUnit.SECONDS);
            deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (events.stream().noneMatch(RafEvent.StatusReport.class::isInstance) && System.nanoTime() < deadline)
            {
                Thread.sleep(20);
            }
            RafEvent.StatusReport report = (RafEvent.StatusReport) events.stream()
                    .filter(RafEvent.StatusReport.class::isInstance).findFirst().orElseThrow();
            assertEquals(FRAMES, report.framesDelivered());
            assertEquals(RafEvent.ProductionStatus.RUNNING, report.production());

            CompletableFuture<Void> stopped = raf.stop();
            ISLE_Stop stop = provider.events.expectInvoke(ISLE_Stop.class, SLE_OpType.sleOT_stop);
            stop.setPositiveResult();
            provider.respond(stop);
            stopped.get(10, TimeUnit.SECONDS);

            CompletableFuture<Void> unbound = raf.unbind(UnbindReason.SUSPEND);
            ISLE_Unbind unbind = provider.events.expectInvoke(ISLE_Unbind.class, SLE_OpType.sleOT_unbind);
            unbind.setPositiveResult();
            provider.respond(unbind);
            unbound.get(10, TimeUnit.SECONDS);
            assertEquals(SLE_SIState.sleSIS_unbound, raf.state());
            provider.restartCounting();

            // a second association on the same service instance: sequence counting restarted
            CompletableFuture<Void> again = raf.bind();
            ISLE_Bind bind2 = provider.events.expectInvoke(ISLE_Bind.class, SLE_OpType.sleOT_bind);
            bind2.setPositiveResult();
            provider.respond(bind2);
            again.get(10, TimeUnit.SECONDS);
            raf.close();
        }
    }

    @Test
    void aRejectedStartFailsTheFutureWithItsDiagnostic() throws Exception
    {
        int port = ConfigFiles.freePort();
        try (SleNode providerNode = SleNode.provider(this.dir, port);
             SleUser sle = SleUser.start(config(port)))
        {
            SleNode.ServiceInstance provider = RafEndToEndTest.providerInstance(providerNode, 4);
            try (RafUser raf = sle.raf(RafInstance.builder()
                    .sii(provider.sii())
                    .peer(ConfigFiles.PROVIDER_ID)
                    .responderPort(ConfigFiles.PORT_NAME)
                    .version(4)
                    .build()))
            {
                CompletableFuture<Void> bound = raf.bind();
                ISLE_Bind bind = provider.events.expectInvoke(ISLE_Bind.class, SLE_OpType.sleOT_bind);
                bind.setPositiveResult();
                provider.respond(bind);
                bound.get(10, TimeUnit.SECONDS);

                Instant from = Instant.now().minusSeconds(60);
                CompletableFuture<Void> started = raf.start(RafStart.allFrames().between(from, from.plusSeconds(30)));
                IRAF_Start start = provider.events.expectInvoke(IRAF_Start.class, SLE_OpType.sleOT_start);
                start.setStartDiagnostic(RAF_StartDiagnostic.rafSD_invalidStopTime);
                provider.respond(start);
                CompletionException e = assertThrows(CompletionException.class, started::join);
                SleException sle2 = assertInstanceOf(SleException.class, e.getCause());
                assertEquals("START", sle2.operation());
                assertEquals(RAF_StartDiagnostic.rafSD_invalidStopTime.toString(), sle2.diagnostic());

                // minimum reporting cycle is a version 5 parameter (F3)
                CompletionException unknown = assertThrows(CompletionException.class,
                        () -> raf.getParameter(RafParameter.MINIMUM_REPORTING_CYCLE).join());
                assertInstanceOf(SleException.class, unknown.getCause());
            }
        }
    }
}
