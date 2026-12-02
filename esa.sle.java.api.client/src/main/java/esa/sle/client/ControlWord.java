package esa.sle.client;

import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Objects;

/**
 * An operational control field delivered by ROCF.
 *
 * @param earthReceiveTime when the ground station received the frame that carried it
 * @param antennaId the antenna, as text (local form) or dotted object identifier (global form)
 * @param dataLinkContinuity frames missing before this one, -1 if unknown
 * @param data the four octets of the OCF (a CLCW or another control word)
 * @param privateAnnotation provider specific, empty if none
 */
@SuppressWarnings("ArrayRecordComponent") // copied in and out, compared by content
public record ControlWord(Instant earthReceiveTime, String antennaId, int dataLinkContinuity, byte[] data,
        byte[] privateAnnotation)
{
    public ControlWord
    {
        Objects.requireNonNull(earthReceiveTime, "earthReceiveTime");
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
        return o instanceof ControlWord c && this.earthReceiveTime.equals(c.earthReceiveTime)
               && Objects.equals(this.antennaId, c.antennaId) && this.dataLinkContinuity == c.dataLinkContinuity
               && Arrays.equals(this.data, c.data) && Arrays.equals(this.privateAnnotation, c.privateAnnotation);
    }

    @Override
    public int hashCode()
    {
        return Objects.hash(this.earthReceiveTime, this.antennaId, this.dataLinkContinuity, Arrays.hashCode(this.data),
                            Arrays.hashCode(this.privateAnnotation));
    }

    @Override
    public String toString()
    {
        return "ControlWord[" + this.earthReceiveTime + ", " + this.antennaId + ", continuity "
               + this.dataLinkContinuity + ", " + HexFormat.of().formatHex(this.data) + "]";
    }
}
