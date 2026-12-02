package esa.sle.verification.e2e;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarFile;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import ccsds.sle.api.isle.exception.HRESULT;
import ccsds.sle.api.isle.iop.ISLE_OperationFactory;
import ccsds.sle.api.isle.it.SLE_BindRole;

import esa.sle.client.Authentication;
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
import esa.sle.impl.eapi.bld.ESLE_APIBuilder;
import esa.sle.verification.support.RecordingReporter;
import esa.sle.verification.support.TestTimeSource;

/**
 * Roadmap P3.4: API instances in one JVM keep their state apart, and an instance that shut down
 * leaves nothing in the static registries of the core. Every static map of {@code esa.sle.impl}
 * counts, so a registry added later is covered too.
 */
@Timeout(120)
class InstanceRegistryTest
{
    private static final String SII = "sagr=3.spack=facility-PASS1.rsl-fg=1.raf=onlt1";

    private static final Duration WAIT = Duration.ofSeconds(10);

    @TempDir
    Path dir;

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
        return new Frame(Instant.parse("2026-12-02T12:00:00Z").plusSeconds(i), "ANT-01", 0, Frame.Quality.GOOD,
                         new byte[] { (byte) i, 1, 2, 3 }, new byte[] { (byte) i });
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
    void twoInstancesKeepApartAndLeaveNothingBehind() throws Exception
    {
        Map<String, Set<String>> before = registryKeys();
        int portA = ConfigFiles.freePort();
        int portB = ConfigFiles.freePort();
        List<Frame> framesA = new CopyOnWriteArrayList<>();
        List<Frame> framesB = new CopyOnWriteArrayList<>();
        try (SleProvider providerA = SleProvider.start(providerConfig(portA));
             SleProvider providerB = SleProvider.start(providerConfig(portB));
             SleUser userA = SleUser.start(userConfig(portA));
             SleUser userB = SleUser.start(userConfig(portB)))
        {
            RafProvider rafA = providerA.raf(InstanceConfig.of(SII), ReturnProviderSettings.timelyOnline());
            RafProvider rafB = providerB.raf(InstanceConfig.of(SII), ReturnProviderSettings.timelyOnline());
            RafUser a = userA.raf(SII);
            RafUser b = userB.raf(SII);
            a.onData(framesA::add);
            b.onData(framesB::add);
            done(a.bind());
            done(b.bind());
            done(a.start(RafStart.allFrames()));
            done(b.start(RafStart.allFrames()));
            rafA.transferData(frame(1));
            rafB.transferData(frame(2));
            await(framesA, 1);
            await(framesB, 1);
            assertEquals(List.of(frame(1)), framesA);
            assertEquals(List.of(frame(2)), framesB);

            // A goes away; B goes on
            userA.close();
            providerA.close();
            rafB.transferData(frame(3));
            await(framesB, 2);
            done(b.stop());
            done(b.unbind(UnbindReason.SUSPEND));
            done(b.bind());
            done(b.unbind());
        }
        assertEquals(before, registryKeys());
    }

    /**
     * A builder that shut down and is initialised again under its key starts from new objects:
     * before P3.4 the registries handed it the factories of its first life, with their reporter.
     * {@code getESLEAPIBuilder} returns the builder while it is initialised, a new one after.
     */
    @Test
    void aKeyUsedAgainStartsFromNewObjects() throws Exception
    {
        Path dir = this.dir;
        Map<String, Set<String>> before = registryKeys();
        String key = "registry-test-provider";
        int port = ConfigFiles.freePort();
        Path se = ConfigFiles.serviceElement(dir, key, true);
        Path proxy = ConfigFiles.providerProxy(dir, key, port);
        ESLE_APIBuilder builder = ESLE_APIBuilder.getESLEAPIBuilder(key);

        assertEquals(HRESULT.S_OK, builder.initialise(se.toString(), proxy.toString(), new RecordingReporter("first"),
                                                      SLE_BindRole.sleBR_responder, new TestTimeSource()));
        assertEquals(HRESULT.S_OK, builder.start());
        ISLE_OperationFactory first = builder.getOperationFactory();
        assertSame(builder, ESLE_APIBuilder.getESLEAPIBuilder(key));
        assertEquals(HRESULT.S_OK, builder.terminate());
        assertEquals(HRESULT.S_OK, builder.shutdown());
        assertEquals(before, registryKeys());

        assertEquals(HRESULT.S_OK, builder.initialise(se.toString(), proxy.toString(), new RecordingReporter("second"),
                                                      SLE_BindRole.sleBR_responder, new TestTimeSource()));
        assertEquals(HRESULT.S_OK, builder.start());
        assertNotSame(first, builder.getOperationFactory());
        assertSame(builder, ESLE_APIBuilder.getESLEAPIBuilder(key));
        assertEquals(HRESULT.S_OK, builder.terminate());
        assertEquals(HRESULT.S_OK, builder.shutdown());
        assertEquals(before, registryKeys());

        ESLE_APIBuilder next = ESLE_APIBuilder.getESLEAPIBuilder(key);
        assertNotSame(builder, next);
        assertEquals(HRESULT.SLE_E_STATE, next.terminate());
    }

    /** The keys of every static map in the core implementation, by class and field. */
    private static Map<String, Set<String>> registryKeys() throws IOException, URISyntaxException,
            IllegalAccessException
    {
        Map<String, Set<String>> keys = new TreeMap<>();
        for (String name : implClasses())
        {
            Class<?> type;
            try
            {
                type = Class.forName(name, false, InstanceRegistryTest.class.getClassLoader());
            }
            catch (ClassNotFoundException | LinkageError e)
            {
                continue;
            }
            // reading a static field initialises its class: only classes with a static map are read,
            // so that the scan does not initialise the rest of the core in an order of its own
            for (Field field : type.getDeclaredFields())
            {
                if (!Modifier.isStatic(field.getModifiers()) || !Map.class.isAssignableFrom(field.getType()))
                {
                    continue;
                }
                field.setAccessible(true);
                Map<?, ?> map = (Map<?, ?>) field.get(null);
                Set<String> present = new TreeSet<>();
                if (map != null)
                {
                    synchronized (map)
                    {
                        new ArrayList<>(map.keySet()).forEach(k -> present.add(String.valueOf(k)));
                    }
                }
                keys.put(name + "." + field.getName(), Collections.unmodifiableSet(present));
            }
        }
        return keys;
    }

    private static List<String> implClasses() throws IOException, URISyntaxException
    {
        Path location = Path.of(ESLE_APIBuilder.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        List<String> entries = new ArrayList<>();
        if (Files.isDirectory(location))
        {
            try (Stream<Path> files = Files.walk(location))
            {
                files.filter(p -> p.toString().endsWith(".class"))
                        .forEach(p -> entries.add(location.relativize(p).toString().replace('\\', '/')));
            }
        }
        else
        {
            try (JarFile jar = new JarFile(location.toFile()))
            {
                jar.stream().forEach(e -> entries.add(e.getName()));
            }
        }
        return entries.stream()
                .filter(e -> e.startsWith("esa/sle/impl/") && e.endsWith(".class") && !e.contains("$"))
                .map(e -> e.substring(0, e.length() - ".class".length()).replace('/', '.'))
                .sorted()
                .toList();
    }
}
