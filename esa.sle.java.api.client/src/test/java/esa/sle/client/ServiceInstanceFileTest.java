package esa.sle.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * P4.2: the loader for service instance configuration files. The file below has the layout and
 * the keys of a SICF that ships with a ground station simulator (identifiers and values are made
 * up), including its unmatched END_GROUP of the last group.
 */
class ServiceInstanceFileTest
{
    static final String SICF = """
            BEGIN_OBJECT = SLE-SI-CONFIGURATION;
                 DESCRIPTION = "SLE Service Instance Configuration file ";
                 REQUESTER_NAME = "Ops";
                 CREATION_DATE = 2026-336T08:15;
                 VERSION = 1;

                 BEGIN_GROUP = F-CLTU-TS-P$1;
                      service-instance-id = "sagr=7.spack=PASS42.fsl-fg=1.cltu=cltu1";
                      service-instance-start-time = VOID;
                      service-instance-stop-time = VOID;
                      initiator-id = "MCS_USER";
                      responder-id = "STATION";
                      responder-port-id = "PORT_TC1";
                      return-timeout-period = 120;
                      maximum-cltu-length = 306;
                      minimum-cltu-delay = 20000;
                      maximum-cltu-delay = 6000000;
                      bit-lock-required = FALSE;
                      rf-available-required = TRUE;
                      protocol-abort-clear-enabled = TRUE;
                      modulation-frequency = 80000;
                      modulation-index = 900;
                      plop-in-effect = 1;
                      subcarrier-to-bit-rate-ratio = 4;
                      notification-mode = deferred;
                 END_GROUP = F-CLTU-TS-P$1;

                 BEGIN_GROUP = R-AF-TS-P$1;
                      service-instance-id = "sagr=7.spack=PASS42.rsl-fg=1.raf=onlt1";
                      service-instance-start-time = 2026-12-03T10:00:00.000;
                      service-instance-stop-time = 2026-337T22:30:00Z;
                      initiator-id = "MCS_USER";
                      responder-id = "STATION";
                      responder-port-id = "PORT_TM1";
                      return-timeout-period = 120;
                      delivery-mode = TIMELY_ONLINE;
                      initiator = USER;
                      permitted-frame-quality = "allFrames.goodFramesOnly";
                      latency-limit = 1;
                      transfer-buffer-size = 240;
                 END_GROUP = R-AF-TS-P$1;

                 BEGIN_GROUP = R-CF-TS-P$1;
                      service-instance-id = "sagr=7.spack=PASS42.rsl-fg=1.rcf=onlc1";
                      service-instance-start-time = VOID;
                      service-instance-stop-time = VOID;
                      initiator-id = "MCS_USER";
                      responder-id = "STATION";
                      responder-port-id = "PORT_TM1";
                      return-timeout-period = 60;
                      delivery-mode = COMPLETE_ONLINE;
                      initiator = USER;
                      permitted-vcids = "(42,0,7).(42,0,0).(42,0,*)";
                      latency-limit = 3;
                      transfer-buffer-size = 50;
                 END_GROUP = R-CF-TS-P$1;

                 BEGIN_GROUP = R-OCF-TS-P$1;
                      service-instance-id = "sagr=7.spack=PASS42.rsl-fg=1.rocf=onlt1";
                      service-instance-start-time = VOID;
                      service-instance-stop-time = VOID;
                      initiator-id = "MCS_USER";
                      responder-id = "STATION";
                      responder-port-id = "PORT_TM1";
                      return-timeout-period = 120;
                      delivery-mode = TIMELY_ONLINE;
                      initiator = USER;
                      permitted-vcids = "(42,0,0).(42,0,1)";
                      permitted-tcvcids = "0.2.63";
                      permitted-control-word-types = "all.clcw.notClcw";
                      permitted-update-modes = "continuous.changeBased";
                      latency-limit = 3;
                      transfer-buffer-size = 50;
                 END_GROUP = R-OCF-TS-P;

            END_OBJECT = SLE-SI-CONFIGURATION;
            """;

    @TempDir
    Path dir;

