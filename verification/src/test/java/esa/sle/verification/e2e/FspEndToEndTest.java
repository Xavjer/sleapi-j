package esa.sle.verification.e2e;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isle.it.SLE_SlduStatusNotification;
import ccsds.sle.api.isle.it.SLE_YesNo;
import ccsds.sle.api.isle.iutl.ISLE_Time;
import ccsds.sle.api.isrv.ifsp.IFSP_AsyncNotify;
import ccsds.sle.api.isrv.ifsp.IFSP_FOPMonitor;
import ccsds.sle.api.isrv.ifsp.IFSP_GetParameter;
import ccsds.sle.api.isrv.ifsp.IFSP_SIAdmin;
import ccsds.sle.api.isrv.ifsp.IFSP_SIUpdate;
import ccsds.sle.api.isrv.ifsp.IFSP_Start;
import ccsds.sle.api.isrv.ifsp.IFSP_TransferData;
import ccsds.sle.api.isrv.ifsp.types.FSP_BlockingUsage;
import ccsds.sle.api.isrv.ifsp.types.FSP_FopAlert;
import ccsds.sle.api.isrv.ifsp.types.FSP_FopState;
import ccsds.sle.api.isrv.ifsp.types.FSP_MuxScheme;
import ccsds.sle.api.isrv.ifsp.types.FSP_ParameterName;
import ccsds.sle.api.isrv.ifsp.types.FSP_PermittedTransmissionMode;
import ccsds.sle.api.isrv.ifsp.types.FSP_ProductionStatus;
import ccsds.sle.api.isrv.ifsp.types.FSP_TimeoutType;
import ccsds.sle.api.isrv.ifsp.types.FSP_TransmissionMode;
import esa.sle.verification.support.CdsTime;
import esa.sle.verification.support.GoldenFile;

/** Roadmap P0.5 for Forward Space Packet (versions 1, 2, 4 and 5 exist). */
@Timeout(180)
class FspEndToEndTest
{
    private static final SLE_ApplicationIdentifier FSP = SLE_ApplicationIdentifier.sleAI_fwdTcSpacePkt;

    private static final int[] VERSIONS = { 1, 2, 4, 5 };

    private static final long MAX_BUFFER = 100_000;

