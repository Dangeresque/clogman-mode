package com.clogman;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.StandardCopyOption;
import net.runelite.client.util.Filepath;

/**
 * Keeps downloaded restriction data in the plugin's directory.
 */
class DataFile implements DataDownloader.Storage
{
    static final String NAME = "clog_restrictions.json";
    static final String TEMPORARY_NAME = NAME + ".tmp";

    private final Filepath directory;

    DataFile(Filepath directory)
    {
        this.directory = directory;
    }

    @Override
    public String read() throws IOException
    {
        Filepath file = directory.joinSegment(NAME);
        if (!file.isFile())
        {
            return null;
        }
        try (InputStream in = file.openInputStream())
        {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Override
    public synchronized void write(String text) throws IOException
    {
        directory.createDirectories();
        // Written aside and then moved in one step, so the file is never half written
        Filepath temporary = directory.joinSegment(TEMPORARY_NAME);
        Filepath file = directory.joinSegment(NAME);
        temporary.write(text.getBytes(StandardCharsets.UTF_8));
        try
        {
            temporary.moveTo(file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        }
        catch (AtomicMoveNotSupportedException e)
        {
            temporary.moveTo(file, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
