package esa.sle.verification.harness;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import esa.sle.verification.support.FreePorts;
import esa.sle.verification.support.GoldenFile;

/**
 * Roadmap P0.3: the ESA test procedures, run unattended.
 * <p>
 * Each provider/user pair runs as two harness processes ({@code THApiexe}, through {@link HarnessLauncher}),
 * as ESA runs them.
 * The provider uses the in-process communication server ({@code DBLocalProxyProvider.txt}).
 * Opt-in with {@code -Pharness.folders=control-v5[,…]}; CI runs one folder per job.
 */
class HarnessProcedureTest
{
    private static final Duration PROCESS_TIMEOUT = Duration.ofMinutes(6);

    private static final Duration PROVIDER_HEAD_START = Duration.ofSeconds(3);

    @TestFactory
    Stream<DynamicTest> procedures()
    {
        String folders = System.getProperty("harness.folders", "");
        Path root = Path.of(System.getProperty("harness.procedures", "../esa.sle.java.api.feature/test_procedures"));
        return Arrays.stream(folders.split(","))
                .map(String::strip)
                .filter(f -> !f.isEmpty())
                .flatMap(folder -> ProcedurePair.discover(root, folder).stream())
                .map(pair -> DynamicTest.dynamicTest(pair.folder() + "/" + pair.name(), () -> run(root, pair)));
    }

    private static void run(Path root, ProcedurePair pair) throws Exception
    {
        Path work = Path.of(System.getProperty("harness.workDir", "build/harness-runs"))
                .resolve(pair.folder()).resolve(pair.name());
        prepare(root.resolve("database"), work);

        long secondsBack = Duration.between(pair.referenceTime(), LocalDateTime.now(ZoneOffset.UTC)).toSeconds();
        Files.write(work.resolve("provider.ctl"), ProcedurePair.withTimeOffset(pair.provider(), secondsBack));
        Files.write(work.resolve("user.ctl"), ProcedurePair.withTimeOffset(pair.user(), secondsBack));

        Process provider = start(work, "provider", "-p", "DBSEProvider.txt", "DBLocalProxyProvider.txt");
        Thread.sleep(PROVIDER_HEAD_START.toMillis());
        Process user = start(work, "user", "-u", "DBSEUser.txt", "DBProxyUser.txt");

        String userExit = await(user, work.resolve("user.main"));
        String providerExit = await(provider, work.resolve("provider.main"));

        StringBuilder t = new StringBuilder();
        t.append("# ").append(pair.folder()).append('/').append(pair.name()).append('\n');
        t.append("# reference time ").append(pair.referenceTime()).append('\n');
        t.append("# provider exit: ").append(providerExit).append(", user exit: ").append(userExit).append('\n');
        LocalDateTime reference = pair.referenceTime();
        t.append("\n## provider\n").append(Transcripts.normalise(read(work.resolve("provider.out")), reference));
        t.append("\n## user\n").append(Transcripts.normalise(read(work.resolve("user.out")), reference));
        for (String role : List.of("provider", "user"))
        {
            String err = Transcripts.normaliseStderr(read(work.resolve(role + ".err")));
            if (!err.isBlank())
            {
                t.append("\n## ").append(role).append(" stderr\n").append(err);
            }
            String main = read(work.resolve(role + ".main"));
            if (!main.isBlank())
            {
                t.append("\n## ").append(role).append(" main thread at the timeout\n").append(main);
            }
        }
        GoldenFile.check("harness/" + pair.folder() + "/" + pair.name() + ".txt", t.toString());
    }

    /** Fresh copy of the harness databases with free ports instead of the fixed ones. */
    private static void prepare(Path database, Path work) throws IOException
    {
        Files.createDirectories(work);
        int port1 = FreePorts.next();
        int port2 = FreePorts.next();
        for (String name : List.of("DBSEProvider.txt", "DBLocalProxyProvider.txt", "DBSEUser.txt", "DBProxyUser.txt"))
        {
            String content = Files.readString(database.resolve(name), StandardCharsets.ISO_8859_1)
                    .replace("26711", Integer.toString(port1))
                    .replace("27712", Integer.toString(port2));
            Files.writeString(work.resolve(name), content, StandardCharsets.ISO_8859_1);
        }
    }

    private static Process start(Path work, String role, String roleFlag, String seDb, String proxyDb) throws IOException
    {
        String java = ProcessHandle.current().info().command().orElse("java");
        List<String> command = new ArrayList<>(List.of(java, "-cp", System.getProperty("java.class.path"),
                                                       HarnessLauncher.class.getName(),
                                                       roleFlag, "-s", seDb, "-x", proxyDb, "-a", role + ".ctl"));
        // after the command file the harness reads standard input; an empty one ends that session
        Path noInput = Files.writeString(work.resolve(role + ".in"), "");
        return new ProcessBuilder(command)
                .directory(work.toFile())
                .redirectInput(noInput.toFile())
                .redirectOutput(work.resolve(role + ".out").toFile())
                .redirectError(work.resolve(role + ".err").toFile())
                .start();
    }

    /** Waits for the process; if it hangs, its main thread stack goes to {@code mainStack} before it is killed. */
    private static String await(Process process, Path mainStack) throws InterruptedException, IOException
    {
        if (process.waitFor(PROCESS_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS))
        {
            return Integer.toString(process.exitValue());
        }
        Files.writeString(mainStack, Transcripts.mainThread(threadDump(process)));
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
        process.waitFor(10, TimeUnit.SECONDS);
        return "timeout after " + PROCESS_TIMEOUT.toMinutes() + " min";
    }

    private static String threadDump(Process process) throws InterruptedException
    {
        Path java = Path.of(ProcessHandle.current().info().command().orElse("java"));
        Path jcmd = java.resolveSibling(java.getFileName().toString().replace("java", "jcmd"));
        try
        {
            Process p = new ProcessBuilder(jcmd.toString(), Long.toString(process.pid()), "Thread.print")
                    .redirectErrorStream(true)
                    .start();
            String dump = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            p.waitFor(30, TimeUnit.SECONDS);
            return dump;
        }
        catch (IOException e)
        {
            return "jcmd failed: " + e;
        }
    }

    private static String read(Path file)
    {
        try
        {
            return Files.exists(file) ? Files.readString(file, StandardCharsets.ISO_8859_1) : "";
        }
        catch (IOException e)
        {
            throw new UncheckedIOException(e);
        }
    }
}
