package esa.sle.client;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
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

    /** P8.1: USLP channels have frame version 12 and a 16-bit spacecraft ID; TM and AOS keep theirs. */
    @Test
    void uslpChannels()
    {
        assertEquals(new Gvcid(65535, 12, Gvcid.Channel.VIRTUAL, 63), Gvcid.uslpVirtualChannel(65535, 63));
        assertEquals(Gvcid.masterChannel(40000, Gvcid.USLP), Gvcid.uslpMasterChannel(40000));
        assertTrue(Gvcid.uslpMasterChannel(1).isUslp());
        assertFalse(Gvcid.masterChannel(1, 0).isUslp());
        assertThrows(IllegalArgumentException.class, () -> Gvcid.uslpVirtualChannel(65536, 1));
        assertThrows(IllegalArgumentException.class, () -> Gvcid.uslpVirtualChannel(1, 64));
        assertThrows(IllegalArgumentException.class, () -> Gvcid.virtualChannel(40000, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> Gvcid.masterChannel(1, 11));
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

    @Test
    void providerSettings()
    {
        FspProviderSettings fsp = FspProviderSettings.defaults(List.of(1, 2));
        assertEquals(List.of(), fsp.maps());
        assertEquals(fsp, fsp.toBuilder().build());
        assertEquals(List.of(3), fsp.toBuilder().maps(List.of(3)).build().maps());
        assertThrows(IllegalArgumentException.class, () -> FspProviderSettings.defaults(List.of()));
        assertThrows(IllegalArgumentException.class, () -> FspProviderSettings.defaults(List.of(2048)));
        assertThrows(IllegalArgumentException.class,
                     () -> FspProviderSettings.builder(List.of(1)).buffer(100, 99).build());
        assertThrows(IllegalArgumentException.class,
                     () -> FspProviderSettings.builder(List.of(1)).blocking(Duration.ZERO).build());
        assertThrows(IllegalArgumentException.class, () -> new FspProviderSettings.Fop(FspParameter.FopState.ACTIVE,
                10, Duration.ofSeconds(1), 3, FspDirective.TimeoutType.SUSPEND_AD, 0));

        CltuProviderSettings cltu = CltuProviderSettings.defaults();
        assertEquals(64, cltu.buffer(64, 100).maximumCltuLength());
        assertThrows(IllegalArgumentException.class, () -> cltu.buffer(100, 64));

        ThrownEvent event = new ThrownEvent(1, 2, new byte[] { 3 });
        assertEquals(event, new ThrownEvent(1, 2, new byte[] { 3 }));
        assertArrayEquals(new byte[0], new ThrownEvent(1, 2, null).qualifier());
    }
}
