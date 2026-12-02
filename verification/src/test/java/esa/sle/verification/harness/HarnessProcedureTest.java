package esa.sle.verification.harness;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Assumptions;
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

    private static final int ATTEMPTS = 3;

    /**
     * Pairs whose output is stable but whose shutdown is not: which API threads are still alive when
     * the harness returns, and what the processes log on standard error while they end, change from run
     * to run (three different outcomes of SPR-1432 in three runs). For these only standard output and
     * main thread stacks are compared.
     */
    private static final Set<String> RACY_SHUTDOWN = Set.of("control-v1/SPR-1262", "control-v4/SPR-1432");

    /** What {@link HarnessLauncher} prints about threads that outlive the harness. */
    private static final Pattern LINGERING = Pattern.compile("\n\n#### harness returned[^\n]*\n(####   [^\n]*\n)*");

    /** How often a running harness process is checked for a main thread stuck in the operation sequencer. */
    private static final Duration BLOCKED_CHECK = Duration.ofSeconds(20);

    private static final String SEQUENCER_WAIT = "EE_APIOpSequencer.serialise";

    @TestFactory
    Stream<DynamicTest> procedures()
    {
        String folders = System.getProperty("harness.folders", "");
        Path root = Path.of(System.getProperty("harness.procedures", "../esa.sle.java.api.core.test.harness/procedures"));
        return Arrays.stream(folders.split(","))
                .map(String::strip)
                .filter(f -> !f.isEmpty())
                .flatMap(folder -> ProcedurePair.discover(root, folder).stream())
                .map(pair -> DynamicTest.dynamicTest(pair.folder() + "/" + pair.name(), () -> {
                    Assumptions.assumeFalse(pair.stressTest(), "stress test, runs for hours: not compared");
                    run(root, pair);
                }));
    }

    /**
     * Runs the pair and compares its transcript. Some pairs race by design (for example an UNBIND and a
     * PEER-ABORT crossing); a pair that differs is run again, up to {@link #ATTEMPTS} times, and every
     * extra attempt is listed in {@code retries.txt} so flaky pairs stay visible.
     */
    private static void run(Path root, ProcedurePair pair) throws Exception
    {
        String golden = "harness/" + pair.folder() + "/" + pair.name() + ".txt";
        Path work = Path.of(System.getProperty("harness.workDir", "build/harness-runs"))
                .resolve(pair.folder()).resolve(pair.name());
        String transcript = null;
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++)
        {
            transcript = runOnce(root, pair, work.resolve("attempt-" + attempt));
            if (!GoldenFile.exists(golden) || GoldenFile.matches(golden, transcript))
            {
                if (attempt > 1)
                {
                    retried(work, golden + " matched on attempt " + attempt);
                }
                break;
            }
            retried(work, golden + " differs on attempt " + attempt);
        }
        GoldenFile.check(golden, transcript);
    }

    private static synchronized void retried(Path work, String line) throws IOException
    {
        Path log = work.getParent().getParent().resolve("retries.txt");
        Files.createDirectories(log.getParent());
        Files.writeString(log, line + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private static String runOnce(Path root, ProcedurePair pair, Path work) throws Exception
    {
        prepare(root.resolve("database"), work);

        long secondsBack = Duration.between(pair.referenceTime(), LocalDateTime.now(ZoneOffset.UTC)).toSeconds();
        Files.write(work.resolve("provider.ctl"), ProcedurePair.withTimeOffset(pair.provider(), secondsBack));
        Files.write(work.resolve("user.ctl"), ProcedurePair.withTimeOffset(pair.user(), secondsBack));

        Process provider = start(work, "provider", "-p", "DBSEProvider.txt", "DBLocalProxyProvider.txt");
        Thread.sleep(PROVIDER_HEAD_START.toMillis());
        Process user = start(work, "user", "-u", "DBSEUser.txt", "DBProxyUser.txt");

        Map<String, String> exits = await(work, Map.of("provider", provider, "user", user));
        String providerExit = exits.get("provider");
        String userExit = exits.get("user");

        StringBuilder t = new StringBuilder();
        t.append("# ").append(pair.folder()).append('/').append(pair.name()).append('\n');
        t.append("# reference time ").append(pair.referenceTime()).append('\n');
        t.append("# provider exit: ").append(providerExit).append(", user exit: ").append(userExit).append('\n');
        LocalDateTime reference = pair.referenceTime();
        boolean racyShutdown = RACY_SHUTDOWN.contains(pair.folder() + "/" + pair.name());
        for (String role : List.of("provider", "user"))
        {
            String out = Transcripts.normalise(read(work.resolve(role + ".out")), reference);
            t.append("\n## ").append(role).append('\n')
                    .append(racyShutdown ? LINGERING.matcher(out).replaceAll("\n") : out);
        }
        if (racyShutdown)
        {
            t.append("\n(standard error and lingering threads not compared: shutdown is timing dependent)\n");
        }
        for (String role : List.of("provider", "user"))
        {
            String err = Transcripts.normaliseStderr(read(work.resolve(role + ".err")), reference);
            if (!err.isBlank() && !racyShutdown)
            {
                t.append("\n## ").append(role).append(" stderr\n").append(err);
            }
            String main = read(work.resolve(role + ".main"));
            if (!main.isBlank())
            {
                t.append("\n## ").append(role).append(" main thread at the timeout\n").append(main);
            }
        }
        return t.toString();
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

    /**
     * The JaCoCo agent for a harness process, when the build provides one (P0.7); one execution data
     * file per folder, pair and role, which repeated attempts append to.
     */
    private static List<String> coverageAgent(Path work, String role)
    {
        String agent = System.getProperty("jacoco.agent", "");
        String dir = System.getProperty("jacoco.harnessDir", "");
        if (agent.isBlank() || dir.isBlank())
        {
            return List.of();
        }
        Path pair = work.getParent();
        String name = pair.getParent().getFileName() + "-" + pair.getFileName() + "-" + role + ".exec";
        return List.of("-javaagent:" + agent + "=destfile=" + Path.of(dir).resolve(name)
                       + ",includes=esa.sle.*:ccsds.sle.api.*");
    }

    private static Process start(Path work, String role, String roleFlag, String seDb, String proxyDb) throws IOException
    {
        String java = ProcessHandle.current().info().command().orElse("java");
        List<String> command = new ArrayList<>(List.of(java));
        command.addAll(coverageAgent(work, role));
        command.addAll(List.of("-cp", System.getProperty("java.class.path"), HarnessLauncher.class.getName(),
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

    /**
     * Waits for both processes of a pair, at most {@link #PROCESS_TIMEOUT}. A process whose main thread
     * sits in the API's operation sequencer at two checks in a row is blocked for good (finding F8); it
     * is ended as soon as its peer has ended too, so the peer's transcript does not depend on when.
     * The main thread stack of every process that is ended goes to {@code <role>.main} first.
     */
    private static Map<String, String> await(Path work, Map<String, Process> processes)
            throws InterruptedException, IOException
    {
        long deadline = System.nanoTime() + PROCESS_TIMEOUT.toNanos();
        Map<String, String> exits = new TreeMap<>();
        Set<String> blockedBefore = new HashSet<>();
        while (exits.size() < processes.size())
        {
            List<CompletableFuture<Process>> running = processes.entrySet()
                    .stream()
                    .filter(e -> !exits.containsKey(e.getKey()))
                    .map(e -> e.getValue().onExit())
                    .toList();
            try
            {
                CompletableFuture.anyOf(running.toArray(CompletableFuture[]::new))
                        .get(BLOCKED_CHECK.toMillis(), TimeUnit.MILLISECONDS);
            }
            catch (TimeoutException | ExecutionException e)
            {
                // check below
            }
            Map<String, String> stacks = new TreeMap<>();
            Set<String> blocked = new HashSet<>();
            for (Map.Entry<String, Process> e : processes.entrySet())
            {
                if (exits.containsKey(e.getKey()))
                {
                    continue;
                }
                if (!e.getValue().isAlive())
                {
                    exits.put(e.getKey(), Integer.toString(e.getValue().exitValue()));
                    continue;
                }
                String main = Transcripts.mainThread(threadDump(e.getValue()));
                stacks.put(e.getKey(), main);
                if (main.contains(SEQUENCER_WAIT) && blockedBefore.contains(e.getKey()))
                {
                    blocked.add(e.getKey());
                }
                else if (main.contains(SEQUENCER_WAIT))
                {
                    blockedBefore.add(e.getKey());
                }
                else
                {
                    blockedBefore.remove(e.getKey());
                }
            }
            boolean timedOut = System.nanoTime() > deadline;
            for (Map.Entry<String, String> e : stacks.entrySet())
            {
                String role = e.getKey();
                boolean othersDone = processes.keySet()
                        .stream()
                        .filter(r -> !r.equals(role))
                        .allMatch(r -> exits.containsKey(r) || blocked.contains(r));
                if (timedOut || blocked.contains(role) && othersDone)
                {
                    Files.writeString(work.resolve(role + ".main"), e.getValue());
                    kill(processes.get(role));
                    exits.put(role, blocked.contains(role) ? "blocked in initiateOpInvoke, killed"
                            : "timeout after " + PROCESS_TIMEOUT.toMinutes() + " min");
                }
            }
        }
        return exits;
    }

    private static void kill(Process process) throws InterruptedException
    {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
        process.waitFor(10, TimeUnit.SECONDS);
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

    /** More than any procedure writes; a process that runs away gets its beginning and end compared. */
    static final int MAX_OUTPUT = 8 * 1024 * 1024;

    private static String read(Path file)
    {
        try
        {
            if (!Files.exists(file))
            {
                return "";
            }
            long size = Files.size(file);
            if (size <= MAX_OUTPUT)
            {
                return Files.readString(file, StandardCharsets.ISO_8859_1);
            }
            // a harness process wrote gigabytes once (control-v51, PR 16) and reading it all ended
            // the test JVM with an OutOfMemoryError; the ends show what it repeated
            int part = 64 * 1024;
            byte[] head = new byte[part];
            byte[] tail = new byte[part];
            try (java.io.RandomAccessFile f = new java.io.RandomAccessFile(file.toFile(), "r"))
            {
                f.readFully(head);
                f.seek(size - part);
                f.readFully(tail);
            }
            return new String(head, StandardCharsets.ISO_8859_1) + "\n[... " + (size - 2L * part)
                   + " bytes left out ...]\n" + new String(tail, StandardCharsets.ISO_8859_1);
        }
        catch (IOException e)
        {
            throw new UncheckedIOException(e);
        }
    }
}