    @Test
    void theHeaderIsRead() throws IOException
    {
        Path file = this.dir.resolve("SICF_PASS42.DSN");
        Files.writeString(file, SICF);
        ServiceInstanceFile sicf = ServiceInstanceFile.read(file);

        assertEquals("SLE Service Instance Configuration file ", sicf.description());
        assertEquals("Ops", sicf.requesterName());
        assertEquals(Optional.of(Instant.parse("2026-12-02T08:15:00Z")), sicf.creationDate());
        assertEquals(1, sicf.fileVersion());
        assertEquals(List.of("F-CLTU-TS-P$1", "R-AF-TS-P$1", "R-CF-TS-P$1", "R-OCF-TS-P$1"),
                     sicf.instances().stream().map(i -> i.common().group()).toList());
    }

    @Test
    void aCltuGroupGivesTheProviderSettings()
    {
        ServiceInstanceFile.Cltu cltu = ServiceInstanceFile.parse("sicf", SICF)
                .instance("sagr=7.spack=PASS42.fsl-fg=1.cltu=cltu1", ServiceInstanceFile.Cltu.class);

        CltuProviderSettings s = cltu.settings();
        assertEquals(306, s.maximumCltuLength());
        assertEquals(Duration.ofMillis(20), s.minimumDelayTime());
        assertEquals(false, s.bitLockRequired());
        assertEquals(true, s.rfAvailableRequired());
        assertEquals(CltuParameter.ProtocolAbortMode.ABORT, s.protocolAbortMode());
        assertEquals(80000, s.modulationFrequency());
        assertEquals(900, s.modulationIndex());
        // as ESA's SI file parser reads it, and as the CCSDS enumeration numbers it
        assertEquals(CltuParameter.Plop.PLOP_2, s.plop());
        assertEquals(4, s.subcarrierToBitRateRatio());
        assertEquals(CltuParameter.NotificationMode.DEFERRED, s.notificationMode());
        assertEquals(Optional.empty(), s.clcwChannel());
        // no setting of the API for it, but the value is there
        assertEquals("6000000", cltu.common().values().get("maximum-cltu-delay"));
    }

    @Test
    void aRafGroupGivesItsDeliveryAndPeriod()
    {
        ServiceInstanceFile.Raf raf = ServiceInstanceFile.parse("sicf", SICF)
                .instance("sagr=7.spack=PASS42.rsl-fg=1.raf=onlt1", ServiceInstanceFile.Raf.class);

        assertEquals(DeliveryMode.TIMELY_ONLINE, raf.settings().deliveryMode());
        assertEquals(Duration.ofSeconds(1), raf.settings().latencyLimit());
        assertEquals(240, raf.settings().transferBufferSize());
        assertEquals(EnumSet.of(RafStart.RequestedQuality.ALL_FRAMES, RafStart.RequestedQuality.GOOD_FRAMES_ONLY),
                     raf.permittedQualities());
        assertEquals(Optional.of(Instant.parse("2026-12-03T10:00:00Z")), raf.common().provisionStart());
        assertEquals(Optional.of(Instant.parse("2026-12-03T22:30:00Z")), raf.common().provisionStop());
        assertEquals(Duration.ofMinutes(2), raf.common().returnTimeout());
    }

    @Test
    void rcfAndRocfGroupsGiveTheirChannels()
    {
        ServiceInstanceFile sicf = ServiceInstanceFile.parse("sicf", SICF);
        ServiceInstanceFile.Rcf rcf = sicf.instance("sagr=7.spack=PASS42.rsl-fg=1.rcf=onlc1",
                                                    ServiceInstanceFile.Rcf.class);
        assertEquals(DeliveryMode.COMPLETE_ONLINE, rcf.settings().deliveryMode());
        assertEquals(Set.of(Gvcid.virtualChannel(42, 0, 7), Gvcid.virtualChannel(42, 0, 0),
                            Gvcid.masterChannel(42, 0)),
                     rcf.permittedChannels());

        ServiceInstanceFile.Rocf rocf = sicf.instance("sagr=7.spack=PASS42.rsl-fg=1.rocf=onlt1",
                                                      ServiceInstanceFile.Rocf.class);
        assertEquals(Set.of(Gvcid.virtualChannel(42, 0, 0), Gvcid.virtualChannel(42, 0, 1)), rocf.permissions().gvcids());
        assertEquals(Set.of(0, 2, 63), rocf.permissions().tcVirtualChannels());
        assertEquals(EnumSet.allOf(RocfStart.ControlWords.class), rocf.permissions().controlWords());
        assertEquals(EnumSet.allOf(RocfStart.UpdateMode.class), rocf.permissions().updateModes());
        // the END_GROUP without its $1 closes the group all the same
        assertEquals("R-OCF-TS-P$1", rocf.common().group());
    }

