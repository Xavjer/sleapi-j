package esa.sle.client;

import java.util.Objects;

/**
 * Global virtual channel identifier of RCF and ROCF: spacecraft, transfer frame version and a
 * master or virtual channel.
 * <p>
 * USLP channels (frame version number 12, CCSDS 732.1) have a 16-bit spacecraft ID; a service
 * instance names them from SLE version 6 on.
 *
 * @param frameVersion transfer frame version number: 0 for TM, 1 for AOS, 12 for USLP
 * @param virtualChannel the virtual channel, ignored (0) for a master channel
 */
public record Gvcid(int spacecraftId, int frameVersion, Channel channel, int virtualChannel)
{
    public enum Channel
    {
        MASTER, VIRTUAL
    }

    /** Transfer frame version number of USLP ('1100'B). */
    public static final int USLP = 12;

    public Gvcid
    {
        Objects.requireNonNull(channel, "channel");
        if ((frameVersion < 0 || frameVersion > 3) && frameVersion != USLP)
        {
            throw new IllegalArgumentException("frame version " + frameVersion);
        }
        if (spacecraftId < 0 || spacecraftId > (frameVersion == USLP ? 65535 : 1023))
        {
            throw new IllegalArgumentException("spacecraft id " + spacecraftId);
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

    /** A USLP master channel; needs SLE version 6. */
    public static Gvcid uslpMasterChannel(int spacecraftId)
    {
        return new Gvcid(spacecraftId, USLP, Channel.MASTER, 0);
    }

    /** A USLP virtual channel (0 to 63); needs SLE version 6. */
    public static Gvcid uslpVirtualChannel(int spacecraftId, int virtualChannel)
    {
        return new Gvcid(spacecraftId, USLP, Channel.VIRTUAL, virtualChannel);
    }

    /** Whether this is a USLP channel, which a service instance names from SLE version 6 on. */
    public boolean isUslp()
    {
        return this.frameVersion == USLP;
    }

    @Override
    public String toString()
    {
        return "Gvcid[" + this.spacecraftId + "/" + this.frameVersion
               + (this.channel == Channel.MASTER ? "/master" : "/vc" + this.virtualChannel) + "]";
    }
}
