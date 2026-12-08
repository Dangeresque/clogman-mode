package com.clogman;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntPredicate;

/**
 * Which locked equipped items the player has been told about, so each is mentioned once per session.
 */
class EquippedWarnings
{
    private final Set<Integer> warned = new HashSet<>();

    /**
     * The locked items among these that have not been warned about yet, marking them as warned.
     */
    List<Integer> toWarnAbout(Iterable<Integer> itemIds, IntPredicate isLocked)
    {
        List<Integer> newlyWarned = new ArrayList<>();
        for (int itemId : itemIds)
        {
            if (isLocked.test(itemId) && warned.add(itemId))
            {
                newlyWarned.add(itemId);
            }
        }
        return newlyWarned;
    }

    /**
     * Starts a new session, on logout or shutdown.
     */
    void reset()
    {
        warned.clear();
    }
}
