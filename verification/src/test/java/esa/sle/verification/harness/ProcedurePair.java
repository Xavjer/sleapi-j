package esa.sle.verification.harness;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * A provider and a user control file of the ESA test harness that belong together.
 * <p>
 * Pairing rules found in {@code esa.sle.java.api.core.test.harness/procedures}: {@code x-provider.ctl}/{@code x-user.ctl},
 * {@code x-provider-y.ctl}/{@code x-user-y.ctl} and {@code SPR-nnnnp.ctl}/{@code SPR-nnnnu.ctl}.
 * Files without a counterpart (SLE test tool scripts, alternative variants) are not run.
 */
record ProcedurePair(String folder, String name, Path provider, Path user)
{
    static List<ProcedurePair> discover(Path proceduresRoot, String folder)
    {
        Path dir = proceduresRoot.resolve(folder);
        List<ProcedurePair> pairs = new ArrayList<>();
        try (Stream<Path> files = Files.list(dir))
        {
            for (Path provider : files.filter(p -> p.toString().endsWith(".ctl")).sorted().toList())
            {
                String file = provider.getFileName().toString();
                counterpart(file).map(dir::resolve).filter(Files::exists).ifPresent(user -> pairs.add(
                        new ProcedurePair(folder, pairName(file), provider, user)));
            }
        }
        catch (IOException e)
        {
            throw new UncheckedIOException(e);
        }
        return pairs;
    }

    /** {@code raf1-provider.ctl} gives {@code raf1}, {@code SPR-1254p.ctl} gives {@code SPR-1254}. */
    private static String pairName(String providerFile)
    {
        String name = providerFile.substring(0, providerFile.length() - ".ctl".length());
        if (name.contains("-provider"))
        {
            return name.replace("-provider", "");
        }
        return name.substring(0, name.length() - 1);
    }

    private static Optional<String> counterpart(String providerFile)
    {
        if (providerFile.contains("-provider"))
        {
            return Optional.of(providerFile.replace("-provider", "-user"));
        }
        if (providerFile.startsWith("SPR") && providerFile.endsWith("p.ctl"))
        {
            return Optional.of(providerFile.substring(0, providerFile.length() - "p.ctl".length()) + "u.ctl");
        }
        return Optional.empty();
    }

    /** Command tokens as the harness reads them: comments and blank lines removed. */
    static List<String> tokens(Path ctl)
    {
        try
        {
            return Files.readAllLines(ctl, StandardCharsets.UTF_8).stream()
                    .map(l -> l.contains("#") ? l.substring(0, l.indexOf('#')) : l)
                    .map(String::strip)
                    .filter(l -> !l.isEmpty())
                    .toList();
        }
        catch (IOException e)
        {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Loop repetitions above which a procedure is a stress test (control-v3/raf-st plays its loop 20000
     * times); those run for hours, end only by being killed, and are not compared.
     */
    static final int STRESS_REPETITIONS = 1000;

    /** Whether either side plays a loop more than {@link #STRESS_REPETITIONS} times. */
    boolean stressTest()
    {
        return repeatsBeyond(tokens(this.provider)) || repeatsBeyond(tokens(this.user));
    }

    private static boolean repeatsBeyond(List<String> tokens)
    {
        for (int i = 0; i + 1 < tokens.size(); i++)
        {
            if (tokens.get(i).equals("play_loop_sequence") && tokens.get(i + 1).matches("\\d+")
                && Integer.parseInt(tokens.get(i + 1)) > STRESS_REPETITIONS)
            {
                return true;
            }
        }
        return false;
    }

    /**
     * The point in time the procedures were written for: inside the provision period the
     * provider configures (one hour after its start), falling back to the user's.
     */
    LocalDateTime referenceTime()
    {
        Optional<LocalDateTime[]> period = provisionPeriod(this.provider).or(() -> provisionPeriod(this.user));
        if (period.isEmpty())
        {
            return LocalDateTime.of(2019, 1, 1, 0, 0);
        }
        LocalDateTime start = period.get()[0];
        LocalDateTime stop = period.get()[1];
        Duration length = Duration.between(start, stop);
        return length.compareTo(Duration.ofHours(2)) > 0 ? start.plusHours(1) : start.plus(length.dividedBy(2));
    }

    private static Optional<LocalDateTime[]> provisionPeriod(Path ctl)
    {
        List<String> t = tokens(ctl);
        for (int i = 0; i + 2 < t.size(); i++)
        {
            if (t.get(i).equals("set_pp"))
            {
                try
                {
                    return Optional.of(new LocalDateTime[] { LocalDateTime.parse(t.get(i + 1)),
                                                             LocalDateTime.parse(t.get(i + 2)) });
                }
                catch (RuntimeException e)
                {
                    return Optional.empty();
                }
            }
        }
        return Optional.empty();
    }

    /**
     * Copy of the control file with the harness command {@code timeoffset - <seconds>} inserted
     * right after the first {@code down <service instance>}, so the API clock runs at the
     * reference time. The ESA files themselves stay untouched.
     */
    static List<String> withTimeOffset(Path ctl, long secondsBack)
    {
        List<String> out = new ArrayList<>();
        boolean inserted = false;
        List<String> lines;
        try
        {
            lines = Files.readAllLines(ctl, StandardCharsets.UTF_8);
        }
        catch (IOException e)
        {
            throw new UncheckedIOException(e);
        }
        boolean afterDown = false;
        for (String line : lines)
        {
            out.add(line);
            String command = (line.contains("#") ? line.substring(0, line.indexOf('#')) : line).strip();
            if (inserted || command.isEmpty())
            {
                continue;
            }
            if (afterDown)
            {
                out.add("timeoffset");
                out.add("-");
                out.add(Long.toString(secondsBack));
                inserted = true;
            }
            afterDown = command.equals("down");
        }
        return out;
    }
}
