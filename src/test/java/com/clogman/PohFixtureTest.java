package com.clogman;

import java.util.HashSet;
import java.util.Set;
import net.runelite.api.MenuAction;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class PohFixtureTest
{
    private static Set<Integer> objectIds(PohFixture fixture)
    {
        Set<Integer> ids = new HashSet<>();
        for (int id : fixture.getObjectIds())
        {
            ids.add(id);
        }
        return ids;
    }

    @Test
    public void objectIdsMatchTheGame()
    {
        assertEquals(Set.of(29241, 40848, 49993), objectIds(PohFixture.ORNATE_REJUVENATION_POOL));
        assertEquals(Set.of(31858, 31859, 31860, 31861), objectIds(PohFixture.OCCULT_ALTAR));
        assertEquals(Set.of(29147), objectIds(PohFixture.ANCIENT_ALTAR));
        assertEquals(Set.of(31554), objectIds(PohFixture.WILDERNESS_OBELISK));
        assertEquals(Set.of(33411, 33412, 33413, 33414, 33415, 33419), objectIds(PohFixture.MOUNTED_XERICS_TALISMAN));
    }

    @Test
    public void itemsMatchTheGame()
    {
        assertEquals(12905, PohFixture.ORNATE_REJUVENATION_POOL.getItemId());  // Anti-venom(4)
        assertEquals(26945, PohFixture.OCCULT_ALTAR.getItemId());  // Pharaoh's sceptre (uncharged)
        assertEquals(26945, PohFixture.ANCIENT_ALTAR.getItemId());
        assertEquals(21804, PohFixture.WILDERNESS_OBELISK.getItemId());  // Ancient crystal
        assertEquals(13392, PohFixture.MOUNTED_XERICS_TALISMAN.getItemId());  // Xeric's talisman (inert)
    }

    @Test
    public void lookalikesOutsideTheHouseAreNotFixtures()
    {
        assertNull(PohFixture.byObjectId(6552));  // Desert Treasure's ancient altar
        assertNull(PohFixture.byObjectId(29239));  // Plain rejuvenation pool
        assertNull(PohFixture.byObjectId(40846));  // Frozen plain rejuvenation pool
        for (int digsite = 33416; digsite <= 33418; digsite++)
        {
            assertNull(PohFixture.byObjectId(digsite));
        }
        assertNull(PohFixture.byObjectId(33420));  // Mounted Digsite pendant
        assertSame(PohFixture.ANCIENT_ALTAR, PohFixture.byObjectId(29147));
    }

    @Test
    public void anObjectThatTurnsIntoAFixtureIsTracked()
    {
        // The occult altar spawns as POH_ALTAR_OCCULT, which shows one altar per spellbook
        assertTrue(PohFixture.mayBeFixture(29150, new int[]{31858, 31859, 31860, 31861}));
        assertTrue(PohFixture.mayBeFixture(29241, null));
        assertFalse(PohFixture.mayBeFixture(29150, null));
        assertFalse(PohFixture.mayBeFixture(1, new int[]{2, -1}));
    }

    @Test
    public void onlyOptionsThatUseTheFixtureAreBlocked()
    {
        assertTrue(PohFixture.isBlockedOption(MenuAction.GAME_OBJECT_FIRST_OPTION, "Drink"));
        assertTrue(PohFixture.isBlockedOption(MenuAction.GAME_OBJECT_SECOND_OPTION, "<col=ff9040>Ancient"));
        assertTrue(PohFixture.isBlockedOption(MenuAction.GAME_OBJECT_THIRD_OPTION, "Set destination"));
        assertTrue(PohFixture.isBlockedOption(MenuAction.GAME_OBJECT_FOURTH_OPTION, "Upgrade"));
        assertTrue(PohFixture.isBlockedOption(MenuAction.GAME_OBJECT_FIFTH_OPTION, "Teleport menu"));

        assertFalse(PohFixture.isBlockedOption(MenuAction.GAME_OBJECT_FIFTH_OPTION, "Remove"));
        assertFalse(PohFixture.isBlockedOption(MenuAction.GAME_OBJECT_THIRD_OPTION, "Revert"));
        assertFalse(PohFixture.isBlockedOption(MenuAction.GAME_OBJECT_THIRD_OPTION, "<col=ffffff>Remove-decorations"));
        assertFalse(PohFixture.isBlockedOption(MenuAction.GAME_OBJECT_FIRST_OPTION, "Examine"));
        assertFalse(PohFixture.isBlockedOption(MenuAction.EXAMINE_OBJECT, "Examine"));
        assertFalse(PohFixture.isBlockedOption(MenuAction.WALK, "Walk here"));
        assertFalse(PohFixture.isBlockedOption(MenuAction.CANCEL, "Cancel"));
        assertFalse(PohFixture.isBlockedOption(MenuAction.NPC_FIRST_OPTION, "Drink"));
    }

    @Test
    public void safeOptionsAreNullSafeAndIgnoreTags()
    {
        assertFalse(PohFixture.isSafeOption(null));
        assertTrue(PohFixture.isSafeOption("<col=ffff00>Walk here</col>"));
        assertTrue(PohFixture.isSafeOption("CANCEL"));
        assertFalse(PohFixture.isSafeOption("Venerate"));
    }
}
