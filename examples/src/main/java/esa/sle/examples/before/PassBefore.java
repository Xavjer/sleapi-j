package esa.sle.examples.before;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import ccsds.sle.api.isle.exception.HRESULT;
import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.iapl.ISLE_Reporter;
import ccsds.sle.api.isle.iapl.ISLE_ServiceInform;
import ccsds.sle.api.isle.iapl.ISLE_TimeSource;
import ccsds.sle.api.isle.iop.ISLE_Bind;
import ccsds.sle.api.isle.iop.ISLE_ConfirmedOperation;
import ccsds.sle.api.isle.iop.ISLE_Operation;
import ccsds.sle.api.isle.iop.ISLE_PeerAbort;
import ccsds.sle.api.isle.iop.ISLE_Stop;
import ccsds.sle.api.isle.iop.ISLE_Unbind;
import ccsds.sle.api.isle.iscm.IUnknown;
import ccsds.sle.api.isle.ise.ISLE_SIAdmin;
import ccsds.sle.api.isle.ise.ISLE_SIOpFactory;
import ccsds.sle.api.isle.ise.ISLE_ServiceInitiate;
import ccsds.sle.api.isle.it.SLE_Alarm;
import ccsds.sle.api.isle.it.SLE_AppRole;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.it.SLE_BindRole;
import ccsds.sle.api.isle.it.SLE_Component;
import ccsds.sle.api.isle.it.SLE_LogMessageType;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isle.it.SLE_PeerAbortDiagnostic;
import ccsds.sle.api.isle.it.SLE_Result;
import ccsds.sle.api.isle.it.SLE_SIState;
import ccsds.sle.api.isle.it.SLE_SlduStatusNotification;
import ccsds.sle.api.isle.it.SLE_UnbindReason;
import ccsds.sle.api.isle.iutl.ISLE_SII;
import ccsds.sle.api.isle.iutl.ISLE_Time;
import ccsds.sle.api.isle.iutl.ISLE_UtilFactory;
import ccsds.sle.api.isrv.icltu.ICLTU_AsyncNotify;
import ccsds.sle.api.isrv.icltu.ICLTU_Start;
import ccsds.sle.api.isrv.icltu.ICLTU_TransferData;
import ccsds.sle.api.isrv.icltu.types.CLTU_NotificationType;
import ccsds.sle.api.isrv.iraf.IRAF_Start;
import ccsds.sle.api.isrv.iraf.IRAF_TransferData;
import ccsds.sle.api.isrv.iraf.types.RAF_RequestedFrameQuality;
import esa.sle.examples.Pass;
import esa.sle.impl.eapi.bld.ESLE_APIBuilder;

/**
 * BEFORE: one pass on the CCSDS API, written the way an application of ESA's SLE API 5.1.8 had to.
 * Receive telemetry frames over RAF, then uplink telecommands over CLTU and wait until the station
 * reports them radiated.
 * <p>
 * What the application provides itself: two configuration files on disk ({@code user-se.cfg} and
 * {@code user-proxy.cfg}), a reporter for the API's messages, a time source that returns CCSDS CDS
 * bytes, and per service instance an {@link ISLE_ServiceInform} that the API calls on its own
 * threads. Every operation is created from a factory, reached through {@code queryInterface}, sent
 * with a sequence count the application keeps, and answered through the inform, where the
 * application checks the result itself. Times are CDS byte arrays.
 * <p>
 * The CCSDS API is unchanged in 6.0.0: this class compiles and runs against the fork as it did
 * against 5.1.8.
 */
public final class PassBefore
{
    /** Must match REMOTE_PEERS in the proxy file. */
    static final String PROVIDER_ID = "SLE-PROVIDER";

    /** Must match FOREIGN_LOGICAL_PORTS in the proxy file. */
    static final String PORT = "TM_TC_PORT";

    private static final int VERSION = 5;

    private static final int RETURN_TIMEOUT_SECONDS = 30;

    private static final long WAIT_SECONDS = 30;

    /** The first CLTU of the session gets this identifier; the application numbers the rest. */
    private static final long FIRST_CLTU_ID = 0;

    private static final Instant CDS_EPOCH = Instant.parse("1958-01-01T00:00:00Z");

    private PassBefore()
    {
    }

    /** {@code PassBefore <service element file> <proxy file> <frames>}: the files as in this package. */
    public static void main(String[] args) throws SleApiException, InterruptedException
    {
        Pass.Result result = run(Path.of(args[0]), Path.of(args[1]), Integer.parseInt(args[2]),
                                 List.of(new byte[] { (byte) 0xEB, (byte) 0x90, 0x01 }));
        System.out.println(result);
    }

