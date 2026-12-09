package com.clogman;

import java.util.List;
import java.util.Map;
import java.util.Set;
import net.runelite.api.MenuAction;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.client.util.Text;

/**
 * The worn equipment slots, in the equipment tab and in the bank's worn items view. A worn item's
 * menu entry names the slot component, not the item, so the item is read from the worn items
 * container by slot. Only managing, banking or emptying a locked worn item is allowed: its other
 * options (Operate, teleport destinations and the like) use it.
 */
final class WornItems
{
    // Options that never use the item: taking it off or banking it, looking at it, or taking
    // resources out of it
    private static final Set<String> SAFE_OPTIONS = Set.of(
        "remove", "bank", "examine", "check", "empty", "uncharge", "dismantle", "revert", "detach", "cancel");

    // The bank's worn items view. Each slot is its own layer holding the item's sprite.
    private static final List<Integer> BANK_SLOT_COMPONENTS = List.of(
        InterfaceID.Bankmain.WORNSLOT0, InterfaceID.Bankmain.WORNSLOT1, InterfaceID.Bankmain.WORNSLOT2,
        InterfaceID.Bankmain.WORNSLOT3, InterfaceID.Bankmain.WORNSLOT4, InterfaceID.Bankmain.WORNSLOT5,
        InterfaceID.Bankmain.WORNSLOT7, InterfaceID.Bankmain.WORNSLOT9, InterfaceID.Bankmain.WORNSLOT10,
        InterfaceID.Bankmain.WORNSLOT12, InterfaceID.Bankmain.WORNSLOT13);

    // Slot component -> worn items container slot. Each component is named after its slot.
    private static final Map<Integer, Integer> SLOT_BY_COMPONENT = Map.ofEntries(
        Map.entry(InterfaceID.Wornitems.SLOT0, 0), Map.entry(InterfaceID.Wornitems.SLOT1, 1),
        Map.entry(InterfaceID.Wornitems.SLOT2, 2), Map.entry(InterfaceID.Wornitems.SLOT3, 3),
        Map.entry(InterfaceID.Wornitems.SLOT4, 4), Map.entry(InterfaceID.Wornitems.SLOT5, 5),
        Map.entry(InterfaceID.Wornitems.SLOT7, 7), Map.entry(InterfaceID.Wornitems.SLOT9, 9),
        Map.entry(InterfaceID.Wornitems.SLOT10, 10), Map.entry(InterfaceID.Wornitems.SLOT12, 12),
        Map.entry(InterfaceID.Wornitems.SLOT13, 13),
        Map.entry(InterfaceID.Bankmain.WORNSLOT0, 0), Map.entry(InterfaceID.Bankmain.WORNSLOT1, 1),
        Map.entry(InterfaceID.Bankmain.WORNSLOT2, 2), Map.entry(InterfaceID.Bankmain.WORNSLOT3, 3),
        Map.entry(InterfaceID.Bankmain.WORNSLOT4, 4), Map.entry(InterfaceID.Bankmain.WORNSLOT5, 5),
        Map.entry(InterfaceID.Bankmain.WORNSLOT7, 7), Map.entry(InterfaceID.Bankmain.WORNSLOT9, 9),
        Map.entry(InterfaceID.Bankmain.WORNSLOT10, 10), Map.entry(InterfaceID.Bankmain.WORNSLOT12, 12),
        Map.entry(InterfaceID.Bankmain.WORNSLOT13, 13));

    private WornItems()
    {
    }

    /**
     * The worn items container slot a menu entry's component shows, or -1 if it is no worn slot.
     */
    static int slotOf(int componentId)
    {
        return SLOT_BY_COMPONENT.getOrDefault(componentId, -1);
    }

    static List<Integer> bankSlotComponents()
    {
        return BANK_SLOT_COMPONENTS;
    }

    /**
     * Whether a menu option on a locked worn item is blocked: one of the game's own options on the
     * slot that uses the item. Options added by plugins (RuneLite menu actions) are never touched.
     */
    static boolean isBlockedOption(MenuAction action, String option)
    {
        return (action == MenuAction.CC_OP || action == MenuAction.CC_OP_LOW_PRIORITY) && !isSafeOption(option);
    }

    static boolean isSafeOption(String option)
    {
        return option != null && SAFE_OPTIONS.contains(Text.removeTags(option).trim().toLowerCase());
    }
}
