package esa.sle.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;

class InstanceConfigTest
{
    private static final String SII = "sagr=3.spack=facility-PASS1.rsl-fg=1.raf=onlt1";

    private static SleConfig one()
    {
        return SleConfig.builder()
                .local("MCS", Secret.hex("000000000000"))
                .peer("GS1", Secret.hex("010101010101"), Authentication.BIND)
                .responderPort("GS1_TM", "gs1", 5100)
                .build();
    }

    private static SleConfig two()
    {
        return SleConfig.builder()
                .local("MCS", Secret.hex("000000000000"))
                .peer("GS1", Secret.hex("010101010101"), Authentication.BIND)
                .peer("GS2", Secret.hex("020202020202"), Authentication.BIND)
                .responderPort("GS1_TM", "gs1", 5100)
                .responderPort("GS2_TM", "gs2", 5100)
                .build();
    }

    @Test
    void defaultsToTheOnlyPeerAndPort()
    {
        InstanceConfig c = InstanceConfig.of(SII).resolvedIn(one());
        assertEquals("GS1", c.peer());
        assertEquals("GS1_TM", c.responderPort());
        assertEquals(5, c.version());
        assertEquals(Duration.ofSeconds(30), c.returnTimeout());
        assertTrue(c.provisionStart().isBefore(Instant.now()));
        assertTrue(c.provisionStop().isAfter(Instant.now().plus(Duration.ofDays(364))));
    }

    @Test
    void severalPeersMustBeNamed()
    {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                                                  () -> InstanceConfig.of(SII).resolvedIn(two()));
        assertTrue(e.getMessage().contains("name the peer"), e.getMessage());
        InstanceConfig c = InstanceConfig.builder(SII).peer("GS2").responderPort("GS2_TM").build().resolvedIn(two());
        assertEquals("GS2", c.peer());
        assertEquals("GS2_TM", c.responderPort());
    }

    @Test
    void unknownNamesAreRejected()
    {
        assertThrows(IllegalArgumentException.class,
                     () -> InstanceConfig.builder(SII).peer("GS9").build().resolvedIn(one()));
        assertThrows(IllegalArgumentException.class,
                     () -> InstanceConfig.builder(SII).responderPort("NOPE").build().resolvedIn(one()));
    }

    /** P8.1: version 6 (USLP) for RAF, RCF, ROCF and CLTU; FSP stays at 5, ROCF and FSP have no 3. */
    @Test
    void versionsPerService()
    {
        assertEquals(6, InstanceConfig.builder(SII).version(6).build().version());
        for (SLE_ApplicationIdentifier service : List.of(SLE_ApplicationIdentifier.sleAI_rtnAllFrames,
                                                         SLE_ApplicationIdentifier.sleAI_rtnChFrames,
                                                         SLE_ApplicationIdentifier.sleAI_rtnChOcf,
                                                         SLE_ApplicationIdentifier.sleAI_fwdCltu))
        {
            InstanceConfig.checkVersion(service, 6);
        }
        IllegalArgumentException fsp = assertThrows(IllegalArgumentException.class,
                () -> InstanceConfig.checkVersion(SLE_ApplicationIdentifier.sleAI_fwdTcSpacePkt, 6));
        assertEquals("FSP has no version 6", fsp.getMessage());
        assertThrows(IllegalArgumentException.class,
                     () -> InstanceConfig.checkVersion(SLE_ApplicationIdentifier.sleAI_rtnChOcf, 3));
        InstanceConfig.checkVersion(SLE_ApplicationIdentifier.sleAI_fwdTcSpacePkt, 5);
    }

    @Test
    void invalidValues()
    {
        assertThrows(IllegalArgumentException.class, () -> InstanceConfig.builder(SII).version(0).build());
        assertThrows(IllegalArgumentException.class, () -> InstanceConfig.builder(SII).version(7).build());
        assertThrows(IllegalArgumentException.class, () -> InstanceConfig.builder(SII).returnTimeout(Duration.ZERO).build());
        Instant now = Instant.now();
        assertThrows(IllegalArgumentException.class,
                     () -> InstanceConfig.builder(SII).provisionPeriod(now, now.minusSeconds(1)).build());
    }
}
