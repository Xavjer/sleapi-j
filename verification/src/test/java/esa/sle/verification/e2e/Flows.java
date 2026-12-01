package esa.sle.verification.e2e;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Comparator;
import java.util.List;

import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.iop.ISLE_Bind;
import ccsds.sle.api.isle.iop.ISLE_ConfirmedOperation;
import ccsds.sle.api.isle.iop.ISLE_Operation;
import ccsds.sle.api.isle.iop.ISLE_ScheduleStatusReport;
import ccsds.sle.api.isle.iop.ISLE_Stop;
import ccsds.sle.api.isle.iop.ISLE_Unbind;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isle.it.SLE_ReportRequestType;
import ccsds.sle.api.isle.it.SLE_Result;
import ccsds.sle.api.isle.it.SLE_SIState;
import ccsds.sle.api.isle.it.SLE_UnbindReason;

/** Steps every service shares. The provider application answers, the user checks the result. */
final class Flows
{
    private Flows()
    {
    }

    static void bind(Transcript t, SleNode.ServiceInstance provider, SleNode.ServiceInstance user) throws SleApiException
    {
        user.invoke(user.op(ISLE_Bind.class, SLE_OpType.sleOT_bind));
        ISLE_Bind bind = provider.events.expectInvoke(ISLE_Bind.class, SLE_OpType.sleOT_bind);
        t.op("provider received BIND", bind);
        bind.setPositiveResult();
        provider.respond(bind);
        ISLE_ConfirmedOperation bound = user.events.expectReturn(SLE_OpType.sleOT_bind);
        t.op("user received BIND return", bound);
        assertEquals(SLE_Result.sleRES_positive, bound.getResult());
    }

    /** Provider application accepts whatever confirmed invoke arrives next. */
    static <T extends ISLE_Operation> T acceptNext(Transcript t, SleNode.ServiceInstance provider, Class<T> iid,
                                                   SLE_OpType type) throws SleApiException
    {
        T op = provider.events.expectInvoke(iid, type);
        t.op("provider received " + type, op);
        op.queryInterface(ISLE_ConfirmedOperation.class).setPositiveResult();
        return op;
    }

    static ISLE_ConfirmedOperation positiveReturn(Transcript t, SleNode.ServiceInstance user, SLE_OpType type)
    {
        ISLE_ConfirmedOperation result = user.events.expectReturn(type);
        t.op("user received " + type + " return", result);
        assertEquals(SLE_Result.sleRES_positive, result.getResult(), () -> type + " was rejected");
        return result;
    }

    static void scheduleStatusReportImmediately(Transcript t, SleNode.ServiceInstance user) throws SleApiException
    {
        ISLE_ScheduleStatusReport ssr = user.op(ISLE_ScheduleStatusReport.class, SLE_OpType.sleOT_scheduleStatusReport);
        ssr.setReportRequestType(SLE_ReportRequestType.sleRRT_immediately);
        user.invoke(ssr);
        // the return and the STATUS-REPORT may arrive in either order
        List.of(user.events.next(), user.events.next()).stream()
                .sorted(Comparator.comparing(EventSink::describe))
                .forEach(e -> t.op("user received " + EventSink.describe(e), opOf(e)));
    }

    static void stop(Transcript t, SleNode.ServiceInstance provider, SleNode.ServiceInstance user) throws SleApiException
    {
        user.invoke(user.op(ISLE_Stop.class, SLE_OpType.sleOT_stop));
        provider.respond(acceptNext(t, provider, ISLE_Stop.class, SLE_OpType.sleOT_stop));
        positiveReturn(t, user, SLE_OpType.sleOT_stop);
    }

    static void unbind(Transcript t, SleNode.ServiceInstance provider, SleNode.ServiceInstance user) throws SleApiException
    {
        ISLE_Unbind unbind = user.op(ISLE_Unbind.class, SLE_OpType.sleOT_unbind);
        unbind.setUnbindReason(SLE_UnbindReason.sleUBR_end);
        user.invoke(unbind);
        provider.respond(acceptNext(t, provider, ISLE_Unbind.class, SLE_OpType.sleOT_unbind));
        positiveReturn(t, user, SLE_OpType.sleOT_unbind);
        assertEquals(SLE_SIState.sleSIS_unbound, user.state());
    }

    static ISLE_Operation opOf(EventSink.Event event)
    {
        return switch (event)
        {
        case EventSink.Invoke(ISLE_Operation op, long seq) -> op;
        case EventSink.Return(ISLE_ConfirmedOperation op, long seq) -> op;
        default -> throw new IllegalStateException("unexpected " + event);
        };
    }
}
