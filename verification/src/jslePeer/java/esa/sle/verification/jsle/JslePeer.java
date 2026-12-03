package esa.sle.verification.jsle;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

import org.yamcs.jsle.AntennaId;
import org.yamcs.jsle.AuthLevel;
import org.yamcs.jsle.CcsdsTime;
import org.yamcs.jsle.Constants.ApplicationIdentifier;
import org.yamcs.jsle.Constants.CltuThrowEventDiagnostics;
import org.yamcs.jsle.Constants.DeliveryMode;
import org.yamcs.jsle.Constants.ForwardDuStatus;
import org.yamcs.jsle.Constants.FrameQuality;
import org.yamcs.jsle.Constants.LockStatus;
import org.yamcs.jsle.Constants.ProductionStatus;
import org.yamcs.jsle.Constants.UnbindReason;
import org.yamcs.jsle.GVCID;
import org.yamcs.jsle.Isp1Authentication;
import org.yamcs.jsle.Isp1Handler;
import org.yamcs.jsle.ParameterName;
import org.yamcs.jsle.RacfSleMonitor;
import org.yamcs.jsle.SleParameter;
import org.yamcs.jsle.State;
import org.yamcs.jsle.provider.CltuServiceProvider;
import org.yamcs.jsle.provider.FrameSink;
import org.yamcs.jsle.provider.FrameSource;
import org.yamcs.jsle.provider.RacfServiceProvider;
import org.yamcs.jsle.provider.RafServiceProvider;
import org.yamcs.jsle.provider.RcfServiceProvider;
import org.yamcs.jsle.provider.ServiceInitializer.ServiceInitResult;
import org.yamcs.jsle.provider.SleProvider;
import org.yamcs.jsle.user.AbstractServiceUserHandler;
import org.yamcs.jsle.user.CltuServiceUserHandler;
import org.yamcs.jsle.user.CltuSleMonitor;
import org.yamcs.jsle.user.FrameConsumer;
import org.yamcs.jsle.user.RacfStatusReport;
import org.yamcs.jsle.user.RafServiceUserHandler;
import org.yamcs.jsle.user.RcfServiceUserHandler;
import org.yamcs.jsle.user.SleAttributes;

import ccsds.sle.transfer.service.cltu.outgoing.pdus.CltuAsyncNotifyInvocation;
import ccsds.sle.transfer.service.cltu.outgoing.pdus.CltuStatusReportInvocation;
import ccsds.sle.transfer.service.cltu.structures.DiagnosticCltuTransferData;
import io.netty.bootstrap.Bootstrap;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.channel.socket.nio.NioSocketChannel;
import io.netty.handler.codec.LengthFieldBasedFrameDecoder;
import io.netty.util.internal.logging.InternalLoggerFactory;
import io.netty.util.internal.logging.JdkLoggerFactory;

/**
 * The jsle side of the interoperability tests (roadmap P0.6), run as its own JVM because jsle ships
 * classes with the same names as the ASN.1 classes of this library.
 * <p>
 * Arguments are {@code key=value} pairs: {@code role} (provider or user), {@code service} (raf, rcf,
 * cltu), {@code version}, {@code port}, {@code sii}, {@code responderPort}, {@code user} and
 * {@code provider} (both {@code id:hexpassword}). Everything the peer sees goes to standard output
 * as one line per event; the test compares it with a golden transcript.
 */
public final class JslePeer
{
    private static final long STEP_TIMEOUT_SECONDS = 30;

    private static final int FRAMES = 3;

    /** 2020-06-01 in days since 1958-01-01, the CCSDS epoch; far from any run, so never taken for "now". */
    private static final int DAY = (int) (LocalDate.of(2020, 6, 1).toEpochDay() + CcsdsTime.NUM_DAYS_1958_1970);

    private static final List<ParameterName> RAF_PARAMETERS = List.of(ParameterName.bufferSize,
            ParameterName.deliveryMode, ParameterName.latencyLimit, ParameterName.reportingCycle,
            ParameterName.requestedFrameQuality, ParameterName.returnTimeoutPeriod);

