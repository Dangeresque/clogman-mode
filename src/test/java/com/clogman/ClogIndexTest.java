package com.clogman;

import com.clogman.ClogIndex.ItemSet;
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

    private static DerivedItem derived(int id, List<List<Integer>> deps, List<List<Integer>> dropFree)
    {
        DerivedItem derived = derived("Piece " + id, id);
        derived.clogDependencies = deps;
        derived.clogDependenciesDropFree = dropFree;
        return derived;
    }

    private static List<List<Integer>> ways(Integer[]... ways)
    {
        List<List<Integer>> result = new ArrayList<>();
        for (Integer[] way : ways)
        {
            result.add(Arrays.asList(way));
        }
        return result;
    }

    private static Integer[] of(Integer... ids)
    {
        return ids;
    }

    private static ItemSet set(int id, Integer... pieces)
    {
        return new ItemSet(id, "Set " + id, Arrays.asList(pieces));
    }

    /**
     * Clog items 1 (also 11), 2, 3 and 4; derived pieces 40 and 41 need 3 and 4, but only 40 drops
     * pre-made; 42 needs 2 unless drops are free; 43 needs 1 or 2; 44 needs 3 and 4, or 1.
     */
    private static ClogIndex setsIndex()
    {
        Map<Integer, ClogItem> items = new LinkedHashMap<>(index().items);
        items.put(3, item("Cloth"));
        items.put(4, item("Notes"));
        return new ClogIndex(items, Arrays.asList(
            derived(40, ways(of(3, 4)), ways(of(4))),
            derived(41, ways(of(3, 4)), null),
            derived(42, ways(of(2)), Collections.emptyList()),
            derived(43, ways(of(1), of(2)), null),
            derived(44, ways(of(4, 3), of(1)), null)));
    }

    @Test
    public void setNeedsEveryRestrictedPiece()
    {
        // 11 is a variant of clog item 1, 999 is restricted by nothing
        DerivedItem set = setsIndex().withItemSets(Collections.singletonList(set(100, 11, 2, 999))).findDerived(100);
        assertEquals("Set 100", set.name);
        assertEquals(Collections.singletonList(100), set.getAllItemIds());
        assertEquals(ways(of(1, 2)), set.getClogDependencies());
        assertNull(set.clogDependenciesDropFree);
        assertFalse(set.isDropObtainable());
    }

    @Test
    public void setIsFreedOfDropsOnlyAsFarAsAllItsPiecesAre()
    {
        ClogIndex index = setsIndex().withItemSets(Arrays.asList(set(101, 40, 41), set(102, 40), set(103, 42, 999)));

        // 41 still needs the cloth when drops are free, so the set does too
        assertEquals(ways(of(3, 4)), index.findDerived(101).getEffectiveDependencies(true));
        assertNull(index.findDerived(101).clogDependenciesDropFree);
        assertEquals(ways(of(3, 4)), index.findDerived(102).getEffectiveDependencies(false));
        assertEquals(ways(of(4)), index.findDerived(102).getEffectiveDependencies(true));
        // Nothing left to need once drops are free
        assertEquals(ways(of(2)), index.findDerived(103).getEffectiveDependencies(false));
        assertEquals(Collections.emptyList(), index.findDerived(103).clogDependenciesDropFree);
    }

    @Test
    public void setTakesEveryCombinationOfItsPiecesWaysKeepingTheSmallest()
    {
        ClogIndex index = setsIndex().withItemSets(Arrays.asList(set(104, 43, 2), set(105, 43, 40), set(106, 44, 43)));
        // Needing 2 already covers the way through 1 and 2
        assertEquals(ways(of(2)), index.findDerived(104).getClogDependencies());
        assertEquals(ways(of(1, 3, 4), of(2, 3, 4)), index.findDerived(105).getClogDependencies());
        // {1} covers {1, 2} and {1, 3, 4}, leaving {2, 3, 4}; smallest first, items in order
        assertEquals(ways(of(1), of(2, 3, 4)), index.findDerived(106).getClogDependencies());
    }

    @Test
    public void setWaysAreCappedLikeTheData()
    {
        List<DerivedItem> pieces = new ArrayList<>();
        Integer[] pieceIds = new Integer[8];
        for (int i = 0; i < 8; i++)
        {
            pieceIds[i] = 60 + i;
            pieces.add(derived(60 + i, ways(of(200 + 2 * i), of(201 + 2 * i)), null));
        }
        ClogIndex index = new ClogIndex(index().items, pieces).withItemSets(Collections.singletonList(set(107, pieceIds)));

        List<List<Integer>> deps = index.findDerived(107).getClogDependencies();
        assertEquals(50, deps.size());
        assertEquals(Arrays.asList(200, 202, 204, 206, 208, 210, 212, 214), deps.get(0));
    }

    @Test
    public void manyWaysPerPieceAreCappedAsTheyAreCombined()
    {
        // 50 ways for each of 5 pieces would be 50^5 combinations if they weren't cut down as they go
        List<DerivedItem> pieces = new ArrayList<>();
        Integer[] pieceIds = new Integer[5];
        for (int i = 0; i < 5; i++)
        {
            List<List<Integer>> deps = new ArrayList<>();
            for (int j = 0; j < 50; j++)
            {
                deps.add(Collections.singletonList(1000 * (i + 1) + j));
            }
            pieceIds[i] = 70 + i;
            pieces.add(derived(70 + i, deps, null));
        }
        ClogIndex index = new ClogIndex(index().items, pieces).withItemSets(Collections.singletonList(set(112, pieceIds)));

        List<List<Integer>> deps = index.findDerived(112).getClogDependencies();
        assertEquals(50, deps.size());
        assertEquals(Arrays.asList(1000, 2000, 3000, 4000, 5000), deps.get(0));
    }

    @Test
    public void setListedTwiceIsTakenOnce()
    {
        ClogIndex before = setsIndex();
        ClogIndex after = before.withItemSets(Arrays.asList(set(113, 2), set(113, 3)));
        assertEquals(before.derivedItems.size() + 1, after.derivedItems.size());
        assertEquals(ways(of(2)), after.findDerived(113).getClogDependencies());
    }

    @Test
    public void setOfUnrestrictedPiecesStaysUnrestricted()
    {
        ClogIndex before = setsIndex();
        assertSame(before, before.withItemSets(Arrays.asList(set(108, 998, 999), set(109))));
        assertNull(before.findDerived(108));
    }

    @Test
    public void setWithTheIdOfAnItemIsLeftToThatItem()
    {
        ClogIndex before = setsIndex();
        DerivedItem piece = before.findDerived(41);
        // 11 is a clog item's variant, 41 a derived item's ID
        ClogIndex after = before.withItemSets(Arrays.asList(set(11, 2), set(41, 2), set(110, 2)));
        assertEquals((Integer) 1, after.findById(11));
        assertNull(after.findDerived(11));
        assertSame(piece, after.findDerived(41));
        assertEquals(before.derivedItems.size() + 1, after.derivedItems.size());
        // Reading the sets again for the same data adds nothing
        assertSame(after, after.withItemSets(Arrays.asList(set(11, 2), set(41, 2), set(110, 2))));
        // The old index is left as it was
        assertNull(before.findDerived(110));
    }

    @Test
    public void setOfNewLogItemsIsRestrictedByThem()
    {
        ClogIndex index = index().withSlots(Collections.singletonList(slot(5, "Sword")))
            .withItemSets(Collections.singletonList(set(111, 5, 999)));
        assertEquals(ways(of(5)), index.findDerived(111).getClogDependencies());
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
