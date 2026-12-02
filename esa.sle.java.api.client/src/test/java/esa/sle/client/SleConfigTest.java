package esa.sle.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

class SleConfigTest
{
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
        String proxy = ConfigFiles.userProxy(SleConfig.fromProperties(example()));
        assertTrue(proxy.contains("PROXY_ROLE = INITIATOR\n"), proxy);
        assertTrue(proxy.contains("LOCAL_ID = MCS\n"), proxy);
        assertTrue(proxy.contains("LOCAL_PASSWORD = 0011223344556677\n"), proxy);
        assertTrue(proxy.contains("  PORT_NAME = GS1_TC\n  PORT_DEAD_FACTOR = 5\n  PORT_HEARTBEAT_TIMER = 0\n"
                                  + "  IP_ADDRESS = {\n    gs1.example.org:5101\n  }\n"), proxy);
        assertTrue(proxy.contains("  ID = GS1\n  AUTHENTICATION_MODE = BIND\n  PASSWORD = 8899aabbccddeeff\n"), proxy);
    }

    @Test
    void valuesThatWouldBreakTheFileFormatAreRejected()
    {
        assertThrows(IllegalArgumentException.class, () -> ConfigFiles.userProxy(SleConfig.builder()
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
