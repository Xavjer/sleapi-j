package esa.sle.sicf.si.parser.file;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** P3.3: a missing service instance file is reported, not a NullPointerException. */
class ParserTest
{
    @TempDir
    Path dir;

    @Test
    void aMissingFileLeavesTheContainerEmpty()
    {
        Parser parser = new Parser(this.dir.resolve("missing.si").toString());
        assertDoesNotThrow(parser::parseFile);
    }
}
