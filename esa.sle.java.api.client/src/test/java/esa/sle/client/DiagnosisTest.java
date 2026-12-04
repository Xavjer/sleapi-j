package esa.sle.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import ccsds.sle.api.isle.it.SLE_BindDiagnostic;
import ccsds.sle.api.isle.it.SLE_Diagnostics;
import ccsds.sle.api.isle.it.SLE_ScheduleStatusReportDiagnostic;
import ccsds.sle.api.isrv.icltu.types.CLTU_GetParameterDiagnostic;
import ccsds.sle.api.isrv.icltu.types.CLTU_StartDiagnostic;
import ccsds.sle.api.isrv.icltu.types.CLTU_ThrowEventDiagnostic;
import ccsds.sle.api.isrv.icltu.types.CLTU_TransferDataDiagnostic;
import ccsds.sle.api.isrv.ifsp.types.FSP_GetParameterDiagnostic;
import ccsds.sle.api.isrv.ifsp.types.FSP_InvokeDirectiveDiagnostic;
import ccsds.sle.api.isrv.ifsp.types.FSP_StartDiagnostic;
import ccsds.sle.api.isrv.ifsp.types.FSP_ThrowEventDiagnostic;
import ccsds.sle.api.isrv.ifsp.types.FSP_TransferDataDiagnostic;
import ccsds.sle.api.isrv.iraf.types.RAF_GetParameterDiagnostic;
import ccsds.sle.api.isrv.iraf.types.RAF_StartDiagnostic;
import ccsds.sle.api.isrv.ircf.types.RCF_GetParameterDiagnostic;
import ccsds.sle.api.isrv.ircf.types.RCF_StartDiagnostic;
import ccsds.sle.api.isrv.irocf.types.ROCF_GetParameterDiagnostic;
import ccsds.sle.api.isrv.irocf.types.ROCF_StartDiagnostic;

/**
 * Every diagnostic a provider can send becomes a {@link Rejection}, every rejection can arrive, and
 * the text stays what the CCSDS API calls the diagnostic.
 */
class DiagnosisTest
{
    private final Set<Rejection> seen = new HashSet<>();

    @Test
    void everyDiagnosticHasItsRejectionAndEveryRejectionItsDiagnostic()
    {
        check(SLE_Diagnostics.values(), Diagnosis::common);
        check(SLE_BindDiagnostic.values(), Diagnosis::bind);
        check(SLE_ScheduleStatusReportDiagnostic.values(), Diagnosis::statusReport);
        check(RAF_StartDiagnostic.values(), Diagnosis::rafStart);
        check(RCF_StartDiagnostic.values(), Diagnosis::rcfStart);
        check(ROCF_StartDiagnostic.values(), Diagnosis::rocfStart);
        check(RAF_GetParameterDiagnostic.values(), Diagnosis::rafParameter);
        check(RCF_GetParameterDiagnostic.values(), Diagnosis::rcfParameter);
        check(ROCF_GetParameterDiagnostic.values(), Diagnosis::rocfParameter);
        check(CLTU_StartDiagnostic.values(), Diagnosis::cltuStart);
        check(CLTU_TransferDataDiagnostic.values(), Diagnosis::cltuTransfer);
        check(CLTU_ThrowEventDiagnostic.values(), Diagnosis::cltuThrowEvent);
        check(CLTU_GetParameterDiagnostic.values(), Diagnosis::cltuParameter);
        check(FSP_StartDiagnostic.values(), Diagnosis::fspStart);
        check(FSP_TransferDataDiagnostic.values(), Diagnosis::fspTransfer);
        check(FSP_InvokeDirectiveDiagnostic.values(), Diagnosis::fspDirective);
        check(FSP_ThrowEventDiagnostic.values(), Diagnosis::fspThrowEvent);
        check(FSP_GetParameterDiagnostic.values(), Diagnosis::fspParameter);

        for (Class<? extends Enum<?>> type : List.<Class<? extends Enum<?>>>of(
            BindRejection.class, CommonRejection.class, ParameterRejection.class, StatusReportRejection.class,
            StartRejection.class, ThrowEventRejection.class, CltuProvider.StartRejection.class,
            CltuProvider.TransferRejection.class, FspProvider.StartRejection.class, FspProvider.TransferRejection.class,
            FspProvider.DirectiveRejection.class))
        {
            for (Enum<?> rejection : type.getEnumConstants())
            {
                assertTrue(this.seen.contains((Rejection) rejection), rejection + " of " + type.getSimpleName()
                                                                      + " never arrives at a user");
            }
        }
    }

    private <D extends Enum<D>> void check(D[] diagnostics, Function<D, Diagnosis> mapping)
    {
        for (D diagnostic : diagnostics)
        {
            Diagnosis diagnosis = mapping.apply(diagnostic);
            assertEquals(diagnostic.toString(), diagnosis.text(), diagnostic.name());
            if (diagnostic.name().endsWith("_invalid"))
            {
                assertNull(diagnosis.rejection(), diagnostic.name() + " could not be decoded, it has no rejection");
            }
            else
            {
                assertNotNull(diagnosis.rejection(), diagnostic.name());
                this.seen.add(diagnosis.rejection());
            }
        }
        assertEquals(Diagnosis.REJECTED, mapping.apply(null));
    }

    @Test
    void theExceptionCarriesTheRejectionByType()
    {
        SleException bind = new SleException("BIND", "already bound", BindRejection.ALREADY_BOUND);
        assertEquals("BIND: already bound", bind.getMessage());
        assertEquals(Optional.of(BindRejection.ALREADY_BOUND), bind.rejection());
        assertEquals(Optional.of(BindRejection.ALREADY_BOUND), bind.rejection(BindRejection.class));
        assertEquals(Optional.empty(), bind.rejection(StartRejection.class));

        SleException ended = new SleException("START", "PEER-ABORT (provider, other reason)");
        assertEquals(Optional.empty(), ended.rejection());
        assertEquals(Optional.empty(), ended.rejection(BindRejection.class));
    }
}
