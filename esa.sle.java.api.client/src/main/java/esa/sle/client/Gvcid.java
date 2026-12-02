package esa.sle.client;

import java.util.Objects;

/**
 * Global virtual channel identifier of RCF and ROCF: spacecraft, transfer frame version and a
 * master or virtual channel.
 *
 * @param frameVersion transfer frame version number: 0 for TM, 1 for AOS
 * @param virtualChannel the virtual channel, ignored (0) for a master channel
 */
public record Gvcid(int spacecraftId, int frameVersion, Channel channel, int virtualChannel)
{
    public enum Channel
    {
        MASTER, VIRTUAL
    }

    public Gvcid
    {
        Objects.requireNonNull(channel, "channel");
        if (spacecraftId < 0 || spacecraftId > 1023)
        {
            throw new IllegalArgumentException("spacecraft id " + spacecraftId);
        }
        if (frameVersion < 0 || frameVersion > 3)
        {
            throw new IllegalArgumentException("frame version " + frameVersion);
        }
        if (channel == Channel.MASTER)
        {
            virtualChannel = 0;
        }
        else if (virtualChannel < 0 || virtualChannel > 63)
        {
            throw new IllegalArgumentException("virtual channel " + virtualChannel);
        }
    }

    public static Gvcid masterChannel(int spacecraftId, int frameVersion)
    {
        return new Gvcid(spacecraftId, frameVersion, Channel.MASTER, 0);
    }

    public static Gvcid virtualChannel(int spacecraftId, int frameVersion, int virtualChannel)
    {
        return new Gvcid(spacecraftId, frameVersion, Channel.VIRTUAL, virtualChannel);
    }

    @Override
    public String toString()
    {
        return "Gvcid[" + this.spacecraftId + "/" + this.frameVersion
               + (this.channel == Channel.MASTER ? "/master" : "/vc" + this.virtualChannel) + "]";
    }
}
