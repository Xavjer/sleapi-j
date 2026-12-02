package esa.sle.client;

import java.util.Optional;
import java.util.Set;

import ccsds.sle.api.isle.iop.ISLE_Operation;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isle.iutl.ISLE_Time;
import ccsds.sle.api.isrv.ircf.IRCF_SIAdmin;
import ccsds.sle.api.isrv.ircf.IRCF_SIUpdate;
import ccsds.sle.api.isrv.ircf.IRCF_Start;
import ccsds.sle.api.isrv.ircf.IRCF_SyncNotify;
import ccsds.sle.api.isrv.ircf.IRCF_TransferData;
import ccsds.sle.api.isrv.ircf.types.RCF_ChannelType;
import ccsds.sle.api.isrv.ircf.types.RCF_DeliveryMode;
import ccsds.sle.api.isrv.ircf.types.RCF_Gvcid;
import ccsds.sle.api.isrv.ircf.types.RCF_LockStatus;
import ccsds.sle.api.isrv.ircf.types.RCF_ProductionStatus;
import ccsds.sle.api.isrv.ircf.types.RCF_StartDiagnostic;

/**
 * Return Channel Frames, provider side (CCSDS 911.2); see {@link ReturnProvider}. The provider
 * passes on the frames of the channel the user started; the API checks that the channel is one
 * of the permitted ones. Frames are good frames only. Created by
 * {@link SleProvider#rcf(InstanceConfig, ReturnProviderSettings, Set)}.
 */
public final class RcfProvider extends ReturnProvider<Frame, RcfStart>
{
    RcfProvider(SleProvider owner, InstanceConfig config, ReturnProviderSettings settings, Set<Gvcid> permitted)
    {
        super(owner, SLE_ApplicationIdentifier.sleAI_rtnChFrames, config, settings, admin -> {
            IRCF_SIAdmin rcf = admin.queryInterface(IRCF_SIAdmin.class);
            rcf.setDeliveryMode(RCF_DeliveryMode.getRCFDelModeByCode(apiDeliveryMode(settings.deliveryMode()).getCode()));
            if (settings.deliveryMode() != DeliveryMode.OFFLINE)
            {
                rcf.setLatencyLimit(settings.latencySeconds());
            }
            rcf.setTransferBufferSize(settings.transferBufferSize());
            rcf.setPermittedGvcidSet(permitted.stream().map(RcfProvider::apiGvcid).toArray(RCF_Gvcid[]::new));
            rcf.setMinimumReportCycle(settings.minimumReportingCycle().toSeconds());
            rcf.setInitialProductionStatus(production(settings.initialProduction()));
            RCF_LockStatus lock = lock(settings.initialLock());
            rcf.setInitialFrameSyncLock(lock);
            rcf.setInitialCarrierDemodLock(lock);
            rcf.setInitialSubCarrierDemodLock(lock);
            rcf.setInitialSymbolSyncLock(lock);
        });
    }

    @Override
    public void lockStatus(ReturnEvent.LockStatus frameSync, ReturnEvent.LockStatus carrier,
                           ReturnEvent.LockStatus subcarrier, ReturnEvent.LockStatus symbol)
    {
        IRCF_SIUpdate update = unwrap(IRCF_SIUpdate.class);
        update.setFrameSyncLock(lock(frameSync));
        update.setCarrierDemodLock(lock(carrier));
        update.setSubCarrierDemodLock(lock(subcarrier));
        update.setSymbolSyncLock(lock(symbol));
    }

    @Override
    ISLE_Operation transferOperation(Frame frame)
    {
        IRCF_TransferData td = operation(IRCF_TransferData.class, SLE_OpType.sleOT_transferData);
        td.setEarthReceiveTime(time(frame.earthReceiveTime()));
        String antenna = frame.antennaId() == null ? "" : frame.antennaId();
        if (isGlobalForm(antenna))
        {
            td.setAntennaIdGFString(antenna);
        }
        else
        {
            td.setAntennaIdLF(localForm(antenna));
        }
        td.setDataLinkContinuity(frame.dataLinkContinuity());
        td.setData(frame.data());
        if (frame.privateAnnotation().length > 0)
        {
            td.setPrivateAnnotation(frame.privateAnnotation());
        }
        return td;
    }

    @Override
    ISLE_Operation lossOfFrameSyncOperation(ISLE_Time time, ReturnEvent.LockStatus carrier,
                                            ReturnEvent.LockStatus subcarrier, ReturnEvent.LockStatus symbol)
    {
        IRCF_SyncNotify sn = operation(IRCF_SyncNotify.class, SLE_OpType.sleOT_syncNotify);
        sn.setLossOfFrameSync(time, lock(symbol), lock(subcarrier), lock(carrier));
        return sn;
    }

    @Override
    ISLE_Operation productionChangeOperation(ReturnEvent.ProductionStatus status)
    {
        IRCF_SyncNotify sn = operation(IRCF_SyncNotify.class, SLE_OpType.sleOT_syncNotify);
        sn.setProductionStatusChange(production(status));
        return sn;
    }

    @Override
    ISLE_Operation endOfDataOperation()
    {
        IRCF_SyncNotify sn = operation(IRCF_SyncNotify.class, SLE_OpType.sleOT_syncNotify);
        sn.setEndOfData();
        return sn;
    }

    @Override
    void updateProduction(ReturnEvent.ProductionStatus status)
    {
        unwrap(IRCF_SIUpdate.class).setProductionStatus(production(status));
    }

    @Override
    RcfStart startRequest(ISLE_Operation op)
    {
        IRCF_Start start = op.queryInterface(IRCF_Start.class);
        return new RcfStart(start.getStartTime() == null ? null : CdsTimes.toInstant(start.getStartTime()),
                            start.getStopTime() == null ? null : CdsTimes.toInstant(start.getStopTime()),
                            RcfUser.gvcid(start.getGvcid()));
    }

    @Override
    void startResult(ISLE_Operation op, Optional<StartRejection> rejection)
    {
        IRCF_Start start = op.queryInterface(IRCF_Start.class);
        if (rejection.isPresent())
        {
            start.setStartDiagnostic(RCF_StartDiagnostic.getStartDiagnosticByCode(startDiagnosticCode(rejection.get(), 5)));
        }
        else
        {
            start.setPositiveResult();
        }
    }

    static RCF_Gvcid apiGvcid(Gvcid id)
    {
        return new RCF_Gvcid(id.spacecraftId(), id.frameVersion(), id.virtualChannel(),
                             id.channel() == Gvcid.Channel.MASTER ? RCF_ChannelType.rcfCT_MasterChannel
                                     : RCF_ChannelType.rcfCT_VirtualChannel);
    }

    private static RCF_LockStatus lock(ReturnEvent.LockStatus s)
    {
        return RCF_LockStatus.getLockStatusByCode(lockCode(s));
    }

    private static RCF_ProductionStatus production(ReturnEvent.ProductionStatus s)
    {
        return RCF_ProductionStatus.getProductionStatusByCode(productionCode(s));
    }
}
