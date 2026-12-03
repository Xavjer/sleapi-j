package esa.sle.verification.e2e;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.iop.ISLE_Bind;
import ccsds.sle.api.isle.iop.ISLE_ConfirmedOperation;
import ccsds.sle.api.isle.it.SLE_BindDiagnostic;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isle.it.SLE_Result;
import ccsds.sle.api.isle.iutl.ISLE_Time;
import ccsds.sle.api.isrv.icltu.ICLTU_GetParameter;
import ccsds.sle.api.isrv.icltu.ICLTU_SIAdmin;
import ccsds.sle.api.isrv.icltu.types.CLTU_ChannelType;
import ccsds.sle.api.isrv.icltu.types.CLTU_ClcwGvcId;
import ccsds.sle.api.isrv.icltu.types.CLTU_ConfType;
import ccsds.sle.api.isrv.icltu.types.CLTU_GvcId;
import ccsds.sle.api.isrv.icltu.types.CLTU_ParameterName;
import ccsds.sle.api.isrv.ircf.IRCF_GetParameter;
import ccsds.sle.api.isrv.ircf.IRCF_SIAdmin;
import ccsds.sle.api.isrv.ircf.IRCF_Start;
import ccsds.sle.api.isrv.ircf.IRCF_TransferData;
import ccsds.sle.api.isrv.ircf.types.RCF_ChannelType;
import ccsds.sle.api.isrv.ircf.types.RCF_DeliveryMode;
import ccsds.sle.api.isrv.ircf.types.RCF_Gvcid;
import ccsds.sle.api.isrv.ircf.types.RCF_LockStatus;
import ccsds.sle.api.isrv.ircf.types.RCF_ParameterName;
import ccsds.sle.api.isrv.ircf.types.RCF_ProductionStatus;
import esa.sle.verification.support.CdsTime;
import esa.sle.verification.support.GoldenFile;

/**
 * Roadmap P8.1: USLP channels through the whole stack (service element, proxy, ISP1). A provider
 * configured with USLP channels serves a version 6 user on them; a version 5 user of the same
 * provider sees only the channels it can name, and its API refuses a USLP channel before sending.
 */
@Timeout(180)
class UslpEndToEndTest
{
    private static final SLE_ApplicationIdentifier RCF = SLE_ApplicationIdentifier.sleAI_rtnChFrames;

    private static final SLE_ApplicationIdentifier CLTU = SLE_ApplicationIdentifier.sleAI_fwdCltu;

    private static final int USLP = 12;

    private static final int SCID = 40000;

    @TempDir
    Path dir;

    @Test
    void uslpChannelsInVersionSixOnly() throws Exception
    {
        int port = ConfigFiles.freePort();
        Transcript t = new Transcript();
        try (SleNode provider = SleNode.provider(this.dir, port);
             SleNode user = SleNode.user(this.dir, port, ConfigFiles.USER_PASSWORD))
        {
            for (int version : new int[] { 6, 5 })
            {
                t.section("RCF version " + version);
                rcf(t, provider, user, version);
            }
            for (int version : new int[] { 6, 5 })
            {
                t.section("CLTU version " + version);
                cltu(t, provider, user, version);
            }
        }
        finally
        {
            GoldenFile.writeActual("e2e/uslp.txt", t.toString());
        }
        GoldenFile.check("e2e/uslp.txt", t.toString());
    }

