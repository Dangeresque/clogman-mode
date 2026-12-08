package com.clogman;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.IntPredicate;
import java.util.function.UnaryOperator;
import lombok.extern.slf4j.Slf4j;

/**
 * Loads and saves a player's item IDs as JSON lists.
 */
@Slf4j
class SavedItemsStore
{
    static final String UNREADABLE_SUFFIX = ".unreadable";

    private final Gson gson;
    private final UnaryOperator<String> read;
    private final BiConsumer<String, String> write;

    /**
     * @param read  gives the saved text of a key, or null if there is none
     * @param write saves the text of a key
     */
    SavedItemsStore(Gson gson, UnaryOperator<String> read, BiConsumer<String, String> write)
    {
        this.gson = gson;
        this.read = read;
        this.write = write;
    }

    void load(String key, SavedItems items, IntPredicate isKnown)
    {
        items.clear();
        String saved = read.apply(key);
        if (saved == null || saved.isEmpty())
        {
            return;
        }

        try
        {
            Set<Integer> ids = gson.fromJson(saved, new TypeToken<Set<Integer>>(){}.getType());
            if (ids != null)
            {
                items.load(ids, isKnown);
            }
        }
        catch (RuntimeException e)
        {
            log.error("Could not read {}, keeping a copy of it", key, e);
            keepCopy(key, saved);
        }

        if (items.unknownCount() > 0)
        {
            log.warn("{} saved item ID(s) in {} are not a current primary clog ID - keeping them aside", items.unknownCount(), key);
        }
    }

    void save(String key, SavedItems items)
    {
        write.accept(key, gson.toJson(items.all()));
    }

    /**
     * Puts unreadable text aside, as the next save replaces it. Earlier copies are left alone: the
     * list may well have been replaced by a much shorter one since.
     */
    private void keepCopy(String key, String text)
    {
        String copyKey = key + UNREADABLE_SUFFIX;
        for (int n = 2; ; n++)
        {
            String copy = read.apply(copyKey);
            if (text.equals(copy))
            {
                return;
            }
            if (copy == null)
            {
                write.accept(copyKey, text);
                return;
            }
            copyKey = key + UNREADABLE_SUFFIX + n;
        }
    }
}
