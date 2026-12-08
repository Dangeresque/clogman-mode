package com.clogman;

import com.google.gson.Gson;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import static org.junit.Assert.assertEquals;
import org.junit.Test;

public class SavedItemsStoreTest
{
    private final Map<String, String> config = new HashMap<>();
    private final SavedItemsStore store = new SavedItemsStore(new Gson(), config::get, config::put);
    private final SavedItems items = new SavedItems();

    private static Set<Integer> set(Integer... ids)
    {
        return new HashSet<>(Arrays.asList(ids));
    }

    private void load(String text)
    {
        config.put("list", text);
        store.load("list", items, id -> id < 100);
    }

    @Test
    public void whatIsSavedCanBeLoaded()
    {
        load("[1,100]");
        items.known.add(2);
        store.save("list", items);
        store.load("list", items, id -> id < 100);
        assertEquals(set(1, 2), items.known);
        assertEquals(set(1, 2, 100), items.all());
        assertEquals(Collections.singleton("list"), config.keySet());
    }

    @Test
    public void unreadableListIsStillThereAfterASave()
    {
        for (String text : new String[]{"[1,2", "[1,\"x\"]", "{}", "[1.5]", "[1] 2"})
        {
            config.clear();
            load(text);
            items.known.add(3);
            store.save("list", items);
            assertEquals("[3]", config.get("list"));
            assertEquals(text, config.get("list.unreadable"));
        }
    }

    @Test
    public void unreadableListLeavesNothingFromBefore()
    {
        load("[1]");
        load("[2");
        assertEquals(Collections.emptySet(), items.all());
    }

    @Test
    public void loadingItAgainDoesNotCopyItAgain()
    {
        load("[1");
        load("[1");
        assertEquals(2, config.size());
    }

    @Test
    public void everyCopyIsKept()
    {
        load("[1,2,3");
        load("[4");
        load("[5");
        load("[4");
        assertEquals("[1,2,3", config.get("list.unreadable"));
        assertEquals("[4", config.get("list.unreadable2"));
        assertEquals("[5", config.get("list.unreadable3"));
        assertEquals(4, config.size());
    }

    @Test
    public void listsDoNotShareCopies()
    {
        load("[1");
        config.put("other", "[2");
        store.load("other", items, id -> true);
        assertEquals("[1", config.get("list.unreadable"));
        assertEquals("[2", config.get("other.unreadable"));
    }

    @Test
    public void nothingSavedIsNotUnreadable()
    {
        store.load("list", items, id -> true);
        load("");
        load("null");
        load("[]");
        assertEquals(Collections.emptySet(), items.all());
        assertEquals(Collections.singleton("list"), config.keySet());
    }
}
