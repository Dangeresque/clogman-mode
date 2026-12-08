package com.clogman;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import static org.junit.Assert.assertEquals;
import org.junit.Test;

public class SavedItemsTest
{
    private static Set<Integer> set(Integer... ids)
    {
        return new HashSet<>(Arrays.asList(ids));
    }

    private static SavedItems saved(Integer... ids)
    {
        SavedItems items = new SavedItems();
        items.load(set(ids), id -> id < 100);
        return items;
    }

    @Test
    public void unknownIdsAreNotUsedButSavedAgain()
    {
        SavedItems items = saved(1, 100);
        items.known.add(2);
        assertEquals(set(1, 2), items.known);
        assertEquals(set(1, 2, 100), items.all());
        assertEquals(1, items.unknownCount());
    }

    @Test
    public void unknownIdsAreUsedOnceTheDataHasThem()
    {
        SavedItems items = new SavedItems();
        items.load(saved(1, 100).all(), id -> true);
        assertEquals(set(1, 100), items.known);
    }

    @Test
    public void loadingReplacesWhatWasThere()
    {
        SavedItems items = saved(1, 100);
        items.load(set(2), id -> true);
        assertEquals(set(2), items.all());
    }

    @Test
    public void clearingForgetsUnknownIdsToo()
    {
        SavedItems items = saved(1, 100);
        items.clear();
        assertEquals(Collections.emptySet(), items.all());
    }

    @Test
    public void setsCanBeCombinedIncludingUnknownIds()
    {
        SavedItems items = saved(1, 100);
        items.addAll(saved(2, 101));
        assertEquals(set(1, 2, 100, 101), items.all());
        items.removeAll(saved(1, 100));
        assertEquals(set(2, 101), items.all());
        assertEquals(set(2), items.known);
    }

    @Test
    public void brokenEntriesAreSkipped()
    {
        assertEquals(set(1), saved(1, null).all());
    }
}
