package esa.sle.impl.ifs.gen;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Where a configuration of the API (service element or proxy configuration, in their text
 * format) comes from: a file, as in 5.1.8, or text the application holds (roadmap P4.2 step B). An
 * application that builds its configuration in code, reads it from a database or a classpath
 * resource passes the text and writes no file.
 */
public interface EE_ConfigSource
{
    /**
     * A reader of the configuration from its beginning; the caller closes it.
     *
     * @throws FileNotFoundException when there is no such configuration
     */
    Reader open() throws IOException;

    /** The file name, or the name the text was given: for messages. */
    String name();

    /** A configuration file, read as UTF-8. */
    static EE_ConfigSource file(String path)
    {
        Objects.requireNonNull(path, "path");
        return new EE_ConfigSource()
        {
            @Override
            public Reader open() throws IOException
            {
                if (new File(path).isDirectory())
                {
                    throw new FileNotFoundException(path + " is a directory");
                }
                return new BufferedReader(new InputStreamReader(new FileInputStream(path), StandardCharsets.UTF_8));
            }

            @Override
            public String name()
            {
                return path;
            }

            @Override
            public String toString()
            {
                return "file " + path;
            }
        };
    }

    /** A configuration the application holds as text; {@code name} appears in messages. */
    static EE_ConfigSource text(String name, String text)
    {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(text, "text");
        return new EE_ConfigSource()
        {
            @Override
            public Reader open()
            {
                return new StringReader(text);
            }

            @Override
            public String name()
            {
                return name;
            }

            @Override
            public String toString()
            {
                return "text " + name;
            }
        };
    }
}
