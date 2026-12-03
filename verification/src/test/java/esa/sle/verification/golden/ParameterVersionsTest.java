package esa.sle.verification.golden;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;
import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.iop.ISLE_ConfirmedOperation;
import ccsds.sle.api.isle.iop.ISLE_Operation;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isrv.icltu.ICLTU_GetParameter;
import ccsds.sle.api.isrv.icltu.types.CLTU_ParameterName;
import ccsds.sle.api.isrv.ifsp.IFSP_GetParameter;
import ccsds.sle.api.isrv.ifsp.types.FSP_ParameterName;
import ccsds.sle.api.isrv.iraf.IRAF_GetParameter;
import ccsds.sle.api.isrv.iraf.types.RAF_ParameterName;
import ccsds.sle.api.isrv.ircf.IRCF_GetParameter;
import ccsds.sle.api.isrv.ircf.types.RCF_ParameterName;
import ccsds.sle.api.isrv.irocf.IROCF_GetParameter;
import ccsds.sle.api.isrv.irocf.types.ROCF_ParameterName;
import esa.sle.impl.api.apise.slese.EE_APISE_ParameterVersions;
import esa.sle.verification.support.Enums;

/**
 * Finding F3: a provider answers 'unknown parameter' for every parameter its version does not
 * have. Which ones these are, {@link EE_APISE_ParameterVersions} says; this test holds it
 * against the PDU translator: a positive return must encode and decode exactly for the
 * parameters the table calls defined.
 */
class ParameterVersionsTest
{
    @FunctionalInterface
    private interface Request<N>
    {
        ISLE_Operation create(Conversation c, N name) throws SleApiException;
    }

    @FunctionalInterface
    private interface Answer<N>
    {
        void apply(ISLE_ConfirmedOperation op, N name);
    }

    private record Service<N extends Enum<N>>(String name, SLE_ApplicationIdentifier id, int[] versions, Class<N> names,
            Request<N> request, Answer<N> answer, BiPredicate<N, Integer> defined)
    {
    }

    private static final int[] ALL = { 1, 2, 3, 4, 5, 6 };

    private static final int[] NO_V3 = { 1, 2, 4, 5, 6 };

    /** FSP has no version 6 (P8.1). */
    private static final int[] FSP = { 1, 2, 4, 5 };

    private static final List<Service<?>> SERVICES = List.of(
            new Service<>("raf", SLE_ApplicationIdentifier.sleAI_rtnAllFrames, ALL, RAF_ParameterName.class,
                    RafScript::newGetParameter,
                    (op, n) -> RafScript.answer(op.queryInterface(IRAF_GetParameter.class), n),
                    EE_APISE_ParameterVersions::isDefined),
            new Service<>("rcf", SLE_ApplicationIdentifier.sleAI_rtnChFrames, ALL, RCF_ParameterName.class,
                    RcfScript::newGetParameter,
                    (op, n) -> RcfScript.answer(op.queryInterface(IRCF_GetParameter.class), n),
                    EE_APISE_ParameterVersions::isDefined),
            new Service<>("rocf", SLE_ApplicationIdentifier.sleAI_rtnChOcf, NO_V3, ROCF_ParameterName.class,
                    RocfScript::newGetParameter,
                    (op, n) -> RocfScript.answer(op.queryInterface(IROCF_GetParameter.class), n),
                    EE_APISE_ParameterVersions::isDefined),
            new Service<>("cltu", SLE_ApplicationIdentifier.sleAI_fwdCltu, ALL, CLTU_ParameterName.class,
                    CltuScript::newGetParameter,
                    (op, n) -> CltuScript.answer(op.queryInterface(ICLTU_GetParameter.class), n),
                    EE_APISE_ParameterVersions::isDefined),
            new Service<>("fsp", SLE_ApplicationIdentifier.sleAI_fwdTcSpacePkt, FSP, FSP_ParameterName.class,
                    FspScript::newGetParameter,
                    (op, n) -> FspScript.answer(op.queryInterface(IFSP_GetParameter.class), n),
                    EE_APISE_ParameterVersions::isDefined));

    @TestFactory
    Stream<DynamicTest> tableMatchesTheTranslator()
    {
        List<DynamicTest> tests = new ArrayList<>();
        for (Service<?> service : SERVICES)
        {
            for (int version : service.versions())
            {
                tests.add(DynamicTest.dynamicTest(service.name() + " v" + version, () -> check(service, version)));
            }
        }
        return tests.stream();
    }

    private static <N extends Enum<N>> void check(Service<N> service, int version) throws SleApiException
    {
        Conversation c = new Conversation(service.id(), version);
        CommonSteps.bind(c);
        for (N name : Enums.valid(service.names()))
        {
            ISLE_Operation decodedInvoke = c.userInvokes("GET-PARAMETER " + name, service.request().create(c, name));
            ISLE_Operation received = c.providerReturns("GET-PARAMETER " + name, decodedInvoke, op -> {
                service.answer().apply(op, name);
                op.setPositiveResult();
            }, null);
            assertEquals(service.defined().test(name, version), received != null,
                    () -> service.name() + " v" + version + " " + name + ":\n" + tail(c.transcript()));
        }
    }

    private static String tail(String transcript)
    {
        List<String> lines = transcript.lines().toList();
        return String.join("\n", lines.subList(Math.max(0, lines.size() - 12), lines.size()));
    }
}
