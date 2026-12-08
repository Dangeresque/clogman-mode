package com.clogman;

import com.clogman.ClogmanPlugin.ClogItem;
import com.clogman.ClogmanPlugin.DerivedItem;
import com.clogman.ClogmanPlugin.RestrictionData;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Decides whether restriction data that didn't come with the plugin can be used. Whoever controls
 * that data controls what gets blocked, so it has to be plausible next to the bundled data.
 */
final class DataCheck
{
    // Part of the bundled collection log items it must have, and of the number of derived items
    static final double MIN_CLOG_ITEMS = 0.9;
    static final double MIN_DERIVED_ITEMS = 0.5;

    // How many times as many item IDs it may restrict
    static final int MAX_GROWTH = 2;

    private DataCheck()
    {
    }

    /**
     * What is wrong with the data, or null if it can be used.
     */
    static String findProblem(RestrictionData data, RestrictionData bundled)
    {
        if (data == null || isEmpty(data.collectionLogItems) || isEmpty(data.derivedItems))
        {
            return "incomplete";
        }
        if (data.schemaVersion != RestrictionData.SCHEMA_VERSION)
        {
            return "unknown format " + data.schemaVersion;
        }
        if (data.revision < 0)
        {
            return "invalid revision " + data.revision;
        }

        // First, as everything after this relies on the data being complete
        for (Map.Entry<Integer, ClogItem> entry : data.collectionLogItems.entrySet())
        {
            ClogItem item = entry.getValue();
            if (!isItemId(entry.getKey()) || item == null || isBlank(item.name) || item.tabs == null
                || item.tabs.contains(null) || !areItemIds(item.allIds) || !areSetsOfItems(item.craftableFrom, data))
            {
                return "collection log item " + entry.getKey();
            }
        }
        for (int i = 0; i < data.derivedItems.size(); i++)
        {
            DerivedItem item = data.derivedItems.get(i);
            if (item == null || isBlank(item.name) || isEmpty(item.itemIds) || !areItemIds(item.itemIds)
                || isEmpty(item.clogDependencies) || !areSetsOfItems(item.clogDependencies, data)
                || !areSetsOfItems(item.clogDependenciesDropFree, data))
            {
                return "derived item " + (item != null && !isBlank(item.name) ? item.name : "#" + i);
            }
        }

        long shared = bundled.collectionLogItems.keySet().stream().filter(data.collectionLogItems::containsKey).count();
        if (shared < bundled.collectionLogItems.size() * MIN_CLOG_ITEMS)
        {
            return "too few collection log items";
        }
        if (data.derivedItems.size() < bundled.derivedItems.size() * MIN_DERIVED_ITEMS)
        {
            return "too few derived items";
        }
        if (restrictedIds(data).size() > restrictedIds(bundled).size() * MAX_GROWTH)
        {
            return "too many items";
        }
        return null;
    }

    /**
     * Whether one set of data is newer than another. Revisions only ever go up.
     */
    static boolean isNewer(RestrictionData candidate, RestrictionData baseline)
    {
        return candidate.revision > baseline.revision;
    }

    private static Set<Integer> restrictedIds(RestrictionData data)
    {
        Set<Integer> ids = new HashSet<>(data.collectionLogItems.keySet());
        data.collectionLogItems.values().forEach(item -> ids.addAll(item.getAllIds()));
        data.derivedItems.forEach(item -> ids.addAll(item.getAllItemIds()));
        return ids;
    }

    /**
     * Sets of collection log items, each needed together. Optional, but a set that needs nothing
     * would free the item.
     */
    private static boolean areSetsOfItems(List<List<Integer>> sets, RestrictionData data)
    {
        return sets == null || sets.stream().allMatch(set -> !isEmpty(set)
            && set.stream().allMatch(id -> id != null && data.collectionLogItems.containsKey(id)));
    }

    private static boolean areItemIds(List<Integer> ids)
    {
        return ids == null || ids.stream().allMatch(DataCheck::isItemId);
    }

    private static boolean isItemId(Integer id)
    {
        return id != null && id > 0;
    }

    private static boolean isBlank(String text)
    {
        return text == null || text.trim().isEmpty();
    }

    private static boolean isEmpty(Collection<?> values)
    {
        return values == null || values.isEmpty();
    }

    private static boolean isEmpty(Map<?, ?> values)
    {
        return values == null || values.isEmpty();
    }
}
