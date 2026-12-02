package esa.sle.client;

import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/**
 * What a ROCF user may request in START: channels, control word types, TC virtual channels (for
 * CLCWs) and update modes. The API rejects other requests itself.
 */
public record RocfPermissions(Set<Gvcid> gvcids, Set<RocfStart.ControlWords> controlWords,
        Set<Integer> tcVirtualChannels, Set<RocfStart.UpdateMode> updateModes)
{
    public RocfPermissions
    {
        gvcids = Set.copyOf(gvcids);
        controlWords = Set.copyOf(EnumSet.copyOf(controlWords));
        tcVirtualChannels = Set.copyOf(tcVirtualChannels);
        updateModes = Set.copyOf(EnumSet.copyOf(updateModes));
        if (gvcids.isEmpty())
        {
            throw new IllegalArgumentException("no channel permitted");
        }
    }

    /** CLCWs of the given channels, any TC virtual channel among those listed, both update modes. */
    public static RocfPermissions clcws(Set<Gvcid> gvcids, Set<Integer> tcVirtualChannels)
    {
        Objects.requireNonNull(tcVirtualChannels, "tcVirtualChannels");
        return new RocfPermissions(gvcids, EnumSet.of(RocfStart.ControlWords.CLCW), tcVirtualChannels,
                                   EnumSet.allOf(RocfStart.UpdateMode.class));
    }
}
