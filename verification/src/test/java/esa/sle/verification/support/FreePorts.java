package esa.sle.verification.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.util.HashSet;
import java.util.Set;

/** Free TCP ports, never handing out the same port twice within one JVM. */
public final class FreePorts
{
    private static final Set<Integer> HANDED_OUT = new HashSet<>();

    private FreePorts()
    {
    }

    public static synchronized int next()
    {
        while (true)
        {
            try (ServerSocket socket = new ServerSocket(0))
            {
                int port = socket.getLocalPort();
                if (HANDED_OUT.add(port))
                {
                    return port;
                }
            }
            catch (IOException e)
            {
                throw new UncheckedIOException(e);
            }
        }
    }
}
