package esa.sle.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SleConfigTest
{
    @TempDir
    Path dir;

    /** As the harness has it (procedures/database/DBProxyUser.txt), shortened. */
    private static final String USER_PROXY = """
            # PROXY Database
            ################
            PROXY_ROLE  		= INITIATOR
            AUTHENTICATION_DELAY 	= 600
            CS_ADDRESS 		= LOCAL-12980
            LOCAL_ID 		= tester1
            LOCAL_PASSWORD 		= 000102030405060708090a0b0c0d0e0f
            SERVER_TYPES ={
             	SRV_ID 	=  RAF
             	SRV_VERSION = {
                 		1
            		5
              	}
            }
            FOREIGN_LOGICAL_PORTS = {
            	PORT_NAME		= Itex_Port_1
            	PORT_DEAD_FACTOR	= 4
            	PORT_HEARTBEAT_TIMER	= 30
              	IP_ADDRESS = {
            		10.1.0.47:26711
            		10.1.0.170:26711
            	}
            	PORT_NAME		= Harness_Port_1
              	IP_ADDRESS = { 127.0.0.1:26711 }
            }
            REMOTE_PEERS = {
            	ID 			= HARNESS-PROVIDER
            	AUTHENTICATION_MODE	= ALL
            	PASSWORD		= ff23a67b0405060708090a0b0c0d0e0f
            	ID			= sonqho
            	AUTHENTICATION_MODE	= bind
            	PASSWORD		= ff23a67b5656 # six octets
            }
            """;

    private SleConfig read(String text) throws IOException
    {
        Path file = this.dir.resolve("proxy.txt");
        Files.writeString(file, text);
        return SleConfig.fromProxyFile(file);
    }

    @Test
    void userProxyFile() throws IOException
    {
        SleConfig config = read(USER_PROXY);
        assertEquals("tester1", config.localId());
        assertEquals(Secret.hex("000102030405060708090a0b0c0d0e0f"), config.localPassword());
        assertEquals(List.of(new Peer("HARNESS-PROVIDER", Secret.hex("ff23a67b0405060708090a0b0c0d0e0f"),
                                      Authentication.ALL),
                             new Peer("sonqho", Secret.hex("ff23a67b5656"), Authentication.BIND)),
                     config.peers());
        assertEquals(List.of(new ResponderPort("Itex_Port_1",
                                               List.of(new ResponderPort.Address("10.1.0.47", 26711),
                                                       new ResponderPort.Address("10.1.0.170", 26711)),
                                               Duration.ofSeconds(30), 4),
                             new ResponderPort("Harness_Port_1", "127.0.0.1", 26711)),
                     config.responderPorts());
    }

    @Test
    void providerProxyFile() throws IOException
    {
        SleConfig config = read("""
                PROXY_ROLE = RESPONDER
                LOCAL_ID = HARNESS-PROVIDER
                LOCAL_PASSWORD = ff23a67b0405060708090a0b0c0d0e0f
                LOCAL_LOGICAL_PORTS = {
                  PORT_NAME = Harness_Port_1
                  IP_ADDRESS = {
                    *:26711
                  }
                  TCP_XMIT_BUFFER_SIZE = 65536
                }
                FOREIGN_LOGICAL_PORTS = {
                  PORT_NAME = Not_Read
                  IP_ADDRESS = { other:1 }
                }
                REMOTE_PEERS = {
                  ID = tester1
                  AUTHENTICATION_MODE = NONE
                  PASSWORD = 000102030405060708090a0b0c0d0e0f
                }
                """);
        assertEquals(List.of(new ResponderPort("Harness_Port_1", "*", 26711)), config.responderPorts());
        assertEquals(Authentication.NONE, config.peer("tester1").orElseThrow().authentication());
    }

    @Test
    void whatTheClientWritesItReadsBack() throws IOException
    {
        SleConfig config = SleConfig.builder()
                .local("MCS", Secret.hex("0011223344556677"))
                .peer("GS1", Secret.hex("8899aabbccddeeff"), Authentication.BIND)
                .responderPort(new ResponderPort("GS1_TM", List.of(new ResponderPort.Address("gs1a", 5100),
                                                                   new ResponderPort.Address("::1", 5101)),
                                                 Duration.ZERO, 5))
                .build();
        assertEquals(config, read(ApiConfigText.userProxy(config)));
        SleConfig provider = read(ApiConfigText.providerProxy(config));
        assertEquals(config.peers(), provider.peers());
        assertEquals(config.responderPorts().getFirst().addresses(), provider.responderPorts().getFirst().addresses());
    }

    @Test
    void malformedProxyFilesAreRejected()
    {
        assertThrows(IllegalArgumentException.class, () -> read("LOCAL_ID = x\n"));
        assertThrows(IllegalArgumentException.class,
                     () -> read(USER_PROXY.replace("REMOTE_PEERS = {", "REMOTE_PEERS = ")));
        assertThrows(IllegalArgumentException.class, () -> read(USER_PROXY + "}\n"));
        assertThrows(IllegalArgumentException.class, () -> read(USER_PROXY.replace("10.1.0.47:26711", "10.1.0.47")));
    }

    @Test
    void severalAddressesFromProperties()
    {
        Map<String, String> p = example();
        p.remove("sle.responder-port.GS1_TM.host");
        p.remove("sle.responder-port.GS1_TM.port");
        p.put("sle.responder-port.GS1_TM.addresses", "gs1a.example.org:5100, gs1b.example.org:5100");
        assertEquals(List.of(new ResponderPort.Address("gs1a.example.org", 5100),
                             new ResponderPort.Address("gs1b.example.org", 5100)),
                     SleConfig.fromProperties(p).responderPort("GS1_TM").orElseThrow().addresses());
        p.put("sle.responder-port.GS1_TM.host", "x");
        assertThrows(IllegalArgumentException.class, () -> SleConfig.fromProperties(p));
    }
    private static Map<String, String> example()
    {
        Map<String, String> p = new HashMap<>();
        p.put("sle.local.id", "MCS");
        p.put("sle.local.password", "0011223344556677");
        p.put("sle.peer.GS1.password", "8899aabbccddeeff");
        p.put("sle.peer.GS1.authentication", "bind");
        p.put("sle.peer.GS.2.password", "010203040506");
        p.put("sle.peer.GS.2.authentication", "NONE");
        p.put("sle.responder-port.GS1_TM.host", "gs1.example.org");
        p.put("sle.responder-port.GS1_TM.port", "5100");
        p.put("sle.responder-port.GS1_TC.host", "gs1.example.org");
        p.put("sle.responder-port.GS1_TC.port", "5101");
        p.put("sle.responder-port.GS1_TC.heartbeat", "0");
        p.put("sle.responder-port.GS1_TC.dead-factor", "5");
        p.put("other.key", "ignored");
        return p;
    }

    @Test
    void fromProperties()
    {
        SleConfig config = SleConfig.fromProperties(example());
        assertEquals("MCS", config.localId());
        assertEquals(Secret.hex("0011223344556677"), config.localPassword());
        assertEquals(new Peer("GS1", Secret.hex("8899aabbccddeeff"), Authentication.BIND), config.peer("GS1").orElseThrow());
        // names may contain dots: the attribute is the last segment
        assertEquals(Authentication.NONE, config.peer("GS.2").orElseThrow().authentication());
        assertEquals(new ResponderPort("GS1_TM", "gs1.example.org", 5100), config.responderPort("GS1_TM").orElseThrow());
        assertEquals(new ResponderPort("GS1_TC", "gs1.example.org", 5101, Duration.ZERO, 5),
                     config.responderPort("GS1_TC").orElseThrow());
    }

    @Test
    void anotherPrefix()
    {
        Map<String, String> p = new HashMap<>();
        example().forEach((k, v) -> p.put(k.replace("sle.", "ground."), v));
        assertEquals("MCS", SleConfig.fromProperties(p, "ground.").localId());
    }

    @Test
    void unknownKeysUnderThePrefixAreErrors()
    {
        Map<String, String> p = example();
        p.put("sle.peer.GS1.pasword", "00");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> SleConfig.fromProperties(p));
        assertTrue(e.getMessage().contains("sle.peer.GS1.pasword"), e.getMessage());

        Map<String, String> q = example();
        q.put("sle.lokal.id", "x");
        assertThrows(IllegalArgumentException.class, () -> SleConfig.fromProperties(q));
    }

    @Test
    void missingValuesAreNamed()
    {
        Map<String, String> p = example();
        p.remove("sle.responder-port.GS1_TM.port");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> SleConfig.fromProperties(p));
        assertEquals("sle.responder-port.GS1_TM.port is required", e.getMessage());

        Map<String, String> q = example();
        q.remove("sle.local.password");
        assertThrows(IllegalArgumentException.class, () -> SleConfig.fromProperties(q));
    }

    @Test
    void passwordsDoNotShow()
    {
        Secret secret = Secret.hex("0011223344556677");
        assertFalse(secret.toString().contains("0011"), secret.toString());
        SleConfig config = SleConfig.fromProperties(example());
        assertFalse(config.toString().contains("0011223344556677"), config.toString());
        assertFalse(config.toString().contains("8899aabbccddeeff"), config.toString());
    }

    @Test
    void renderedProxyFile()
    {
        String proxy = ApiConfigText.userProxy(SleConfig.fromProperties(example()));
        assertTrue(proxy.contains("PROXY_ROLE = INITIATOR\n"), proxy);
        assertTrue(proxy.contains("LOCAL_ID = MCS\n"), proxy);
        assertTrue(proxy.contains("LOCAL_PASSWORD = 0011223344556677\n"), proxy);
        assertTrue(proxy.contains("""
                  PORT_NAME = GS1_TC
                  PORT_DEAD_FACTOR = 5
                  PORT_HEARTBEAT_TIMER = 0
                  IP_ADDRESS = {
                    gs1.example.org:5101
                  }
                """), proxy);
        assertTrue(proxy.contains("  ID = GS1\n  AUTHENTICATION_MODE = BIND\n  PASSWORD = 8899aabbccddeeff\n"), proxy);
    }

    @Test
    void valuesThatWouldBreakTheFileFormatAreRejected()
    {
        assertThrows(IllegalArgumentException.class, () -> ApiConfigText.userProxy(SleConfig.builder()
                .local("MCS}X", Secret.hex("000000000000"))
                .peer("GS1", Secret.hex("010101010101"), Authentication.NONE)
                .responderPort("P", "h", 1)
                .build()));
    }

    @Test
    void identifiersAndPasswordsHaveTheLengthsOfTheApi()
    {
        Secret secret = Secret.hex("000102030405");
        assertThrows(IllegalArgumentException.class, () -> Secret.hex("0001020304"));
        assertThrows(IllegalArgumentException.class, () -> Secret.of(new byte[17]));
        assertThrows(IllegalArgumentException.class, () -> new Peer("GS", secret, Authentication.NONE));
        assertThrows(IllegalArgumentException.class, () -> SleConfig.builder()
                .local("A-VERY-LONG-USER-ID", secret)
                .peer("GS1", secret, Authentication.NONE)
                .responderPort("P", "h", 1)
                .build());
    }
}