    /**
     * A provider whose proxy file does not list version 6: the BIND of a version 6 user is rejected
     * with 'version not supported' and the provider application never sees it.
     */
    @Test
    void aProviderWithoutVersionSixRejectsTheBind() throws Exception
    {
        int port = ConfigFiles.freePort();
        Transcript t = new Transcript();
        try (SleNode providerNode = SleNode.providerUpToVersionFive(this.dir, port);
             SleNode userNode = SleNode.user(this.dir, port, ConfigFiles.USER_PASSWORD))
        {
            SleNode.ServiceInstance provider = providerNode.create(RCF, 5, providerNode.siiFor(RCF, 6));
            IRCF_SIAdmin admin = provider.admin.queryInterface(IRCF_SIAdmin.class);
            admin.setDeliveryMode(RCF_DeliveryMode.rcfDM_timelyOnline);
            admin.setLatencyLimit(1);
            admin.setTransferBufferSize(1);
            admin.setPermittedGvcidSet(new RCF_Gvcid[] { uslpVc1() });
            admin.setInitialProductionStatus(RCF_ProductionStatus.rcfPS_running);
            admin.setInitialFrameSyncLock(RCF_LockStatus.rcfLS_inLock);
            admin.setInitialCarrierDemodLock(RCF_LockStatus.rcfLS_inLock);
            admin.setInitialSubCarrierDemodLock(RCF_LockStatus.rcfLS_inLock);
            admin.setInitialSymbolSyncLock(RCF_LockStatus.rcfLS_inLock);
            admin.setMinimumReportCycle(8);
            provider.configCompleted();

            SleNode.ServiceInstance user = userNode.create(RCF, 6, userNode.siiFor(RCF, 6));
            user.configCompleted();
            user.invoke(user.op(ISLE_Bind.class, SLE_OpType.sleOT_bind));
            ISLE_ConfirmedOperation bind = user.events.expectReturn(SLE_OpType.sleOT_bind);
            t.op("user received BIND return", bind);
            assertEquals(SLE_Result.sleRES_negative, bind.getResult());
            assertEquals(SLE_BindDiagnostic.sleBD_versionNotSupported,
                         bind.queryInterface(ISLE_Bind.class).getBindDiagnostic());
            userNode.destroy(user);
            providerNode.destroy(provider);
        }
        finally
        {
            GoldenFile.writeActual("e2e/uslp-version-not-supported.txt", t.toString());
        }
        GoldenFile.check("e2e/uslp-version-not-supported.txt", t.toString());
    }

    private static RCF_Gvcid rcfGvcid(int frameVersion, int scid, RCF_ChannelType type, int vcid)
    {
        RCF_Gvcid id = new RCF_Gvcid();
        id.setVersion(frameVersion);
        id.setScid(scid);
        id.setType(type);
        id.setVcid(vcid);
        return id;
    }

    private static RCF_Gvcid uslpVc1()
    {
        return rcfGvcid(USLP, SCID, RCF_ChannelType.rcfCT_VirtualChannel, 1);
    }

    private static byte[] frame()
    {
        byte[] data = new byte[48];
        data[0] = (byte) 0xC9; // USLP: TFVN 12, upper bits of the spacecraft ID
        data[1] = (byte) 0xC4;
        for (int b = 2; b < data.length; b++)
        {
            data[b] = (byte) b;
        }
        return data;
    }

    private static void getParameter(Transcript t, SleNode.ServiceInstance user, RCF_ParameterName name)
            throws SleApiException
    {
        IRCF_GetParameter gp = user.op(IRCF_GetParameter.class, SLE_OpType.sleOT_getParameter);
        gp.setRequestedParameter(name);
        user.invoke(gp);
        positive(t, user, "user received GET-PARAMETER " + name);
    }

    private static ISLE_ConfirmedOperation positive(Transcript t, SleNode.ServiceInstance user, String label)
    {
        ISLE_ConfirmedOperation result = user.events.expectReturn(SLE_OpType.sleOT_getParameter);
        t.op(label, result);
        assertEquals(SLE_Result.sleRES_positive, result.getResult(), label);
        return result;
    }

