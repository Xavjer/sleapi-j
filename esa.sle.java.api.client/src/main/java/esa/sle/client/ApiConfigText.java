package esa.sle.client;

import java.util.concurrent.atomic.AtomicInteger;

import esa.sle.impl.ifs.gen.EE_ConfigSource;

/**
 * The service element and proxy configuration of the API for a {@link SleConfig}, in the API's
 * text format. The API reads them from memory (P4.2 step B): no file is written.
 *
 * @param serviceElementConfig the service element configuration
 * @param proxyConfig the proxy configuration
 */
record ApiConfigText(String serviceElementConfig, String proxyConfig)
{
    /** The proxy needs addresses for its in-process communication server, unique within the JVM. */
    private static final AtomicInteger LOCAL_ADDRESS = new AtomicInteger(23000);

    private static final String SERVER_TYPES = """
            SERVER_TYPES = {
              SRV_ID = RAF
              SRV_VERSION = {
                1
                2
                3
                4
                5
                6
              }
              SRV_ID = RCF
              SRV_VERSION = {
                1
                2
                3
                4
                5
                6
              }
              SRV_ID = ROCF
              SRV_VERSION = {
                1
                2
                4
                5
                6
              }
              SRV_ID = CLTU
              SRV_VERSION = {
                1
                2
                3
                4
                5
                6
              }
              SRV_ID = FSP
              SRV_VERSION = {
                1
                2
                4
                5
              }
            }
            """;

    static ApiConfigText user(SleConfig config)
    {
        return new ApiConfigText(serviceElement(), userProxy(config));
    }

    static ApiConfigText provider(SleConfig config)
    {
        return new ApiConfigText(serviceElement().replace("APPLICATION_ROLE = USER", "APPLICATION_ROLE = PROVIDER"),
                                 providerProxy(config));
    }

    /** The service element configuration for the API, named after the instance in messages. */
    EE_ConfigSource serviceElementSource(String instance)
    {
        return EE_ConfigSource.text(instance + " service element configuration", this.serviceElementConfig);
    }

    /** The proxy configuration for the API, named after the instance in messages. */
    EE_ConfigSource proxySource(String instance)
    {
        return EE_ConfigSource.text(instance + " proxy configuration", this.proxyConfig);
    }

    /**
     * The responder side: the responder ports of the configuration are the ports this application
     * listens on; host {@code *} listens on every interface.
     */
    static String providerProxy(SleConfig config)
    {
        int cs = LOCAL_ADDRESS.getAndAdd(2);
        StringBuilder b = new StringBuilder();
        b.append("PROXY_ROLE = RESPONDER\n");
        b.append("AUTHENTICATION_DELAY = 600\n");
        b.append("TRANSMIT_QUEUE_SIZE = 20\n");
        b.append("CS_ADDRESS = LOCAL-").append(cs).append('\n');
        b.append("DEFAULT_REPORTING_ADDRESS = LOCAL-").append(cs + 1).append('\n');
        b.append("LOCAL_ID = ").append(token(config.localId())).append('\n');
        b.append("LOCAL_PASSWORD = ").append(config.localPassword().toHex()).append('\n');
        b.append("STARTUP_TIMER = 180\n");
        b.append("NON_USEHEARTBEAT = TRUE\n");
        b.append("MIN_HEARTBEAT = 1\n");
        b.append("MAX_HEARTBEAT = 6000\n");
        b.append("MIN_DEADFACTOR = 2\n");
        b.append("MAX_DEADFACTOR = 10\n");
        b.append("MAX_TRACE_LENGTH = 200\n");
        b.append(SERVER_TYPES);
        b.append("LOCAL_LOGICAL_PORTS = {\n");
        for (ResponderPort port : config.responderPorts())
        {
            b.append("  PORT_NAME = ").append(token(port.name())).append('\n');
            b.append("  IP_ADDRESS = {\n");
            for (ResponderPort.Address address : port.addresses())
            {
                b.append("    ").append(token(address.host())).append(':').append(address.port()).append('\n');
            }
            b.append("  }\n");
            b.append("  TCP_XMIT_BUFFER_SIZE = 65536\n");
            b.append("  TCP_RECV_BUFFER_SIZE = 65536\n");
        }
        b.append("}\n");
        b.append("REMOTE_PEERS = {\n");
        for (Peer peer : config.peers())
        {
            b.append("  ID = ").append(token(peer.id())).append('\n');
            b.append("  AUTHENTICATION_MODE = ").append(peer.authentication().name()).append('\n');
            b.append("  PASSWORD = ").append(peer.password().toHex()).append('\n');
        }
        b.append("}\n");
        return b.toString();
    }

    static String serviceElement()
    {
        return """
                APPLICATION_ROLE = USER
                PORTLIST = {
                  default = ISP1
                }
                Min_ReportingCycle = 2
                Max_ReportingCycle = 600
                """;
    }

    static String userProxy(SleConfig config)
    {
        int cs = LOCAL_ADDRESS.getAndAdd(2);
        StringBuilder b = new StringBuilder();
        b.append("PROXY_ROLE = INITIATOR\n");
        b.append("AUTHENTICATION_DELAY = 600\n");
        b.append("TRANSMIT_QUEUE_SIZE = 10\n");
        b.append("CS_ADDRESS = LOCAL-").append(cs).append('\n');
        b.append("DEFAULT_REPORTING_ADDRESS = LOCAL-").append(cs + 1).append('\n');
        b.append("LOCAL_ID = ").append(token(config.localId())).append('\n');
        b.append("LOCAL_PASSWORD = ").append(config.localPassword().toHex()).append('\n');
        b.append("STARTUP_TIMER = 180\n");
        b.append("NON_USEHEARTBEAT = TRUE\n");
        b.append("MIN_HEARTBEAT = 1\n");
        b.append("MAX_HEARTBEAT = 6000\n");
        b.append("MIN_DEADFACTOR = 2\n");
        b.append("MAX_DEADFACTOR = 10\n");
        b.append("MAX_TRACE_LENGTH = 200\n");
        b.append(SERVER_TYPES);
        b.append("FOREIGN_LOGICAL_PORTS = {\n");
        for (ResponderPort port : config.responderPorts())
        {
            b.append("  PORT_NAME = ").append(token(port.name())).append('\n');
            b.append("  PORT_DEAD_FACTOR = ").append(port.deadFactor()).append('\n');
            b.append("  PORT_HEARTBEAT_TIMER = ").append(port.heartbeat().toSeconds()).append('\n');
            b.append("  IP_ADDRESS = {\n");
            for (ResponderPort.Address address : port.addresses())
            {
                b.append("    ").append(token(address.host())).append(':').append(address.port()).append('\n');
            }
            b.append("  }\n");
        }
        b.append("}\n");
        b.append("REMOTE_PEERS = {\n");
        for (Peer peer : config.peers())
        {
            b.append("  ID = ").append(token(peer.id())).append('\n');
            b.append("  AUTHENTICATION_MODE = ").append(peer.authentication().name()).append('\n');
            b.append("  PASSWORD = ").append(peer.password().toHex()).append('\n');
        }
        b.append("}\n");
        return b.toString();
    }

    /** Values become tokens of the text format: no blanks, braces, comments or assignments. */
    private static String token(String value)
    {
        if (value.isEmpty() || !value.chars().allMatch(c -> c > ' ' && c < 127 && "{}=#".indexOf(c) < 0))
        {
            throw new IllegalArgumentException("not usable in the API configuration: '" + value + "'");
        }
        return value;
    }
}
