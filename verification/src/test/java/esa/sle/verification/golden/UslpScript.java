package esa.sle.verification.golden;

import java.util.stream.IntStream;

import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.iop.ISLE_ConfirmedOperation;
import ccsds.sle.api.isle.iop.ISLE_Operation;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isrv.icltu.ICLTU_GetParameter;
import ccsds.sle.api.isrv.icltu.types.CLTU_ChannelType;
import ccsds.sle.api.isrv.icltu.types.CLTU_ClcwGvcId;
import ccsds.sle.api.isrv.icltu.types.CLTU_ConfType;
import ccsds.sle.api.isrv.icltu.types.CLTU_GvcId;
import ccsds.sle.api.isrv.icltu.types.CLTU_ParameterName;
import ccsds.sle.api.isrv.ircf.IRCF_GetParameter;
import ccsds.sle.api.isrv.ircf.IRCF_Start;
import ccsds.sle.api.isrv.ircf.types.RCF_ChannelType;
import ccsds.sle.api.isrv.ircf.types.RCF_Gvcid;
import ccsds.sle.api.isrv.ircf.types.RCF_ParameterName;
import ccsds.sle.api.isrv.irocf.IROCF_GetParameter;
import ccsds.sle.api.isrv.irocf.IROCF_Start;
import ccsds.sle.api.isrv.irocf.types.ROCF_ChannelType;
import ccsds.sle.api.isrv.irocf.types.ROCF_ControlWordType;
import ccsds.sle.api.isrv.irocf.types.ROCF_Gvcid;
import ccsds.sle.api.isrv.irocf.types.ROCF_ParameterName;
import ccsds.sle.api.isrv.irocf.types.ROCF_UpdateMode;

/**
 * Roadmap P8.1: USLP channels (transfer frame version number 12, 16-bit spacecraft ID) in RCF,
 * ROCF and CLTU. Version 6 accepts them; version 5 refuses them in the argument check the service
 * instance runs before sending, so nothing goes over the wire.
 */
final class UslpScript
{
    /** USLP frame version number ('1100'B). */
    private static final int USLP = 12;

    /** Above the 10-bit TM range: only a USLP channel can carry it. */
    private static final int SCID = 40000;

    private UslpScript()
    {
    }

    /** What the provider puts into a return; the result is set and checked afterwards. */
    private interface Answer
    {
        void apply(ISLE_ConfirmedOperation op) throws SleApiException;
    }

    private static Conversation.Outcome checked(Conversation c, Answer answer)
    {
        return op -> {
            answer.apply(op);
            op.setPositiveResult();
            if (!c.check("return", op, false))
            {
                op.verifyReturnArguments(); // the service instance would not send it
            }
        };
    }

    private static void exchangeIfAccepted(Conversation c, String label, ISLE_Operation invoke,
                                           Conversation.Outcome outcome)
    {
        c.note(label);
        if (c.check("invoke", invoke, true))
        {
            c.exchange(label, invoke, outcome);
        }
    }