    private static final List<ParameterName> RCF_PARAMETERS = List.of(ParameterName.bufferSize,
            ParameterName.deliveryMode, ParameterName.latencyLimit, ParameterName.reportingCycle,
            ParameterName.requestedGvcid, ParameterName.returnTimeoutPeriod);

    private static final List<ParameterName> CLTU_PARAMETERS = List.of(ParameterName.bitLockRequired,
            ParameterName.deliveryMode, ParameterName.expectedSlduIdentification,
            ParameterName.expectedEventInvocationIdentification, ParameterName.maximumSlduLength,
            ParameterName.reportingCycle, ParameterName.returnTimeoutPeriod);

    private final Map<String, String> args;

    private final String service;

    private final int version;

    private JslePeer(Map<String, String> args)
    {
        this.args = args;
        this.service = args.get("service");
        this.version = Integer.parseInt(args.get("version"));
    }

    public static void main(String[] argv)
    {
        Map<String, String> args = new LinkedHashMap<>();
        for (String a : argv)
        {
            int eq = a.indexOf('=');
            args.put(a.substring(0, eq), a.substring(eq + 1));
        }
        logWarningsToStdout();
        int status = 0;
        try
        {
            JslePeer peer = new JslePeer(args);
            if ("provider".equals(args.get("role")))
            {
                peer.provide();
            }
            else
            {
                peer.use();
            }
        }
        catch (Throwable e)
        {
            Throwable cause = e instanceof ExecutionException ? e.getCause() : e;
            out("failed: " + cause);
            status = 1;
        }
        out("done");
        System.out.flush();
        System.exit(status);
    }

    // ---------------------------------------------------------------- provider

    private void provide() throws Exception
    {
        CountDownLatch disconnected = new CountDownLatch(1);
        EventLoopGroup group = new NioEventLoopGroup(1);
        try
        {
            ServerBootstrap b = new ServerBootstrap().group(group).channel(NioServerSocketChannel.class);
            b.childHandler(new ChannelInitializer<SocketChannel>()
            {
                @Override
                protected void initChannel(SocketChannel ch)
                {
                    SleProvider provider = new SleProvider(initiator -> {
                        out("authentication requested for " + initiator);
                        return initiator.equals(id("user")) ? providerAuth() : null;
                    }, id("provider"), JslePeer.this::serviceInstance);
                    provider.setAuthLevel(AuthLevel.ALL);
                    provider.addMonitor(new Monitor(disconnected));
                    pipeline(ch, false, provider);
                }
            });
            b.bind(Integer.parseInt(this.args.get("port"))).sync();
            out("listening");
            if (!disconnected.await(5, TimeUnit.MINUTES))
            {
                out("still connected after 5 minutes");
            }
        }
        finally
        {
            group.shutdownGracefully(0, 1, TimeUnit.SECONDS).sync();
        }
    }

    private ServiceInitResult serviceInstance(String initiatorId, String responderPortId,
                                              ApplicationIdentifier appId, String sii)
    {
        out("BIND from " + initiatorId + " to port " + responderPortId + ", " + appId + ", " + sii);
        ServiceInitResult r = new ServiceInitResult();
        r.success = true;
        r.name = this.service;
        r.sleService = switch (this.service)
        {
        case "raf" -> new RafServiceProvider(new Frames());
        case "rcf" -> rcfProvider(this.version);
        case "cltu" -> cltuProvider(this.version);
        default -> throw new IllegalArgumentException(this.service);
        };
        return r;
    }

    /**
     * Virtual channel 1 of spacecraft 100 (TM frames), from SLE version 6 of spacecraft 40000 (USLP
     * frames).
     */
    private static GVCID channel(int version)
    {
        return version >= 6 ? new GVCID(12, 40000, 1) : new GVCID(0, 100, 1);
    }

