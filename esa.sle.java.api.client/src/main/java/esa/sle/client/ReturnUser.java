package esa.sle.client;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import ccsds.sle.api.isle.iop.ISLE_Operation;
import ccsds.sle.api.isle.iop.ISLE_Stop;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.it.SLE_DeliveryMode;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isle.iutl.ISLE_Time;

/**
 * User side of a return service (RAF, RCF, ROCF): data of type {@code D} and {@link ReturnEvent}s
 * from the provider, in the order it sent them, between START and STOP.
 */
public abstract sealed class ReturnUser<D> extends SleServiceInstance permits RafUser, RcfUser, RocfUser
{
    private volatile Consumer<? super D> dataListener = data -> {
    };

    private volatile Consumer<? super ReturnEvent> eventListener = event -> {
    };

    ReturnUser(SleUser owner, SLE_ApplicationIdentifier service, InstanceConfig config)
    {
        super(owner, service, config);
    }

    /**
     * Receives the delivered data (frames or control words) on the API's receiving thread. A slow
     * listener slows down the provider in complete online delivery and loses data in timely
     * online delivery; hand the data to a queue if processing takes time.
     */
    public void onData(Consumer<? super D> listener)
    {
        this.dataListener = Objects.requireNonNull(listener);
    }

    /** Receives notifications and status reports, in order with the data. */
    public void onEvent(Consumer<? super ReturnEvent> listener)
    {
        this.eventListener = Objects.requireNonNull(listener);
    }

    /** STOP: the provider ends the delivery started with START. */
    public CompletableFuture<Void> stop()
    {
        return invoke(ISLE_Stop.class, SLE_OpType.sleOT_stop, op -> {
        }).thenApply(ret -> null);
    }

    @Override
    final void onServiceInvoke(ISLE_Operation op)
    {
        switch (op.getOperationType())
        {
        case sleOT_transferData -> deliver(this.dataListener, data(op));
        case sleOT_syncNotify -> deliver(this.eventListener, notification(op));
        case sleOT_statusReport -> deliver(this.eventListener, statusReport(op));
        default -> {
            // nothing else comes from a return service provider
        }
        }
    }

    /** TRANSFER-DATA. */
    abstract D data(ISLE_Operation op);

    /** SYNC-NOTIFY. */
    abstract ReturnEvent notification(ISLE_Operation op);

    /** STATUS-REPORT. */
    abstract ReturnEvent statusReport(ISLE_Operation op);

    // ------------------------------------------------- conversions; the codes are the same in all three services

    /** Asking for the local form of a global antenna identifier fails an assertion of the core. */
    static String localAntenna(byte[] localForm)
    {
        return new String(localForm, StandardCharsets.ISO_8859_1);
    }

    static ReturnEvent.LossOfFrameSync lossOfFrameSync(ISLE_Time time, int carrier, int subcarrier, int symbol)
    {
        return new ReturnEvent.LossOfFrameSync(CdsTimes.toInstant(time), lock(carrier), lock(subcarrier), lock(symbol));
    }

    static ReturnEvent.LockStatus lock(int code)
    {
        return switch (code)
        {
        case 0 -> ReturnEvent.LockStatus.IN_LOCK;
        case 1 -> ReturnEvent.LockStatus.OUT_OF_LOCK;
        case 2 -> ReturnEvent.LockStatus.NOT_IN_USE;
        default -> ReturnEvent.LockStatus.UNKNOWN;
        };
    }

    static ReturnEvent.ProductionStatus production(int code)
    {
        return switch (code)
        {
        case 0 -> ReturnEvent.ProductionStatus.RUNNING;
        case 1 -> ReturnEvent.ProductionStatus.INTERRUPTED;
        default -> ReturnEvent.ProductionStatus.HALTED;
        };
    }

    static DeliveryMode deliveryMode(int code)
    {
        if (code == SLE_DeliveryMode.sleDM_rtnTimelyOnline.getCode())
        {
            return DeliveryMode.TIMELY_ONLINE;
        }
        if (code == SLE_DeliveryMode.sleDM_rtnCompleteOnline.getCode())
        {
            return DeliveryMode.COMPLETE_ONLINE;
        }
        if (code == SLE_DeliveryMode.sleDM_rtnOffline.getCode())
        {
            return DeliveryMode.OFFLINE;
        }
        throw new IllegalStateException("delivery mode " + code);
    }
}