    public static Pass.Result run(Path seConfig, Path proxyConfig, int frames, List<byte[]> cltus)
            throws SleApiException, InterruptedException
    {
        ESLE_APIBuilder builder = ESLE_APIBuilder.getESLEAPIBuilder();
        check(builder.initialise(seConfig.toString(), proxyConfig.toString(), new Reporter(),
                                 SLE_BindRole.sleBR_initiator, new CdsTimeSource()), "initialise");
        try
        {
            check(builder.start(), "start");
            List<Pass.Frame> received = receiveFrames(builder, frames);
            List<Long> radiated = uplink(builder, cltus);
            return new Pass.Result(received, radiated);
        }
        finally
        {
            builder.terminate();
            builder.shutdown();
        }
    }

    private static List<Pass.Frame> receiveFrames(ESLE_APIBuilder builder, int frames)
            throws SleApiException, InterruptedException
    {
        ServiceInstance raf = ServiceInstance.create(builder, SLE_ApplicationIdentifier.sleAI_rtnAllFrames, Pass.RAF_SII);
        try
        {
            raf.invoke(raf.create(ISLE_Bind.class, SLE_OpType.sleOT_bind));
            raf.awaitReturn(SLE_OpType.sleOT_bind);

            IRAF_Start start = raf.create(IRAF_Start.class, SLE_OpType.sleOT_start);
            start.setRequestedFrameQuality(RAF_RequestedFrameQuality.rafRQ_allFrames);
            // online delivery: no start and stop time
            raf.invoke(start);
            raf.awaitReturn(SLE_OpType.sleOT_start);

            List<Pass.Frame> received = new ArrayList<>();
            while (received.size() < frames)
            {
                ISLE_Operation op = raf.awaitInvoke();
                // each frame arrives as a TRANSFER-DATA (the API takes the TRANSFER-BUFFER apart);
                // SYNC-NOTIFY would report loss of lock, production status and end of data
                if (op.getOperationType() == SLE_OpType.sleOT_transferData)
                {
                    IRAF_TransferData frame = op.queryInterface(IRAF_TransferData.class);
                    received.add(new Pass.Frame(instant(frame.getEarthReceiveTime()), frame.getData()));
                }
            }

            raf.invoke(raf.create(ISLE_Stop.class, SLE_OpType.sleOT_stop));
            raf.awaitReturn(SLE_OpType.sleOT_stop);
            ISLE_Unbind unbind = raf.create(ISLE_Unbind.class, SLE_OpType.sleOT_unbind);
            unbind.setUnbindReason(SLE_UnbindReason.sleUBR_end);
            raf.invoke(unbind);
            raf.awaitReturn(SLE_OpType.sleOT_unbind);
            return received;
        }
        finally
        {
            raf.release();
        }
    }

    private static List<Long> uplink(ESLE_APIBuilder builder, List<byte[]> cltus)
            throws SleApiException, InterruptedException
    {
        ServiceInstance cltu = ServiceInstance.create(builder, SLE_ApplicationIdentifier.sleAI_fwdCltu, Pass.CLTU_SII);
        try
        {
            cltu.invoke(cltu.create(ISLE_Bind.class, SLE_OpType.sleOT_bind));
            cltu.awaitReturn(SLE_OpType.sleOT_bind);

            ICLTU_Start start = cltu.create(ICLTU_Start.class, SLE_OpType.sleOT_start);
            start.setFirstCltuId(FIRST_CLTU_ID);
            cltu.invoke(start);
            cltu.awaitReturn(SLE_OpType.sleOT_start);

            long id = FIRST_CLTU_ID;
            for (byte[] data : cltus)
            {
                ICLTU_TransferData transfer = cltu.create(ICLTU_TransferData.class, SLE_OpType.sleOT_transferData);
                transfer.setCltuId(id++);
                transfer.setData(data);
                transfer.setDelayTime(0);
                transfer.setRadiationNotification(SLE_SlduStatusNotification.sleSN_produceNotification);
                cltu.invoke(transfer);
                cltu.awaitReturn(SLE_OpType.sleOT_transferData);
            }

            List<Long> radiated = new ArrayList<>();
            while (radiated.size() < cltus.size())
            {
                ISLE_Operation op = cltu.awaitInvoke();
                if (op.getOperationType() == SLE_OpType.sleOT_asyncNotify)
                {
                    ICLTU_AsyncNotify notify = op.queryInterface(ICLTU_AsyncNotify.class);
                    if (notify.getNotificationType() == CLTU_NotificationType.cltuNT_cltuRadiated)
                    {
                        radiated.add(notify.getCltuLastProcessed());
                    }
                }
            }

            cltu.invoke(cltu.create(ISLE_Stop.class, SLE_OpType.sleOT_stop));
            cltu.awaitReturn(SLE_OpType.sleOT_stop);
            ISLE_Unbind unbind = cltu.create(ISLE_Unbind.class, SLE_OpType.sleOT_unbind);
            unbind.setUnbindReason(SLE_UnbindReason.sleUBR_end);
            cltu.invoke(unbind);
            cltu.awaitReturn(SLE_OpType.sleOT_unbind);
            return radiated;
        }
        finally
        {
            cltu.release();
        }
    }

