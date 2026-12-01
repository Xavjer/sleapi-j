package esa.sle.verification.harness;

import java.lang.reflect.InvocationTargetException;
import java.time.Duration;
import java.util.List;
import java.util.TreeSet;

/**
 * Runs the ESA test harness ({@code THApiexe}) in a child JVM and ends that JVM once the harness returns.
 * <p>
 * The harness returns from {@code main} after the command file and an empty standard input are read.
 * If API threads are still running at that point the JVM would never exit and the test would wait
 * for its timeout. The launcher reports those threads in the transcript instead and exits.
 */
public final class HarnessLauncher
{
    static final String HARNESS = "esa.sle.impl.tst.systst.THApiexe";

    private static final Duration GRACE = Duration.ofSeconds(5);

    private HarnessLauncher()
    {
    }

    public static void main(String[] args) throws Exception
    {
        int status = 0;
        try
        {
            Class.forName(HARNESS).getMethod("main", String[].class).invoke(null, (Object) args);
        }
        catch (InvocationTargetException e)
        {
            e.getCause().printStackTrace();
            status = 1;
        }

        long deadline = System.nanoTime() + GRACE.toNanos();
        List<Thread> lingering = lingering();
        while (!lingering.isEmpty() && System.nanoTime() < deadline)
        {
            Thread.sleep(100);
            lingering = lingering();
        }
        if (!lingering.isEmpty())
        {
            TreeSet<String> names = new TreeSet<>();
            lingering.forEach(t -> names.add(t.getName().replaceAll("\\d+", "N")));
            System.out.println();
            System.out.println("#### harness returned, but non-daemon threads keep the JVM alive:");
            names.forEach(n -> System.out.println("####   " + n));
        }
        System.out.flush();
        System.exit(status);
    }

    private static List<Thread> lingering()
    {
        Thread self = Thread.currentThread();
        return Thread.getAllStackTraces()
                .keySet()
                .stream()
                .filter(t -> t != self && t.isAlive() && !t.isDaemon())
                .toList();
    }
}