    /** Permits the virtual channel the user requests, which the permitted GVCID set then lists. */
    private static RcfServiceProvider rcfProvider(int version)
    {
        RcfServiceProvider rsp = new RcfServiceProvider(new Frames());
        rsp.getParameters().addPermittedGvcid(channel(version));
        return rsp;
    }

    /** With the CLCW parameters configured: versions 2 to 4 have no 'not configured' for them. */
    private static CltuServiceProvider cltuProvider(int version)
    {
        CltuServiceProvider csp = new CltuServiceProvider(new Uplink());
        csp.getParameters().setClcwGlobalVcId(channel(version));
        csp.getParameters().setClcwPhysicalChannel("S-band 1");
        return csp;
    }

    /** Sends {@link #FRAMES} frames once a START has been accepted. */
    private static final class Frames implements FrameSource
    {
        @Override
        public void startup()
        {
        }

        @Override
        public void shutdown()
        {
        }

        @Override
        public CompletableFuture<Integer> start(RacfServiceProvider rsp, CcsdsTime start, CcsdsTime stop)
        {
            out("START from " + start + " to " + stop);
            // the START return is sent on the channel's event loop as soon as this future completes;
            // writes from another thread are queued behind it
            Thread.ofPlatform().name("jsle-peer-frames").start(() -> {
                for (int i = 0; i < FRAMES; i++)
                {
                    byte[] data = frame(i);
                    rsp.sendFrame(new CcsdsTime(DAY, i * 1_000_000_000_000L), FrameQuality.good, 0, data, 0,
                                  data.length);
                }
                out("sent " + FRAMES + " frames");
            });
            return CompletableFuture.completedFuture(-1);
        }

        @Override
        public void stop(RacfServiceProvider rsp)
        {
            out("STOP");
        }
    }

    /** Radiates every CLTU immediately. */
    private static final class Uplink implements FrameSink
    {
        @Override
        public void startup()
        {
        }

        @Override
        public void shutdown()
        {
        }

        @Override
        public int start(CltuServiceProvider csp)
        {
            out("CLTU START");
            return -1;
        }

        @Override
        public int stop(CltuServiceProvider csp)
        {
            out("CLTU STOP");
            return -1;
        }

        @Override
        public UplinkResult uplink(byte[] cltuData)
        {
            out("uplink " + HexFormat.of().formatHex(cltuData));
            UplinkResult r = new UplinkResult();
            r.startTime = new CcsdsTime(DAY, 0);
            r.stopTime = new CcsdsTime(DAY, 1_000_000_000_000L);
            r.cltuStatus = ForwardDuStatus.radiated;
            return r;
        }

        @Override
        public CltuThrowEventDiagnostics throwEvent(int evId, byte[] eventQualifier)
        {
            out("THROW-EVENT " + evId + " " + HexFormat.of().formatHex(eventQualifier));
            return null;
        }
    }

    // ---------------------------------------------------------------- user

