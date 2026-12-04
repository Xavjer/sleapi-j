package esa.sle.client;

import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;

import ccsds.sle.api.isle.iop.ISLE_ConfirmedOperation;
import ccsds.sle.api.isle.iop.ISLE_Operation;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.it.SLE_DiagnosticType;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isrv.irocf.IROCF_GetParameter;
import ccsds.sle.api.isrv.irocf.IROCF_Start;
import ccsds.sle.api.isrv.irocf.IROCF_StatusReport;
import ccsds.sle.api.isrv.irocf.IROCF_SyncNotify;
import ccsds.sle.api.isrv.irocf.IROCF_TransferData;
import ccsds.sle.api.isrv.irocf.types.ROCF_AntennaIdFormat;
import ccsds.sle.api.isrv.irocf.types.ROCF_ChannelType;
import ccsds.sle.api.isrv.irocf.types.ROCF_ControlWordType;
import ccsds.sle.api.isrv.irocf.types.ROCF_Gvcid;
import ccsds.sle.api.isrv.irocf.types.ROCF_UpdateMode;

/**
 * Return Operational Control Fields, user side (CCSDS 911.5): the OCFs, usually CLCWs, of one
 * master or virtual channel. Created by {@link SleUser#rocf(InstanceConfig)}.
 */
public final class RocfUser extends ReturnUser<ControlWord>
{
    RocfUser(SleUser owner, InstanceConfig config)
    {
        super(owner, SLE_ApplicationIdentifier.sleAI_rtnChOcf, config);
    }

    public CompletableFuture<Void> start(RocfStart start)
    {
        requireVersionFor(start.gvcid());
        return invoke(IROCF_Start.class, SLE_OpType.sleOT_start, op -> {
            if (start.startTime() != null)
            {
                op.setStartTime(CdsTimes.toTime(util(), start.startTime()));
            }
            if (start.stopTime() != null)
            {
                op.setStopTime(CdsTimes.toTime(util(), start.stopTime()));
            }
            Gvcid g = start.gvcid();
            op.setGvcid(new ROCF_Gvcid(g.channel() == Gvcid.Channel.MASTER ? ROCF_ChannelType.rocfCT_MasterChannel
                    : ROCF_ChannelType.rocfCT_VirtualChannel, g.spacecraftId(), g.frameVersion(), g.virtualChannel()));
            op.setControlWordType(switch (start.controlWords())
            {
            case ALL -> ROCF_ControlWordType.rocfCWT_allControlWords;
            case CLCW -> ROCF_ControlWordType.rocfCWT_clcw;
            case NOT_CLCW -> ROCF_ControlWordType.rocfCWT_notClcw;
            });
            start.tcVirtualChannel().ifPresent(op::setTcVcid);
            op.setUpdateMode(start.updateMode() == RocfStart.UpdateMode.CONTINUOUS ? ROCF_UpdateMode.rocfUM_continuous
                    : ROCF_UpdateMode.rocfUM_changeBased);
        }).thenApply(ret -> null);
    }

    public <T> CompletableFuture<T> getParameter(RocfParameter<T> parameter)
    {
        return invoke(IROCF_GetParameter.class, SLE_OpType.sleOT_getParameter,
                      op -> op.setRequestedParameter(parameter.name)).thenApply(parameter.value);
    }

    @Override
    ControlWord data(ISLE_Operation op)
    {
        IROCF_TransferData td = op.queryInterface(IROCF_TransferData.class);
        boolean global = td.getAntennaIdFormat() == ROCF_AntennaIdFormat.rocfAF_global;
        return new ControlWord(CdsTimes.toInstant(td.getEarthReceiveTime()),
                               global ? td.getAntennaIdGFString() : localAntenna(td.getAntennaIdLF()),
                               td.getDataLinkContinuity(), td.getData(), td.getPrivateAnnotation());
    }

    @Override
    ReturnEvent notification(ISLE_Operation op)
    {
        IROCF_SyncNotify sn = op.queryInterface(IROCF_SyncNotify.class);
        return switch (sn.getNotificationType())
        {
        case rocfNT_lossFrameSync -> lossOfFrameSync(sn.getLossOfLockTime(), sn.getCarrierDemodLock().getCode(),
                                                     sn.getSubCarrierDemodLock().getCode(),
                                                     sn.getSymbolSyncLock().getCode());
        case rocfNT_productionStatusChange -> new ReturnEvent.ProductionStatusChanged(production(sn
                .getProductionStatus().getCode()));
        case rocfNT_excessiveDataBacklog -> new ReturnEvent.DataDiscarded();
        case rocfNT_endOfData -> new ReturnEvent.EndOfData();
        default -> throw new IllegalStateException("notification " + sn.getNotificationType());
        };
    }

    @Override
    ReturnEvent statusReport(ISLE_Operation op)
    {
        IROCF_StatusReport sr = op.queryInterface(IROCF_StatusReport.class);
        return new ReturnEvent.StatusReport(sr.getNumFrames(), OptionalLong.empty(),
                                            OptionalLong.of(sr.getNumOcfDelivered()),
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
                return Diagnosis.rocfStart(ret.queryInterface(IROCF_Start.class).getStartDiagnostic());
            }
            if (ret.getOperationType() == SLE_OpType.sleOT_getParameter)
            {
                return Diagnosis.rocfParameter(ret.queryInterface(IROCF_GetParameter.class)
                        .getGetParameterDiagnostic());
            }
        }
        return super.diagnosis(ret);
    }

    static Gvcid gvcid(ROCF_Gvcid id)
    {
        return id.getType() == ROCF_ChannelType.rocfCT_MasterChannel ? Gvcid.masterChannel(id.getScid(), id.getVersion())
                : Gvcid.virtualChannel(id.getScid(), id.getVersion(), id.getVcid());
    }

    static Optional<RocfStart.ControlWords> controlWords(ROCF_ControlWordType type)
    {
        return Optional.ofNullable(type == null ? null : switch (type)
        {
        case rocfCWT_allControlWords -> RocfStart.ControlWords.ALL;
        case rocfCWT_clcw -> RocfStart.ControlWords.CLCW;
        case rocfCWT_notClcw -> RocfStart.ControlWords.NOT_CLCW;
        default -> null;
        });
    }

    static Optional<RocfStart.UpdateMode> updateMode(ROCF_UpdateMode mode)
    {
        return Optional.ofNullable(mode == null ? null : switch (mode)
        {
        case rocfUM_continuous -> RocfStart.UpdateMode.CONTINUOUS;
        case rocfUM_changeBased -> RocfStart.UpdateMode.CHANGE_BASED;
        default -> null;
        });
    }
}
