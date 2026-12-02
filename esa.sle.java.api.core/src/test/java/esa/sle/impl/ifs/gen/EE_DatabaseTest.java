package esa.sle.impl.ifs.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import ccsds.sle.api.isle.exception.HRESULT;

/** P3.3: the configuration file of a database is closed on every path. P4.2: text works as a file. */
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

    /** P4.2 step B: a configuration the application holds as text reads as the same file would. */
    @Test
    void textReadsLikeTheFile() throws Exception
    {
        String config = "# comment\nKEY = value\n\nLIST = {\n  a\n}\n";
        Path file = Files.writeString(this.dir.resolve("config.txt"), config);
        try (EE_Database fromFile = new EE_Database(); EE_Database fromText = new EE_Database())
        {
            assertEquals(HRESULT.S_OK, fromFile.open(EE_ConfigSource.file(file.toString())));
            assertEquals(HRESULT.S_OK, fromText.open(EE_ConfigSource.text("config", config)));
            EEGEN_TokenTypes token;
            do
            {
                EE_Reference<String> fileName = new EE_Reference<>();
                EE_Reference<String> fileValue = new EE_Reference<>();
                EE_Reference<String> textName = new EE_Reference<>();
                EE_Reference<String> textValue = new EE_Reference<>();
                token = fromFile.getNextTokens(fileName, fileValue);
                assertEquals(token, fromText.getNextTokens(textName, textValue));
                assertEquals(fileName.getReference(), textName.getReference());
                assertEquals(fileValue.getReference(), textValue.getReference());
            }
            while (token != EEGEN_TokenTypes.eeGEN_TTeof);
        }
    }

    @Test
    void aDirectoryIsNoConfigurationFile()
    {
        try (EE_Database database = new EE_Database())
        {
            assertEquals(HRESULT.SLE_E_NOFILE, database.open(EE_ConfigSource.file(this.dir.toString())));
        }
    }
}
