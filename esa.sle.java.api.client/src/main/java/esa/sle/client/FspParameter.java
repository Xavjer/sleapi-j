package esa.sle.client;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import ccsds.sle.api.isle.it.SLE_YesNo;
import ccsds.sle.api.isrv.ifsp.IFSP_GetParameter;
import ccsds.sle.api.isrv.ifsp.types.FSP_AbsolutePriority;
import ccsds.sle.api.isrv.ifsp.types.FSP_BlockingUsage;
import ccsds.sle.api.isrv.ifsp.types.FSP_ChannelType;
import ccsds.sle.api.isrv.ifsp.types.FSP_ClcwGvcId;
import ccsds.sle.api.isrv.ifsp.types.FSP_ClcwPhysicalChannel;
import ccsds.sle.api.isrv.ifsp.types.FSP_ConfType;
import ccsds.sle.api.isrv.ifsp.types.FSP_GvcId;
import ccsds.sle.api.isrv.ifsp.types.FSP_MuxScheme;
import ccsds.sle.api.isrv.ifsp.types.FSP_ParameterName;
import ccsds.sle.api.isrv.ifsp.types.FSP_PermittedTransmissionMode;
import ccsds.sle.api.isrv.ifsp.types.FSP_TimeoutType;

/**
 * An FSP parameter for {@link FspUser#getParameter(FspParameter)}, with the Java type of its
 * value. Several exist from a version on only (see {@code EE_APISE_ParameterVersions});
 * earlier versions answer them with 'unknown parameter'.
 */
public final class FspParameter<T>
{
    public enum FopState
    {
        ACTIVE, RETRANSMIT_WITHOUT_WAIT, RETRANSMIT_WITH_WAIT, INITIALISING_WITHOUT_BC_FRAME,
        INITIALISING_WITH_BC_FRAME, INITIAL
    }

    public enum MuxScheme
    {
        FIFO, ABSOLUTE_PRIORITY, POLLING_VECTOR
    }

    public enum PermittedTransmissionMode
    {
        SEQUENCE_CONTROLLED, EXPEDITED, ANY
    }

    public static final FspParameter<List<Integer>> APID_LIST = new FspParameter<>(FSP_ParameterName.fspPN_apidList,
            gp -> ints(gp.getApIdList()));

    public static final FspParameter<Boolean> BIT_LOCK_REQUIRED = new FspParameter<>(
            FSP_ParameterName.fspPN_bitLockRequired, gp -> yes(gp.getBitLockRequired()));

    /** Empty when blocking is off. */
    public static final FspParameter<Optional<Duration>> BLOCKING_TIMEOUT = new FspParameter<>(
            FSP_ParameterName.fspPN_blockingTimeoutPeriod,
            gp -> gp.getBlockingTimeout() == 0 ? Optional.empty() : Optional.of(Duration.ofMillis(gp.getBlockingTimeout())));

    /** Whether packets may be blocked into one frame. */
    public static final FspParameter<Boolean> BLOCKING_PERMITTED = new FspParameter<>(
            FSP_ParameterName.fspPN_blockingUsage, gp -> gp.getBlockingUsage() == FSP_BlockingUsage.fspAU_permitted);

    /** Empty if the provider has no CLCW channel configured. */
    public static final FspParameter<Optional<Gvcid>> CLCW_GLOBAL_VCID = new FspParameter<>(
            FSP_ParameterName.fspPN_clcwGlobalVcId, gp -> {
                FSP_ClcwGvcId id = gp.getClcwGlobalVcid();
                return id == null || id.getConfigType() != FSP_ConfType.fspCT_configured || id.getGvcId() == null
                        ? Optional.empty() : Optional.of(gvcid(id.getGvcId()));
            });

    /** Empty if the provider has no CLCW physical channel configured. */
    public static final FspParameter<Optional<String>> CLCW_PHYSICAL_CHANNEL = new FspParameter<>(
            FSP_ParameterName.fspPN_clcwPhysicalChannel, gp -> {
                FSP_ClcwPhysicalChannel pc = gp.getClcwPhysicalChannel();
                return pc == null || pc.getConfigType() != FSP_ConfType.fspCT_configured ? Optional.empty()
                        : Optional.ofNullable(pc.getClcwPhysicalChannel());
            });

    public static final FspParameter<Long> COP_COUNTER_FRAMES_REPETITION = new FspParameter<>(
            FSP_ParameterName.fspPN_copCntrFramesRepetion, IFSP_GetParameter::getCopCntrFramesRepetition);

