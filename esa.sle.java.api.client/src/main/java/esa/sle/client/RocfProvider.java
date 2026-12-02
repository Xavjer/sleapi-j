package esa.sle.client;

import java.util.Optional;
import java.util.OptionalInt;

import ccsds.sle.api.isle.iop.ISLE_Operation;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isle.iutl.ISLE_Time;
import ccsds.sle.api.isrv.irocf.IROCF_SIAdmin;
import ccsds.sle.api.isrv.irocf.IROCF_SIUpdate;
import ccsds.sle.api.isrv.irocf.IROCF_Start;
import ccsds.sle.api.isrv.irocf.IROCF_SyncNotify;
import ccsds.sle.api.isrv.irocf.IROCF_TransferData;
import ccsds.sle.api.isrv.irocf.types.ROCF_ChannelType;
import ccsds.sle.api.isrv.irocf.types.ROCF_ControlWordType;
import ccsds.sle.api.isrv.irocf.types.ROCF_DeliveryMode;
import ccsds.sle.api.isrv.irocf.types.ROCF_Gvcid;
import ccsds.sle.api.isrv.irocf.types.ROCF_LockStatus;
import ccsds.sle.api.isrv.irocf.types.ROCF_ProductionStatus;
import ccsds.sle.api.isrv.irocf.types.ROCF_StartDiagnostic;
import ccsds.sle.api.isrv.irocf.types.ROCF_UpdateMode;

/**
 * Return Operational Control Fields, provider side (CCSDS 911.5); see {@link ReturnProvider}.
 * The provider extracts the OCFs as the user started (channel, control word type, TC virtual
 * channel, update mode) and passes them on with {@link #transferData}; the frames it looked at
 * go to the status reports with {@link #framesProcessed(long)}. Created by
 * {@link SleProvider#rocf(InstanceConfig, ReturnProviderSettings, RocfPermissions)}.
 */
public final class RocfProvider extends ReturnProvider<ControlWord, RocfStart>
{
    RocfProvider(SleProvider owner, InstanceConfig config, ReturnProviderSettings settings,
                 RocfPermissions permissions)
    {
        super(owner, SLE_ApplicationIdentifier.sleAI_rtnChOcf, config, settings, admin -> {
            IROCF_SIAdmin rocf = admin.queryInterface(IROCF_SIAdmin.class);
            rocf.setDeliveryMode(ROCF_DeliveryMode.getROCFDeliveryMode(apiDeliveryMode(settings.deliveryMode()).getCode()));
            if (settings.deliveryMode() != DeliveryMode.OFFLINE)
            {
                rocf.setLatencyLimit(settings.latencySeconds());
            }
            rocf.setTransferBufferSize(settings.transferBufferSize());
            rocf.setPermittedGvcidSet(permissions.gvcids().stream().map(RocfProvider::apiGvcid)
                    .toArray(ROCF_Gvcid[]::new));
            rocf.setPermittedControlWordTypeSet(permissions.controlWords().stream().map(RocfProvider::apiControlWords)
                    .toArray(ROCF_ControlWordType[]::new));
            rocf.setPermittedTcVcidSet(permissions.tcVirtualChannels().stream().mapToLong(Integer::longValue).sorted()
                    .toArray());
            rocf.setPermittedUpdateModeSet(permissions.updateModes().stream().map(RocfProvider::apiUpdateMode)
                    .toArray(ROCF_UpdateMode[]::new));
            rocf.setMinimumReportCycle(settings.minimumReportingCycle().toSeconds());
            rocf.setInitialProductionStatus(production(settings.initialProduction()));
            ROCF_LockStatus lock = lock(settings.initialLock());
            rocf.setInitialFrameSyncLock(lock);
            rocf.setInitialCarrierDemodLock(lock);
            rocf.setInitialSubCarrierDemodLock(lock);
            rocf.setInitialSymbolSyncLock(lock);
        });
    }

    /** Frames looked at since START, for the status reports. */
    public void framesProcessed(long count)
    {
        unwrap(IROCF_SIUpdate.class).setNumFramesProcessed(count);
    }

    @Override
    public void lockStatus(ReturnEvent.LockStatus frameSync, ReturnEvent.LockStatus carrier,
                           ReturnEvent.LockStatus subcarrier, ReturnEvent.LockStatus symbol)
    {
        IROCF_SIUpdate update = unwrap(IROCF_SIUpdate.class);
        update.setFrameSyncLock(lock(frameSync));
        update.setCarrierDemodLock(lock(carrier));
        update.setSubCarrierDemodLock(lock(subcarrier));
        update.setSymbolSyncLock(lock(symbol));
    }

