package com.clogman;

import java.util.Arrays;
import net.runelite.api.MenuAction;
import net.runelite.api.gameval.InterfaceID;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class WornItemsTest
{
    @Test
    public void slotComponentsMapToTheirWornSlot()
    {
        int[][] slots = {
            {InterfaceID.Wornitems.SLOT0, 0}, {InterfaceID.Wornitems.SLOT1, 1}, {InterfaceID.Wornitems.SLOT2, 2},
            {InterfaceID.Wornitems.SLOT3, 3}, {InterfaceID.Wornitems.SLOT4, 4}, {InterfaceID.Wornitems.SLOT5, 5},
            {InterfaceID.Wornitems.SLOT7, 7}, {InterfaceID.Wornitems.SLOT9, 9}, {InterfaceID.Wornitems.SLOT10, 10},
            {InterfaceID.Wornitems.SLOT12, 12}, {InterfaceID.Wornitems.SLOT13, 13},
            {InterfaceID.Bankmain.WORNSLOT0, 0}, {InterfaceID.Bankmain.WORNSLOT1, 1},
            {InterfaceID.Bankmain.WORNSLOT2, 2}, {InterfaceID.Bankmain.WORNSLOT3, 3},
            {InterfaceID.Bankmain.WORNSLOT4, 4}, {InterfaceID.Bankmain.WORNSLOT5, 5},
            {InterfaceID.Bankmain.WORNSLOT7, 7}, {InterfaceID.Bankmain.WORNSLOT9, 9},
            {InterfaceID.Bankmain.WORNSLOT10, 10}, {InterfaceID.Bankmain.WORNSLOT12, 12},
            {InterfaceID.Bankmain.WORNSLOT13, 13},
        };
        for (int[] slot : slots)
        {
            assertEquals(String.valueOf(slot[0]), slot[1], WornItems.slotOf(slot[0]));
        }
    }

    @Test
    public void everyBankSlotIsItsOwnLayer()
    {
        assertEquals(Arrays.asList(InterfaceID.Bankmain.WORNSLOT0, InterfaceID.Bankmain.WORNSLOT1,
            InterfaceID.Bankmain.WORNSLOT2, InterfaceID.Bankmain.WORNSLOT3, InterfaceID.Bankmain.WORNSLOT4,
            InterfaceID.Bankmain.WORNSLOT5, InterfaceID.Bankmain.WORNSLOT7, InterfaceID.Bankmain.WORNSLOT9,
            InterfaceID.Bankmain.WORNSLOT10, InterfaceID.Bankmain.WORNSLOT12, InterfaceID.Bankmain.WORNSLOT13),
            WornItems.bankSlotComponents());
        for (int component : WornItems.bankSlotComponents())
        {
            assertTrue(WornItems.slotOf(component) >= 0);
        }
    }

    @Test
    public void onlyTheGamesOwnOptionsAreBlocked()
    {
        assertTrue(WornItems.isBlockedOption(MenuAction.CC_OP, "Operate"));
        assertTrue(WornItems.isBlockedOption(MenuAction.CC_OP, "<col=ff9040>Edgeville</col>"));
        assertTrue(WornItems.isBlockedOption(MenuAction.CC_OP_LOW_PRIORITY, "Last-destination"));
        assertFalse(WornItems.isBlockedOption(MenuAction.CC_OP, "Remove"));
        assertFalse(WornItems.isBlockedOption(MenuAction.CC_OP, "Bank"));
        assertFalse(WornItems.isBlockedOption(MenuAction.CC_OP_LOW_PRIORITY, "Examine"));
        // Added by Menu Entry Swapper, Inventory Tags, Wiki lookup and other plugins
        assertFalse(WornItems.isBlockedOption(MenuAction.RUNELITE, "Edgeville"));
        assertFalse(WornItems.isBlockedOption(MenuAction.RUNELITE_HIGH_PRIORITY, "Operate"));
        assertFalse(WornItems.isBlockedOption(MenuAction.RUNELITE_LOW_PRIORITY, "Lookup"));
        assertFalse(WornItems.isBlockedOption(MenuAction.CANCEL, "Cancel"));
    }

    @Test
    public void otherComponentsAreNoWornSlot()
    {
        assertEquals(-1, WornItems.slotOf(InterfaceID.Wornitems.EQUIPMENT));
        assertEquals(-1, WornItems.slotOf(InterfaceID.Inventory.ITEMS));
        assertEquals(-1, WornItems.slotOf(InterfaceID.Bankmain.ITEMS));
        assertEquals(-1, WornItems.slotOf(InterfaceID.Bankmain.POTIONSTORE_ITEMS));
        assertEquals(-1, WornItems.slotOf(0));
        assertEquals(-1, WornItems.slotOf(-1));
    }

    @Test
    public void managingAndEmptyingAreAllowed()
    {
        for (String option : new String[]{"Remove", "Bank", "Examine", "Check", "Empty", "Uncharge", "Dismantle", "Revert",
            "Detach", "Cancel", "<col=ffffff>Remove</col>", "  examine ", "CHECK"})
        {
            assertTrue(option, WornItems.isSafeOption(option));
        }
    }

    @Test
    public void usingTheItemIsNot()
    {
        for (String option : new String[]{"Operate", "Edgeville", "Jalsavrah", "Last-destination", "Rub", "Teleport",
            "Commune", "Kourend Castle", "Remove-all", "", null})
        {
            assertFalse(String.valueOf(option), WornItems.isSafeOption(option));
        }
    }
}
