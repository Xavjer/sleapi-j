package esa.sle.verification.golden;

import static esa.sle.verification.golden.Conversation.POSITIVE;

import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.iop.ISLE_Bind;
import ccsds.sle.api.isle.iop.ISLE_ScheduleStatusReport;
import ccsds.sle.api.isle.iop.ISLE_Stop;
import ccsds.sle.api.isle.iop.ISLE_Unbind;
import ccsds.sle.api.isle.it.SLE_BindDiagnostic;
import ccsds.sle.api.isle.it.SLE_Diagnostics;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isle.it.SLE_PeerAbortDiagnostic;
import ccsds.sle.api.isle.it.SLE_ReportRequestType;
import ccsds.sle.api.isle.it.SLE_ScheduleStatusReportDiagnostic;
import ccsds.sle.api.isle.it.SLE_UnbindReason;
import esa.sle.verification.support.Enums;

/** Operations every service has: BIND, UNBIND, STOP, SCHEDULE-STATUS-REPORT, PEER-ABORT. */
final class CommonSteps
{
    private CommonSteps()
    {
    }

    static Conversation.Outcome common(SLE_Diagnostics diagnostic)
    {
        return op -> op.setDiagnostics(diagnostic);
    }

    static ISLE_Bind newBind(Conversation c) throws SleApiException
    {
        ISLE_Bind bind = c.userOp(ISLE_Bind.class, SLE_OpType.sleOT_bind);
        bind.setInitiatorIdentifier(Fixtures.INITIATOR_ID);
        bind.setResponderPortIdentifier(Fixtures.RESPONDER_PORT);
        bind.setServiceInstanceId(Fixtures.sii(c.userUtil, c.service, c.version));
        bind.setServiceType(c.service);
        bind.setVersionNumber(c.version);
        return bind;
    }

    static void bind(Conversation c)
    {
        c.section("BIND");
        c.attempt("BIND", () -> c.exchange("BIND", newBind(c), op -> {
            op.queryInterface(ISLE_Bind.class).setResponderIdentifier(Fixtures.RESPONDER_ID);
            op.setPositiveResult();
        }));
    }

    /** Each rejection needs fresh translators, see {@link Conversation#resetTranslators()}. */
    static void bindRejections(Conversation c)
    {
        c.section("BIND rejections");
        for (SLE_BindDiagnostic diagnostic : Enums.valid(SLE_BindDiagnostic.class))
        {
            c.resetTranslators();
            c.attempt("BIND " + diagnostic, () -> c.exchange("BIND rejected " + diagnostic, newBind(c), op -> {
                ISLE_Bind bind = op.queryInterface(ISLE_Bind.class);
                bind.setResponderIdentifier(Fixtures.RESPONDER_ID);
                bind.setBindDiagnostic(diagnostic);
            }));
        }
    }

    static void unbind(Conversation c)
    {
        c.section("UNBIND");
        for (SLE_UnbindReason reason : Enums.valid(SLE_UnbindReason.class))
        {
            c.attempt("UNBIND " + reason, () -> {
                ISLE_Unbind unbind = c.userOp(ISLE_Unbind.class, SLE_OpType.sleOT_unbind);
                unbind.setUnbindReason(reason);
                c.exchange("UNBIND " + reason, unbind, POSITIVE);
            });
        }
    }

    static void stop(Conversation c)
    {
        c.section("STOP");
        c.attempt("STOP", () -> c.exchange("STOP", c.userOp(ISLE_Stop.class, SLE_OpType.sleOT_stop), POSITIVE));
        for (SLE_Diagnostics diagnostic : Enums.valid(SLE_Diagnostics.class))
        {
            c.attempt("STOP " + diagnostic, () -> c.exchange("STOP rejected " + diagnostic,
                    c.userOp(ISLE_Stop.class, SLE_OpType.sleOT_stop), common(diagnostic)));
        }
    }

    static void scheduleStatusReport(Conversation c)
    {
        c.section("SCHEDULE-STATUS-REPORT");
        for (SLE_ReportRequestType type : Enums.valid(SLE_ReportRequestType.class))
        {
            c.attempt("SSR " + type, () -> c.exchange("SCHEDULE-STATUS-REPORT " + type, newSsr(c, type), POSITIVE));
        }
        for (SLE_ScheduleStatusReportDiagnostic diagnostic : Enums.valid(SLE_ScheduleStatusReportDiagnostic.class))
        {
            c.attempt("SSR " + diagnostic,
                    () -> c.exchange("SCHEDULE-STATUS-REPORT rejected " + diagnostic,
                            newSsr(c, SLE_ReportRequestType.sleRRT_periodically),
                            op -> op.queryInterface(ISLE_ScheduleStatusReport.class).setSSRDiagnostic(diagnostic)));
        }
        for (SLE_Diagnostics diagnostic : Enums.valid(SLE_Diagnostics.class))
        {
            c.attempt("SSR " + diagnostic, () -> c.exchange("SCHEDULE-STATUS-REPORT rejected " + diagnostic,
                    newSsr(c, SLE_ReportRequestType.sleRRT_immediately), common(diagnostic)));
        }
    }

    private static ISLE_ScheduleStatusReport newSsr(Conversation c, SLE_ReportRequestType type) throws SleApiException
    {
        ISLE_ScheduleStatusReport ssr = c.userOp(ISLE_ScheduleStatusReport.class, SLE_OpType.sleOT_scheduleStatusReport);
        ssr.setReportRequestType(type);
        if (type == SLE_ReportRequestType.sleRRT_periodically)
        {
            ssr.setReportingCycle(20);
        }
        return ssr;
    }

    static void peerAborts(Conversation c)
    {
        c.section("PEER-ABORT");
        for (SLE_PeerAbortDiagnostic diagnostic : Enums.valid(SLE_PeerAbortDiagnostic.class))
        {
            c.peerAbort(diagnostic);
        }
    }

    /** Order shared by all scripts: everything that needs a bound translator first. */
    static void closing(Conversation c)
    {
        scheduleStatusReport(c);
        stop(c);
        unbind(c);
        bindRejections(c);
        peerAborts(c);
    }
}
