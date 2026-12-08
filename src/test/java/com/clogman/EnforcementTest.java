package com.clogman;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class EnforcementTest
{
    @Test
    public void actionsThatGainValueAreRestricted()
    {
        for (String action : new String[]{"wear", "wield", "equip", "eat", "drink", "use", "read", "open", "rub",
            "break", "activate", "commune", "fill", "operate", "invigorate", "charge", "teleport", "attach"})
        {
            assertTrue(action, ClogmanPlugin.isRestrictedAction(action));
        }
    }

    @Test
    public void actionsThatTakeResourcesOutAreNot()
    {
        for (String action : new String[]{"empty", "uncharge", "dismantle", "revert", "detach",
            "drop", "examine", "remove", "check", "deposit", "withdraw-1"})
        {
            assertFalse(action, ClogmanPlugin.isRestrictedAction(action));
        }
    }

    @Test
    public void equippedLockedItemIsWarnedAboutOncePerSession()
    {
        Set<Integer> locked = new HashSet<>(Arrays.asList(1, 2));
        EquippedWarnings warnings = new EquippedWarnings();

        assertEquals(Arrays.asList(1, 2), warnings.toWarnAbout(Arrays.asList(1, 2, 3), locked::contains));
        // Equipment changes again with the same items on
        assertEquals(Collections.emptyList(), warnings.toWarnAbout(Arrays.asList(1, 2, 3), locked::contains));
        // A newly equipped locked item is still mentioned
        locked.add(4);
        assertEquals(Collections.singletonList(4), warnings.toWarnAbout(Arrays.asList(1, 4), locked::contains));

        // Next session
        warnings.reset();
        assertEquals(Arrays.asList(1, 4), warnings.toWarnAbout(Arrays.asList(1, 4), locked::contains));
    }

    @Test
    public void unlockedItemsAreNeverWarnedAbout()
    {
        EquippedWarnings warnings = new EquippedWarnings();
        assertEquals(Collections.emptyList(), warnings.toWarnAbout(Arrays.asList(1, 2), id -> false));
        // Locked later in the session (e.g. manually), it is mentioned then
        assertEquals(Collections.singletonList(2), warnings.toWarnAbout(Arrays.asList(1, 2), id -> id == 2));
    }
}
