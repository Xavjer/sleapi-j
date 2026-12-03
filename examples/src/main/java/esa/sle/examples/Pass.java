package esa.sle.examples;

import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

/**
 * What both versions of the example share: the service instances of the pass and what the pass
 * brought. Plain Java, no SLE types, so the two versions can be compared.
 */
public final class Pass
{
    /** Return All Frames, online timely, as the service agreement names it. */
    public static final String RAF_SII = "sagr=3.spack=facility-PASS1.rsl-fg=1.raf=onlt1";

    /** Forward CLTU. */
    public static final String CLTU_SII = "sagr=3.spack=facility-PASS1.fsl-fg=1.cltu=cltu1";

    private Pass()
    {
    }

    /**
     * The result of a pass.
     *
     * @param frames the telemetry frames received over RAF, in order
     * @param radiatedCltus the identifiers of the CLTUs the station reported radiated, in order
     */
    public record Result(List<Frame> frames, List<Long> radiatedCltus)
    {
        public Result
        {
            frames = List.copyOf(frames);
            radiatedCltus = List.copyOf(radiatedCltus);
        }
    }

    /** A telemetry frame with the time the ground station received it. */
    @SuppressWarnings("ArrayRecordComponent") // copied in and out, compared by content
    public record Frame(Instant earthReceiveTime, byte[] data)
    {
        public Frame
        {
            Objects.requireNonNull(earthReceiveTime, "earthReceiveTime");
            data = data.clone();
        }

        @Override
        public byte[] data()
        {
            return this.data.clone();
        }

        @Override
        public boolean equals(Object o)
        {
            return o instanceof Frame f && this.earthReceiveTime.equals(f.earthReceiveTime)
                   && Arrays.equals(this.data, f.data);
        }

        @Override
        public int hashCode()
        {
            return 31 * this.earthReceiveTime.hashCode() + Arrays.hashCode(this.data);
        }

        @Override
        public String toString()
        {
            return "Frame[" + this.earthReceiveTime + ", " + HexFormat.of().formatHex(this.data) + "]";
        }
    }
}
