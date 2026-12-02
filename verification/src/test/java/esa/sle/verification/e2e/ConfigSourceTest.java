package esa.sle.verification.e2e;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import ccsds.sle.api.isle.iop.ISLE_Bind;
import ccsds.sle.api.isle.iop.ISLE_Unbind;
import ccsds.sle.api.isle.it.SLE_OpType;
import esa.sle.client.Authentication;
import esa.sle.client.InstanceConfig;
import esa.sle.client.RafUser;
import esa.sle.client.ResponderPort;
import esa.sle.client.ReturnProviderSettings;
import esa.sle.client.Secret;
import esa.sle.client.SleConfig;
import esa.sle.client.SleProvider;
import esa.sle.client.SleUser;

/**
 * Roadmap P4.2 step B: the API is configured from memory. The client writes no configuration
 * file any more, and an application on the CCSDS API can hand the builder the text of its
 * configuration instead of file names.
 */
@Timeout(120)
class ConfigSourceTest
{
    private static final String SII = "sagr=3.spack=facility-PASS1.rsl-fg=1.raf=onlt1";

    private static final Duration WAIT = Duration.ofSeconds(10);

    @TempDir
    Path dir;

    private static <T> T done(CompletableFuture<T> future) throws Exception
    {
        return future.get(WAIT.toMillis(), TimeUnit.MILLISECONDS);
    }

    private static SleConfig userConfig(int port)
    {
        return SleConfig.builder()
                .local(ConfigFiles.USER_ID, Secret.hex(ConfigFiles.USER_PASSWORD))
                .peer(ConfigFiles.PROVIDER_ID, Secret.hex(ConfigFiles.PROVIDER_PASSWORD), Authentication.ALL)
                .responderPort(ConfigFiles.PORT_NAME, "127.0.0.1", port)
                .build();
    }

    /** Names in the temporary directory, where the client wrote its two files before. */
    private static Set<String> temporaryFiles() throws IOException
    {
        try (Stream<Path> files = Files.list(Path.of(System.getProperty("java.io.tmpdir"))))
        {
            Set<String> names = new TreeSet<>();
            files.map(p -> p.getFileName().toString()).filter(n -> n.startsWith("sle-")).forEach(names::add);
            return names;
        }
    }

    @Test
    void theClientWritesNoFiles() throws Exception
    {
        Set<String> before = temporaryFiles();
        int port = ConfigFiles.freePort();
        SleConfig providerConfig = SleConfig.builder()
                .local(ConfigFiles.PROVIDER_ID, Secret.hex(ConfigFiles.PROVIDER_PASSWORD))
                .peer(ConfigFiles.USER_ID, Secret.hex(ConfigFiles.USER_PASSWORD), Authentication.ALL)
                .responderPort(new ResponderPort(ConfigFiles.PORT_NAME, "*", port))
                .build();
        try (SleProvider providerSide = SleProvider.start(providerConfig);
             SleUser userSide = SleUser.start(userConfig(port)))
        {
            providerSide.raf(InstanceConfig.of(SII), ReturnProviderSettings.timelyOnline());
            RafUser user = userSide.raf(SII);
            done(user.bind());
            assertEquals(before, temporaryFiles());
            done(user.unbind());
        }
    }

    /**
     * A provider on the CCSDS API configured from text: the files the text came from are gone
     * before the builder starts, and a user binds to it and unbinds.
     */
    @Test
    void theBuilderTakesText() throws Exception
    {
        int port = ConfigFiles.freePort();
        try (SleNode provider = SleNode.providerFromText(this.dir, port))
        {
            SleNode.ServiceInstance si = RafEndToEndTest.providerInstance(provider, 5);
            try (SleUser userSide = SleUser.start(userConfig(port)))
            {
                RafUser user = userSide.raf(si.sii());
                CompletableFuture<Void> bound = user.bind();
                ISLE_Bind bind = si.events.expectInvoke(ISLE_Bind.class, SLE_OpType.sleOT_bind);
                bind.setPositiveResult();
                si.respond(bind);
                done(bound);
                CompletableFuture<Void> unbound = user.unbind();
                ISLE_Unbind unbind = si.events.expectInvoke(ISLE_Unbind.class, SLE_OpType.sleOT_unbind);
                unbind.setPositiveResult();
                si.respond(unbind);
                done(unbound);
            }
        }
    }
}