    private static void rcf(Transcript t, SleNode providerNode, SleNode userNode, int version) throws Exception
    {
        SleNode.ServiceInstance provider = providerNode.create(RCF, version, providerNode.siiFor(RCF, version));
        IRCF_SIAdmin admin = provider.admin.queryInterface(IRCF_SIAdmin.class);
        admin.setDeliveryMode(RCF_DeliveryMode.rcfDM_timelyOnline);
        admin.setLatencyLimit(1);
        admin.setTransferBufferSize(1);
        // USLP channels first: before START a version 5 user must be told about the TM channel
        admin.setPermittedGvcidSet(new RCF_Gvcid[] { rcfGvcid(USLP, SCID, RCF_ChannelType.rcfCT_MasterChannel, 0),
                                                     uslpVc1(),
                                                     rcfGvcid(0, 100, RCF_ChannelType.rcfCT_VirtualChannel, 1) });
        admin.setInitialProductionStatus(RCF_ProductionStatus.rcfPS_running);
        admin.setInitialFrameSyncLock(RCF_LockStatus.rcfLS_inLock);
        admin.setInitialCarrierDemodLock(RCF_LockStatus.rcfLS_inLock);
        admin.setInitialSubCarrierDemodLock(RCF_LockStatus.rcfLS_inLock);
        admin.setInitialSymbolSyncLock(RCF_LockStatus.rcfLS_inLock);
        admin.setMinimumReportCycle(8);
        provider.configCompleted();

        SleNode.ServiceInstance user = userNode.create(RCF, version, userNode.siiFor(RCF, version));
        user.configCompleted();

        Flows.bind(t, provider, user);
        getParameter(t, user, RCF_ParameterName.rcfPN_permittedGvcidSet);
        getParameter(t, user, RCF_ParameterName.rcfPN_requestedGvcid);

        IRCF_Start start = user.op(IRCF_Start.class, SLE_OpType.sleOT_start);
        start.setGvcid(uslpVc1());
        if (version >= 6)
        {
            user.invoke(start);
            provider.respond(Flows.acceptNext(t, provider, IRCF_Start.class, SLE_OpType.sleOT_start));
            Flows.positiveReturn(t, user, SLE_OpType.sleOT_start);

            IRCF_TransferData td = provider.op(IRCF_TransferData.class, SLE_OpType.sleOT_transferData);
            ISLE_Time ert = providerNode.util().createTime(ISLE_Time.class);
            ert.setCDS(CdsTime.of(LocalDateTime.of(2026, 12, 3, 10, 0, 0)));
            td.setEarthReceiveTime(ert);
            td.setAntennaIdLF("ANT-02".getBytes(StandardCharsets.US_ASCII));
            td.setDataLinkContinuity(0);
            td.setData(frame());
            provider.invoke(td);
            IRCF_TransferData received = user.events.expectInvoke(IRCF_TransferData.class,
                                                                  SLE_OpType.sleOT_transferData);
            assertArrayEquals(frame(), received.getData());
            t.op("user received TRANSFER-DATA", received);

            getParameter(t, user, RCF_ParameterName.rcfPN_requestedGvcid);
            Flows.stop(t, provider, user);
        }
        else
        {
            SleApiException refused = assertThrows(SleApiException.class, () -> user.invoke(start));
            t.line("user START with a USLP channel refused before sending: " + refused.getHResult());
        }
        Flows.unbind(t, provider, user);
        userNode.destroy(user);
        providerNode.destroy(provider);
    }

    private static void cltu(Transcript t, SleNode providerNode, SleNode userNode, int version) throws Exception
    {
        SleNode.ServiceInstance provider = providerNode.create(CLTU, version, providerNode.siiFor(CLTU, version));
        ICLTU_SIAdmin admin = provider.admin.queryInterface(ICLTU_SIAdmin.class);
        CltuEndToEndTest.configure(admin);
        CLTU_GvcId clcw = new CLTU_GvcId();
        clcw.setVersion(USLP);
        clcw.setScid(SCID);
        clcw.setType(CLTU_ChannelType.cltuCT_VirtualChannel);
        clcw.setVcid(1);
        admin.setClcwGlobalVcid(new CLTU_ClcwGvcId(clcw, CLTU_ConfType.cltuCT_configured));
        provider.configCompleted();

        SleNode.ServiceInstance user = userNode.create(CLTU, version, userNode.siiFor(CLTU, version));
        user.configCompleted();

        Flows.bind(t, provider, user);
        ICLTU_GetParameter gp = user.op(ICLTU_GetParameter.class, SLE_OpType.sleOT_getParameter);
        gp.setRequestedParameter(CLTU_ParameterName.cltuPN_clcwGlobalVcid);
        user.invoke(gp);
        ICLTU_GetParameter answer = positive(t, user, "user received GET-PARAMETER clcw-global-VCID")
                .queryInterface(ICLTU_GetParameter.class);
        // a version 5 user cannot be told about a USLP channel: not configured, as far as it can know
        assertEquals(version >= 6 ? CLTU_ConfType.cltuCT_configured : CLTU_ConfType.cltuCT_notConfigured,
                     answer.getClcwGlobalVcid().getConfigType());
        Flows.unbind(t, provider, user);
        userNode.destroy(user);
        providerNode.destroy(provider);
    }
}
