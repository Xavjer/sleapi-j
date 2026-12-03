package esa.sle.verification.golden;

import java.util.List;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import esa.sle.verification.support.GoldenFile;

/**
 * Roadmap P0.4: what goes over the wire, and what the peer understands, must not change.
 * <p>
 * One transcript per service and SLE version (1 to 6). Versions a service does not support are
 * kept as well: the rejection is behaviour too.
 */
class PduGoldenTest
{
    private record Service(String name, SLE_ApplicationIdentifier id, Consumer<Conversation> script)
    {
    }

    private static final List<Service> SERVICES = List.of(
            new Service("raf", SLE_ApplicationIdentifier.sleAI_rtnAllFrames, RafScript::run),
            new Service("rcf", SLE_ApplicationIdentifier.sleAI_rtnChFrames, RcfScript::run),
            new Service("rocf", SLE_ApplicationIdentifier.sleAI_rtnChOcf, RocfScript::run),
            new Service("cltu", SLE_ApplicationIdentifier.sleAI_fwdCltu, CltuScript::run),
            new Service("fsp", SLE_ApplicationIdentifier.sleAI_fwdTcSpacePkt, FspScript::run));

    @TestFactory
    Stream<DynamicTest> transcripts()
    {
        return SERVICES.stream()
                .flatMap(service -> IntStream.rangeClosed(1, 6)
                        .mapToObj(version -> DynamicTest.dynamicTest(service.name() + " v" + version, () -> {
                            Conversation conversation = new Conversation(service.id(), version);
                            service.script().accept(conversation);
                            GoldenFile.check("pdu/" + service.name() + "-v" + version + ".txt", conversation.transcript());
                        })));
    }

    /** Single cases kept out of the main transcripts, so adding them does not shift those. */
    @TestFactory
    Stream<DynamicTest> fspBlockingOff()
    {
        return IntStream.rangeClosed(1, 6)
                .mapToObj(version -> DynamicTest.dynamicTest("fsp v" + version, () -> {
                    Conversation conversation = new Conversation(SLE_ApplicationIdentifier.sleAI_fwdTcSpacePkt, version);
                    FspScript.blockingOff(conversation);
                    GoldenFile.check("pdu/fsp-v" + version + "-blocking-off.txt", conversation.transcript());
                }));
    }

    /** USLP channels (P8.1): carried from version 6 on, refused by version 5. */
    @TestFactory
    Stream<DynamicTest> uslpChannels()
    {
        return SERVICES.stream()
                .filter(service -> List.of("rcf", "rocf", "cltu").contains(service.name()))
                .flatMap(service -> IntStream.rangeClosed(5, 6)
                        .mapToObj(version -> DynamicTest.dynamicTest(service.name() + " v" + version, () -> {
                            Conversation conversation = new Conversation(service.id(), version);
                            switch (service.name())
                            {
                            case "rcf" -> UslpScript.rcf(conversation);
                            case "rocf" -> UslpScript.rocf(conversation);
                            default -> UslpScript.cltu(conversation);
                            }
                            GoldenFile.check("pdu/" + service.name() + "-v" + version + "-uslp.txt",
                                             conversation.transcript());
                        })));
    }

    /**
     * F41, F42: ROCF 'undefined' requested values, which only versions 1 to 4 have (from version 5
     * on the provider reports the first permitted values, see {@code e2e/requested-before-start.txt}).
     */
    @TestFactory
    Stream<DynamicTest> rocfUndefinedRequestedValues()
    {
        return IntStream.of(1, 2, 4)
                .mapToObj(version -> DynamicTest.dynamicTest("rocf v" + version, () -> {
                    Conversation conversation = new Conversation(SLE_ApplicationIdentifier.sleAI_rtnChOcf, version);
                    RocfScript.undefinedRequestedValues(conversation);
                    GoldenFile.check("pdu/rocf-v" + version + "-undefined.txt", conversation.transcript());
                }));
    }

    @TestFactory
    Stream<DynamicTest> cltuPicosecondTimes()
    {
        return IntStream.rangeClosed(1, 6)
                .mapToObj(version -> DynamicTest.dynamicTest("cltu v" + version, () -> {
                    Conversation conversation = new Conversation(SLE_ApplicationIdentifier.sleAI_fwdCltu, version);
                    CltuScript.picosecondTimes(conversation);
                    GoldenFile.check("pdu/cltu-v" + version + "-picosecond-times.txt", conversation.transcript());
                }));
    }
}
