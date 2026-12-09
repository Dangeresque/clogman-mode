package com.clogman;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarbitID;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class PrayerRestrictionTest
{
    private static final Predicate<PrayerRestriction> ALL_RESTRICTED = prayer -> true;
    private static final Predicate<PrayerRestriction> NONE_RESTRICTED = prayer -> false;
    private static final String RIGOUR = "<col=ff9040>Rigour</col>";

    private static int bits(PrayerRestriction... prayers)
    {
        int selected = 0;
        for (PrayerRestriction prayer : prayers)
        {
            selected |= 1 << prayer.getQuickPrayerBit();
        }
        return selected;
    }

    private static List<PrayerRestriction> click(int groupId, String option, String target, int selected,
        Predicate<PrayerRestriction> isRestricted)
    {
        return PrayerRestriction.blockedByClick(groupId, option, target, selected, isRestricted);
    }

    @Test
    public void prayersAreMatchedByNameWithoutTags()
    {
        assertSame(PrayerRestriction.RIGOUR, PrayerRestriction.byName(RIGOUR));
        assertSame(PrayerRestriction.AUGURY, PrayerRestriction.byName("Augury"));
        assertSame(PrayerRestriction.PRESERVE, PrayerRestriction.byName("<col=ff9040>Preserve</col>"));
        assertSame(PrayerRestriction.ZEAL, PrayerRestriction.byName("<col=ff9040>Zeal</col>"));
        assertNull(PrayerRestriction.byName("<col=ff9040>Piety</col>"));
        assertNull(PrayerRestriction.byName("Deadeye"));
        assertNull(PrayerRestriction.byName("Rigour scroll"));
        assertNull(PrayerRestriction.byName(""));
        assertNull(PrayerRestriction.byName(null));
    }

    @Test
    public void onlyZealIsWarnOnly()
    {
        assertTrue(PrayerRestriction.RIGOUR.isHardBlocked());
        assertTrue(PrayerRestriction.AUGURY.isHardBlocked());
        assertTrue(PrayerRestriction.PRESERVE.isHardBlocked());
        assertFalse(PrayerRestriction.ZEAL.isHardBlocked());
    }

    @Test
    public void unlockItemsAndVarbitsMatchTheGame()
    {
        assertEquals(21034, PrayerRestriction.RIGOUR.getItemId());
        assertEquals(21079, PrayerRestriction.AUGURY.getItemId());
        assertEquals(21047, PrayerRestriction.PRESERVE.getItemId());
        assertEquals(34679, PrayerRestriction.ZEAL.getItemId());
        assertEquals(5451, PrayerRestriction.RIGOUR.getUnlockVarbit());
        assertEquals(5452, PrayerRestriction.AUGURY.getUnlockVarbit());
        assertEquals(5453, PrayerRestriction.PRESERVE.getUnlockVarbit());
        assertEquals(16578, PrayerRestriction.ZEAL.getUnlockVarbit());
        assertEquals(16577, PrayerRestriction.ZEAL.getActiveVarbit());
    }

    @Test
    public void quickPrayerBitsAreThePrayerIds()
    {
        // Param 630 of each prayer object in the game cache; Zeal shares Piety's
        assertEquals(24, PrayerRestriction.RIGOUR.getQuickPrayerBit());
        assertEquals(27, PrayerRestriction.AUGURY.getQuickPrayerBit());
        assertEquals(28, PrayerRestriction.PRESERVE.getQuickPrayerBit());
        assertEquals(26, PrayerRestriction.ZEAL.getQuickPrayerBit());

        int selected = bits(PrayerRestriction.AUGURY) | 1 << 25 | 1;
        assertTrue(PrayerRestriction.AUGURY.isQuickPrayer(selected));
        assertFalse(PrayerRestriction.RIGOUR.isQuickPrayer(selected));
        assertFalse(PrayerRestriction.PRESERVE.isQuickPrayer(selected));
        assertTrue(PrayerRestriction.PRESERVE.isQuickPrayer(-1));
    }

    @Test
    public void activatingARestrictedPrayerInThePrayerBookIsBlocked()
    {
        assertEquals(Collections.singletonList(PrayerRestriction.RIGOUR),
            click(InterfaceID.PRAYERBOOK, "Activate", RIGOUR, 0, ALL_RESTRICTED));
        assertEquals(Collections.emptyList(), click(InterfaceID.PRAYERBOOK, "Activate", RIGOUR, 0, NONE_RESTRICTED));
    }

    @Test
    public void deactivatingAndOtherPrayersAreNeverBlocked()
    {
        assertEquals(Collections.emptyList(), click(InterfaceID.PRAYERBOOK, "Deactivate", RIGOUR, 0, ALL_RESTRICTED));
        assertEquals(Collections.emptyList(),
            click(InterfaceID.PRAYERBOOK, "Activate", "<col=ff9040>Piety</col>", 0, ALL_RESTRICTED));
        // Zeal is warn-only
        assertEquals(Collections.emptyList(),
            click(InterfaceID.PRAYERBOOK, "Activate", "<col=ff9040>Zeal</col>", 0, ALL_RESTRICTED));
    }

    @Test
    public void prayerNamesOutsidePrayerInterfacesAreIgnored()
    {
        assertEquals(Collections.emptyList(), click(InterfaceID.INVENTORY, "Activate", RIGOUR, 0, ALL_RESTRICTED));
        assertEquals(Collections.emptyList(), click(0, "Activate", "Preserve", 0, ALL_RESTRICTED));
        assertFalse(PrayerRestriction.isPrayerInterface(InterfaceID.INVENTORY));
        assertTrue(PrayerRestriction.isPrayerInterface(InterfaceID.PRAYERBOOK));
        assertTrue(PrayerRestriction.isPrayerInterface(InterfaceID.QUICKPRAYER));
        assertTrue(PrayerRestriction.isPrayerInterface(InterfaceID.ORBS_OSM_NOMAP));
    }

    @Test
    public void entriesWithoutAnOptionOrTargetAreIgnored()
    {
        // The quick-prayer setup also has unnamed sprite and tick children
        assertEquals(Collections.emptyList(), click(InterfaceID.QUICKPRAYER, "Toggle", null, 0, ALL_RESTRICTED));
        assertEquals(Collections.emptyList(), click(InterfaceID.PRAYERBOOK, null, RIGOUR, 0, ALL_RESTRICTED));
        assertEquals(Collections.emptyList(), click(InterfaceID.ORBS, "Activate", null, -1, ALL_RESTRICTED));
    }

    @Test
    public void quickPrayerSetupOnlyBlocksTurningARestrictedPrayerOn()
    {
        int rigourSelected = bits(PrayerRestriction.RIGOUR);
        assertEquals(Collections.singletonList(PrayerRestriction.RIGOUR),
            click(InterfaceID.QUICKPRAYER, "Toggle", RIGOUR, 0, ALL_RESTRICTED));
        // Toggling it off is always allowed
        assertEquals(Collections.emptyList(), click(InterfaceID.QUICKPRAYER, "Toggle", RIGOUR, rigourSelected, ALL_RESTRICTED));
        assertEquals(Collections.emptyList(), click(InterfaceID.QUICKPRAYER, "Toggle", RIGOUR, 0, NONE_RESTRICTED));
        // "Activate" is not an option of the setup
        assertEquals(Collections.emptyList(), click(InterfaceID.QUICKPRAYER, "Activate", RIGOUR, 0, ALL_RESTRICTED));
    }

    @Test
    public void quickPrayerOrbIsBlockedWhileARestrictedPrayerIsSelected()
    {
        int selected = bits(PrayerRestriction.RIGOUR, PrayerRestriction.PRESERVE, PrayerRestriction.ZEAL);
        for (int orb : PrayerRestriction.ORB_GROUPS)
        {
            assertEquals(Arrays.asList(PrayerRestriction.RIGOUR, PrayerRestriction.PRESERVE),
                click(orb, "Activate", "<col=ff9040>Quick-prayers</col>", selected, ALL_RESTRICTED));
        }
        assertEquals(Collections.singletonList(PrayerRestriction.PRESERVE), click(InterfaceID.ORBS, "Activate",
            "Quick-prayers", selected, prayer -> prayer == PrayerRestriction.PRESERVE));
    }

    @Test
    public void quickPrayerOrbIsAllowedOtherwise()
    {
        int selected = bits(PrayerRestriction.RIGOUR);
        // Only unrestricted or warn-only prayers are selected
        assertEquals(Collections.emptyList(),
            click(InterfaceID.ORBS, "Activate", "Quick-prayers", bits(PrayerRestriction.ZEAL) | 1, ALL_RESTRICTED));
        assertEquals(Collections.emptyList(), click(InterfaceID.ORBS, "Activate", "Quick-prayers", selected, NONE_RESTRICTED));
        // Turning quick-prayers off and setting them up are never blocked
        assertEquals(Collections.emptyList(), click(InterfaceID.ORBS, "Deactivate", "Quick-prayers", selected, ALL_RESTRICTED));
        assertEquals(Collections.emptyList(), click(InterfaceID.ORBS, "Setup", "Quick-prayers", selected, ALL_RESTRICTED));
        // Another orb option of the same interface
        assertEquals(Collections.emptyList(), click(InterfaceID.ORBS, "Activate", "Run", selected, ALL_RESTRICTED));
    }

    @Test
    public void hornOfBranConfirmIsYesUnderItsPrompt()
    {
        String prompt = "This will remove your Horn of Bran. Are you sure you wish to proceed?";
        assertTrue(PrayerRestriction.isHornOfBranConfirm(prompt, "Yes."));
        assertTrue(PrayerRestriction.isHornOfBranConfirm("<col=000080>This will remove your Horn of<br>Bran. Are you sure?</col>",
            "<col=000000>Yes.</col>"));
        assertTrue(PrayerRestriction.isHornOfBranConfirm("This will remove your <br> Horn of Bran.", "Yes."));
        assertTrue(PrayerRestriction.isHornOfBranConfirm("This will remove your\nHorn  of Bran.", " Yes. "));
        assertFalse(PrayerRestriction.isHornOfBranConfirm(prompt, "No."));
        assertFalse(PrayerRestriction.isHornOfBranConfirm("Select an Option", "Yes."));
        assertFalse(PrayerRestriction.isHornOfBranConfirm(null, "Yes."));
        assertFalse(PrayerRestriction.isHornOfBranConfirm(prompt, null));
    }

    @Test
    public void activeRestrictedPrayersComeFromTheirVarbits()
    {
        Map<Integer, Integer> varbits = new HashMap<>();
        varbits.put(VarbitID.PRAYER_AUGURY, 1);
        varbits.put(VarbitID.PRAYER_ZEAL, 1);
        varbits.put(VarbitID.PRAYER_RIGOUR, 0);
        Set<PrayerRestriction> restricted = EnumSet.of(PrayerRestriction.AUGURY, PrayerRestriction.ZEAL, PrayerRestriction.RIGOUR);

        assertEquals(Arrays.asList(PrayerRestriction.AUGURY, PrayerRestriction.ZEAL),
            PrayerRestriction.activeRestricted(id -> varbits.getOrDefault(id, 0), restricted::contains));
        // Active but unrestricted: nothing to warn about
        assertEquals(Collections.emptyList(),
            PrayerRestriction.activeRestricted(id -> varbits.getOrDefault(id, 0), NONE_RESTRICTED));
    }
}
