package com.clogman;

import java.util.HashSet;
import java.util.Set;
import java.util.function.IntPredicate;

/**
 * A set of item IDs as saved for a player. Only those that are in the current data can be used, but
 * the others are kept: an ID may be missing only because the data is older than the save, and
 * dropping it would lose the player's unlock for good with the next save.
 */
class SavedItems
{
    // The IDs in the current data
    final Set<Integer> known = new HashSet<>();
    private final Set<Integer> unknown = new HashSet<>();

    void load(Set<Integer> saved, IntPredicate isKnown)
    {
        clear();
        for (Integer itemId : saved)
        {
            if (itemId != null)
            {
                (isKnown.test(itemId) ? known : unknown).add(itemId);
            }
        }
    }

    void clear()
    {
        known.clear();
        unknown.clear();
    }

    /**
     * Everything that has to be saved.
     */
    Set<Integer> all()
    {
        Set<Integer> all = new HashSet<>(known);
        all.addAll(unknown);
        return all;
    }

    void addAll(SavedItems other)
    {
        known.addAll(other.known);
        unknown.addAll(other.unknown);
    }

    void removeAll(SavedItems other)
    {
        known.removeAll(other.known);
        unknown.removeAll(other.unknown);
    }

    int unknownCount()
    {
        return unknown.size();
    }
}
