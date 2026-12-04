package esa.sle.client;

import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;

import ccsds.sle.api.isle.iop.ISLE_ConfirmedOperation;
import ccsds.sle.api.isle.iop.ISLE_Operation;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.it.SLE_DiagnosticType;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isrv.ircf.IRCF_GetParameter;
import ccsds.sle.api.isrv.ircf.IRCF_Start;
import ccsds.sle.api.isrv.ircf.IRCF_StatusReport;
import ccsds.sle.api.isrv.ircf.IRCF_SyncNotify;
import ccsds.sle.api.isrv.ircf.IRCF_TransferData;
import ccsds.sle.api.isrv.ircf.types.RCF_AntennaIdFormat;
import ccsds.sle.api.isrv.ircf.types.RCF_ChannelType;
import ccsds.sle.api.isrv.ircf.types.RCF_Gvcid;

/**
 * Return Channel Frames, user side (CCSDS 911.2): the frames of one master or virtual channel.
 * Created by {@link SleUser#rcf(InstanceConfig)}. RCF delivers good frames only.
 */
public final class RcfUser extends ReturnUser<Frame>
{
    RcfUser(SleUser owner, InstanceConfig config)
    {
        super(owner, SLE_ApplicationIdentifier.sleAI_rtnChFrames, config);
    }

    public CompletableFuture<Void> start(RcfStart start)
    {
        requireVersionFor(start.gvcid());
        return invoke(IRCF_Start.class, SLE_OpType.sleOT_start, op -> {
            if (start.startTime() != null)
            {
                op.setStartTime(CdsTimes.toTime(util(), start.startTime()));
            }
            if (start.stopTime() != null)
            {
                op.setStopTime(CdsTimes.toTime(util(), start.stopTime()));
            }
            op.setGvcid(apiGvcid(start.gvcid()));
        }).thenApply(ret -> null);
    }

    public <T> CompletableFuture<T> getParameter(RcfParameter<T> parameter)
    {
        return invoke(IRCF_GetParameter.class, SLE_OpType.sleOT_getParameter,
                      op -> op.setRequestedParameter(parameter.name)).thenApply(parameter.value);
    }

    @Override
    Frame data(ISLE_Operation op)
    {
        IRCF_TransferData td = op.queryInterface(IRCF_TransferData.class);
        boolean global = td.getAntennaIdFormat() == RCF_AntennaIdFormat.rcfAF_global;
        return new Frame(CdsTimes.toInstant(td.getEarthReceiveTime()),
                         global ? td.getAntennaIdGFString() : localAntenna(td.getAntennaIdLF()),
                         td.getDataLinkContinuity(), Frame.Quality.GOOD, td.getData(), td.getPrivateAnnotation());
    }

    @Override
    ReturnEvent notification(ISLE_Operation op)
    {
        IRCF_SyncNotify sn = op.queryInterface(IRCF_SyncNotify.class);
        return switch (sn.getNotificationType())
        {
        case rcfNT_lossFrameSync -> lossOfFrameSync(sn.getLossOfLockTime(), sn.getCarrierDemodLock().getCode(),
                                                    sn.getSubCarrierDemodLock().getCode(),
                                                    sn.getSymbolSyncLock().getCode());
        case rcfNT_productionStatusChange -> new ReturnEvent.ProductionStatusChanged(production(sn.getProductionStatus()
                .getCode()));
        case rcfNT_excessiveDataBacklog -> new ReturnEvent.DataDiscarded();
        case rcfNT_endOfData -> new ReturnEvent.EndOfData();
        default -> throw new IllegalStateException("notification " + sn.getNotificationType());
        };
    }

    @Override
    ReturnEvent statusReport(ISLE_Operation op)
    {
        IRCF_StatusReport sr = op.queryInterface(IRCF_StatusReport.class);
        return new ReturnEvent.StatusReport(sr.getNumFrames(), OptionalLong.empty(), OptionalLong.empty(),
                                            lock(sr.getFrameSyncLock().getCode()),
                                            lock(sr.getCarrierDemodLock().getCode()),
                                            lock(sr.getSubCarrierDemodLock().getCode()),
                                            lock(sr.getSymbolSyncLock().getCode()),
                                            production(sr.getProductionStatus().getCode()));
    }

    @Override
    Diagnosis diagnosis(ISLE_ConfirmedOperation ret)
    {
        if (ret.getDiagnosticType() == SLE_DiagnosticType.sleDT_specificDiagnostics)
        {
            if (ret.getOperationType() == SLE_OpType.sleOT_start)
            {
                return Diagnosis.rcfStart(ret.queryInterface(IRCF_Start.class).getStartDiagnostic());
            }
            if (ret.getOperationType() == SLE_OpType.sleOT_getParameter)
            {
                return Diagnosis.rcfParameter(ret.queryInterface(IRCF_GetParameter.class).getGetParameterDiagnostic());
            }
        }
        return super.diagnosis(ret);
    }

    static Gvcid gvcid(RCF_Gvcid id)
    {
        return id.getType() == RCF_ChannelType.rcfCT_MasterChannel ? Gvcid.masterChannel(id.getScid(), id.getVersion())
                : Gvcid.virtualChannel(id.getScid(), id.getVersion(), id.getVcid());
    }

    private static RCF_Gvcid apiGvcid(Gvcid id)
    {
        return new RCF_Gvcid(id.spacecraftId(), id.frameVersion(), id.virtualChannel(),
                             id.channel() == Gvcid.Channel.MASTER ? RCF_ChannelType.rcfCT_MasterChannel
                                     : RCF_ChannelType.rcfCT_VirtualChannel);
    }
}
