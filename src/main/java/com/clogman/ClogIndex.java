package com.clogman;

import com.clogman.ClogmanPlugin.ClogItem;
import com.clogman.ClogmanPlugin.DerivedItem;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The restriction data with the lookups needed to use it. Never changes once built, so the side
 * panel can keep reading one while the client thread swaps in another.
 *
 * An item ID belongs to at most one entry: if a collection log item has it, any derived item
 * listing it is ignored for that ID.
 */
class ClogIndex
{
    /**
     * Part of the known collection log items the game has to list for its list to be believed. They
     * normally all are, so anything less means the list isn't what we take it for.
     */
    private static final double MIN_OVERLAP = 0.9;

    // Most ways to unlock an item kept, as the data generator keeps
    private static final int MAX_DEPENDENCY_SETS = 50;

    // Smallest set first, then by their items in order
    private static final Comparator<TreeSet<Integer>> SMALLEST_FIRST = Comparator
        .<TreeSet<Integer>>comparingInt(TreeSet::size)
        .thenComparing((a, b) ->
        {
            Iterator<Integer> ia = a.iterator();
            Iterator<Integer> ib = b.iterator();
            while (ia.hasNext())
            {
                int compared = Integer.compare(ia.next(), ib.next());
                if (compared != 0)
                {
                    return compared;
                }
            }
            return 0;
        });

    static final ClogIndex EMPTY = new ClogIndex(Collections.emptyMap(), Collections.emptyList());

    // Primary ID -> item
    final Map<Integer, ClogItem> items;
    final List<DerivedItem> derivedItems;
    // Lowercase name -> primary ID
    private final Map<String, Integer> idsByName = new HashMap<>();
    // Any ID of an item, including variants -> primary ID
    private final Map<Integer, Integer> primaryIds = new HashMap<>();
    // Item ID -> the derived item that owns it, leaving out IDs a collection log item has
    private final Map<Integer, DerivedItem> derivedById = new HashMap<>();

    ClogIndex(Map<Integer, ClogItem> items, List<DerivedItem> derivedItems)
    {
        this.items = Collections.unmodifiableMap(new LinkedHashMap<>(items));
        this.derivedItems = Collections.unmodifiableList(new ArrayList<>(derivedItems));
        this.items.forEach((primaryId, item) ->
        {
            idsByName.put(item.name.toLowerCase(), primaryId);
            for (Integer variantId : item.getAllIds())
            {
                primaryIds.put(variantId, primaryId);
            }
            primaryIds.putIfAbsent(primaryId, primaryId);
        });
        for (DerivedItem derived : this.derivedItems)
        {
            for (Integer id : derived.getAllItemIds())
            {
                if (!primaryIds.containsKey(id))
                {
                    derivedById.put(id, derived);
                }
            }
        }
    }

    /**
     * Primary ID of the collection log item with this name, or null if there is none.
     */
    Integer findByName(String name)
    {
        return idsByName.get(name.toLowerCase());
    }

    /**
     * Primary ID of the collection log item that has this ID, or null if there is none.
     */
    Integer findById(int itemId)
    {
        return primaryIds.get(itemId);
    }

    /**
     * The derived item that owns this ID, or null if there is none or a collection log item has it.
     */
    DerivedItem findDerived(int itemId)
    {
        return derivedById.get(itemId);
    }

    /**
     * Whether this derived item, rather than a collection log item, owns this ID.
     */
    boolean owns(DerivedItem derived, int itemId)
    {
        return derivedById.get(itemId) == derived;
    }

    /**
     * Whether a list of collection log slots read from the game looks right. Never when there is
     * no data to compare it with.
     */
    boolean agreesWith(Collection<LogSlot> slots)
    {
        long listed = slots.stream().map(slot -> findById(slot.itemId)).filter(id -> id != null).distinct().count();
        return !items.isEmpty() && listed >= items.size() * MIN_OVERLAP;
    }

    /**
     * A copy of this index that also has the slots missing from it, or this one if none are. A slot
     * whose ID a derived item has becomes a collection log item, and the derived item loses that ID.
     *
     * A slot with the name of an item we have becomes another ID of that item. It may really be a
     * separate slot, but then it is only unlocked too easily until the data knows better.
     */
    ClogIndex withSlots(Collection<LogSlot> slots)
    {
        Map<Integer, ClogItem> merged = new LinkedHashMap<>(items);
        boolean changed = false;
        for (LogSlot slot : slots)
        {
            if (findById(slot.itemId) != null)
            {
                continue;
            }

            ClogItem added = merged.get(slot.itemId);
            if (added != null)
            {
                // Added already, from another page
                if (!added.tabs.contains(slot.page))
                {
                    added.tabs.add(slot.page);
                }
                continue;
            }

            Integer namesake = findByName(slot.name);
            ClogItem item = new ClogItem();
            List<Integer> allIds = new ArrayList<>();
            if (namesake != null)
            {
                ClogItem known = merged.get(namesake);
                item.name = known.name;
                item.tabs = known.tabs;
                item.craftableFrom = known.craftableFrom;
                item.shopBuyable = known.shopBuyable;
                allIds.addAll(known.getAllIds());
            }
            else
            {
                item.name = slot.name;
                item.tabs = new ArrayList<>(Arrays.asList(slot.page));
            }
            if (!allIds.contains(slot.itemId))
            {
                allIds.add(slot.itemId);
            }
            item.allIds = allIds;
            merged.put(namesake != null ? namesake : slot.itemId, item);
            changed = true;
        }
        return changed ? new ClogIndex(merged, derivedItems) : this;
    }

