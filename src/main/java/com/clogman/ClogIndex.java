package com.clogman;

import com.clogman.ClogmanPlugin.ClogItem;
import com.clogman.ClogmanPlugin.DerivedItem;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