    private static void check(HRESULT rc, String step)
    {
        if (rc != HRESULT.S_OK)
        {
            throw new IllegalStateException(step + " failed: " + rc);
        }
    }

    /**
     * A service instance with what the application keeps for it: its interfaces, its inform and
     * the sequence count of the operations it sends.
     */
    private static final class ServiceInstance
    {
        private final ESLE_APIBuilder builder;

        private final ISLE_SIAdmin admin;

        private final ISLE_ServiceInitiate initiate;

        private final ISLE_SIOpFactory ops;

        private final Inform inform;

        private long seq = 1;

        private ServiceInstance(ESLE_APIBuilder builder, ISLE_SIAdmin admin, Inform inform)
        {
            this.builder = builder;
            this.admin = admin;
            this.initiate = admin.queryInterface(ISLE_ServiceInitiate.class);
            this.ops = admin.queryInterface(ISLE_SIOpFactory.class);
            this.inform = inform;
        }

        static ServiceInstance create(ESLE_APIBuilder builder, SLE_ApplicationIdentifier service, String sii)
                throws SleApiException
        {
            Inform inform = new Inform();
            ISLE_SIAdmin admin = builder.getSIFactory().createServiceInstance(ISLE_SIAdmin.class, service, VERSION,
                                                                              SLE_AppRole.sleAR_user, inform);
            try
            {
                ISLE_UtilFactory util = builder.getUtilFactory();
                ISLE_SII id = util.createSII(ISLE_SII.class);
                id.setAsciiForm(sii);
                admin.setServiceInstanceId(id);
                admin.setPeerIdentifier(PROVIDER_ID);
                admin.setResponderPortIdentifier(PORT);
                admin.setReturnTimeout(RETURN_TIMEOUT_SECONDS);
                Instant now = Instant.now();
                admin.setProvisionPeriod(util.createTime(ISLE_Time.class, cds(now.minus(Duration.ofHours(1)))),
                                         util.createTime(ISLE_Time.class, cds(now.plus(Duration.ofDays(1)))));
                admin.configCompleted();
                return new ServiceInstance(builder, admin, inform);
            }
            catch (SleApiException | RuntimeException e)
            {
                builder.getSIFactory().destroyServiceInstance(admin);
                throw e;
            }
        }

        <T extends ISLE_Operation> T create(Class<T> iid, SLE_OpType type) throws SleApiException
        {
            return this.ops.createOperation(iid, type);
        }

        void invoke(ISLE_Operation op) throws SleApiException
        {
            this.initiate.initiateOpInvoke(op, this.seq++);
        }

        /** The return of the operation sent last; anything but a positive result ends the pass. */
        ISLE_ConfirmedOperation awaitReturn(SLE_OpType type) throws InterruptedException
        {
            ISLE_ConfirmedOperation op = this.inform.returns.poll(WAIT_SECONDS, TimeUnit.SECONDS);
            if (op == null)
            {
                throw new IllegalStateException("no " + type + " return within " + WAIT_SECONDS + " s"
                                                + this.inform.abortText());
            }
            if (op.getOperationType() != type)
            {
                throw new IllegalStateException("expected the return of " + type + ", got " + op.getOperationType());
            }
            if (op.getResult() != SLE_Result.sleRES_positive)
            {
                throw new IllegalStateException(type + " rejected: " + op.print(512));
            }
            return op;
        }

