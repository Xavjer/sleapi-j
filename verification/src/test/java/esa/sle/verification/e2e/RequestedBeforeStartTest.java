package esa.sle.verification.e2e;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.iop.ISLE_ConfirmedOperation;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isle.it.SLE_Result;
import ccsds.sle.api.isrv.iraf.IRAF_GetParameter;
import ccsds.sle.api.isrv.iraf.IRAF_SIAdmin;
import ccsds.sle.api.isrv.iraf.types.RAF_DeliveryMode;
import ccsds.sle.api.isrv.iraf.types.RAF_LockStatus;
import ccsds.sle.api.isrv.iraf.types.RAF_ParFrameQuality;
import ccsds.sle.api.isrv.iraf.types.RAF_ParameterName;
import ccsds.sle.api.isrv.iraf.types.RAF_ProductionStatus;
import ccsds.sle.api.isrv.irocf.IROCF_GetParameter;
import ccsds.sle.api.isrv.irocf.IROCF_SIAdmin;
import ccsds.sle.api.isrv.irocf.IROCF_Start;
import ccsds.sle.api.isrv.irocf.types.ROCF_ChannelType;
import ccsds.sle.api.isrv.irocf.types.ROCF_ControlWordType;
import ccsds.sle.api.isrv.irocf.types.ROCF_DeliveryMode;
import ccsds.sle.api.isrv.irocf.types.ROCF_Gvcid;
import ccsds.sle.api.isrv.irocf.types.ROCF_LockStatus;
import ccsds.sle.api.isrv.irocf.types.ROCF_ParameterName;
import ccsds.sle.api.isrv.irocf.types.ROCF_ProductionStatus;
import ccsds.sle.api.isrv.irocf.types.ROCF_UpdateMode;
import esa.sle.verification.support.GoldenFile;

/**
 * What a provider reports for the requested values before a START.
 * <p>
 * ROCF from version 5 on has no 'undefined' for them: the first element of each permitted set
 * (CCSDS 911.5-B-4, table 3-11). The requested GVCID did not encode at all (NullPointerException in
 * the provider, no return, the user ran into its return timeout); control word type and update
 * mode went out as -1 (F41). A START without a TC virtual channel is reported as the 'null' TC
 * VCID, which neither side could handle before (F42). RAF version 6 reports the first permitted
 * frame quality instead of ESA's 'undefined' (P8.1).
 */
@Timeout(180)
class RequestedBeforeStartTest
{
    private static final SLE_ApplicationIdentifier ROCF = SLE_ApplicationIdentifier.sleAI_rtnChOcf;

    private static final SLE_ApplicationIdentifier RAF = SLE_ApplicationIdentifier.sleAI_rtnAllFrames;

    @TempDir
    Path dir;

    @Test
    void requestedValuesBeforeStart() throws Exception
    {
        int port = ConfigFiles.freePort();
        Transcript t = new Transcript();
        try (SleNode provider = SleNode.provider(this.dir, port);
             SleNode user = SleNode.user(this.dir, port, ConfigFiles.USER_PASSWORD))
        {
            for (int version : new int[] { 4, 5, 6 })
            {
                t.section("ROCF version " + version);
                rocf(t, provider, user, version);
            }
            for (int version : new int[] { 5, 6 })
            {
                t.section("RAF version " + version);
                raf(t, provider, user, version);
            }
        }
        finally
        {
            GoldenFile.writeActual("e2e/requested-before-start.txt", t.toString());
        }
        GoldenFile.check("e2e/requested-before-start.txt", t.toString());
    }

    private static ROCF_Gvcid gvcid(ROCF_ChannelType type, int vcid)
    {
        ROCF_Gvcid id = new ROCF_Gvcid();
        id.setScid(100);
        id.setVersion(0);
        id.setType(type);
        id.setVcid(vcid);
        return id;
    }

    private static <T extends ccsds.sle.api.isle.iscm.IUnknown> T get(Transcript t, SleNode.ServiceInstance user, String label, Class<T> iid,
                             ISLE_ConfirmedOperation request) throws SleApiException
    {
        user.invoke(request);
        ISLE_ConfirmedOperation result = user.events.expectReturn(SLE_OpType.sleOT_getParameter);
        t.op(label, result);
        assertEquals(SLE_Result.sleRES_positive, result.getResult(), label);
        return result.queryInterface(iid);
    }

    private static IROCF_GetParameter rocfGet(Transcript t, SleNode.ServiceInstance user, ROCF_ParameterName name)
            throws SleApiException
    {
        IROCF_GetParameter gp = user.op(IROCF_GetParameter.class, SLE_OpType.sleOT_getParameter);
        gp.setRequestedParameter(name);
        return get(t, user, "user received GET-PARAMETER " + name, IROCF_GetParameter.class, gp);
    }