    /** Answered from the configuration in every version (encoding of all others: P0.4). */
    private static final List<FSP_ParameterName> PARAMETERS = List.of(
            FSP_ParameterName.fspPN_blockingTimeoutPeriod, FSP_ParameterName.fspPN_blockingUsage,
            FSP_ParameterName.fspPN_deliveryMode, FSP_ParameterName.fspPN_directiveInvocationEnabled,
            FSP_ParameterName.fspPN_expectedSlduIdentification, FSP_ParameterName.fspPN_fopSlidingWindow,
            FSP_ParameterName.fspPN_fopState, FSP_ParameterName.fspPN_mapList, FSP_ParameterName.fspPN_mapMuxScheme,
            FSP_ParameterName.fspPN_maximumFrameLength, FSP_ParameterName.fspPN_maximumPacketLength,
            FSP_ParameterName.fspPN_permittedTransmissionMode, FSP_ParameterName.fspPN_reportingCycle,
            FSP_ParameterName.fspPN_returnTimeoutPeriod, FSP_ParameterName.fspPN_segmentHeader,
            FSP_ParameterName.fspPN_timeoutType, FSP_ParameterName.fspPN_timerInitial,
            FSP_ParameterName.fspPN_transmissionLimit, FSP_ParameterName.fspPN_transmitterFrameSequenceNumber,
            FSP_ParameterName.fspPN_vcMuxScheme);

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
                t.section("FSP version " + version);
                lifecycle(t, provider, user, version);
            }
        }
        finally
        {
            GoldenFile.writeActual("e2e/fsp-lifecycle.txt", t.toString());
        }
        GoldenFile.check("e2e/fsp-lifecycle.txt", t.toString());
    }

    /** Provider configuration modelled on the harness procedure fsp1-provider. */
    private static void configure(SleNode.ServiceInstance provider) throws SleApiException
    {
        IFSP_SIAdmin admin = provider.admin.queryInterface(IFSP_SIAdmin.class);
        admin.setMaximumFrameLength(1024);
        admin.setMaximumPacketLength(500);
        admin.setVcMuxScheme(FSP_MuxScheme.fspMS_fifo);
        admin.setBlockingTimeout(1000);
        admin.setBlockingUsage(FSP_BlockingUsage.fspAU_permitted);
        admin.setDirectiveInvocationEnabled(SLE_YesNo.sleYN_Yes);
        admin.setSegmentHeaderPresent(SLE_YesNo.sleYN_Yes);
        admin.setApIdList(new long[] { 1, 2, 3, 4 });
        admin.setMapList(new long[] { 2, 3, 4, 1 });
        admin.setPermittedTransmissionMode(FSP_PermittedTransmissionMode.fspPTM_any);
        admin.setMaximumBufferSize(MAX_BUFFER);
        admin.setInitialProductionStatus(FSP_ProductionStatus.fspPS_configured);
        admin.setInitialDirectiveInvocationOnline(SLE_YesNo.sleYN_No);
        // required since FSP version 2 (API 3.4), not set in the harness procedure fsp1
        admin.setBitLockRequired(SLE_YesNo.sleYN_No);
        admin.setRfAvailableRequired(SLE_YesNo.sleYN_No);

        IFSP_FOPMonitor fop = provider.admin.queryInterface(IFSP_FOPMonitor.class);
        fop.setFopState(FSP_FopState.fspFS_active);
        fop.setTransmitterFrameSequenceNumber(1);
        fop.setTransmissionLimit(1);
        fop.setTimerInitial(1000);
        fop.setTimeoutType(FSP_TimeoutType.fspTT_generateAlert);
        fop.setFopSlidingWindow(3);
        fop.setMapMuxScheme(FSP_MuxScheme.fspMS_fifo);
    }

    /** CCSDS space packet: TC, no secondary header, given APID, unsegmented. */
    private static byte[] packet(int apid, int sequence)
    {
        byte[] p = new byte[16];
        p[0] = (byte) (0x10 | ((apid >> 8) & 0x07));
        p[1] = (byte) apid;
        p[2] = (byte) (0xC0 | ((sequence >> 8) & 0x3F));
        p[3] = (byte) sequence;
        int dataLength = p.length - 6 - 1;
        p[4] = (byte) (dataLength >> 8);
        p[5] = (byte) dataLength;
        for (int i = 6; i < p.length; i++)
        {
            p[i] = (byte) (sequence * 16 + i);
        }
        return p;
    }

    private static ISLE_Time time(SleNode node, int second) throws SleApiException
    {
        ISLE_Time time = node.util().createTime(ISLE_Time.class);
        time.setCDS(CdsTime.of(LocalDateTime.of(2026, 12, 1, 16, 0, second)));
        return time;
    }

    private static void lifecycle(Transcript t, SleNode providerNode, SleNode userNode, int version) throws Exception
    {
        SleNode.ServiceInstance provider = providerNode.create(FSP, version, providerNode.siiFor(FSP, version));
        configure(provider);
        provider.configCompleted();
        IFSP_SIUpdate update = provider.admin.queryInterface(IFSP_SIUpdate.class);

        SleNode.ServiceInstance user = userNode.create(FSP, version, userNode.siiFor(FSP, version));
        user.configCompleted();

        Flows.bind(t, provider, user);

        // From 'configured' the API only accepts 'operational BD' (expedited service). While
        // unbound it applies the change but reports SLE_E_STATE, so this is done once bound.
        update.productionStatusChange(FSP_ProductionStatus.fspPS_operationalBd, null, FSP_FopAlert.fspFA_noAlert,
                                      MAX_BUFFER, false);

        IFSP_Start start = user.op(IFSP_Start.class, SLE_OpType.sleOT_start);
        start.setFirstPacketId(1);
        user.invoke(start);
        IFSP_Start started = Flows.acceptNext(t, provider, IFSP_Start.class, SLE_OpType.sleOT_start);
        started.setStartProductionTime(time(providerNode, 0));
        started.setStopProductionTime(time(providerNode, 59));
        provider.respond(started);
        Flows.positiveReturn(t, user, SLE_OpType.sleOT_start);

        IFSP_TransferData td = user.op(IFSP_TransferData.class, SLE_OpType.sleOT_transferData);
        td.setPacketId(1);
        td.setTransmissionMode(FSP_TransmissionMode.fspTM_expedited);
        td.setMapId(1);
        td.setBlocking(SLE_YesNo.sleYN_No);
        td.setProcessingStartedNotification(SLE_SlduStatusNotification.sleSN_produceNotification);
        td.setRadiatedNotification(SLE_SlduStatusNotification.sleSN_produceNotification);
        td.setAcknowledgedNotification(SLE_SlduStatusNotification.sleSN_doNotProduceNotification);
        td.setData(packet(1, 0));
        user.invoke(td);
        IFSP_TransferData received = Flows.acceptNext(t, provider, IFSP_TransferData.class, SLE_OpType.sleOT_transferData);
        assertArrayEquals(packet(1, 0), received.getData());
        received.setExpectedPacketId(2);
        received.setPacketBufferAvailable(MAX_BUFFER - 16);
        provider.respond(received);
        Flows.positiveReturn(t, user, SLE_OpType.sleOT_transferData);

        // the provider application reports progress, the API turns it into ASYNC-NOTIFY
        update.packetStarted(1, FSP_TransmissionMode.fspTM_expedited, time(providerNode, 1), MAX_BUFFER - 16, true);
        update.packetRadiated(1, FSP_TransmissionMode.fspTM_expedited, time(providerNode, 2), true);
        t.op("user received ASYNC-NOTIFY", user.events.expectInvoke(IFSP_AsyncNotify.class, SLE_OpType.sleOT_asyncNotify));
        t.op("user received ASYNC-NOTIFY", user.events.expectInvoke(IFSP_AsyncNotify.class, SLE_OpType.sleOT_asyncNotify));

        for (FSP_ParameterName name : PARAMETERS)
        {
            IFSP_GetParameter gp = user.op(IFSP_GetParameter.class, SLE_OpType.sleOT_getParameter);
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
