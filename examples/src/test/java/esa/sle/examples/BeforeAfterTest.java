package esa.sle.examples;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.InputStream;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import esa.sle.client.Authentication;
import esa.sle.client.CltuProvider;
import esa.sle.client.CltuProviderSettings;
import esa.sle.client.Frame;
import esa.sle.client.InstanceConfig;
import esa.sle.client.InstanceState;
import esa.sle.client.RafProvider;
import esa.sle.client.ResponderPort;
import esa.sle.client.ReturnProviderSettings;
import esa.sle.client.Secret;
import esa.sle.client.SleConfig;
import esa.sle.client.SleProvider;
import esa.sle.examples.after.PassAfter;
import esa.sle.examples.before.PassBefore;

/** Both versions of the pass, one after the other, against the same ground station. */
@Timeout(120)
class BeforeAfterTest
{
    private static final int FRAMES = 5;

    private static final Instant FIRST_ERT = Instant.parse("2026-12-03T10:00:00.000123Z");

    @TempDir
    Path dir;

    private static byte[] frame(int i)
    {
        byte[] data = new byte[16];
        data[0] = 0x1A;
        data[1] = (byte) 0xCF;
        data[2] = (byte) 0xFC;
        data[3] = 0x1D;
        data[4] = (byte) i;
        return data;
    }

    private static byte[] cltu(int i)
    {
        byte[] data = new byte[24];
        data[0] = (byte) 0xEB;
        data[1] = (byte) 0x90;
        data[2] = (byte) i;
        return data;
    }

    private static int freePort() throws IOException
    {
        try (ServerSocket socket = new ServerSocket(0))
        {
            return socket.getLocalPort();
        }
    }

    /** The configuration files of {@link PassBefore}, pointed at the test's port. */
    private Path configFile(String name, int port) throws IOException
    {
        try (InputStream in = PassBefore.class.getResourceAsStream(name))
        {
            String text = new String(in.readAllBytes(), StandardCharsets.US_ASCII);
            Path file = this.dir.resolve(name);
            Files.writeString(file, text.replace("127.0.0.1:5100", "127.0.0.1:" + port), StandardCharsets.US_ASCII);
            return file;
        }
    }

    @Test
    void bothVersionsGetTheSamePass() throws Exception
    {
        List<byte[]> cltus = List.of(cltu(0), cltu(1), cltu(2));
        List<Pass.Frame> sent = new ArrayList<>();
        for (int i = 0; i < FRAMES; i++)
        {
            sent.add(new Pass.Frame(FIRST_ERT.plusMillis(i), frame(i)));
        }

        // a station session per pass: UNBIND with reason 'end' ends the provision period of the
        // provider's service instances
        Pass.Result before;
        int port = freePort();
        try (Station station = new Station(port, sent))
        {
            before = PassBefore.run(configFile("user-se.cfg", port), configFile("user-proxy.cfg", port), FRAMES, cltus);
            assertUplinked(cltus, station);
        }
        Pass.Result after;
        port = freePort();
        try (Station station = new Station(port, sent))
        {
            after = PassAfter.run(PassAfter.config("127.0.0.1", port), FRAMES, cltus);
            assertUplinked(cltus, station);
        }

        assertEquals(new Pass.Result(sent, List.of(0L, 1L, 2L)), before);
        assertEquals(before, after);
    }

    private static void assertUplinked(List<byte[]> cltus, Station station)
    {
        assertEquals(cltus.size(), station.uplinked.size());
        for (int i = 0; i < cltus.size(); i++)
        {
            assertArrayEquals(cltus.get(i), station.uplinked.get(i), "CLTU " + i);
        }
    }

    /**
     * The ground station: sends the frames after each RAF START and reports each CLTU radiated, on
     * threads of its own, as a station would.
     */
    private static final class Station implements AutoCloseable
    {
        final List<byte[]> uplinked = new CopyOnWriteArrayList<>();

        private final SleProvider provider;

        private final ExecutorService station = Executors.newSingleThreadExecutor();

        Station(int port, List<Pass.Frame> frames)
        {
            this.provider = SleProvider.start(SleConfig.builder()
                    .local("SLE-PROVIDER", Secret.hex("f0e0d0c0b0a090807060504030201000"))
                    .peer("SLE-USER", Secret.hex("000102030405060708090a0b0c0d0e0f"), Authentication.ALL)
                    .responderPort(new ResponderPort("TM_TC_PORT", "*", port))
                    .build());
            RafProvider raf = this.provider.raf(InstanceConfig.of(Pass.RAF_SII),
                                                ReturnProviderSettings.timelyOnline().transferBufferSize(1));
            raf.onStart(start -> {
                this.station.execute(() -> {
                    awaitActive(raf);
                    for (Pass.Frame f : frames)
                    {
                        raf.transferData(new Frame(f.earthReceiveTime(), "ANT-1", 0, Frame.Quality.GOOD, f.data(), null));
                    }
                });
                return Optional.empty();
            });
            CltuProvider cltu = this.provider.cltu(InstanceConfig.of(Pass.CLTU_SII), CltuProviderSettings.defaults());
            cltu.onCltu(received -> {
                this.uplinked.add(received.data());
                this.station.execute(() -> {
                    cltu.radiationStarted(received.id(), Instant.now());
                    cltu.radiated(received.id(), Instant.now());
                });
                return Optional.empty();
            });
        }

        private static void awaitActive(RafProvider raf)
        {
            try
            {
                while (raf.state() != InstanceState.ACTIVE)
                {
                    Thread.sleep(10);
                }
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }

        @Override
        public void close()
        {
            this.station.shutdownNow();
            this.provider.close();
        }
    }
}
