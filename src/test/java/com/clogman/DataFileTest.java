package com.clogman;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import net.runelite.client.util.Filepath;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class DataFileTest
{
    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private DataFile file(File directory)
    {
        return new DataFile(Filepath.Unchecked.getRooted(directory.toPath()));
    }

    @Test
    public void nothingKeptIsNull() throws Exception
    {
        assertNull(file(new File(folder.getRoot(), "missing")).read());
    }

    @Test
    public void whatIsWrittenIsRead() throws Exception
    {
        File directory = new File(folder.getRoot(), "plugin");
        DataFile file = file(directory);
        file.write("{\"revision\":1} é");
        assertEquals("{\"revision\":1} é", file.read());
        file.write("{\"revision\":2}");
        assertEquals("{\"revision\":2}", file.read());

        // Only the file itself is left, written as UTF-8
        assertArrayEquals(new String[]{DataFile.NAME}, directory.list());
        assertFalse(new File(directory, DataFile.TEMPORARY_NAME).exists());
        assertEquals("{\"revision\":2}",
            new String(Files.readAllBytes(new File(directory, DataFile.NAME).toPath()), StandardCharsets.UTF_8));
    }

    @Test
    public void leftoverTemporaryFileIsReplaced() throws Exception
    {
        File directory = folder.newFolder("plugin");
        Files.write(new File(directory, DataFile.TEMPORARY_NAME).toPath(), "half written".getBytes(StandardCharsets.UTF_8));
        DataFile file = file(directory);
        assertNull(file.read());
        file.write("whole");
        assertEquals("whole", file.read());
        assertFalse(new File(directory, DataFile.TEMPORARY_NAME).exists());
    }
}
