package esa.sle.examples.after;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import esa.sle.client.Authentication;
import esa.sle.client.CltuEvent;
import esa.sle.client.CltuUser;
import esa.sle.client.RafStart;
import esa.sle.client.RafUser;
import esa.sle.client.Secret;
import esa.sle.client.SleConfig;
import esa.sle.client.SleUser;
import esa.sle.examples.Pass;

/**
 * AFTER: the same pass on the client API of 6.0.0. The configuration is built in code (or read
 * from a property map or an existing proxy file) and handed to the API in memory. Each operation
 * returns a future that fails with the SLE diagnostic; frames and notifications arrive as records;
 * times are {@link java.time.Instant}s; the user API and the service instances are
 * {@link AutoCloseable}.
 */
public final class PassAfter
{
    private static final long WAIT_SECONDS = 30;

    private PassAfter()
    {
    }

    /** {@code PassAfter <host> <port> <frames>} */
    public static void main(String[] args) throws InterruptedException, TimeoutException
    {
        Pass.Result result = run(config(args[0], Integer.parseInt(args[1])), Integer.parseInt(args[2]),
                                 List.of(new byte[] { (byte) 0xEB, (byte) 0x90, 0x01 }));
        System.out.println(result);
    }

    /** What the two configuration files said before. */
    public static SleConfig config(String host, int port)
    {
        return SleConfig.builder()
                .local("SLE-USER", Secret.hex("000102030405060708090a0b0c0d0e0f"))
                .peer("SLE-PROVIDER", Secret.hex("f0e0d0c0b0a090807060504030201000"), Authentication.ALL)
                .responderPort("TM_TC_PORT", host, port)
                .build();
    }

    public static Pass.Result run(SleConfig config, int frames, List<byte[]> cltus)
            throws InterruptedException, TimeoutException
    {
        try (SleUser sle = SleUser.start(config))
        {
            return new Pass.Result(receiveFrames(sle, frames), uplink(sle, cltus));
        }
    }

    private static List<Pass.Frame> receiveFrames(SleUser sle, int frames) throws InterruptedException, TimeoutException
    {
        BlockingQueue<Pass.Frame> received = new LinkedBlockingQueue<>();
        try (RafUser raf = sle.raf(Pass.RAF_SII))
        {
            raf.onData(frame -> received.add(new Pass.Frame(frame.earthReceiveTime(), frame.data())));
            raf.bind().join();
            raf.start(RafStart.allFrames()).join();
            List<Pass.Frame> result = take(received, frames);
            raf.stop().join();
            raf.unbind().join();
            return result;
        }
    }

    private static List<Long> uplink(SleUser sle, List<byte[]> cltus) throws InterruptedException, TimeoutException
    {
        BlockingQueue<Long> radiated = new LinkedBlockingQueue<>();
        try (CltuUser cltu = sle.cltu(Pass.CLTU_SII))
        {
            cltu.onEvent(event -> {
                if (event instanceof CltuEvent.Radiated r)
                {
                    radiated.add(r.cltuId());
                }
            });
            cltu.bind().join();
            cltu.start().join();
            for (byte[] data : cltus)
            {
                cltu.transferData(data).join();
            }
            List<Long> result = take(radiated, cltus.size());
            cltu.stop().join();
            cltu.unbind().join();
            return result;
        }
    }

    private static <T> List<T> take(BlockingQueue<T> queue, int count) throws InterruptedException, TimeoutException
    {
        List<T> result = new ArrayList<>();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (result.size() < count)
        {
            T next = queue.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
            if (next == null)
            {
                throw new TimeoutException(result.size() + " of " + count + " within " + WAIT_SECONDS + " s");
            }
            result.add(next);
        }
        return result;
    }
}