    public static final FspParameter<Boolean> DIRECTIVE_INVOCATION_ENABLED = new FspParameter<>(
            FSP_ParameterName.fspPN_directiveInvocationEnabled, gp -> yes(gp.getDirectiveInvocationEnabled()));

    public static final FspParameter<Boolean> DIRECTIVE_INVOCATION_ONLINE = new FspParameter<>(
            FSP_ParameterName.fspPN_directiveInvocationOnline, gp -> yes(gp.getDirectiveInvocationOnline()));

    public static final FspParameter<Long> EXPECTED_DIRECTIVE_ID = new FspParameter<>(
            FSP_ParameterName.fspPN_expectedDirectiveId, IFSP_GetParameter::getExpectedDirectiveId);

    public static final FspParameter<Long> EXPECTED_EVENT_INVOCATION_ID = new FspParameter<>(
            FSP_ParameterName.fspPN_expectedEventInvocationId, IFSP_GetParameter::getExpectedEventInvocationId);

    public static final FspParameter<Long> EXPECTED_PACKET_ID = new FspParameter<>(
            FSP_ParameterName.fspPN_expectedSlduIdentification, IFSP_GetParameter::getExpectedSlduId);

    public static final FspParameter<Long> FOP_SLIDING_WINDOW = new FspParameter<>(
            FSP_ParameterName.fspPN_fopSlidingWindow, IFSP_GetParameter::getFopSlidingWindow);

    public static final FspParameter<FopState> FOP_STATE = new FspParameter<>(FSP_ParameterName.fspPN_fopState,
            gp -> switch (gp.getFopState())
            {
            case fspFS_active -> FopState.ACTIVE;
            case fspFS_retransmitWithoutWait -> FopState.RETRANSMIT_WITHOUT_WAIT;
            case fspFS_retransmitWithWait -> FopState.RETRANSMIT_WITH_WAIT;
            case fspFS_initialisingWithoutBCFrame -> FopState.INITIALISING_WITHOUT_BC_FRAME;
            case fspFS_initialisingWithBCFrame -> FopState.INITIALISING_WITH_BC_FRAME;
            default -> FopState.INITIAL;
            });

    public static final FspParameter<List<Integer>> MAP_LIST = new FspParameter<>(FSP_ParameterName.fspPN_mapList,
            gp -> ints(gp.getMapList()));

    public static final FspParameter<MuxControl> MAP_MUX_CONTROL = new FspParameter<>(
            FSP_ParameterName.fspPN_mapMuxControl, gp -> mux(gp.getMapPriorityList(), gp.getMapPollingVector()));

    public static final FspParameter<MuxScheme> MAP_MUX_SCHEME = new FspParameter<>(
            FSP_ParameterName.fspPN_mapMuxScheme, gp -> scheme(gp.getMapMuxScheme()));

    /** Octets. */
    public static final FspParameter<Long> MAXIMUM_FRAME_LENGTH = new FspParameter<>(
            FSP_ParameterName.fspPN_maximumFrameLength, IFSP_GetParameter::getMaxFrameLength);

    /** Octets. */
    public static final FspParameter<Long> MAXIMUM_PACKET_LENGTH = new FspParameter<>(
            FSP_ParameterName.fspPN_maximumPacketLength, IFSP_GetParameter::getMaxPacketLength);

    public static final FspParameter<Duration> MINIMUM_REPORTING_CYCLE = new FspParameter<>(
            FSP_ParameterName.fspPN_minReportingCycle, gp -> Duration.ofSeconds(gp.getMinReportingCycle()));

    public static final FspParameter<PermittedTransmissionMode> PERMITTED_TRANSMISSION_MODE = new FspParameter<>(
            FSP_ParameterName.fspPN_permittedTransmissionMode,
            gp -> gp.getPermittedTransmissionMode() == FSP_PermittedTransmissionMode.fspPTM_sequenceControlled
                    ? PermittedTransmissionMode.SEQUENCE_CONTROLLED
                    : gp.getPermittedTransmissionMode() == FSP_PermittedTransmissionMode.fspPTM_expedited
                            ? PermittedTransmissionMode.EXPEDITED : PermittedTransmissionMode.ANY);

    /** Zero when periodic reporting is off. */
    public static final FspParameter<Duration> REPORTING_CYCLE = new FspParameter<>(
            FSP_ParameterName.fspPN_reportingCycle, gp -> Duration.ofSeconds(gp.getReportingCycle()));

    public static final FspParameter<Duration> RETURN_TIMEOUT = new FspParameter<>(
            FSP_ParameterName.fspPN_returnTimeoutPeriod, gp -> Duration.ofSeconds(gp.getReturnTimeoutPeriod()));

