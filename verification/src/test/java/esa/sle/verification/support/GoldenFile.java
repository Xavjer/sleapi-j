package esa.sle.verification.support;

import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Compares a produced text against a committed golden file.
 * <p>
 * The produced text is always written to {@code golden.actualDir}, so CI can publish it. With
 * {@code -Pgolden.record=true} the golden file itself is (re)written and the check passes.
 */
public final class GoldenFile
{
    private GoldenFile()
    {
    }

    /** Writes the produced text for review without comparing, for example from a finally block. */
    public static void writeActual(String relativePath, String actual)
    {
        write(Path.of(System.getProperty("golden.actualDir", "build/golden-actual")).resolve(relativePath),
              actual.replace("\r\n", "\n"));
    }

    /** Whether a golden file exists for the path. */
    public static boolean exists(String relativePath)
    {
        return Files.exists(golden(relativePath));
    }

    /** Whether the golden file exists and equals the text; records nothing. */
    public static boolean matches(String relativePath, String actual)
    {
        Path golden = golden(relativePath);
        return Files.exists(golden) && read(golden).equals(actual.replace("\r\n", "\n"));
    }

    private static Path golden(String relativePath)
    {
        return Path.of(System.getProperty("golden.dir", "src/test/resources/golden")).resolve(relativePath);
    }

    public static void check(String relativePath, String actual)
    {
        String normalised = actual.replace("\r\n", "\n");
        writeActual(relativePath, normalised);

        Path golden = golden(relativePath);
        if (Boolean.getBoolean("golden.record"))
        {
            write(golden, normalised);
            return;
        }
        if (!Files.exists(golden))
        {
            fail("Golden file missing: " + relativePath + " (record with -Pgolden.record=true)");
        }
        String expected = read(golden);
        if (!expected.equals(normalised))
        {
            fail(firstDifference(relativePath, expected, normalised));
        }
    }

    private static String firstDifference(String name, String expected, String actual)
    {
        List<String> e = expected.lines().toList();
        List<String> a = actual.lines().toList();
        int n = Math.min(e.size(), a.size());
        for (int i = 0; i < n; i++)
        {
            if (!e.get(i).equals(a.get(i)))
            {
                return name + " differs at line " + (i + 1) + "\n  expected: " + e.get(i) + "\n  actual:   " + a.get(i);
            }
        }
        return name + " differs in length: expected " + e.size() + " lines, actual " + a.size() + " lines";
    }

    private static String read(Path file)
    {
        try
        {
            return Files.readString(file, StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
        catch (IOException e)
        {
            throw new UncheckedIOException(e);
        }
    }

    private static void write(Path file, String content)
    {
        try
        {
            Files.createDirectories(file.getParent());
            Files.writeString(file, content, StandardCharsets.UTF_8);
        }
        catch (IOException e)
        {
            throw new UncheckedIOException(e);
        }
    }
}