    @Test
    void providerAndUserSeeTheOtherSideAsPeer()
    {
        ServiceInstanceFile.ServiceInstance raf = ServiceInstanceFile.parse("sicf", SICF)
                .instance("sagr=7.spack=PASS42.rsl-fg=1.raf=onlt1");

        InstanceConfig provider = raf.forProvider();
        assertEquals("MCS_USER", provider.peer());
        assertEquals("PORT_TM1", provider.responderPort());
        assertEquals(Instant.parse("2026-12-03T10:00:00Z"), provider.provisionStart());

        InstanceConfig user = raf.forUser();
        assertEquals("STATION", user.peer());
        assertEquals("PORT_TM1", user.responderPort());
        assertEquals(Duration.ofMinutes(2), user.returnTimeout());
        assertEquals(5, user.version());
    }

    @Test
    void anInstanceOfAnotherServiceIsNotTaken()
    {
        ServiceInstanceFile sicf = ServiceInstanceFile.parse("sicf", SICF);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                                                  () -> sicf.instance("sagr=7.spack=PASS42.rsl-fg=1.raf=onlt1",
                                                                      ServiceInstanceFile.Cltu.class));
        assertEquals("sagr=7.spack=PASS42.rsl-fg=1.raf=onlt1 is RAF, not CLTU", e.getMessage());
        assertThrows(IllegalArgumentException.class, () -> sicf.instance("sagr=1.spack=x.rsl-fg=1.raf=onlt9"));
    }

    /** Every error names the line, so a wrong file can be fixed without guessing. */
    @Test
    void errorsNameTheLine()
    {
        assertError("sicf:15: maximum-cltu-length: 'many': not a number",
                    SICF.replace("maximum-cltu-length = 306;", "maximum-cltu-length = many;"));
        assertError("sicf:23: plop-in-effect: '2': 0 (PLOP-1) or 1 (PLOP-2)",
                    SICF.replace("plop-in-effect = 1;", "plop-in-effect = 2;"));
        assertError("sicf:19: rf-available-required: 'yes': TRUE or FALSE",
                    SICF.replace("rf-available-required = TRUE;", "rf-available-required = yes;"));
        assertError("sicf:38: permitted-frame-quality: 'allFrames.someFrames': allFrames, erredFramesOnly or "
                    + "goodFramesOnly: someFrames",
                    SICF.replace("\"allFrames.goodFramesOnly\"", "\"allFrames.someFrames\""));
        assertError("sicf:53: permitted-vcids: expected (spacecraft,version,channel).(...), channel a number or *",
                    SICF.replace("\"(42,0,7).(42,0,0).(42,0,*)\"", "\"(42,0,7),(42,0,0)\""));
        assertError("sicf:53: permitted-vcids: (4200,0,7): spacecraft id 4200",
                    SICF.replace("(42,0,7).(42,0,0)", "(4200,0,7).(42,0,0)"));
        assertError("sicf:31: service-instance-stop-time: '2026-13-01T00:00': Invalid value for MonthOfYear "
                    + "(valid values 1 - 12): 13",
                    SICF.replace("2026-337T22:30:00Z", "2026-13-01T00:00"));
        assertError("sicf:37: initiator: the provider binding (PROVIDER) is not supported",
                    SICF.replaceFirst("initiator = USER;", "initiator = PROVIDER;"));
        assertError("sicf:15: return-timeout-period again (line 14)",
                    SICF.replaceFirst("return-timeout-period = 120;", "return-timeout-period = 120;\n"
                                                                    + "return-timeout-period = 60;"));
        assertError("sicf:7: the group F-CLTU-TS-P$1 has no responder-port-id",
                    SICF.replaceFirst("responder-port-id = \"PORT_TC1\";", ""));
        assertError("sicf:7: no service known by the group name F-XX-TS-P$1",
                    SICF.replace("BEGIN_GROUP = F-CLTU-TS-P$1;", "BEGIN_GROUP = F-XX-TS-P$1;"));
        assertError("sicf:28: BEGIN_GROUP inside the group F-CLTU-TS-P$1 of line 7",
                    SICF.replace("END_GROUP = F-CLTU-TS-P$1;", ""));
        assertError("sicf:20: expected key = value;", SICF.replace("protocol-abort-clear-enabled = TRUE;",
                                                                   "protocol-abort-clear-enabled TRUE;"));
        assertError("sicf:1: expected BEGIN_OBJECT = SLE-SI-CONFIGURATION", "VERSION = 1;\n");
        assertError("sicf:5: VERSION 'one': not a number", SICF.replace("VERSION = 1;", "VERSION = one;"));
        assertError("sicf: no BEGIN_OBJECT ... END_OBJECT",
                    SICF.replace("END_OBJECT = SLE-SI-CONFIGURATION;", ""));
        assertError("sicf:77: text after END_OBJECT", SICF + "VERSION = 2;\n");
    }

    /** P8.1: version 6 groups name USLP channels (frame version 12, 16-bit spacecraft ID). */
    @Test
    void aVersionSixGroupNamesUslpChannels()
    {
        ServiceInstanceFile.Rcf rcf = ServiceInstanceFile.parse("sicf", SICF
                .replace("permitted-vcids = \"(42,0,7).(42,0,0).(42,0,*)\";",
                         "permitted-vcids = \"(40000,12,1).(40000,12,*).(42,0,0)\";\nservice-version-number = 6;"))
                .instance("sagr=7.spack=PASS42.rsl-fg=1.rcf=onlc1", ServiceInstanceFile.Rcf.class);
        assertEquals(6, rcf.forUser().version());
        assertEquals(Set.of(Gvcid.uslpVirtualChannel(40000, 1), Gvcid.uslpMasterChannel(40000),
                            Gvcid.virtualChannel(42, 0, 0)),
                     rcf.permittedChannels());
        assertError("sicf:53: permitted-vcids: (40000,0,1): spacecraft id 40000",
                    SICF.replace("(42,0,7).(42,0,0)", "(40000,0,1).(42,0,0)"));
    }

    @Test
    void fspHasNoVersionSix()
    {
        String fsp = """
                BEGIN_OBJECT = SLE-SI-CONFIGURATION;
                BEGIN_GROUP = F-SP-TS-P$1;
                service-instance-id = "sagr=7.spack=PASS42.fsl-fg=1.fsp=fsp1";
                initiator-id = "MCS_USER";
                responder-id = "STATION";
                responder-port-id = "PORT_TC1";
                service-version-number = 6;
                END_GROUP = F-SP-TS-P$1;
                END_OBJECT = SLE-SI-CONFIGURATION;
                """;
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                                                  () -> ServiceInstanceFile.parse("fsp", fsp));
        assertTrue(e.getMessage().startsWith("fsp:7: service-version-number"), e.getMessage());
    }

    @Test
    void anFspGroupGivesItsCommonValues()
    {
        String fsp = """
                BEGIN_OBJECT = SLE-SI-CONFIGURATION;
                BEGIN_GROUP = F-SP-TS-P$1;
                service-instance-id = "sagr=7.spack=PASS42.fsl-fg=1.fsp=fsp1";
                initiator-id = "MCS_USER";
                responder-id = "STATION";
                responder-port-id = "PORT_TC1";
                permitted-apids = "100.101";
                END_GROUP = F-SP-TS-P$1;
                END_OBJECT = SLE-SI-CONFIGURATION;
                """;
        ServiceInstanceFile.ServiceInstance i = ServiceInstanceFile.parse("fsp", fsp)
                .instance("sagr=7.spack=PASS42.fsl-fg=1.fsp=fsp1");
        ServiceInstanceFile.Fsp f = assertInstanceOf(ServiceInstanceFile.Fsp.class, i);
        assertEquals("100.101", f.common().values().get("permitted-apids"));
        assertEquals(Duration.ofSeconds(30), f.common().returnTimeout());
        assertTrue(f.common().provisionStart().isEmpty());
    }

    private static void assertError(String message, String text)
    {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                                                  () -> ServiceInstanceFile.parse("sicf", text));
        assertEquals(message, e.getMessage());
    }
}
