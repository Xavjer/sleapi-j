package esa.sle.client;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * What an FSP provider sets for a service instance besides {@link InstanceConfig}: the virtual
 * channel and its MAPs, the packets it takes, the buffer, the initial status and the FOP as
 * the user sees them through GET-PARAMETER. Built with {@link #builder(List)}; every value not
 * given there is the one {@link #defaults(List)} names.
 *
 * @param apids the application process identifiers the user may send packets for (0 to 2047)
 * @param maps the MAP identifiers (0 to 63); empty if the frames carry no segment header
 * @param maximumFrameLength octets (12 to 1024)
 * @param maximumPacketLength octets (7 to 65542)
 * @param bufferSize octets the provider stores before production
 * @param blockingTimeout how long the provider waits for more packets to block into a frame;
 *            empty if blocking is not permitted
 * @param directiveInvocation whether this user may invoke directives on the virtual channel
 * @param directiveInvocationOnline for a user without directive invocation: whether the user
 *            who has it is online, initially
 * @param throwEvent whether the user may throw events at all
 * @param fop the FOP-1 as it is configured initially
 */
public record FspProviderSettings(List<Integer> apids, List<Integer> maps, int virtualChannel, int maximumFrameLength,
        int maximumPacketLength, long bufferSize, FspParameter.PermittedTransmissionMode permittedMode,
        Optional<Duration> blockingTimeout, MuxControl vcMux, MuxControl mapMux, boolean directiveInvocation,
        boolean directiveInvocationOnline, boolean throwEvent, FspEvent.ProductionStatus initialProduction,
        boolean bitLockRequired, boolean rfAvailableRequired, Duration minimumReportingCycle,
        Optional<Gvcid> clcwChannel, Optional<String> clcwPhysicalChannel, int copControlFramesRepetition,
        int sequenceControlFramesRepetition, Fop fop)
{
    /**
     * The FOP-1 of the virtual channel. The provider application keeps it up to date while it
     * runs: directives the application reports completed change it, and so does
     * {@link FspProvider#fopState}.
     *
     * @param t1Initial microsecond resolution
     * @param transmitterFrameSequenceNumber V(S); the API takes 1 to 255 when configured
     */
    public record Fop(FspParameter.FopState state, int slidingWindow, Duration t1Initial, int transmissionLimit,
            FspDirective.TimeoutType timeoutType, int transmitterFrameSequenceNumber)
    {
        public Fop
        {
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(t1Initial, "t1Initial");
            Objects.requireNonNull(timeoutType, "timeoutType");
            check("sliding window width", slidingWindow, 1, 255);
            check("transmission limit", transmissionLimit, 1, 255);
            check("V(S)", transmitterFrameSequenceNumber, 1, 255);
            if (t1Initial.toNanos() < 1_000)
            {
                throw new IllegalArgumentException("T1 initial " + t1Initial);
            }
        }

        /** Active, sliding window 10, T1 2 s, transmission limit 3, terminate AD on timeout, V(S) 1. */
        public static Fop defaults()
        {
            return new Fop(FspParameter.FopState.ACTIVE, 10, Duration.ofSeconds(2), 3,
                           FspDirective.TimeoutType.TERMINATE_AD, 1);
        }
    }

    public FspProviderSettings
    {
        apids = List.copyOf(apids);
        maps = List.copyOf(maps);
        Objects.requireNonNull(permittedMode, "permittedMode");
        Objects.requireNonNull(blockingTimeout, "blockingTimeout");
        Objects.requireNonNull(vcMux, "vcMux");
        Objects.requireNonNull(mapMux, "mapMux");
        Objects.requireNonNull(initialProduction, "initialProduction");
        Objects.requireNonNull(minimumReportingCycle, "minimumReportingCycle");
        Objects.requireNonNull(clcwChannel, "clcwChannel");
        Objects.requireNonNull(clcwPhysicalChannel, "clcwPhysicalChannel");
        Objects.requireNonNull(fop, "fop");
        if (apids.isEmpty())
        {
            throw new IllegalArgumentException("no APID");
        }
        apids.forEach(a -> check("APID", a, 0, 2047));
        maps.forEach(m -> check("MAP", m, 0, 63));
        check("virtual channel", virtualChannel, 0, 63);
        check("maximum frame length", maximumFrameLength, 12, 1024);
        check("maximum packet length", maximumPacketLength, 7, 65542);
        if (bufferSize < maximumPacketLength)
        {
            throw new IllegalArgumentException("buffer " + bufferSize + " smaller than a packet");
        }
        if (blockingTimeout.isPresent() && blockingTimeout.get().toMillis() < 1)
        {
            throw new IllegalArgumentException("blocking timeout " + blockingTimeout.get());
        }
        if (copControlFramesRepetition < 1 || sequenceControlFramesRepetition < 1)
        {
            throw new IllegalArgumentException("frame repetitions must be positive");
        }
    }

    /**
     * Virtual channel 0 without segment header, frames up to 1024 octets, packets up to 1016
     * octets, a buffer of 64 KiB, both transmission modes, no blocking, FIFO for channels and
     * MAPs, directives and events permitted, operational AD and BD, no bit lock or RF required,
     * no CLCW channel, frames sent once, {@link Fop#defaults()}.
     */
    public static FspProviderSettings defaults(List<Integer> apids)
    {
        return builder(apids).build();
    }

    public static Builder builder(List<Integer> apids)
    {
        return new Builder(apids);
    }

    public Builder toBuilder()
    {
        Builder b = new Builder(this.apids);
        b.maps = this.maps;
        b.virtualChannel = this.virtualChannel;
        b.maximumFrameLength = this.maximumFrameLength;
        b.maximumPacketLength = this.maximumPacketLength;
        b.bufferSize = this.bufferSize;
        b.permittedMode = this.permittedMode;
        b.blockingTimeout = this.blockingTimeout;
        b.vcMux = this.vcMux;
        b.mapMux = this.mapMux;
        b.directiveInvocation = this.directiveInvocation;
        b.directiveInvocationOnline = this.directiveInvocationOnline;
        b.throwEvent = this.throwEvent;
        b.initialProduction = this.initialProduction;
        b.bitLockRequired = this.bitLockRequired;
        b.rfAvailableRequired = this.rfAvailableRequired;
        b.minimumReportingCycle = this.minimumReportingCycle;
        b.clcwChannel = this.clcwChannel;
        b.clcwPhysicalChannel = this.clcwPhysicalChannel;
        b.copControlFramesRepetition = this.copControlFramesRepetition;
        b.sequenceControlFramesRepetition = this.sequenceControlFramesRepetition;
        b.fop = this.fop;
        return b;
    }

    private static void check(String what, int value, int min, int max)
    {
        if (value < min || value > max)
        {
            throw new IllegalArgumentException(what + " " + value + " (" + min + " to " + max + ")");
        }
    }

    /** Collects the settings; {@link #build()} checks them. */
    public static final class Builder
    {
        private final List<Integer> apids;

        private List<Integer> maps = List.of();

        private int virtualChannel;

        private int maximumFrameLength = 1024;

        private int maximumPacketLength = 1016;

        private long bufferSize = 65536;

        private FspParameter.PermittedTransmissionMode permittedMode = FspParameter.PermittedTransmissionMode.ANY;

        private Optional<Duration> blockingTimeout = Optional.empty();

        private MuxControl vcMux = new MuxControl.Fifo();

        private MuxControl mapMux = new MuxControl.Fifo();

        private boolean directiveInvocation = true;

        private boolean directiveInvocationOnline = true;

        private boolean throwEvent = true;

        private FspEvent.ProductionStatus initialProduction = FspEvent.ProductionStatus.OPERATIONAL_AD_AND_BD;

        private boolean bitLockRequired;

        private boolean rfAvailableRequired;

        private Duration minimumReportingCycle = Duration.ofSeconds(2);

        private Optional<Gvcid> clcwChannel = Optional.empty();

        private Optional<String> clcwPhysicalChannel = Optional.empty();

        private int copControlFramesRepetition = 1;

        private int sequenceControlFramesRepetition = 1;

        private Fop fop = Fop.defaults();

        private Builder(List<Integer> apids)
        {
            this.apids = List.copyOf(apids);
        }

        /** The MAPs, with a segment header in every frame; none for frames without one. */
        public Builder maps(List<Integer> mapIds)
        {
            this.maps = List.copyOf(mapIds);
            return this;
        }

        public Builder virtualChannel(int vc)
        {
            this.virtualChannel = vc;
            return this;
        }

        public Builder maximumFrameLength(int octets)
        {
            this.maximumFrameLength = octets;
            return this;
        }

        public Builder buffer(int maximumPacket, long buffer)
        {
            this.maximumPacketLength = maximumPacket;
            this.bufferSize = buffer;
            return this;
        }

        public Builder permittedMode(FspParameter.PermittedTransmissionMode mode)
        {
            this.permittedMode = mode;
            return this;
        }

        /** Permits blocking: packets wait this long for more to share their frame. */
        public Builder blocking(Duration timeout)
        {
            this.blockingTimeout = Optional.of(timeout);
            return this;
        }

        public Builder vcMux(MuxControl control)
        {
            this.vcMux = control;
            return this;
        }

        public Builder mapMux(MuxControl control)
        {
            this.mapMux = control;
            return this;
        }

        /**
         * Directive invocation for this user, and for a user without it whether the user who
         * has it is online initially.
         */
        public Builder directiveInvocation(boolean enabled, boolean online)
        {
            this.directiveInvocation = enabled;
            this.directiveInvocationOnline = online;
            return this;
        }

        public Builder throwEvent(boolean permitted)
        {
            this.throwEvent = permitted;
            return this;
        }

        public Builder initialProduction(FspEvent.ProductionStatus status)
        {
            this.initialProduction = status;
            return this;
        }

        public Builder required(boolean bitLock, boolean rfAvailable)
        {
            this.bitLockRequired = bitLock;
            this.rfAvailableRequired = rfAvailable;
            return this;
        }

        public Builder minimumReportingCycle(Duration cycle)
        {
            this.minimumReportingCycle = cycle;
            return this;
        }

        public Builder clcw(Gvcid channel, String physicalChannel)
        {
            this.clcwChannel = Optional.of(channel);
            this.clcwPhysicalChannel = Optional.of(physicalChannel);
            return this;
        }

        /** How often COP control frames (BC) and sequence controlled frames (AD) are sent. */
        public Builder frameRepetitions(int copControl, int sequenceControlled)
        {
            this.copControlFramesRepetition = copControl;
            this.sequenceControlFramesRepetition = sequenceControlled;
            return this;
        }

        public Builder fop(Fop initial)
        {
            this.fop = initial;
            return this;
        }

        public FspProviderSettings build()
        {
            return new FspProviderSettings(this.apids, this.maps, this.virtualChannel, this.maximumFrameLength,
                                           this.maximumPacketLength, this.bufferSize, this.permittedMode,
                                           this.blockingTimeout, this.vcMux, this.mapMux, this.directiveInvocation,
                                           this.directiveInvocationOnline, this.throwEvent, this.initialProduction,
                                           this.bitLockRequired, this.rfAvailableRequired, this.minimumReportingCycle,
                                           this.clcwChannel, this.clcwPhysicalChannel, this.copControlFramesRepetition,
                                           this.sequenceControlFramesRepetition, this.fop);
        }
    }
}
