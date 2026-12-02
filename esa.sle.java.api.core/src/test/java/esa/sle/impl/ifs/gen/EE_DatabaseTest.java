package esa.sle.impl.ifs.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import ccsds.sle.api.isle.exception.HRESULT;

/** P3.3: the configuration file of a database is closed on every path. */
class EE_DatabaseTest
{
    @TempDir
    Path dir;

    @Test
    void closingWithoutAnOpenFileIsHarmless()
    {
        // A missing configuration file: the service element closes the database after the
        // failed open, which threw a NullPointerException instead of reporting SLE_E_NOFILE.
        EE_Database database = new EE_Database();
        assertEquals(HRESULT.SLE_E_NOFILE, database.open(this.dir.resolve("missing.txt").toString()));
        database.close();
        database.close();
    }

    @Test
    void reopeningClosesTheFirstFile() throws Exception
    {
        Path file = Files.writeString(this.dir.resolve("config.txt"), "KEY = value\n");
        try (EE_Database database = new EE_Database())
        {
            assertEquals(HRESULT.S_OK, database.open(file.toString()));
            assertEquals(HRESULT.S_OK, database.open(file.toString()));
        }
    }
}
