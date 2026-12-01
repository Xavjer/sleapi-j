package esa.sle.verification.e2e;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Writes Service Element and proxy configuration files in the 5.1.8 text format, modelled on the
 * test harness databases in {@code esa.sle.java.api.feature/test_procedures/database}.
 */
final class ConfigFiles
{
    static final String USER_ID = "SLE-USER";

    static final String PROVIDER_ID = "SLE-PROVIDER";

    static final String USER_PASSWORD = "000102030405060708090a0b0c0d0e0f";

    static final String PROVIDER_PASSWORD = "f0e0d0c0b0a090807060504030201000";

    static final String PORT_NAME = "E2E_Port";

    /** In-process communication server addresses must be unique within the JVM. */
    private static final AtomicInteger LOCAL_ADDRESS = new AtomicInteger(21000);

    private static final String SERVER_TYPES = "SERVER_TYPES = {\n"
            + serverType("RAF", 1, 2, 3, 4, 5)
            + serverType("RCF", 1, 2, 3, 4, 5)
            + serverType("ROCF", 1, 2, 4, 5)
            + serverType("CLTU", 1, 2, 3, 4, 5)
            + serverType("FSP", 1, 2, 4, 5)
            + "}\n";

    private static String serverType(String id, int... versions)
    {
        StringBuilder b = new StringBuilder("  SRV_ID = ").append(id).append("\n  SRV_VERSION = {\n");
        for (int v : versions)
        {
            b.append("    ").append(v).append('\n');
        }
        return b.append("  }\n").toString();
    }

    private static final String COMMON = """
            AUTHENTICATION_DELAY = 600
            STARTUP_TIMER = 180
            NON_USEHEARTBEAT = TRUE
            MIN_HEARTBEAT = 30
            MAX_HEARTBEAT = 6000
            MIN_DEADFACTOR = 2
            MAX_DEADFACTOR = 10
            MAX_TRACE_LENGTH = 200
            """;

    private ConfigFiles()
    {
    }

    static int freePort()
    {
        try (ServerSocket socket = new ServerSocket(0))
        {
            socket.setReuseAddress(true);
            return socket.getLocalPort();
        }
        catch (IOException e)
        {
            throw new UncheckedIOException(e);
        }
    }

    static Path serviceElement(Path dir, String name, boolean provider)
    {
        return write(dir.resolve(name + "-se.txt"), """
                APPLICATION_ROLE = %s
                PORTLIST = {
                  default = ISP1
                }
                Min_ReportingCycle = 8
                Max_ReportingCycle = 60
                """.formatted(provider ? "PROVIDER" : "USER"));
    }

    static Path providerProxy(Path dir, String name, int port)
    {
        int cs = LOCAL_ADDRESS.getAndAdd(2);
        return write(dir.resolve(name + "-proxy.txt"), """
                PROXY_ROLE = RESPONDER
                TRANSMIT_QUEUE_SIZE = 23
                CS_ADDRESS = LOCAL-%d
                DEFAULT_REPORTING_ADDRESS = LOCAL-%d
                LOCAL_ID = %s
                LOCAL_PASSWORD = %s
                %s%s
                LOCAL_LOGICAL_PORTS = {
                  PORT_NAME = %s
                  IP_ADDRESS = {
                    *:%d
                  }
                  TCP_XMIT_BUFFER_SIZE = 65536
                  TCP_RECV_BUFFER_SIZE = 65536
                }
                REMOTE_PEERS = {
                  ID = %s
                  AUTHENTICATION_MODE = ALL
                  PASSWORD = %s
                }
                """.formatted(cs, cs + 1, PROVIDER_ID, PROVIDER_PASSWORD, COMMON, SERVER_TYPES, PORT_NAME, port,
                              USER_ID, USER_PASSWORD));
    }

    static Path userProxy(Path dir, String name, int port, String ownPassword)
    {
        int cs = LOCAL_ADDRESS.getAndAdd(2);
        return write(dir.resolve(name + "-proxy.txt"), """
                PROXY_ROLE = INITIATOR
                TRANSMIT_QUEUE_SIZE = 10
                CS_ADDRESS = LOCAL-%d
                DEFAULT_REPORTING_ADDRESS = LOCAL-%d
                LOCAL_ID = %s
                LOCAL_PASSWORD = %s
                %s%s
                FOREIGN_LOGICAL_PORTS = {
                  PORT_NAME = %s
                  PORT_DEAD_FACTOR = 3
                  PORT_HEARTBEAT_TIMER = 60
                  IP_ADDRESS = {
                    127.0.0.1:%d
                  }
                }
                REMOTE_PEERS = {
                  ID = %s
                  AUTHENTICATION_MODE = ALL
                  PASSWORD = %s
                }
                """.formatted(cs, cs + 1, USER_ID, ownPassword, COMMON, SERVER_TYPES, PORT_NAME, port, PROVIDER_ID,
                              PROVIDER_PASSWORD));
    }

    private static Path write(Path file, String content)
    {
        try
        {
            Files.createDirectories(file.getParent());
            Files.writeString(file, content, StandardCharsets.US_ASCII);
            return file;
        }
        catch (IOException e)
        {
            throw new UncheckedIOException(e);
        }
    }
}