    /**
     * A copy of this index in which the item sets with a restricted piece are derived items, or this
     * one if there are none. A set needs every piece, so a way to unlock it is a way to unlock each
     * of its pieces at once. A set whose ID an item already has is left to that item,
     * and a set listed twice is taken once.
     */
    ClogIndex withItemSets(Collection<ItemSet> sets)
    {
        List<DerivedItem> added = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        for (ItemSet set : sets)
        {
            if (!seen.add(set.itemId) || findById(set.itemId) != null || findDerived(set.itemId) != null)
            {
                continue;
            }
            List<List<Integer>> strict = requirements(set, false);
            if (strict.isEmpty())
            {
                continue;
            }
            DerivedItem derived = new DerivedItem();
            derived.name = set.name;
            derived.itemIds = Collections.singletonList(set.itemId);
            derived.clogDependencies = strict;
            List<List<Integer>> dropFree = requirements(set, true);
            if (!dropFree.equals(strict))
            {
                derived.clogDependenciesDropFree = dropFree;
            }
            added.add(derived);
        }
        if (added.isEmpty())
        {
            return this;
        }
        List<DerivedItem> merged = new ArrayList<>(derivedItems);
        merged.addAll(added);
        return new ClogIndex(items, merged);
    }

    /**
     * The ways to unlock every piece of a set, as the data lists them: the subset-minimal ones,
     * smallest first. Empty if the set needs nothing.
     */
    private List<List<Integer>> requirements(ItemSet set, boolean dropsAreFree)
    {
        List<TreeSet<Integer>> ways = Collections.singletonList(new TreeSet<>());
        for (int pieceId : set.pieceIds)
        {
            Integer clogId = findById(pieceId);
            DerivedItem derived = findDerived(pieceId);
            List<List<Integer>> pieceWays = clogId != null ? Collections.singletonList(Collections.singletonList(clogId))
                : derived != null ? derived.getEffectiveDependencies(dropsAreFree)
                : Collections.emptyList();
            if (pieceWays.isEmpty())
            {
                continue;
            }

            List<TreeSet<Integer>> combined = new ArrayList<>();
            for (TreeSet<Integer> way : ways)
            {
                for (List<Integer> pieceWay : pieceWays)
                {
                    TreeSet<Integer> both = new TreeSet<>(way);
                    both.addAll(pieceWay);
                    combined.add(both);
                }
            }
            ways = minimal(combined);
        }

        List<List<Integer>> result = new ArrayList<>();
        for (TreeSet<Integer> way : ways)
        {
            if (way.isEmpty())
            {
                return Collections.emptyList();
            }
            result.add(new ArrayList<>(way));
        }
        return result;
    }

    /**
     * The sets no other set is a subset of, smallest first, at most MAX_DEPENDENCY_SETS of them.
     */
    private static List<TreeSet<Integer>> minimal(List<TreeSet<Integer>> sets)
    {
        List<TreeSet<Integer>> sorted = new ArrayList<>(sets);
        sorted.sort(SMALLEST_FIRST);
        List<TreeSet<Integer>> kept = new ArrayList<>();
        for (TreeSet<Integer> set : sorted)
        {
            if (kept.size() >= MAX_DEPENDENCY_SETS)
            {
                break;
            }
            if (kept.stream().noneMatch(set::containsAll))
            {
                kept.add(set);
            }
        }
        return kept;
    }

    /**
     * A Grand Exchange item set: an item that unpacks into its pieces.
     */
    static class ItemSet
    {
        final int itemId;
        final String name;
        final List<Integer> pieceIds;

        ItemSet(int itemId, String name, List<Integer> pieceIds)
        {
            this.itemId = itemId;
            this.name = name;
            this.pieceIds = pieceIds;
        }
    }

    /**
     * An item in the game's own collection log.
     */
    static class LogSlot
    {
        final int itemId;
        final String name;
        final String page;

        LogSlot(int itemId, String name, String page)
        {
            this.itemId = itemId;
            this.name = name;
            this.page = page;
        }
    }
}
