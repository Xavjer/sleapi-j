package esa.sle.sicf.si.parser.file;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import ccsds.sle.api.isrv.icltu.types.CLTU_GvcId;
import esa.sle.sicf.si.descriptors.CltuSIDescriptor;
import esa.sle.sicf.si.descriptors.RafSIDescriptor;
import esa.sle.sicf.si.descriptors.SIDescriptor;

class ParserTest
{
    @TempDir
    Path dir;

    /** P3.3: a missing service instance file is reported, not a NullPointerException. */
    @Test
    void aMissingFileLeavesTheContainerEmpty()
    {
        Parser parser = new Parser(this.dir.resolve("missing.si").toString());
        assertDoesNotThrow(parser::parseFile);
    }

    /**
     * F39: the CLCW channel (key "clcw-global-VCID"), a blank line in a group and a key without a
     * processor each ended the parse in a NullPointerException.
     */
    @Test
    void theClcwChannelABlankLineAndAnUnknownKeyAreRead() throws IOException
    {
        Path file = this.dir.resolve("PASS42.si");
        Files.writeString(file, """
                BEGIN_OBJECT = SLE-SI-CONFIGURATION;
                     DESCRIPTION = "pass 42";
                     VERSION = 1;
                     BEGIN_GROUP = F-CLTU-TS-P$1;
                          service-instance-id = "sagr=7.spack=PASS42.fsl-fg=1.cltu=cltu1";
                          initiator-id = "MCS_USER";
                          responder-id = "STATION";

                          maximum-cltu-length = 306;
                          clcw-global-VCID = "(42,0,7)";
                          minimum-reporting-cycle = 2;
                     END_GROUP = F-CLTU-TS-P$1;
                     BEGIN_GROUP = R-AF-TS-P$1;
                          service-instance-id = "sagr=7.spack=PASS42.rsl-fg=1.raf=onlt1";
                          transfer-buffer-size = 240;
                     END_GROUP = R-AF-TS-P$1;
                END_OBJECT = SLE-SI-CONFIGURATION;
                """);
        Parser parser = new Parser(file.toString());
        parser.parseFile();

        List<SIDescriptor> instances = parser.getServInstanceContainer().getSIDescriptionList();
        assertEquals(2, instances.size());
        CltuSIDescriptor cltu = assertInstanceOf(CltuSIDescriptor.class, instances.get(0));
        assertEquals("STATION", cltu.getResponderId());
        assertEquals(306, cltu.getMaximumClduLength());
        CLTU_GvcId clcw = cltu.getClcwGlobalVCID().getCltuGvcId();
        assertEquals(List.of(42, 0, 7), List.of(clcw.getScid(), clcw.getVersion(), clcw.getVcid()));
        RafSIDescriptor raf = assertInstanceOf(RafSIDescriptor.class, instances.get(1));
        assertEquals("sagr=7.spack=PASS42.rsl-fg=1.raf=onlt1", raf.getServiceInstanceId().getAsciiForm());
    }
}
