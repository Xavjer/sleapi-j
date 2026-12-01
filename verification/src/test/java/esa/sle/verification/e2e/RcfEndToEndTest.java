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
import esa.sle.verification.support.Enums;
import esa.sle.verification.support.GoldenFile;

/** Roadmap P0.5 for Return Channel Frames. */
@Timeout(180)
class RcfEndToEndTest
{
    private static final SLE_ApplicationIdentifier RCF = SLE_ApplicationIdentifier.sleAI_rtnChFrames;

    private static final int FRAMES = 4;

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
            for (int version = 1; version <= 5; version++)
            {
                t.section("RCF version " + version);
                lifecycle(t, provider, user, version);
            }
        }
        finally
        {
            GoldenFile.writeActual("e2e/rcf-lifecycle.txt", t.toString());
        }
        GoldenFile.check("e2e/rcf-lifecycle.txt", t.toString());
    }

    private static RCF_Gvcid gvcid(RCF_ChannelType type, int vcid)
    {
        RCF_Gvcid id = new RCF_Gvcid();
        id.setScid(100);
        id.setVersion(0);
        id.setType(type);
        id.setVcid(vcid);
        return id;
    }

    private static byte[] frame(int i)
    {
        byte[] data = new byte[48];
        for (int b = 0; b < data.length; b++)
        {
            data[b] = (byte) (0x80 + i * 8 + b);
        }
        return data;
    }

    /** Defect F3, see the roadmap: not answered before version 5. */
    private static boolean answeredInVersion(RCF_ParameterName name, int version)
    {
        return version >= 5 || name != RCF_ParameterName.rcfPN_minReportingCycle;
    }

    private static void lifecycle(Transcript t, SleNode providerNode, SleNode userNode, int version) throws Exception
    {
        SleNode.ServiceInstance provider = providerNode.create(RCF, version, providerNode.siiFor(RCF, version));
        IRCF_SIAdmin admin = provider.admin.queryInterface(IRCF_SIAdmin.class);
        admin.setDeliveryMode(RCF_DeliveryMode.rcfDM_timelyOnline);
        admin.setLatencyLimit(1);
        admin.setTransferBufferSize(3);
        admin.setPermittedGvcidSet(new RCF_Gvcid[] { gvcid(RCF_ChannelType.rcfCT_MasterChannel, 0),
                                                     gvcid(RCF_ChannelType.rcfCT_VirtualChannel, 1) });
        admin.setInitialProductionStatus(RCF_ProductionStatus.rcfPS_running);
        admin.setInitialFrameSyncLock(RCF_LockStatus.rcfLS_inLock);
        admin.setInitialCarrierDemodLock(RCF_LockStatus.rcfLS_inLock);
        admin.setInitialSubCarrierDemodLock(RCF_LockStatus.rcfLS_inLock);
        admin.setInitialSymbolSyncLock(RCF_LockStatus.rcfLS_inLock);
        admin.setMinimumReportCycle(8);
        provider.admin.configCompleted();

        SleNode.ServiceInstance user = userNode.create(RCF, version, userNode.siiFor(RCF, version));
        user.admin.configCompleted();

        Flows.bind(t, provider, user);

        IRCF_Start start = user.op(IRCF_Start.class, SLE_OpType.sleOT_start);
        start.setGvcid(gvcid(RCF_ChannelType.rcfCT_VirtualChannel, 1));
        user.invoke(start);
        provider.respond(Flows.acceptNext(t, provider, IRCF_Start.class, SLE_OpType.sleOT_start));
        Flows.positiveReturn(t, user, SLE_OpType.sleOT_start);

        for (int i = 0; i < FRAMES; i++)
        {
            IRCF_TransferData td = provider.op(IRCF_TransferData.class, SLE_OpType.sleOT_transferData);
            ISLE_Time ert = providerNode.util().createTime(ISLE_Time.class);
            ert.setCDS(CdsTime.of(LocalDateTime.of(2026, 12, 1, 13, 0, i)));
            td.setEarthReceiveTime(ert);
            td.setAntennaIdLF("ANT-02".getBytes(StandardCharsets.US_ASCII));
            td.setDataLinkContinuity(0);
            td.setData(frame(i));
            provider.invoke(td);
        }
        for (int i = 0; i < FRAMES; i++)
        {
            IRCF_TransferData received = user.events.expectInvoke(IRCF_TransferData.class, SLE_OpType.sleOT_transferData);
            assertArrayEquals(frame(i), received.getData(), "frame " + i);
            t.op("user received TRANSFER-DATA " + i, received);
        }

        for (RCF_ParameterName name : Enums.valid(RCF_ParameterName.class))
        {
            if (!answeredInVersion(name, version))
            {
                continue;
            }
            IRCF_GetParameter gp = user.op(IRCF_GetParameter.class, SLE_OpType.sleOT_getParameter);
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