    static void rcf(Conversation c)
    {
        CommonSteps.bind(c);
        c.section("USLP channels");
        c.attempt("START master channel", () -> exchangeIfAccepted(c, "START USLP master channel",
                rcfStart(c, rcfGvcid(USLP, SCID, RCF_ChannelType.rcfCT_MasterChannel, 0)), Conversation.POSITIVE));
        c.attempt("START virtual channel", () -> exchangeIfAccepted(c, "START USLP virtual channel 63",
                rcfStart(c, rcfGvcid(USLP, SCID, RCF_ChannelType.rcfCT_VirtualChannel, 63)), Conversation.POSITIVE));
        c.attempt("START TM channel", () -> exchangeIfAccepted(c, "START TM channel with a 16-bit spacecraft ID",
                rcfStart(c, rcfGvcid(0, SCID, RCF_ChannelType.rcfCT_VirtualChannel, 1)), Conversation.POSITIVE));
        c.attempt("GET-PARAMETER requested", () -> exchangeIfAccepted(c, "GET-PARAMETER requested GVCID",
                rcfGetParameter(c, RCF_ParameterName.rcfPN_requestedGvcid),
                checked(c, op -> op.queryInterface(IRCF_GetParameter.class)
                        .setRequestedGvcid(rcfGvcid(USLP, SCID, RCF_ChannelType.rcfCT_VirtualChannel, 1)))));
        c.attempt("GET-PARAMETER permitted", () -> exchangeIfAccepted(c, "GET-PARAMETER permitted GVCID set",
                rcfGetParameter(c, RCF_ParameterName.rcfPN_permittedGvcidSet),
                checked(c, op -> op.queryInterface(IRCF_GetParameter.class).setPermittedGvcidSet(new RCF_Gvcid[] {
                        rcfGvcid(0, 100, RCF_ChannelType.rcfCT_MasterChannel, 0),
                        rcfGvcid(USLP, SCID, RCF_ChannelType.rcfCT_MasterChannel, 0),
                        rcfGvcid(USLP, SCID, RCF_ChannelType.rcfCT_VirtualChannel, 0),
                        rcfGvcid(USLP, SCID, RCF_ChannelType.rcfCT_VirtualChannel, 63) }))));
        c.attempt("GET-PARAMETER permitted 64", () -> exchangeIfAccepted(c,
                "GET-PARAMETER permitted GVCID set, all 64 virtual channels of a USLP master channel",
                rcfGetParameter(c, RCF_ParameterName.rcfPN_permittedGvcidSet),
                checked(c, op -> op.queryInterface(IRCF_GetParameter.class).setPermittedGvcidSet(
                        IntStream.range(0, 64)
                                .mapToObj(vc -> rcfGvcid(USLP, SCID, RCF_ChannelType.rcfCT_VirtualChannel, vc))
                                .toArray(RCF_Gvcid[]::new)))));
        CommonSteps.closing(c);
    }

    static void rocf(Conversation c)
    {
        CommonSteps.bind(c);
        c.section("USLP channels");
        c.attempt("START virtual channel", () -> exchangeIfAccepted(c, "START USLP virtual channel 1",
                rocfStart(c, rocfGvcid(USLP, SCID, ROCF_ChannelType.rocfCT_VirtualChannel, 1)), Conversation.POSITIVE));
        c.attempt("START master channel", () -> exchangeIfAccepted(c, "START USLP master channel",
                rocfStart(c, rocfGvcid(USLP, SCID, ROCF_ChannelType.rocfCT_MasterChannel, 0)), Conversation.POSITIVE));
        c.attempt("START TM channel", () -> exchangeIfAccepted(c, "START TM channel with a 16-bit spacecraft ID",
                rocfStart(c, rocfGvcid(0, SCID, ROCF_ChannelType.rocfCT_VirtualChannel, 1)), Conversation.POSITIVE));
        c.attempt("GET-PARAMETER requested", () -> exchangeIfAccepted(c, "GET-PARAMETER requested GVCID",
                rocfGetParameter(c, ROCF_ParameterName.rocfPN_requestedGvcid),
                checked(c, op -> op.queryInterface(IROCF_GetParameter.class)
                        .setRequestedGvcid(rocfGvcid(USLP, SCID, ROCF_ChannelType.rocfCT_VirtualChannel, 1)))));
        c.attempt("GET-PARAMETER permitted", () -> exchangeIfAccepted(c, "GET-PARAMETER permitted GVCID set",
                rocfGetParameter(c, ROCF_ParameterName.rocfPN_permittedGvcidSet),
                checked(c, op -> op.queryInterface(IROCF_GetParameter.class).setPermittedGvcidSet(new ROCF_Gvcid[] {
                        rocfGvcid(0, 100, ROCF_ChannelType.rocfCT_MasterChannel, 0),
                        rocfGvcid(USLP, SCID, ROCF_ChannelType.rocfCT_MasterChannel, 0),
                        rocfGvcid(USLP, SCID, ROCF_ChannelType.rocfCT_VirtualChannel, 63) }))));
        CommonSteps.closing(c);
    }