        /** The next operation the provider invoked: data and notifications. */
        ISLE_Operation awaitInvoke() throws InterruptedException
        {
            ISLE_Operation op = this.inform.invokes.poll(WAIT_SECONDS, TimeUnit.SECONDS);
            if (op == null)
            {
                throw new IllegalStateException("nothing from the provider within " + WAIT_SECONDS + " s"
                                                + this.inform.abortText());
            }
            if (op.getOperationType() == SLE_OpType.sleOT_peerAbort)
            {
                throw new IllegalStateException("the provider aborted the association");
            }
            return op;
        }

        /** Aborts the association if it is still there, then hands the service instance back. */
        void release() throws SleApiException
        {
            if (this.initiate.getSIState() != SLE_SIState.sleSIS_unbound)
            {
                ISLE_PeerAbort abort = create(ISLE_PeerAbort.class, SLE_OpType.sleOT_peerAbort);
                abort.setPeerAbortDiagnostic(SLE_PeerAbortDiagnostic.slePAD_operationalRequirement);
                invoke(abort);
            }
            this.builder.getSIFactory().destroyServiceInstance(this.admin);
        }
    }

    /**
     * Called by the API on its own threads. Nothing is done here but handing the operations over
     * to the application's thread.
     */
    private static final class Inform implements ISLE_ServiceInform
    {
        final BlockingQueue<ISLE_Operation> invokes = new LinkedBlockingQueue<>();

        final BlockingQueue<ISLE_ConfirmedOperation> returns = new LinkedBlockingQueue<>();

        private volatile byte[] protocolAbort;

        @Override
        public void informOpInvoke(ISLE_Operation op, long seqCount)
        {
            this.invokes.add(op);
        }

        @Override
        public void informOpReturn(ISLE_ConfirmedOperation op, long seqCount)
        {
            this.returns.add(op);
        }

        @Override
        public void resumeDataTransfer()
        {
            // only providers send data
        }

        @Override
        public void provisionPeriodEnds()
        {
            // the pass is over long before
        }

        @Override
        public void protocolAbort(byte[] diagnostic)
        {
            this.protocolAbort = diagnostic == null ? new byte[0] : diagnostic.clone();
        }

        String abortText()
        {
            return this.protocolAbort == null ? "" : "; the association broke (protocol abort)";
        }

        @Override
        public <T extends IUnknown> T queryInterface(Class<T> iid)
        {
            return iid.isInstance(this) ? iid.cast(this) : null;
        }
    }

    /** Where the API's log messages and alarms go. */
    private static final class Reporter implements ISLE_Reporter
    {
        private static final Logger LOG = System.getLogger(PassBefore.class.getName());

        @Override
        public void logRecord(SLE_Component component, ISLE_SII sii, SLE_LogMessageType type, long messageId,
                              String message)
        {
            LOG.log(Level.DEBUG, "{0} {1} {2}: {3}", component, type, messageId, message);
        }

        @Override
        public void notify(SLE_Alarm alarm, SLE_Component component, ISLE_SII sii, long messageId, String message)
        {
            LOG.log(Level.WARNING, "{0} {1} {2}: {3}", alarm, component, messageId, message);
        }

        @Override
        public <T extends IUnknown> T queryInterface(Class<T> iid)
        {
            return iid.isInstance(this) ? iid.cast(this) : null;
        }
    }

    /** The clock of the API, in CDS. */
    private static final class CdsTimeSource implements ISLE_TimeSource
    {
        @Override
        public byte[] getCurrentTime()
        {
            return cds(Instant.now());
        }

        @Override
        public <T extends IUnknown> T queryInterface(Class<T> iid)
        {
            return iid.isInstance(this) ? iid.cast(this) : null;
        }
    }

    /**
     * CCSDS day segmented time: days since 1958 (2 octets), millisecond of the day (4), microsecond
     * of the millisecond (2).
     */
    private static byte[] cds(Instant time)
    {
        long micros = ChronoUnit.MICROS.between(CDS_EPOCH, time);
        long microsOfDay = micros % 86_400_000_000L;
        return ByteBuffer.allocate(8)
                .putShort((short) (micros / 86_400_000_000L))
                .putInt((int) (microsOfDay / 1_000))
                .putShort((short) (microsOfDay % 1_000))
                .array();
    }

    private static Instant instant(ISLE_Time time)
    {
        ByteBuffer cds = ByteBuffer.wrap(time.getCDS());
        return CDS_EPOCH.plus(Short.toUnsignedLong(cds.getShort()), ChronoUnit.DAYS)
                .plusMillis(Integer.toUnsignedLong(cds.getInt()))
                .plus(Short.toUnsignedLong(cds.getShort()), ChronoUnit.MICROS);
    }
}