    @Override
    ISLE_Operation transferOperation(ControlWord word)
    {
        IROCF_TransferData td = operation(IROCF_TransferData.class, SLE_OpType.sleOT_transferData);
        td.setEarthReceiveTime(time(word.earthReceiveTime()));
        String antenna = word.antennaId() == null ? "" : word.antennaId();
        if (isGlobalForm(antenna))
        {
            td.setAntennaIdGFString(antenna);
        }
        else
        {
            td.setAntennaIdLF(localForm(antenna));
        }
        td.setDataLinkContinuity(word.dataLinkContinuity());
        td.setData(word.data());
        if (word.privateAnnotation().length > 0)
        {
            td.setPrivateAnnotation(word.privateAnnotation());
        }
        return td;
    }

    @Override
    ISLE_Operation lossOfFrameSyncOperation(ISLE_Time time, ReturnEvent.LockStatus carrier,
                                            ReturnEvent.LockStatus subcarrier, ReturnEvent.LockStatus symbol)
    {
        IROCF_SyncNotify sn = operation(IROCF_SyncNotify.class, SLE_OpType.sleOT_syncNotify);
        sn.setLossOfFrameSync(time, lock(symbol), lock(subcarrier), lock(carrier));
        return sn;
    }

    @Override
    ISLE_Operation productionChangeOperation(ReturnEvent.ProductionStatus status)
    {
        IROCF_SyncNotify sn = operation(IROCF_SyncNotify.class, SLE_OpType.sleOT_syncNotify);
        sn.setProductionStatusChange(production(status));
        return sn;
    }

    @Override
    ISLE_Operation endOfDataOperation()
    {
        IROCF_SyncNotify sn = operation(IROCF_SyncNotify.class, SLE_OpType.sleOT_syncNotify);
        sn.setEndOfData();
        return sn;
    }

    @Override
    void updateProduction(ReturnEvent.ProductionStatus status)
    {
        unwrap(IROCF_SIUpdate.class).setProductionStatus(production(status));
    }

    @Override
    RocfStart startRequest(ISLE_Operation op)
    {
        IROCF_Start start = op.queryInterface(IROCF_Start.class);
        return new RocfStart(start.getStartTime() == null ? null : CdsTimes.toInstant(start.getStartTime()),
                             start.getStopTime() == null ? null : CdsTimes.toInstant(start.getStopTime()),
                             RocfUser.gvcid(start.getGvcid()),
                             RocfUser.controlWords(start.getControlWordType()).orElseThrow(),
                             start.getTcVcidUsed() ? OptionalInt.of(Math.toIntExact(start.getTcVcid()))
                                     : OptionalInt.empty(),
                             RocfUser.updateMode(start.getUpdateMode()).orElseThrow());
    }

    @Override
    void startResult(ISLE_Operation op, Optional<StartRejection> rejection)
    {
        IROCF_Start start = op.queryInterface(IROCF_Start.class);
        if (rejection.isPresent())
        {
            start.setStartDiagnostic(ROCF_StartDiagnostic.getStartDiagnosticByCode(startDiagnosticCode(rejection.get(), 8)));
        }
        else
        {
            start.setPositiveResult();
        }
    }

    private static ROCF_Gvcid apiGvcid(Gvcid id)
    {
        return new ROCF_Gvcid(id.channel() == Gvcid.Channel.MASTER ? ROCF_ChannelType.rocfCT_MasterChannel
                : ROCF_ChannelType.rocfCT_VirtualChannel, id.spacecraftId(), id.frameVersion(), id.virtualChannel());
    }

    private static ROCF_ControlWordType apiControlWords(RocfStart.ControlWords words)
    {
        return switch (words)
        {
        case ALL -> ROCF_ControlWordType.rocfCWT_allControlWords;
        case CLCW -> ROCF_ControlWordType.rocfCWT_clcw;
        case NOT_CLCW -> ROCF_ControlWordType.rocfCWT_notClcw;
        };
    }

    private static ROCF_UpdateMode apiUpdateMode(RocfStart.UpdateMode mode)
    {
        return mode == RocfStart.UpdateMode.CONTINUOUS ? ROCF_UpdateMode.rocfUM_continuous
                : ROCF_UpdateMode.rocfUM_changeBased;
    }

    private static ROCF_LockStatus lock(ReturnEvent.LockStatus s)
    {
        return ROCF_LockStatus.getLockStatusByCode(lockCode(s));
    }

    private static ROCF_ProductionStatus production(ReturnEvent.ProductionStatus s)
    {
        return ROCF_ProductionStatus.getProductionStatusByCode(productionCode(s));
    }
}