    static void cltu(Conversation c)
    {
        CommonSteps.bind(c);
        c.section("USLP channels");
        c.attempt("GET-PARAMETER clcw-global-VCID", () -> exchangeIfAccepted(c, "GET-PARAMETER clcw-global-VCID",
                cltuGetParameter(c, CLTU_ParameterName.cltuPN_clcwGlobalVcid),
                checked(c, op -> op.queryInterface(ICLTU_GetParameter.class).setClcwGlobalVcid(
                        new CLTU_ClcwGvcId(cltuGvcid(USLP, SCID, 1), CLTU_ConfType.cltuCT_configured)))));
        c.attempt("GET-PARAMETER clcw-global-VCID TM", () -> exchangeIfAccepted(c,
                "GET-PARAMETER clcw-global-VCID, TM channel with a 16-bit spacecraft ID",
                cltuGetParameter(c, CLTU_ParameterName.cltuPN_clcwGlobalVcid),
                checked(c, op -> op.queryInterface(ICLTU_GetParameter.class).setClcwGlobalVcid(
                        new CLTU_ClcwGvcId(cltuGvcid(0, SCID, 1), CLTU_ConfType.cltuCT_configured)))));
        CommonSteps.closing(c);
    }

    private static RCF_Gvcid rcfGvcid(int version, int scid, RCF_ChannelType type, int vcid)
    {
        RCF_Gvcid id = new RCF_Gvcid();
        id.setVersion(version);
        id.setScid(scid);
        id.setType(type);
        id.setVcid(vcid);
        return id;
    }

    private static ROCF_Gvcid rocfGvcid(int version, int scid, ROCF_ChannelType type, int vcid)
    {
        ROCF_Gvcid id = new ROCF_Gvcid();
        id.setVersion(version);
        id.setScid(scid);
        id.setType(type);
        id.setVcid(vcid);
        return id;
    }

    private static CLTU_GvcId cltuGvcid(int version, int scid, int vcid)
    {
        CLTU_GvcId id = new CLTU_GvcId();
        id.setVersion(version);
        id.setScid(scid);
        id.setType(CLTU_ChannelType.cltuCT_VirtualChannel);
        id.setVcid(vcid);
        return id;
    }

    private static IRCF_Start rcfStart(Conversation c, RCF_Gvcid gvcid) throws SleApiException
    {
        IRCF_Start start = c.userOp(IRCF_Start.class, SLE_OpType.sleOT_start);
        start.setStartTime(Fixtures.time(c.userUtil, Fixtures.T0));
        start.setStopTime(Fixtures.time(c.userUtil, Fixtures.T1));
        start.setGvcid(gvcid);
        return start;
    }

    private static IROCF_Start rocfStart(Conversation c, ROCF_Gvcid gvcid) throws SleApiException
    {
        IROCF_Start start = c.userOp(IROCF_Start.class, SLE_OpType.sleOT_start);
        start.setStartTime(Fixtures.time(c.userUtil, Fixtures.T0));
        start.setStopTime(Fixtures.time(c.userUtil, Fixtures.T1));
        start.setGvcid(gvcid);
        start.setControlWordType(ROCF_ControlWordType.rocfCWT_clcw);
        start.setTcVcid(1);
        start.setUpdateMode(ROCF_UpdateMode.rocfUM_continuous);
        return start;
    }

    private static IRCF_GetParameter rcfGetParameter(Conversation c, RCF_ParameterName name) throws SleApiException
    {
        IRCF_GetParameter gp = c.userOp(IRCF_GetParameter.class, SLE_OpType.sleOT_getParameter);
        gp.setRequestedParameter(name);
        return gp;
    }

    private static IROCF_GetParameter rocfGetParameter(Conversation c, ROCF_ParameterName name) throws SleApiException
    {
        IROCF_GetParameter gp = c.userOp(IROCF_GetParameter.class, SLE_OpType.sleOT_getParameter);
        gp.setRequestedParameter(name);
        return gp;
    }

    private static ICLTU_GetParameter cltuGetParameter(Conversation c, CLTU_ParameterName name) throws SleApiException
    {
        ICLTU_GetParameter gp = c.userOp(ICLTU_GetParameter.class, SLE_OpType.sleOT_getParameter);
        gp.setRequestedParameter(name);
        return gp;
    }
}
