package com.clogman;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;
import net.runelite.api.MenuAction;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class SailingFacilityTest
{
    private static Set<Integer> ids(int[] ids)
    {
        return Arrays.stream(ids).boxed().collect(Collectors.toSet());
    }

    @Test
    public void objectIdsMatchTheGame()
    {
        assertEquals(Set.of(59452), ids(SailingFacility.DRAGON_CANNON.getObjectIds()));
        assertEquals(Set.of(60489, 60496, 60509, 60510), ids(SailingFacility.DRAGON_SALVAGING_HOOK.getObjectIds()));
        assertEquals(Set.of(59758, 59762, 59766), ids(SailingFacility.COTTON_TRAWLING_NET.getObjectIds()));
        assertEquals(Set.of(59757, 59761, 59765), ids(SailingFacility.HEMP_TRAWLING_NET.getObjectIds()));
        assertEquals(Set.of(59685, 59686), ids(SailingFacility.GALE_CATCHER.getObjectIds()));
        assertEquals(Set.of(59768), ids(SailingFacility.FATHOM_PEARL.getObjectIds()));
        assertEquals(Set.of(59751, 59752, 59753, 59754), ids(SailingFacility.CHUM_SPREADER.getObjectIds()));
        assertEquals(Set.of(59716), ids(SailingFacility.GREATER_TELEPORT_FOCUS.getObjectIds()));
        assertEquals(Set.of(59522, 59529), ids(SailingFacility.DRAGON_KEEL.getObjectIds()));
        assertEquals(Set.of(59572, 59573, 59574, 59594, 59595, 59596, 59616, 59617, 59618),
            ids(SailingFacility.DRAGON_HELM.getObjectIds()));
        assertEquals(Set.of(59536, 59543, 59550), ids(SailingFacility.ROSEWOOD_MAST.getObjectIds()));
        assertEquals(Set.of(63915, 63917, 63919), ids(SailingFacility.FREMENNIK_SAIL.getObjectIds()));
        assertEquals(Set.of(63916, 63918, 63920), ids(SailingFacility.GHOSTLY_SAIL.getObjectIds()));
        assertEquals(Set.of(60257, 60601, 60602, 60271, 60627, 60628, 60285, 60641, 60642),
            ids(SailingFacility.ROSEWOOD_CARGO_HOLD.getObjectIds()));
    }

    @Test
    public void itemsMatchTheGeneratorsFacilities()
    {
        // Dragon nails, Dragon metal sheet and Dragon cannon barrel
        assertEquals(Set.of(31406, 31996, 32115), ids(SailingFacility.DRAGON_CANNON.getItemIds()));
        assertEquals(Set.of(31406, 31961, 31996), ids(SailingFacility.DRAGON_SALVAGING_HOOK.getItemIds()));
        assertEquals(Set.of(31959), ids(SailingFacility.COTTON_TRAWLING_NET.getItemIds()));  // Ray barbs
        assertEquals(Set.of(31959), ids(SailingFacility.HEMP_TRAWLING_NET.getItemIds()));
        assertEquals(Set.of(31952), ids(SailingFacility.GALE_CATCHER.getItemIds()));  // Swift albatross feather
        assertEquals(Set.of(31406, 31946, 31996), ids(SailingFacility.FATHOM_PEARL.getItemIds()));  // + Echo pearl
        assertEquals(Set.of(31954), ids(SailingFacility.CHUM_SPREADER.getItemIds()));  // Narwhal horn
        assertEquals(Set.of(31949), ids(SailingFacility.GREATER_TELEPORT_FOCUS.getItemIds()));  // Bottled storm
        assertEquals(Set.of(32017), ids(SailingFacility.DRAGON_KEEL.getItemIds()));  // Dragon keel parts
        assertEquals(Set.of(31996), ids(SailingFacility.DRAGON_HELM.getItemIds()));
        assertEquals(Set.of(31406), ids(SailingFacility.ROSEWOOD_MAST.getItemIds()));
        assertEquals(Set.of(35029), ids(SailingFacility.FREMENNIK_SAIL.getItemIds()));  // Fremennik sail fabric
        assertEquals(Set.of(35031), ids(SailingFacility.GHOSTLY_SAIL.getItemIds()));  // Ghostly sail fabric
        assertEquals(Set.of(31406), ids(SailingFacility.ROSEWOOD_CARGO_HOLD.getItemIds()));
    }

    @Test
    public void partsThatCouldStrandAPlayerOrTrapCargoAreNeverBlocked()
    {
        Set<SailingFacility> passive = EnumSet.of(SailingFacility.GREATER_TELEPORT_FOCUS, SailingFacility.DRAGON_KEEL,
            SailingFacility.DRAGON_HELM, SailingFacility.ROSEWOOD_MAST, SailingFacility.FREMENNIK_SAIL,
            SailingFacility.GHOSTLY_SAIL, SailingFacility.ROSEWOOD_CARGO_HOLD);
        for (SailingFacility facility : SailingFacility.values())
        {
            assertEquals(facility.name(), !passive.contains(facility), facility.isInteractive());
        }
        for (SailingFacility facility : passive)
        {
            for (String option : new String[]{"Navigate", "Stop-navigating", "Escape", "Set", "Un-set", "Trim",
                "Open", "Deposit-all", "Deposit-held", "Modify"})
            {
                assertFalse(facility + " " + option, facility.blocks(MenuAction.GAME_OBJECT_FIRST_OPTION, option));
            }
        }
    }

    @Test
    public void usingAnInteractiveFacilityIsBlocked()
    {
        String[][] uses = {
            {"DRAGON_CANNON", "Operate"}, {"DRAGON_SALVAGING_HOOK", "Deploy"}, {"COTTON_TRAWLING_NET", "Operate"},
            {"HEMP_TRAWLING_NET", "Lower"}, {"GALE_CATCHER", "Activate"}, {"GALE_CATCHER", "Release-mote"},
            {"FATHOM_PEARL", "Quick-locate"}, {"FATHOM_PEARL", "Locate-shoal"}, {"CHUM_SPREADER", "Operate"},
        };
        for (String[] use : uses)
        {
            SailingFacility facility = SailingFacility.valueOf(use[0]);
            assertTrue(use[0] + " " + use[1], facility.blocks(MenuAction.GAME_OBJECT_FIRST_OPTION, use[1]));
            assertTrue(facility.blocks(MenuAction.GAME_OBJECT_FIFTH_OPTION, "<col=ffffff>" + use[1]));
        }
    }

    @Test
    public void turningOffRebuildingAndEmptyingStayAllowed()
    {
        for (String option : new String[]{"Examine", "Remove", "Walk here", "Cancel", "Modify", "Check-ammunition",
            "Reset-ammunition", "Raise", "Collect-from", "Deactivate"})
        {
            assertFalse(option, SailingFacility.DRAGON_CANNON.blocks(MenuAction.GAME_OBJECT_SECOND_OPTION, option));
            assertTrue(option, SailingFacility.isSafeOption(option));
        }
        assertFalse(SailingFacility.isSafeOption(null));
        // Only the game's own object options
        assertFalse(SailingFacility.DRAGON_CANNON.blocks(MenuAction.EXAMINE_OBJECT, "Examine"));
        assertFalse(SailingFacility.DRAGON_CANNON.blocks(MenuAction.RUNELITE, "Operate"));
        assertFalse(SailingFacility.DRAGON_CANNON.blocks(MenuAction.NPC_FIRST_OPTION, "Operate"));
    }

    @Test
    public void lowerTierPartsAreNotFacilities()
    {
        assertNull(SailingFacility.byObjectId(59451));  // Rune cannon
        assertNull(SailingFacility.byObjectId(60495));  // Rune salvaging hook
        assertNull(SailingFacility.byObjectId(59756));  // Linen trawling net
        assertNull(SailingFacility.byObjectId(59521));  // Rune keel
        assertNull(SailingFacility.byObjectId(59613));  // Ironwood helm
        assertNull(SailingFacility.byObjectId(59535));  // Ironwood mast
        assertNull(SailingFacility.byObjectId(29508));  // Cotton sails, shared with the ironwood mast
        assertNull(SailingFacility.byObjectId(59514));  // Rosewood hull, which logs can build too
        assertNull(SailingFacility.byObjectId(59715));  // Teleportation focus
        assertNull(SailingFacility.byObjectId(60283));  // Ironwood cargo hold
        assertSame(SailingFacility.DRAGON_KEEL, SailingFacility.byObjectId(59529));
    }

    @Test
    public void multilocsAreTrackedByTheirImpostors()
    {
        assertTrue(SailingFacility.mayBeFacility(1, new int[]{59574, 59573}));
        assertTrue(SailingFacility.mayBeFacility(59452, null));
        assertFalse(SailingFacility.mayBeFacility(1, new int[]{2, -1}));
        assertFalse(SailingFacility.mayBeFacility(1, null));
    }

    @Test
    public void everyObjectIdBelongsToOneFacility()
    {
        Set<Integer> seen = new HashSet<>();
        for (SailingFacility facility : SailingFacility.values())
        {
            for (int id : facility.getObjectIds())
            {
                assertTrue(String.valueOf(id), seen.add(id));
                assertSame(facility, SailingFacility.byObjectId(id));
                assertNull(PohFixture.byObjectId(id));
            }
        }
    }
}
