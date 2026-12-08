package com.clogman;

import com.google.gson.Gson;
import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import net.runelite.client.util.Filepath;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ExportTest
{
    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private final Gson gson = new Gson();

    // Rooted at the file itself, as Filepath.Chooser gives them
    private Filepath file(String name)
    {
        return Filepath.Unchecked.getRooted(folder.getRoot().toPath().resolve(name));
    }

    private void assertRejected(Filepath file, String message)
    {
        try
        {
            ClogmanPlugin.Export.read(gson, file);
            fail("Expected the file to be rejected");
        }
        catch (IOException e)
        {
            assertEquals(message, e.getMessage());
        }
    }

    @Test
    public void whatIsWrittenIsRead() throws Exception
    {
        Map<Integer, String> unlocks = new LinkedHashMap<>();
        unlocks.put(4151, "Abyssal whip");
        unlocks.put(99999, "Unknown");  // IDs the data doesn't know are kept too

        ClogmanPlugin.Export export = new ClogmanPlugin.Export();
        export.formatVersion = ClogmanPlugin.Export.FORMAT_VERSION;
        export.unlocks = unlocks;
        export.manualUnlocks = Collections.singletonMap(1, "Café");
        export.manualLocks = Collections.emptyMap();

        Filepath file = file("clogman-unlocks.json");
        export.write(gson, file);
        ClogmanPlugin.Export read = ClogmanPlugin.Export.read(gson, file);

        assertEquals(unlocks, read.unlocks);
        assertEquals(Collections.singletonMap(1, "Café"), read.manualUnlocks);
        assertEquals(Collections.emptyMap(), read.manualLocks);
    }

    @Test
    public void missingListsAreEmpty() throws Exception
    {
        Filepath file = file("old.json");
        file.write("{\"formatVersion\":1}");
        ClogmanPlugin.Export read = ClogmanPlugin.Export.read(gson, file);
        assertTrue(read.unlocks.isEmpty());
        assertTrue(read.manualUnlocks.isEmpty());
        assertTrue(read.manualLocks.isEmpty());
    }

    @Test
    public void otherFilesAreRejected() throws Exception
    {
        Filepath notJson = file("not.json");
        notJson.write("not json {");
        assertRejected(notJson, "Not a valid Clogman export file.");

        Filepath notExport = file("other.json");
        notExport.write("{\"something\":\"else\"}");
        assertRejected(notExport, "Not a Clogman export file.");

        Filepath newer = file("newer.json");
        newer.write("{\"formatVersion\":" + (ClogmanPlugin.Export.FORMAT_VERSION + 1) + "}");
        assertRejected(newer, "This file was made by a newer version of Clogman Mode. Please update the plugin.");
    }
}