    public static final FspParameter<Boolean> RF_AVAILABLE_REQUIRED = new FspParameter<>(
            FSP_ParameterName.fspPN_rfAvailableRequired, gp -> yes(gp.getRfAvailableRequired()));

    /** Whether frames carry a segment header. */
    public static final FspParameter<Boolean> SEGMENT_HEADER = new FspParameter<>(
            FSP_ParameterName.fspPN_segmentHeader, gp -> yes(gp.getSegmentHeaderPresent()));

    public static final FspParameter<Long> SEQUENCE_COUNTER_FRAMES_REPETITION = new FspParameter<>(
            FSP_ParameterName.fspPN_seqCntrFramesRepetition, IFSP_GetParameter::getSeqCntrFramesRepetition);

    public static final FspParameter<Duration> T1_INITIAL = new FspParameter<>(FSP_ParameterName.fspPN_timerInitial,
            gp -> Duration.ofNanos(Math.multiplyExact(gp.getTimerInitial(), 1_000L)));

    public static final FspParameter<Boolean> THROW_EVENT_OPERATION = new FspParameter<>(
            FSP_ParameterName.fspPN_throwEventOperation, gp -> yes(gp.getThrowEventOperation()));

    public static final FspParameter<FspDirective.TimeoutType> TIMEOUT_TYPE = new FspParameter<>(
            FSP_ParameterName.fspPN_timeoutType,
            gp -> gp.getTimeoutType() == FSP_TimeoutType.fspTT_suspendAD ? FspDirective.TimeoutType.SUSPEND_AD
                    : FspDirective.TimeoutType.TERMINATE_AD);

    public static final FspParameter<Long> TRANSMISSION_LIMIT = new FspParameter<>(
            FSP_ParameterName.fspPN_transmissionLimit, IFSP_GetParameter::getTransmissionLimit);

    public static final FspParameter<Long> TRANSMITTER_FRAME_SEQUENCE_NUMBER = new FspParameter<>(
            FSP_ParameterName.fspPN_transmitterFrameSequenceNumber, IFSP_GetParameter::getTransmitterFrameSequenceNumber);

    public static final FspParameter<MuxControl> VC_MUX_CONTROL = new FspParameter<>(
            FSP_ParameterName.fspPN_vcMuxControl, gp -> mux(gp.getVcPriorityList(), gp.getVcPollingVector()));

    public static final FspParameter<MuxScheme> VC_MUX_SCHEME = new FspParameter<>(FSP_ParameterName.fspPN_vcMuxScheme,
            gp -> scheme(gp.getVcMuxScheme()));

    public static final FspParameter<Long> VIRTUAL_CHANNEL = new FspParameter<>(FSP_ParameterName.fspPN_virtualChannel,
            IFSP_GetParameter::getVirtualChannel);

    final FSP_ParameterName name;

    final Function<IFSP_GetParameter, T> value;

    private FspParameter(FSP_ParameterName name, Function<IFSP_GetParameter, T> value)
    {
        this.name = name;
        this.value = value;
    }

    @Override
    public String toString()
    {
        return this.name.toString();
    }

    private static boolean yes(SLE_YesNo value)
    {
        return value == SLE_YesNo.sleYN_Yes;
    }

    private static List<Integer> ints(long[] values)
    {
        return values == null ? List.of() : Arrays.stream(values).mapToInt(Math::toIntExact).boxed().toList();
    }

    private static MuxScheme scheme(FSP_MuxScheme scheme)
    {
        return switch (scheme)
        {
        case fspMS_absolutePriority -> MuxScheme.ABSOLUTE_PRIORITY;
        case fspMS_pollingVector -> MuxScheme.POLLING_VECTOR;
        default -> MuxScheme.FIFO;
        };
    }

    private static MuxControl mux(FSP_AbsolutePriority[] priorities, long[] pollingVector)
    {
        if (priorities != null && priorities.length > 0)
        {
            return new MuxControl.AbsolutePriority(Arrays.stream(priorities)
                    .map(p -> new MuxControl.Priority(p.getMapOrVc(), p.getPriority())).toList());
        }
        if (pollingVector != null && pollingVector.length > 0)
        {
            return new MuxControl.PollingVector(ints(pollingVector));
        }
        return new MuxControl.Fifo();
    }

    private static Gvcid gvcid(FSP_GvcId id)
    {
        return id.getType() == FSP_ChannelType.fspCT_MasterChannel ? Gvcid.masterChannel(id.getScid(), id.getVersion())
                : Gvcid.virtualChannel(id.getScid(), id.getVersion(), id.getVcid());
    }
}
