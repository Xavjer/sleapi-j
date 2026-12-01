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
import ccsds.sle.api.isrv.icltu.ICLTU_AsyncNotify;
import ccsds.sle.api.isrv.icltu.ICLTU_GetParameter;
import ccsds.sle.api.isrv.icltu.ICLTU_SIAdmin;
import ccsds.sle.api.isrv.icltu.ICLTU_Start;
import ccsds.sle.api.isrv.icltu.ICLTU_ThrowEvent;
import ccsds.sle.api.isrv.icltu.ICLTU_TransferData;
import ccsds.sle.api.isrv.icltu.types.CLTU_NotificationMode;
import ccsds.sle.api.isrv.icltu.types.CLTU_NotificationType;
import ccsds.sle.api.isrv.icltu.types.CLTU_ParameterName;
import ccsds.sle.api.isrv.icltu.types.CLTU_PlopInEffect;
import ccsds.sle.api.isrv.icltu.types.CLTU_ProductionStatus;
import ccsds.sle.api.isrv.icltu.types.CLTU_Status;
import ccsds.sle.api.isrv.icltu.types.CLTU_UplinkStatus;
import esa.sle.verification.support.CdsTime;
import esa.sle.verification.support.GoldenFile;

/** Roadmap P0.5 for Forward CLTU. */
@Timeout(180)
class CltuEndToEndTest
{
    private static final SLE_ApplicationIdentifier CLTU = SLE_ApplicationIdentifier.sleAI_fwdCltu;

    private static final int CLTUS = 3;

    private static final long MAX_BUFFER = 1024;

