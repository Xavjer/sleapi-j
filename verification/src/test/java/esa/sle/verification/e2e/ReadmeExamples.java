package esa.sle.verification.e2e;

import java.time.Instant;

import esa.sle.client.Authentication;
import esa.sle.client.CltuEvent;
import esa.sle.client.CltuReceipt;
import esa.sle.client.CltuUser;
import esa.sle.client.RafStart;
import esa.sle.client.RafUser;
import esa.sle.client.ReturnEvent;
import esa.sle.client.Secret;
import esa.sle.client.SleConfig;
import esa.sle.client.SleUser;

/**
 * The quick start of the README, kept here so that the build compiles it. Not run: it needs a
 * ground station. Keep both in step.
 */
final class ReadmeExamples
{
    private ReadmeExamples()
    {
    }

    static void rafAndCltu(byte[] cltuBytes)
    {
        SleConfig config = SleConfig.builder()
                .local("MCS", Secret.hex("0011223344556677"))
                .peer("GS1", Secret.hex("8899aabbccddeeff"), Authentication.BIND)
                .responderPort("GS1_TM", "gs1.example.org", 5100)
                .build();

        try (SleUser sle = SleUser.start(config);
             RafUser raf = sle.raf("sagr=3.spack=facility-PASS1.rsl-fg=1.raf=onlt1"))
        {
            raf.onData(frame -> archive(frame.earthReceiveTime(), frame.data()));
            raf.onEvent(event -> {
                if (event instanceof ReturnEvent.LossOfFrameSync loss) log(loss);
            });
            raf.bind().join();
            raf.start(RafStart.allFrames()).join();
            // ... frames arrive ...
            raf.stop().join();
            raf.unbind().join();

            try (CltuUser cltu = sle.cltu("sagr=3.spack=facility-PASS1.fsl-fg=1.cltu=cltu1"))
            {
                cltu.onEvent(event -> {
                    if (event instanceof CltuEvent.Radiated r) log("CLTU " + r.cltuId() + " radiated");
                });
                cltu.bind().join();
                cltu.start().join();
                CltuReceipt receipt = cltu.transferData(cltuBytes).join();
                log(receipt);
                cltu.stop().join();
                cltu.unbind().join();
            }
        }
    }

    private static void archive(Instant earthReceiveTime, byte[] data)
    {
        log(earthReceiveTime + " " + data.length);
    }

    private static void log(Object message)
    {
        System.out.println(message);
    }
}