    private static void rocf(Transcript t, SleNode providerNode, SleNode userNode, int version) throws Exception
    {
        SleNode.ServiceInstance provider = providerNode.create(ROCF, version, providerNode.siiFor(ROCF, version));
        IROCF_SIAdmin admin = provider.admin.queryInterface(IROCF_SIAdmin.class);
        admin.setDeliveryMode(ROCF_DeliveryMode.rocfDM_timelyOnline);
        admin.setLatencyLimit(1);
        admin.setTransferBufferSize(3);
        // each set in an order of its own, so the first element is visible
        admin.setPermittedGvcidSet(new ROCF_Gvcid[] { gvcid(ROCF_ChannelType.rocfCT_VirtualChannel, 1),
                                                      gvcid(ROCF_ChannelType.rocfCT_MasterChannel, 0) });
        admin.setPermittedControlWordTypeSet(new ROCF_ControlWordType[] { ROCF_ControlWordType.rocfCWT_clcw,
                                                                          ROCF_ControlWordType.rocfCWT_allControlWords });
        admin.setPermittedTcVcidSet(new long[] { 2, 1 });
        admin.setPermittedUpdateModeSet(new ROCF_UpdateMode[] { ROCF_UpdateMode.rocfUM_changeBased,
                                                                ROCF_UpdateMode.rocfUM_continuous });
        admin.setInitialProductionStatus(ROCF_ProductionStatus.rocfPS_running);
        admin.setInitialFrameSyncLock(ROCF_LockStatus.rocfLS_inLock);
        admin.setInitialCarrierDemodLock(ROCF_LockStatus.rocfLS_inLock);
        admin.setInitialSubCarrierDemodLock(ROCF_LockStatus.rocfLS_inLock);
        admin.setInitialSymbolSyncLock(ROCF_LockStatus.rocfLS_inLock);
        admin.setMinimumReportCycle(8);
        provider.configCompleted();

        SleNode.ServiceInstance user = userNode.create(ROCF, version, userNode.siiFor(ROCF, version));
        user.configCompleted();
        Flows.bind(t, provider, user);

        IROCF_GetParameter gvcid = rocfGet(t, user, ROCF_ParameterName.rocfPN_requestedGvcid);
        IROCF_GetParameter words = rocfGet(t, user, ROCF_ParameterName.rocfPN_requestedControlWordType);
        IROCF_GetParameter tc = rocfGet(t, user, ROCF_ParameterName.rocfPN_requestedTcVcid);
        IROCF_GetParameter mode = rocfGet(t, user, ROCF_ParameterName.rocfPN_requestedUpdateMode);
        if (version >= 5)
        {
            assertEquals(1, gvcid.getRequestedGvcid().getVcid());
            assertEquals(ROCF_ControlWordType.rocfCWT_clcw, words.getRequestedControlWordType());
            assertEquals(2, tc.getRequestedTcVcid());
            assertEquals(ROCF_UpdateMode.rocfUM_changeBased, mode.getRequestedUpdateMode());
        }
        else
        {
            assertNull(gvcid.getRequestedGvcid());
            assertFalse(tc.getTcVcidUsed());
        }

        // all control words: no TC virtual channel, reported as the 'null' value
        IROCF_Start start = user.op(IROCF_Start.class, SLE_OpType.sleOT_start);
        start.setGvcid(gvcid(ROCF_ChannelType.rocfCT_MasterChannel, 0));
        start.setControlWordType(ROCF_ControlWordType.rocfCWT_allControlWords);
        start.setUpdateMode(ROCF_UpdateMode.rocfUM_continuous);
        user.invoke(start);
        provider.respond(Flows.acceptNext(t, provider, IROCF_Start.class, SLE_OpType.sleOT_start));
        Flows.positiveReturn(t, user, SLE_OpType.sleOT_start);
        assertFalse(rocfGet(t, user, ROCF_ParameterName.rocfPN_requestedTcVcid).getTcVcidUsed());
        assertEquals(ROCF_ChannelType.rocfCT_MasterChannel,
                     rocfGet(t, user, ROCF_ParameterName.rocfPN_requestedGvcid).getRequestedGvcid().getType());

        Flows.stop(t, provider, user);
        Flows.unbind(t, provider, user);
        userNode.destroy(user);
        providerNode.destroy(provider);
    }

    private static void raf(Transcript t, SleNode providerNode, SleNode userNode, int version) throws Exception
    {
        SleNode.ServiceInstance provider = providerNode.create(RAF, version, providerNode.siiFor(RAF, version));
        IRAF_SIAdmin admin = provider.admin.queryInterface(IRAF_SIAdmin.class);
        admin.setDeliveryMode(RAF_DeliveryMode.rafDM_timelyOnline);
        admin.setLatencyLimit(1);
        admin.setTransferBufferSize(3);
        admin.setPermittedFrameQuality(new RAF_ParFrameQuality[] { RAF_ParFrameQuality.rafPQ_allFrames,
                                                                   RAF_ParFrameQuality.rafPQ_goodFramesOnly });
        admin.setInitialProductionStatus(RAF_ProductionStatus.rafPS_running);
        admin.setInitialFrameSyncLock(RAF_LockStatus.rafLS_inLock);
        admin.setInitialCarrierDemodLock(RAF_LockStatus.rafLS_inLock);
        admin.setInitialSubCarrierDemodLock(RAF_LockStatus.rafLS_inLock);
        admin.setInitialSymbolSyncLock(RAF_LockStatus.rafLS_inLock);
        admin.setMinimumReportCycle(8);
        provider.configCompleted();

        SleNode.ServiceInstance user = userNode.create(RAF, version, userNode.siiFor(RAF, version));
        user.configCompleted();
        Flows.bind(t, provider, user);

        IRAF_GetParameter gp = user.op(IRAF_GetParameter.class, SLE_OpType.sleOT_getParameter);
        gp.setRequestedParameter(RAF_ParameterName.rafPN_requestFrameQuality);
        IRAF_GetParameter quality = get(t, user, "user received GET-PARAMETER requested frame quality",
                                        IRAF_GetParameter.class, gp);
        assertEquals(version >= 6 ? RAF_ParFrameQuality.rafPQ_allFrames : RAF_ParFrameQuality.rafPQ_undefined,
                     quality.getRequestedFrameQuality());

        Flows.unbind(t, provider, user);
        userNode.destroy(user);
        providerNode.destroy(provider);
    }
}
