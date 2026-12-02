package esa.sle.client;

import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

import ccsds.sle.api.isle.iop.ISLE_Operation;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isle.iutl.ISLE_Time;
import ccsds.sle.api.isrv.iraf.IRAF_SIAdmin;
import ccsds.sle.api.isrv.iraf.IRAF_SIUpdate;
import ccsds.sle.api.isrv.iraf.IRAF_Start;
import ccsds.sle.api.isrv.iraf.IRAF_SyncNotify;
import ccsds.sle.api.isrv.iraf.IRAF_TransferData;
import ccsds.sle.api.isrv.iraf.types.RAF_DeliveryMode;
import ccsds.sle.api.isrv.iraf.types.RAF_FrameQuality;
import ccsds.sle.api.isrv.iraf.types.RAF_LockStatus;
import ccsds.sle.api.isrv.iraf.types.RAF_ParFrameQuality;
import ccsds.sle.api.isrv.iraf.types.RAF_ProductionStatus;
import ccsds.sle.api.isrv.iraf.types.RAF_StartDiagnostic;

/**
 * Return All Frames, provider side (CCSDS 911.1); see {@link ReturnProvider}. Created by
 * {@link SleProvider#raf(InstanceConfig, ReturnProviderSettings)}.
 */
public final class RafProvider extends ReturnProvider<Frame, RafStart>
{
    RafProvider(SleProvider owner, InstanceConfig config, ReturnProviderSettings settings,
                Set<RafStart.RequestedQuality> permittedQualities)
    {
        super(owner, SLE_ApplicationIdentifier.sleAI_rtnAllFrames, config, settings, admin -> {
            IRAF_SIAdmin raf = admin.queryInterface(IRAF_SIAdmin.class);
            raf.setDeliveryMode(RAF_DeliveryMode.getRAFDelModeByCode(apiDeliveryMode(settings.deliveryMode()).getCode()));
            if (settings.deliveryMode() != DeliveryMode.OFFLINE)
            {
                raf.setLatencyLimit(settings.latencySeconds());
            }
            raf.setTransferBufferSize(settings.transferBufferSize());
            raf.setPermittedFrameQuality(EnumSet.copyOf(permittedQualities).stream().map(q -> switch (q)
            {
            case GOOD_FRAMES_ONLY -> RAF_ParFrameQuality.rafPQ_goodFramesOnly;
            case ERRED_FRAMES_ONLY -> RAF_ParFrameQuality.rafPQ_erredFramesOnly;
            case ALL_FRAMES -> RAF_ParFrameQuality.rafPQ_allFrames;
            }).toArray(RAF_ParFrameQuality[]::new));
            raf.setMinimumReportCycle(settings.minimumReportingCycle().toSeconds());
            raf.setInitialProductionStatus(production(settings.initialProduction()));
            RAF_LockStatus lock = lock(settings.initialLock());
            raf.setInitialFrameSyncLock(lock);
            raf.setInitialCarrierDemodLock(lock);
            raf.setInitialSubCarrierDemodLock(lock);
            raf.setInitialSymbolSyncLock(lock);
        });
    }

    @Override
    public void lockStatus(ReturnEvent.LockStatus frameSync, ReturnEvent.LockStatus carrier,
                           ReturnEvent.LockStatus subcarrier, ReturnEvent.LockStatus symbol)
    {
        IRAF_SIUpdate update = unwrap(IRAF_SIUpdate.class);
        update.setFrameSyncLock(lock(frameSync));
        update.setCarrierDemodLock(lock(carrier));
        update.setSubCarrierDemodLock(lock(subcarrier));
        update.setSymbolSyncLock(lock(symbol));
    }

    @Override
    ISLE_Operation transferOperation(Frame frame)
    {
        IRAF_TransferData td = operation(IRAF_TransferData.class, SLE_OpType.sleOT_transferData);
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
        td.setFrameQuality(switch (frame.quality())
        {
        case GOOD -> RAF_FrameQuality.rafFQ_good;
        case ERRED -> RAF_FrameQuality.rafFQ_erred;
        case UNDETERMINED -> RAF_FrameQuality.rafFQ_undetermined;
        });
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
        IRAF_SyncNotify sn = operation(IRAF_SyncNotify.class, SLE_OpType.sleOT_syncNotify);
        // the API takes symbol, subcarrier and carrier, in that order
        sn.setLossOfFrameSync(time, lock(symbol), lock(subcarrier), lock(carrier));
        return sn;
    }

    @Override
    ISLE_Operation productionChangeOperation(ReturnEvent.ProductionStatus status)
    {
        IRAF_SyncNotify sn = operation(IRAF_SyncNotify.class, SLE_OpType.sleOT_syncNotify);
        sn.setProductionStatusChange(production(status));
        return sn;
    }

    @Override
    ISLE_Operation endOfDataOperation()
    {
        IRAF_SyncNotify sn = operation(IRAF_SyncNotify.class, SLE_OpType.sleOT_syncNotify);
        sn.setEndOfData();
        return sn;
    }

    @Override
    void updateProduction(ReturnEvent.ProductionStatus status)
    {
        unwrap(IRAF_SIUpdate.class).setProductionStatus(production(status));
    }

    @Override
    RafStart startRequest(ISLE_Operation op)
    {
        IRAF_Start start = op.queryInterface(IRAF_Start.class);
        return new RafStart(start.getStartTime() == null ? null : CdsTimes.toInstant(start.getStartTime()),
                            start.getStopTime() == null ? null : CdsTimes.toInstant(start.getStopTime()),
                            RafUser.requestedQuality(start.getRequestedFrameQuality().getCode()));
    }

    @Override
    void startResult(ISLE_Operation op, Optional<StartRejection> rejection)
    {
        IRAF_Start start = op.queryInterface(IRAF_Start.class);
        if (rejection.isPresent())
        {
            start.setStartDiagnostic(RAF_StartDiagnostic.getStartDiagnosticByCode(startDiagnosticCode(rejection.get(), 4)));
        }
        else
        {
            start.setPositiveResult();
        }
    }

    private static RAF_LockStatus lock(ReturnEvent.LockStatus s)
    {
        return RAF_LockStatus.getLockStatusByCode(lockCode(s));
    }

    private static RAF_ProductionStatus production(ReturnEvent.ProductionStatus s)
    {
        return RAF_ProductionStatus.getProductionStatusByCode(productionCode(s));
    }
}
