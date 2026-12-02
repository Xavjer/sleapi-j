package esa.sle.client;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import java.time.Instant;
import java.util.OptionalInt;
import java.util.Set;

import org.junit.jupiter.api.Test;

/** The value types of the client API: validation, defensive copies, equality. */
class ValuesTest
{
    @Test
    void gvcid()
    {
        assertEquals(0, new Gvcid(100, 0, Gvcid.Channel.MASTER, 7).virtualChannel());
        assertEquals(Gvcid.masterChannel(100, 0), new Gvcid(100, 0, Gvcid.Channel.MASTER, 7));
        assertThrows(IllegalArgumentException.class, () -> Gvcid.virtualChannel(100, 0, 64));
        assertThrows(IllegalArgumentException.class, () -> Gvcid.virtualChannel(1024, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> Gvcid.masterChannel(1, 4));
    }

    @Test
    void framesCopyTheirBytes()
    {
        byte[] data = { 1, 2, 3 };
        Frame f = new Frame(Instant.EPOCH, "A", 0, Frame.Quality.GOOD, data, null);
        data[0] = 9;
        assertArrayEquals(new byte[] { 1, 2, 3 }, f.data());
        f.data()[1] = 9;
        assertArrayEquals(new byte[] { 1, 2, 3 }, f.data());
        assertArrayEquals(new byte[0], f.privateAnnotation());
        assertEquals(new Frame(Instant.EPOCH, "A", 0, Frame.Quality.GOOD, new byte[] { 1, 2, 3 }, new byte[0]), f);
        assertNotEquals(new Frame(Instant.EPOCH, "A", 0, Frame.Quality.ERRED, new byte[] { 1, 2, 3 }, null), f);
    }

    @Test
    void cltu()
    {
        Cltu c = Cltu.of(new byte[] { 1 }).delay(Duration.ofMillis(3)).withoutRadiationNotification();
        assertEquals(Duration.ofMillis(3), c.delay());
        assertEquals(false, c.notifyRadiation());
        assertEquals(3000, CltuUser.micros(c.delay()));
        assertEquals(1_500_001, CltuUser.micros(Duration.ofSeconds(1, 500_001_999)));
        Instant now = Instant.now();
        assertThrows(IllegalArgumentException.class, () -> Cltu.of(new byte[1]).radiateBetween(now, now.minusSeconds(1)));
        assertThrows(IllegalArgumentException.class, () -> Cltu.of(new byte[1]).delay(Duration.ofSeconds(-1)));
    }

    @Test
    void fspPacket()
    {
        FspPacket p = FspPacket.of(new byte[] { 1 });
        assertEquals(FspPacket.TransmissionMode.SEQUENCE_CONTROLLED, p.mode());
        assertEquals(Set.of(FspPacket.Notification.ACKNOWLEDGED), p.notifications());
        FspPacket e = FspPacket.expedited(new byte[] { 1 }).map(3).blocking(true)
                .notifyOn(FspPacket.Notification.PROCESSING_STARTED, FspPacket.Notification.RADIATED);
        assertEquals(OptionalInt.of(3), e.mapId());
        assertEquals(true, e.blocking());
        assertEquals(Set.of(FspPacket.Notification.PROCESSING_STARTED, FspPacket.Notification.RADIATED),
                     e.notifications());
        assertEquals(Set.of(), FspPacket.of(new byte[1]).notifyOn().notifications());
    }

    @Test
    void directives()
    {
        assertThrows(IllegalArgumentException.class, () -> new FspDirective.SetVs(256));
        assertThrows(IllegalArgumentException.class, () -> new FspDirective.SetFopSlidingWindow(0));
        assertThrows(IllegalArgumentException.class, () -> new FspDirective.SetT1Initial(Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new FspDirective.ModifyMapMuxControl(new MuxControl.Fifo()));
    }

    @Test
    void rocfStart()
    {
        Gvcid vc = Gvcid.virtualChannel(1, 0, 1);
        assertEquals(OptionalInt.of(2), RocfStart.clcws(vc, 2).tcVirtualChannel());
        assertEquals(RocfStart.UpdateMode.CHANGE_BASED, RocfStart.allControlWords(vc).changeBased().updateMode());
        assertThrows(IllegalArgumentException.class, () -> new RocfStart(null, null, vc, RocfStart.ControlWords.ALL,
                                                                         OptionalInt.of(1),
                                                                         RocfStart.UpdateMode.CONTINUOUS));
    }

    @Test
    void codesOfTheReturnServices()
    {
        assertEquals(ReturnEvent.LockStatus.IN_LOCK, ReturnUser.lock(0));
        assertEquals(ReturnEvent.LockStatus.UNKNOWN, ReturnUser.lock(3));
        assertEquals(ReturnEvent.ProductionStatus.INTERRUPTED, ReturnUser.production(1));
        assertThrows(IllegalStateException.class, () -> ReturnUser.deliveryMode(-1));
    }
}
