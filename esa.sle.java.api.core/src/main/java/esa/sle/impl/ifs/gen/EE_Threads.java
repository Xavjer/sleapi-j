package esa.sle.impl.ifs.gen;

/**
 * Creates the threads of the API (roadmap P3.2): every loop of the API is a task on a named
 * thread from here. They are platform threads, daemon or not as the thread that creates them.
 * With the system property {@code esa.sle.virtualThreads=true} they are virtual threads, which
 * suits loops that mostly wait on a socket or a queue; virtual threads are always daemon threads,
 * so the application then keeps the JVM alive itself.
 */
public final class EE_Threads
{
    /** System property that makes the threads of the API virtual. */
    public static final String VIRTUAL_THREADS = "esa.sle.virtualThreads";

    private EE_Threads()
    {
    }

    /** A thread for the task, not started yet. */
    public static Thread newThread(String name, Runnable task)
    {
        if (Boolean.getBoolean(VIRTUAL_THREADS))
        {
            return Thread.ofVirtual().name(name).unstarted(task);
        }
        return Thread.ofPlatform().name(name).unstarted(task);
    }

    /** A daemon thread for the task, not started yet: for helpers that must not keep the JVM alive. */
    public static Thread newDaemonThread(String name, Runnable task)
    {
        if (Boolean.getBoolean(VIRTUAL_THREADS))
        {
            return Thread.ofVirtual().name(name).unstarted(task);
        }
        return Thread.ofPlatform().name(name).daemon(true).unstarted(task);
    }

    /** Starts the task on a new thread. */
    public static Thread start(String name, Runnable task)
    {
        Thread thread = newThread(name, task);
        thread.start();
        return thread;
    }
}
