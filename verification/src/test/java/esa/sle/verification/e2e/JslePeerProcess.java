package esa.sle.verification.e2e;

import static org.junit.jupiter.api.Assertions.fail;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * The jsle peer ({@code esa.sle.verification.jsle.JslePeer}) in its own JVM.
 * <p>
 * jsle contains ASN.1 classes with the same names as this library's, so it cannot share the test's
 * class path. Gradle passes the peer's class path as {@code jsle.classpath}.
 */
final class JslePeerProcess implements AutoCloseable
{
    private static final String MAIN = "esa.sle.verification.jsle.JslePeer";

    private static final Duration LINE_TIMEOUT = Duration.ofSeconds(30);

    private static final Duration EXIT_TIMEOUT = Duration.ofSeconds(30);

    private static final String EOF = "\u0000eof";

    private final Process process;

    private final Path stderr;

    private final List<String> lines = new ArrayList<>();

    private final BlockingQueue<String> pending = new LinkedBlockingQueue<>();

    private final CountDownLatch drained = new CountDownLatch(1);

    private JslePeerProcess(Process process, Path stderr)
    {
        this.process = process;
        this.stderr = stderr;
        Thread.ofPlatform().daemon().name("jsle-peer-stdout").start(this::pump);
    }

    static JslePeerProcess start(Path dir, String... args) throws IOException
    {
        String classpath = System.getProperty("jsle.classpath");
        if (classpath == null || classpath.isBlank())
        {
            fail("jsle.classpath is not set; run the tests through Gradle");
        }
        Files.createDirectories(dir);
        Path stderr = dir.resolve("jsle.err");
        String java = ProcessHandle.current().info().command().orElse("java");
        // Netty 4.1 still uses sun.misc.Unsafe; allowing it keeps the JDK's warning out of the transcript
        List<String> command = new ArrayList<>(List.of(java, "--sun-misc-unsafe-memory-access=allow", "-cp", classpath,
                                                       MAIN));
        command.addAll(List.of(args));
        Process p = new ProcessBuilder(command).redirectError(stderr.toFile())
                .redirectInput(ProcessBuilder.Redirect.from(Files.writeString(dir.resolve("jsle.in"), "").toFile()))
                .start();
        return new JslePeerProcess(p, stderr);
    }

    private void pump()
    {
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(this.process.getInputStream(), StandardCharsets.UTF_8)))
        {
            for (String line = r.readLine(); line != null; line = r.readLine())
            {
                synchronized (this.lines)
                {
                    this.lines.add(line);
                }
                this.pending.add(line);
            }
        }
        catch (IOException e)
        {
            this.pending.add("pump failed: " + e);
        }
        this.pending.add(EOF);
        this.drained.countDown();
    }

    /** Waits until the peer prints {@code jsle <text>}; fails if it ends or reports a failure first. */
    void await(String text) throws InterruptedException
    {
        while (true)
        {
            String line = this.pending.poll(LINE_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
            if (line == null || line.equals(EOF))
            {
                fail("jsle peer never printed '" + text + "'; output so far:\n" + output());
            }
            if (line.equals("jsle " + text))
            {
                return;
            }
        }
    }

    /** Waits for the peer to end; returns its exit status. */
    String finish() throws InterruptedException
    {
        if (this.process.waitFor(EXIT_TIMEOUT.toSeconds(), TimeUnit.SECONDS))
        {
            this.drained.await(10, TimeUnit.SECONDS);
            return Integer.toString(this.process.exitValue());
        }
        this.process.destroyForcibly();
        this.process.waitFor(10, TimeUnit.SECONDS);
        return "killed after " + EXIT_TIMEOUT.toSeconds() + " s";
    }

    /** Everything printed so far: standard output, then standard error if there is any. */
    String output()
    {
        StringBuilder b = new StringBuilder();
        synchronized (this.lines)
        {
            this.lines.forEach(l -> b.append(l).append('\n'));
        }
        try
        {
            if (Files.exists(this.stderr))
            {
                List<String> err = Files.readAllLines(this.stderr, StandardCharsets.UTF_8)
                        .stream()
                        .filter(l -> !l.startsWith("Picked up "))
                        .toList();
                if (!err.isEmpty())
                {
                    b.append("-- stderr\n");
                    err.forEach(l -> b.append(l).append('\n'));
                }
            }
        }
        catch (IOException e)
        {
            throw new UncheckedIOException(e);
        }
        return b.toString();
    }

    boolean alive()
    {
        return this.process.isAlive();
    }

    @Override
    public void close()
    {
        stop();
    }

    /** Kills the peer if it is still running and waits until its output is read. */
    void stop()
    {
        if (this.process.isAlive())
        {
            this.process.destroyForcibly();
            try
            {
                this.process.waitFor(10, TimeUnit.SECONDS);
                this.drained.await(10, TimeUnit.SECONDS);
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
        }
    }
}
