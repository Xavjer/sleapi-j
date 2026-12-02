package esa.sle.client;

import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Objects;

/**
 * A frame delivered by RAF or RCF.
 *
 * @param earthReceiveTime when the ground station received it (picosecond resolution where the
 *            provider sends it)
 * @param antennaId the antenna, as text (local form) or dotted object identifier (global form)
 * @param dataLinkContinuity frames missing before this one, -1 if unknown
 * @param quality the quality the provider determined (RCF delivers good frames only)
 * @param data the frame
 * @param privateAnnotation provider specific, empty if none
 */
@SuppressWarnings("ArrayRecordComponent") // copied in and out, compared by content
public record Frame(Instant earthReceiveTime, String antennaId, int dataLinkContinuity, Quality quality, byte[] data,
        byte[] privateAnnotation)
{
    public enum Quality
    {
        GOOD, ERRED, UNDETERMINED
    }

    public Frame
    {
        Objects.requireNonNull(earthReceiveTime, "earthReceiveTime");
        Objects.requireNonNull(quality, "quality");
        data = data.clone();
        privateAnnotation = privateAnnotation == null ? new byte[0] : privateAnnotation.clone();
    }

    @Override
    public byte[] data()
    {
        return this.data.clone();
    }

    @Override
    public byte[] privateAnnotation()
    {
        return this.privateAnnotation.clone();
    }

    @Override
    public boolean equals(Object o)
    {
        return o instanceof Frame f && this.earthReceiveTime.equals(f.earthReceiveTime)
               && Objects.equals(this.antennaId, f.antennaId) && this.dataLinkContinuity == f.dataLinkContinuity
               && this.quality == f.quality && Arrays.equals(this.data, f.data)
               && Arrays.equals(this.privateAnnotation, f.privateAnnotation);
    }

    @Override
    public int hashCode()
    {
        return Objects.hash(this.earthReceiveTime, this.antennaId, this.dataLinkContinuity, this.quality,
                            Arrays.hashCode(this.data), Arrays.hashCode(this.privateAnnotation));
    }

    @Override
    public String toString()
    {
        return "Frame[" + this.earthReceiveTime + ", " + this.antennaId + ", continuity " + this.dataLinkContinuity + ", "
               + this.quality + ", " + this.data.length + " bytes " + HexFormat.of().formatHex(this.data, 0,
                                                                                            Math.min(8, this.data.length))
               + (this.data.length > 8 ? "..." : "") + "]";
    }
}