    /** Answered from the configuration in every version (encoding of all others: P0.4). */
    private static final List<CLTU_ParameterName> PARAMETERS = List.of(
            CLTU_ParameterName.cltuPN_bitLockRequired, CLTU_ParameterName.cltuPN_deliveryMode,
            CLTU_ParameterName.cltuPN_expectedSlduIdentification, CLTU_ParameterName.cltuPN_expectedEventInvocationId,
            CLTU_ParameterName.cltuPN_maximumSlduLength, CLTU_ParameterName.cltuPN_modulationFrequency,
            CLTU_ParameterName.cltuPN_modulationIndex, CLTU_ParameterName.cltuPN_plopInEffect,
            CLTU_ParameterName.cltuPN_reportingCycle, CLTU_ParameterName.cltuPN_returnTimeoutPeriod,
            CLTU_ParameterName.cltuPN_rfAvailableRequired, CLTU_ParameterName.cltuPN_subcarrierToBitRateRatio);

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
                t.section("CLTU version " + version);
                lifecycle(t, provider, user, version);
            }
        }
        finally
        {
            GoldenFile.writeActual("e2e/cltu-lifecycle.txt", t.toString());
        }
        GoldenFile.check("e2e/cltu-lifecycle.txt", t.toString());
    }

    /** Production parameters as in the harness procedure cltu1 (both sides configure them). */
    private static void configure(ICLTU_SIAdmin admin)
    {
        admin.setBitLockRequired(SLE_YesNo.sleYN_Yes);
        admin.setMaximumSlduLength(512);
        admin.setModulationFrequency(112);
        admin.setModulationIndex(2);
        admin.setPlopInEffect(CLTU_PlopInEffect.cltuPIE_plop1);
        admin.setRfAvailableRequired(SLE_YesNo.sleYN_Yes);
        admin.setSubcarrierToBitRateRatio(221);
        admin.setMaximumBufferSize(MAX_BUFFER);
        admin.setInitialProductionStatus(CLTU_ProductionStatus.cltuPS_operational);
        admin.setInitialUplinkStatus(CLTU_UplinkStatus.cltuUS_nominal);
        admin.setNotificationMode(CLTU_NotificationMode.cltuNM_immediate);
        admin.setAcquisitionSequenceLength(10);
    }

    private static byte[] cltu(int i)
    {
        byte[] data = new byte[24];
        data[0] = (byte) 0xEB;
        data[1] = (byte) 0x90;
        for (int b = 2; b < data.length; b++)
        {
            data[b] = (byte) (i * 32 + b);
        }
        return data;
    }

    private static ISLE_Time time(SleNode node, int second) throws SleApiException
    {
        ISLE_Time time = node.util().createTime(ISLE_Time.class);
        time.setCDS(CdsTime.of(LocalDateTime.of(2026, 12, 1, 15, 0, second)));
        return time;
    }

    private static void lifecycle(Transcript t, SleNode providerNode, SleNode userNode, int version) throws Exception
    {
        SleNode.ServiceInstance provider = providerNode.create(CLTU, version, providerNode.siiFor(CLTU, version));
        configure(provider.admin.queryInterface(ICLTU_SIAdmin.class));
        provider.admin.configCompleted();

        SleNode.ServiceInstance user = userNode.create(CLTU, version, userNode.siiFor(CLTU, version));
        configure(user.admin.queryInterface(ICLTU_SIAdmin.class));
        user.admin.configCompleted();

        Flows.bind(t, provider, user);

        ICLTU_Start start = user.op(ICLTU_Start.class, SLE_OpType.sleOT_start);
        start.setFirstCltuId(1);
        user.invoke(start);
        ICLTU_Start started = Flows.acceptNext(t, provider, ICLTU_Start.class, SLE_OpType.sleOT_start);
        started.setStartProductionTime(time(providerNode, 0));
        provider.respond(started);
        Flows.positiveReturn(t, user, SLE_OpType.sleOT_start);

        for (int i = 0; i < CLTUS; i++)
        {
            ICLTU_TransferData td = user.op(ICLTU_TransferData.class, SLE_OpType.sleOT_transferData);
            td.setCltuId(i + 1);
            td.setData(cltu(i));
            td.setRadiationNotification(SLE_SlduStatusNotification.sleSN_produceNotification);
            td.setDelayTime(0);
            user.invoke(td);
            ICLTU_TransferData received = Flows.acceptNext(t, provider, ICLTU_TransferData.class,
                                                           SLE_OpType.sleOT_transferData);
            assertArrayEquals(cltu(i), received.getData(), "CLTU " + (i + 1));
            received.setExpectedCltuId(i + 2);
            received.setCltuBufferAvailable(MAX_BUFFER - 24L * (i + 1));
            provider.respond(received);
            Flows.positiveReturn(t, user, SLE_OpType.sleOT_transferData);
        }

        ICLTU_AsyncNotify radiated = provider.op(ICLTU_AsyncNotify.class, SLE_OpType.sleOT_asyncNotify);
        radiated.setNotificationType(CLTU_NotificationType.cltuNT_cltuRadiated);
        radiated.setCltuLastProcessed(CLTUS);
        radiated.setRadiationStartTime(time(providerNode, 10));
        radiated.setRadiationStopTime(time(providerNode, 11));
        radiated.setCltuStatus(CLTU_Status.cltuST_radiated);
        radiated.setCltuLastOk(CLTUS);
        radiated.setProductionStatus(CLTU_ProductionStatus.cltuPS_operational);
        radiated.setUplinkStatus(CLTU_UplinkStatus.cltuUS_nominal);
        provider.invoke(radiated);
        t.op("user received ASYNC-NOTIFY", user.events.expectInvoke(ICLTU_AsyncNotify.class, SLE_OpType.sleOT_asyncNotify));

        ICLTU_ThrowEvent event = user.op(ICLTU_ThrowEvent.class, SLE_OpType.sleOT_throwEvent);
        event.setEventId(5);
        event.setEventInvocationId(0);
        event.setEventQualifier(new byte[] { 1, 2, 3 });
        user.invoke(event);
        ICLTU_ThrowEvent thrown = Flows.acceptNext(t, provider, ICLTU_ThrowEvent.class, SLE_OpType.sleOT_throwEvent);
        thrown.setExpectedEventInvocationId(1);
        provider.respond(thrown);
        Flows.positiveReturn(t, user, SLE_OpType.sleOT_throwEvent);

        for (CLTU_ParameterName name : PARAMETERS)
        {
            ICLTU_GetParameter gp = user.op(ICLTU_GetParameter.class, SLE_OpType.sleOT_getParameter);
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