    private void use() throws Exception
    {
        CountDownLatch disconnected = new CountDownLatch(1);
        CountDownLatch frames = new CountDownLatch(FRAMES);
        Isp1Authentication auth = new Isp1Authentication(id("user"), password("user"), id("provider"),
                                                         password("provider"), hash());
        SleAttributes attr = new SleAttributes(this.args.get("responderPort"), id("user"), this.args.get("sii"));
        Monitor monitor = new Monitor(disconnected);
        AbstractServiceUserHandler handler = switch (this.service)
        {
        case "raf" -> {
            RafServiceUserHandler h = new RafServiceUserHandler(auth, attr, DeliveryMode.rtnTimelyOnline,
                                                                new Consumer(frames));
            h.addMonitor(monitor);
            yield h;
        }
        case "rcf" -> {
            RcfServiceUserHandler h = new RcfServiceUserHandler(auth, attr, DeliveryMode.rtnTimelyOnline,
                                                                new Consumer(frames));
            h.addMonitor(monitor);
            yield h;
        }
        case "cltu" -> {
            CltuServiceUserHandler h = new CltuServiceUserHandler(auth, attr);
            h.addMonitor(monitor);
            yield h;
        }
        default -> throw new IllegalArgumentException(this.service);
        };
        handler.setVersionNumber(this.version);
        handler.setAuthLevel(AuthLevel.ALL);
        handler.setReturnTimeoutSec((int) STEP_TIMEOUT_SECONDS);

        EventLoopGroup group = new NioEventLoopGroup(1);
        try
        {
            Bootstrap b = new Bootstrap().group(group).channel(NioSocketChannel.class);
            b.handler(new ChannelInitializer<SocketChannel>()
            {
                @Override
                protected void initChannel(SocketChannel ch)
                {
                    pipeline(ch, true, handler);
                }
            });
            Channel channel = b.connect("127.0.0.1", Integer.parseInt(this.args.get("port"))).sync().channel();

            step("BIND", handler.bind());
            switch (this.service)
            {
            case "raf" -> {
                RafServiceUserHandler raf = (RafServiceUserHandler) handler;
                step("START", raf.start());
                awaitFrames(frames);
                for (ParameterName p : RAF_PARAMETERS)
                {
                    parameter(p, raf.getParameter(p.id()));
                }
                step("SCHEDULE-STATUS-REPORT immediately", raf.requestStatusReport());
                step("SCHEDULE-STATUS-REPORT", raf.schedulePeriodicStatusReport(10));
            }
            case "rcf" -> {
                RcfServiceUserHandler rcf = (RcfServiceUserHandler) handler;
                step("START", rcf.start(channel(this.version)));
                awaitFrames(frames);
                for (ParameterName p : RCF_PARAMETERS)
                {
                    parameter(p, rcf.getParameter(p.id()));
                }
                step("SCHEDULE-STATUS-REPORT immediately", rcf.requestStatusReport());
                step("SCHEDULE-STATUS-REPORT", rcf.schedulePeriodicStatusReport(10));
            }
            default -> {
                CltuServiceUserHandler cltu = (CltuServiceUserHandler) handler;
                step("START", cltu.start());
                for (int i = 0; i < 2; i++)
                {
                    // one at a time, announced before it is sent, so the output order is fixed
                    monitor.expectCltus(1);
                    out("CLTU-TRANSFER-DATA " + HexFormat.of().formatHex(cltu(i)));
                    cltu.transferCltu(cltu(i));
                    monitor.awaitCltus();
                }
                step("THROW-EVENT", cltu.throwEvent(7, new byte[] { 1, 2, 3 }));
                for (ParameterName p : CLTU_PARAMETERS)
                {
                    parameter(p, cltu.getParameter(p));
                }
                step("SCHEDULE-STATUS-REPORT immediately", cltu.requestStatusReport());
                step("SCHEDULE-STATUS-REPORT", cltu.schedulePeriodicStatusReport(10));
            }
            }
            step("STOP-STATUS-REPORT", handler.stopPeriodicStatusReport());
            step("STOP", handler.stop());
            step("UNBIND", handler.unbind(UnbindReason.END));
            channel.close().sync();
            disconnected.await(STEP_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }
        finally
        {
            group.shutdownGracefully(0, 1, TimeUnit.SECONDS).sync();
        }
    }

    private static void awaitFrames(CountDownLatch frames) throws InterruptedException
    {
        if (!frames.await(STEP_TIMEOUT_SECONDS, TimeUnit.SECONDS))
        {
            throw new IllegalStateException("only " + (FRAMES - frames.getCount()) + " frames received");
        }
    }

    /**
     * Prints the outcome on the thread that completes the future (jsle's event loop), so it lands in
     * the same order relative to state changes and notifications on every run, then waits for it.
     */
    private static void step(String name, CompletableFuture<?> result) throws Exception
    {
        await(result.whenComplete((r, e) -> out(e == null ? name + " positive" : name + " failed: " + cause(e))));
    }

    private static void parameter(ParameterName name, CompletableFuture<SleParameter> result) throws Exception
    {
        await(result.whenComplete((p, e) -> out("GET-PARAMETER " + name + (e != null ? " failed: " + cause(e)
                : " = " + p.getParameterName() + " " + value(p.getParameterValue())))));
    }

    private static void await(CompletableFuture<?> printed) throws Exception
    {
        try
        {
            printed.get(STEP_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }
        catch (ExecutionException e)
        {
            // already printed
        }
    }

    private static Throwable cause(Throwable e)
    {
        return e instanceof java.util.concurrent.CompletionException && e.getCause() != null ? e.getCause() : e;
    }

    private static String value(Object v)
    {
        if (v == null)
        {
            return "null";
        }
        if (v instanceof byte[] bytes)
        {
            return HexFormat.of().formatHex(bytes);
        }
        if (v.getClass().isArray())
        {
            return Arrays.deepToString(new Object[] { v });
        }
        return String.valueOf(v).replaceAll("\\s+", " ").strip();
    }

    private static String antenna(AntennaId id)
    {
        return id.getLocal() != null ? new String(id.getLocal(), StandardCharsets.US_ASCII)
                : Arrays.toString(id.getGlobal());
    }

    private static final class Consumer implements FrameConsumer
    {
        private final CountDownLatch frames;

        Consumer(CountDownLatch frames)
        {
            this.frames = frames;
        }

        @Override
        public void acceptFrame(CcsdsTime ert, AntennaId antennaId, int dataLinkContinuity, FrameQuality frameQuality,
                                byte[] privAnn, byte[] data)
        {
            out("TRANSFER-DATA ert " + ert.toStringPico() + ", antenna " + antenna(antennaId) + ", continuity "
                + dataLinkContinuity + ", " + frameQuality + ", annotation "
                + (privAnn == null ? "none" : HexFormat.of().formatHex(privAnn)) + ", data "
                + HexFormat.of().formatHex(data));
            this.frames.countDown();
        }

        @Override
        public void onExcessiveDataBacklog()
        {
            out("SYNC-NOTIFY excessive data backlog");
        }

        @Override
        public void onProductionStatusChange(ProductionStatus status)
        {
            out("SYNC-NOTIFY production status " + status);
        }

        @Override
        public void onLossFrameSync(CcsdsTime time, LockStatus carrier, LockStatus subcarrier, LockStatus symbolSync)
        {
            out("SYNC-NOTIFY loss of frame sync at " + time);
        }

        @Override
        public void onEndOfData()
        {
            out("SYNC-NOTIFY end of data");
        }
    }

    /** Connection and state events of either role, plus the CLTU specific ones. */
    private static final class Monitor implements RacfSleMonitor, CltuSleMonitor
    {
        private final CountDownLatch disconnected;

        private volatile CountDownLatch cltus = new CountDownLatch(0);

        Monitor(CountDownLatch disconnected)
        {
            this.disconnected = disconnected;
        }

        void expectCltus(int n)
        {
            this.cltus = new CountDownLatch(n);
        }

        void awaitCltus() throws InterruptedException
        {
            if (!this.cltus.await(STEP_TIMEOUT_SECONDS, TimeUnit.SECONDS))
            {
                throw new IllegalStateException(this.cltus.getCount() + " CLTU returns missing");
            }
        }

        @Override
        public void connected()
        {
            out("connected");
        }

        @Override
        public void disconnected()
        {
            out("disconnected");
            this.disconnected.countDown();
        }

        @Override
        public void stateChanged(State newState)
        {
            out("state " + newState);
        }

        @Override
        public void exceptionCaught(Throwable t)
        {
            out("exception " + t);
        }

        @Override
        public void onStatusReport(RacfStatusReport report)
        {
            out("STATUS-REPORT delivered " + report.getDeliveredFrameNumber() + ", error free "
                + report.getErrorFreeFrameNumber() + ", frame sync " + report.getFrameSyncLockStatus()
                + ", symbol sync " + report.getSymbolSyncLockStatus() + ", subcarrier "
                + report.getSubcarrierLockStatus() + ", carrier " + report.getCarrierLockStatus() + ", production "
                + report.getProductionStatus());
        }

        @Override
        public void onCltuStatusReport(CltuStatusReportInvocation report)
        {
            out("STATUS-REPORT last processed " + value(report.getCltuLastProcessed()) + ", last ok "
                + value(report.getCltuLastOk()) + ", production " + value(report.getCltuProductionStatus())
                + ", uplink " + value(report.getUplinkStatus()) + ", received "
                + value(report.getNumberOfCltusReceived()) + ", processed " + value(report.getNumberOfCltusProcessed())
                + ", radiated " + value(report.getNumberOfCltusRadiated()) + ", buffer "
                + value(report.getCltuBufferAvailable()));
        }

        @Override
        public void onAsyncNotify(CltuAsyncNotifyInvocation notify)
        {
            out("ASYNC-NOTIFY " + value(notify.getCltuNotification()));
        }

        @Override
        public void onPositiveTransfer(int cltuId)
        {
            out("CLTU-TRANSFER-DATA " + cltuId + " positive");
            this.cltus.countDown();
        }

        @Override
        public void onNegativeTransfer(int cltuId, DiagnosticCltuTransferData negativeResult)
        {
            out("CLTU-TRANSFER-DATA " + cltuId + " negative " + value(negativeResult));
            this.cltus.countDown();
        }
    }

    // ---------------------------------------------------------------- common

    private static void pipeline(SocketChannel ch, boolean initiator, ChannelHandler sle)
    {
        ch.pipeline().addLast(new LengthFieldBasedFrameDecoder(1 << 20, 4, 4));
        ch.pipeline().addLast(new Isp1Handler(initiator));
        ch.pipeline().addLast(sle);
    }

    private Isp1Authentication providerAuth()
    {
        return new Isp1Authentication(id("provider"), password("provider"), id("user"), password("user"), hash());
    }

    private String hash()
    {
        return this.version <= 4 ? "SHA-1" : "SHA-256";
    }

    private String id(String who)
    {
        String v = this.args.get(who);
        return v.substring(0, v.indexOf(':'));
    }

    private byte[] password(String who)
    {
        String v = this.args.get(who);
        return HexFormat.of().parseHex(v.substring(v.indexOf(':') + 1));
    }

    static byte[] frame(int i)
    {
        byte[] data = new byte[32];
        for (int b = 0; b < data.length; b++)
        {
            data[b] = (byte) (0x40 + i * 8 + b);
        }
        return data;
    }

    static byte[] cltu(int i)
    {
        return ("CLTU-" + i + "-FROM-JSLE").getBytes(StandardCharsets.US_ASCII);
    }

    static synchronized void out(String line)
    {
        System.out.println("jsle " + line);
        System.out.flush();
    }

    /** jsle and Netty log through java.util.logging; warnings become transcript lines without timestamps. */
    private static final SimpleFormatter FORMAT = new SimpleFormatter();

    private static void logWarningsToStdout()
    {
        InternalLoggerFactory.setDefaultFactory(JdkLoggerFactory.INSTANCE);
        Logger root = Logger.getLogger("");
        Arrays.stream(root.getHandlers()).forEach(root::removeHandler);
        root.setLevel(Level.WARNING);
        root.addHandler(new Handler()
        {
            @Override
            public void publish(LogRecord r)
            {
                if (r.getLevel().intValue() >= Level.WARNING.intValue())
                {
                    out("log " + r.getLevel() + " " + r.getLoggerName() + ": " + FORMAT.formatMessage(r)
                        + (r.getThrown() == null ? "" : " (" + r.getThrown() + ")"));
                }
            }

            @Override
            public void flush()
            {
            }

            @Override
            public void close()
            {
            }
        });
    }
}
