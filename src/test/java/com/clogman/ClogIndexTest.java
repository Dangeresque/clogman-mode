package com.clogman;

import com.clogman.ClogIndex.LogSlot;
import com.clogman.ClogmanPlugin.ClogItem;
import com.clogman.ClogmanPlugin.DerivedItem;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class ClogIndexTest
{
    private static ClogItem item(String name, Integer... ids)
    {
        ClogItem item = new ClogItem();
        item.name = name;
        item.tabs = new ArrayList<>(Collections.singletonList("Bosses"));
        item.allIds = new ArrayList<>(Arrays.asList(ids));
        return item;
    }

    private static LogSlot slot(int id, String name)
    {
        return new LogSlot(id, name, "New page");
    }

    private static ClogIndex index()
    {
        Map<Integer, ClogItem> items = new LinkedHashMap<>();
        items.put(1, item("Axe", 1, 11));
        items.put(2, item("Hat"));
        return new ClogIndex(items, Collections.emptyList());
    }

    @Test
    public void findsItemsByNameAndByAnyOfTheirIds()
    {
        assertEquals((Integer) 1, index().findByName("AXE"));
        assertEquals((Integer) 1, index().findById(11));
        assertEquals((Integer) 2, index().findById(2));
        assertNull(index().findByName("Sword"));
        assertNull(index().findById(3));
    }

    @Test
    public void missingSlotIsAdded()
    {
        ClogIndex added = index().withSlots(Arrays.asList(slot(1, "Axe"), slot(3, "Sword")));
        assertEquals((Integer) 3, added.findById(3));
        assertEquals((Integer) 3, added.findByName("sword"));
        assertEquals("Sword", added.items.get(3).name);
        assertEquals(Collections.singletonList("New page"), added.items.get(3).tabs);
        assertEquals(Collections.singletonList(3), added.items.get(3).getAllIds());
        assertEquals(3, added.items.size());
    }

    @Test
    public void originalIsLeftAsItWas()
    {
        ClogIndex before = index();
        before.withSlots(Arrays.asList(slot(3, "Sword"), slot(4, "Axe")));
        assertEquals(2, before.items.size());
        assertNull(before.findById(4));
        assertEquals(Arrays.asList(1, 11), before.items.get(1).getAllIds());
    }

    @Test
    public void nothingToAddGivesTheSameIndex()
    {
        ClogIndex before = index();
        assertSame(before, before.withSlots(Arrays.asList(slot(1, "Axe"), slot(11, "Axe"), slot(2, "Cap"))));
    }

    @Test
    public void slotWithAKnownNameIsAnotherIdOfThatItem()
    {
        ClogItem known = index().items.get(1);
        known.shopBuyable = true;
        known.craftableFrom = Collections.singletonList(Collections.singletonList(2));
        ClogIndex before = new ClogIndex(Collections.singletonMap(1, known), Collections.emptyList());

        ClogIndex added = before.withSlots(Arrays.asList(slot(4, "axe"), slot(5, "axe")));
        assertEquals(1, added.items.size());
        assertEquals((Integer) 1, added.findById(4));
        assertEquals(Arrays.asList(1, 11, 4, 5), added.items.get(1).getAllIds());
        assertEquals("Axe", added.items.get(1).name);
        assertEquals(known.tabs, added.items.get(1).tabs);
        assertTrue(added.items.get(1).isShopBuyable());
        assertEquals(known.craftableFrom, added.items.get(1).getCraftableFrom());
    }

    @Test
    public void slotOnSeveralPagesIsAddedOnceWithAllOfThem()
    {
        ClogIndex added = index().withSlots(Arrays.asList(
            new LogSlot(3, "Sword", "Raids"), new LogSlot(3, "Sword", "Clues"), new LogSlot(3, "Sword", "Raids")));
        assertEquals(Arrays.asList("Raids", "Clues"), added.items.get(3).tabs);
        assertEquals(Collections.singletonList(3), added.items.get(3).getAllIds());
    }

    @Test
    public void aliasOnSeveralPagesIsAddedOnce()
    {
        ClogIndex added = index().withSlots(Arrays.asList(
            new LogSlot(4, "Axe", "Raids"), new LogSlot(4, "Axe", "Clues")));
        assertEquals(Arrays.asList(1, 11, 4), added.items.get(1).getAllIds());
    }

    @Test
    public void listIsOnlyBelievedIfItHasNearlyEverythingWeKnow()
    {
        Map<Integer, ClogItem> items = new LinkedHashMap<>();
        List<LogSlot> slots = new ArrayList<>();
        for (int id = 1; id <= 10; id++)
        {
            items.put(id, item("Item " + id, id));
            slots.add(slot(id, "Item " + id));
        }
        ClogIndex index = new ClogIndex(items, Collections.emptyList());

        assertTrue(index.agreesWith(slots));
        assertTrue(index.agreesWith(slots.subList(0, 9)));
        assertFalse(index.agreesWith(slots.subList(0, 8)));
        assertFalse(index.agreesWith(Collections.emptyList()));
        // The same item many times over is still only one item
        assertFalse(index.agreesWith(Collections.nCopies(10, slots.get(0))));
    }

    @Test
    public void listIsNeverBelievedWithoutDataToCompare()
    {
        assertFalse(ClogIndex.EMPTY.agreesWith(Collections.emptyList()));
        assertFalse(ClogIndex.EMPTY.agreesWith(Collections.singletonList(slot(1, "Axe"))));
    }

    private static DerivedItem derived(String name, Integer... ids)
    {
        DerivedItem derived = new DerivedItem();
        derived.name = name;
        derived.itemIds = Arrays.asList(ids);
        derived.clogDependencies = Collections.singletonList(Collections.singletonList(2));
        return derived;
    }

    @Test
    public void derivedItemsAreFoundByAnyOfTheirIds()
    {
        DerivedItem bracelet = derived("Bracelet", 50, 51);
        ClogIndex index = new ClogIndex(index().items, Collections.singletonList(bracelet));
        assertSame(bracelet, index.findDerived(50));
        assertSame(bracelet, index.findDerived(51));
        assertTrue(index.owns(bracelet, 51));
        assertNull(index.findDerived(1));
    }

    @Test
    public void collectionLogItemBeatsDerivedItemWithTheSameId()
    {
        // 11 is a variant of clog item 1, 2 a clog item's primary ID
        DerivedItem clash = derived("Clash", 11, 2, 60);
        ClogIndex index = new ClogIndex(index().items, Collections.singletonList(clash));
        assertNull(index.findDerived(11));
        assertNull(index.findDerived(2));
        assertFalse(index.owns(clash, 11));
        assertFalse(index.owns(clash, 2));
        assertEquals((Integer) 1, index.findById(11));
        assertSame(clash, index.findDerived(60));
        assertTrue(index.owns(clash, 60));
    }

    @Test
    public void liveSlotTakesItsIdFromADerivedItem()
    {
        DerivedItem shield = derived("Shield", 70, 71);
        ClogIndex before = new ClogIndex(index().items, Collections.singletonList(shield));
        ClogIndex added = before.withSlots(Collections.singletonList(slot(70, "Shield")));

        assertEquals((Integer) 70, added.findById(70));
        assertNull(added.findDerived(70));
        assertSame(shield, added.findDerived(71));
        assertEquals(Collections.singletonList(shield), added.derivedItems);
        // The old index still has the derived item own it, for whoever is still reading it
        assertSame(shield, before.findDerived(70));
    }

    @Test
    public void indexCannotBeChangedFromOutside()
    {
        Map<Integer, ClogItem> items = new LinkedHashMap<>(index().items);
        List<DerivedItem> derived = new ArrayList<>(Collections.singletonList(derived("Bracelet", 50)));
        ClogIndex index = new ClogIndex(items, derived);
        items.clear();
        derived.clear();
        assertEquals(2, index.items.size());
        assertEquals(1, index.derivedItems.size());
        assertNotSame(items, index.items);
        try
        {
            index.items.clear();
            throw new AssertionError("items could be changed");
        }
        catch (UnsupportedOperationException expected)
        {
            // Swapped, never changed
        }
    }
}
