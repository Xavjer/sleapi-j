package esa.sle.verification.e2e;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isle.iutl.ISLE_Time;
import ccsds.sle.api.isrv.irocf.IROCF_GetParameter;
import ccsds.sle.api.isrv.irocf.IROCF_SIAdmin;
import ccsds.sle.api.isrv.irocf.IROCF_Start;
import ccsds.sle.api.isrv.irocf.IROCF_TransferData;
import ccsds.sle.api.isrv.irocf.types.ROCF_ChannelType;
import ccsds.sle.api.isrv.irocf.types.ROCF_ControlWordType;
import ccsds.sle.api.isrv.irocf.types.ROCF_DeliveryMode;
import ccsds.sle.api.isrv.irocf.types.ROCF_Gvcid;
import ccsds.sle.api.isrv.irocf.types.ROCF_LockStatus;
import ccsds.sle.api.isrv.irocf.types.ROCF_ParameterName;
import ccsds.sle.api.isrv.irocf.types.ROCF_ProductionStatus;
import ccsds.sle.api.isrv.irocf.types.ROCF_UpdateMode;
import esa.sle.verification.support.CdsTime;
import esa.sle.verification.support.Enums;
import esa.sle.verification.support.GoldenFile;

/** Roadmap P0.5 for Return Operational Control Fields (versions 1, 2, 4 and 5 exist). */
@Timeout(180)
class RocfEndToEndTest
{
    private static final SLE_ApplicationIdentifier ROCF = SLE_ApplicationIdentifier.sleAI_rtnChOcf;

    private static final int[] VERSIONS = { 1, 2, 4, 5 };

    private static final int OCFS = 4;

    @TempDir
    Path dir;

    @Test
    void fullServiceLifecycleForEveryVersion() throws Exception
    {
        int port = ConfigFiles.freePort();
        Transcript t = new Transcript();
        try (SleNode provider = SleNode.provider(this.dir, port);
             SleNode user = SleNode.user(this.dir, port, ConfigFiles.USER_PASSWORD))
        {
            for (int version : VERSIONS)
            {
                t.section("ROCF version " + version);
                lifecycle(t, provider, user, version);
            }
        }
        finally
        {
            GoldenFile.writeActual("e2e/rocf-lifecycle.txt", t.toString());
        }
        GoldenFile.check("e2e/rocf-lifecycle.txt", t.toString());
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

    private static byte[] ocf(int i)
    {
        return new byte[] { 0x01, 0x00, (byte) (0x10 + i), (byte) i };
    }

    /** Defect F3, see the roadmap: not answered before version 5. */
    private static boolean answeredInVersion(ROCF_ParameterName name, int version)
    {
        return version >= 5 || name != ROCF_ParameterName.rocfPN_minReportingCycle;
    }

    private static void lifecycle(Transcript t, SleNode providerNode, SleNode userNode, int version) throws Exception
    {
        SleNode.ServiceInstance provider = providerNode.create(ROCF, version, providerNode.siiFor(ROCF, version));
        IROCF_SIAdmin admin = provider.admin.queryInterface(IROCF_SIAdmin.class);
        admin.setDeliveryMode(ROCF_DeliveryMode.rocfDM_timelyOnline);
        admin.setLatencyLimit(1);
        admin.setTransferBufferSize(3);
        admin.setPermittedGvcidSet(new ROCF_Gvcid[] { gvcid(ROCF_ChannelType.rocfCT_MasterChannel, 0),
                                                      gvcid(ROCF_ChannelType.rocfCT_VirtualChannel, 1) });
        admin.setPermittedControlWordTypeSet(new ROCF_ControlWordType[] { ROCF_ControlWordType.rocfCWT_allControlWords,
                                                                          ROCF_ControlWordType.rocfCWT_clcw,
                                                                          ROCF_ControlWordType.rocfCWT_notClcw });
        admin.setPermittedTcVcidSet(new long[] { 1, 2 });
        admin.setPermittedUpdateModeSet(new ROCF_UpdateMode[] { ROCF_UpdateMode.rocfUM_continuous,
                                                                ROCF_UpdateMode.rocfUM_changeBased });
        admin.setInitialProductionStatus(ROCF_ProductionStatus.rocfPS_running);
        admin.setInitialFrameSyncLock(ROCF_LockStatus.rocfLS_inLock);
        admin.setInitialCarrierDemodLock(ROCF_LockStatus.rocfLS_inLock);
        admin.setInitialSubCarrierDemodLock(ROCF_LockStatus.rocfLS_inLock);
        admin.setInitialSymbolSyncLock(ROCF_LockStatus.rocfLS_inLock);
        admin.setMinimumReportCycle(8);
        provider.admin.configCompleted();

        SleNode.ServiceInstance user = userNode.create(ROCF, version, userNode.siiFor(ROCF, version));
        user.admin.configCompleted();

        Flows.bind(t, provider, user);

        IROCF_Start start = user.op(IROCF_Start.class, SLE_OpType.sleOT_start);
        start.setGvcid(gvcid(ROCF_ChannelType.rocfCT_VirtualChannel, 1));
        start.setControlWordType(ROCF_ControlWordType.rocfCWT_clcw);
        start.setTcVcid(1);
        start.setUpdateMode(ROCF_UpdateMode.rocfUM_continuous);
        user.invoke(start);
        provider.respond(Flows.acceptNext(t, provider, IROCF_Start.class, SLE_OpType.sleOT_start));
        Flows.positiveReturn(t, user, SLE_OpType.sleOT_start);

        for (int i = 0; i < OCFS; i++)
        {
            IROCF_TransferData td = provider.op(IROCF_TransferData.class, SLE_OpType.sleOT_transferData);
            ISLE_Time ert = providerNode.util().createTime(ISLE_Time.class);
            ert.setCDS(CdsTime.of(LocalDateTime.of(2026, 12, 1, 14, 0, i)));
            td.setEarthReceiveTime(ert);
            td.setAntennaIdLF("ANT-03".getBytes(StandardCharsets.US_ASCII));
            td.setDataLinkContinuity(0);
            td.setData(ocf(i));
            provider.invoke(td);
        }
        for (int i = 0; i < OCFS; i++)
        {
            IROCF_TransferData received = user.events.expectInvoke(IROCF_TransferData.class, SLE_OpType.sleOT_transferData);
            assertArrayEquals(ocf(i), received.getData(), "OCF " + i);
            t.op("user received TRANSFER-DATA " + i, received);
        }

        for (ROCF_ParameterName name : Enums.valid(ROCF_ParameterName.class))
        {
            if (!answeredInVersion(name, version))
            {
                continue;
            }
            IROCF_GetParameter gp = user.op(IROCF_GetParameter.class, SLE_OpType.sleOT_getParameter);
            gp.setRequestedParameter(name);
            user.invoke(gp);
            t.op("user received GET-PARAMETER " + name, user.events.expectReturn(SLE_OpType.sleOT_getParameter));
        }

        Flows.scheduleStatusReportImmediately(t, user);
        Flows.stop(t, provider, user);
        Flows.unbind(t, provider, user);
        userNode.destroy(user);
        providerNode.destroy(provider);
    }
}
