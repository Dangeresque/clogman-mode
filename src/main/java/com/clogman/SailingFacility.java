package com.clogman;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import lombok.Getter;
import net.runelite.api.MenuAction;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.ObjectID;
import net.runelite.client.util.Text;

/**
 * Boat facilities that only Collection Log items can build. A facility is locked while any of its
 * items is locked. Each object ID is a part of one boat size or state; every one of them is a
 * GameObject in its boat's WorldView.
 * <p>
 * Interactive facilities are blocked on any boat, so a locked one on another player's boat cannot be
 * crewed either. Passive parts are never blocked, as blocking the helm, sails or cargo hold could
 * strand a player at sea or trap their cargo: they are only marked, on the player's own boat.
 * Cosmetic paints, trims and flags are left out.
 */
@Getter
enum SailingFacility
{
    DRAGON_CANNON("Dragon cannon", true, items(ItemID.NAILS_DRAGON, ItemID.DRAGON_SHEET,
        ItemID.DRAGON_CANNON_BARREL), ObjectID.SAILING_DRAGON_CANNON),
    DRAGON_SALVAGING_HOOK("Dragon salvaging hook", true, items(ItemID.NAILS_DRAGON,
        ItemID.BROKEN_DRAGON_HOOK, ItemID.DRAGON_SHEET),
        ObjectID.SALVAGING_HOOK_RAFT_DRAGON, ObjectID.SALVAGING_HOOK_DRAGON, ObjectID.SALVAGING_HOOK_LARGE_DRAGON,
        ObjectID.SALVAGING_HOOK_LARGE_DRAGON_B),
    COTTON_TRAWLING_NET("Cotton trawling net", true, items(ItemID.RAY_BARBS),
        ObjectID.SAILING_COTTON_TRAWLING_NET, ObjectID.SAILING_COTTON_TRAWLING_NET_3X8_STARBOARD,
        ObjectID.SAILING_COTTON_TRAWLING_NET_3X8_PORT),
    HEMP_TRAWLING_NET("Hemp trawling net", true, items(ItemID.RAY_BARBS),
        ObjectID.SAILING_HEMP_TRAWLING_NET, ObjectID.SAILING_HEMP_TRAWLING_NET_3X8_STARBOARD,
        ObjectID.SAILING_HEMP_TRAWLING_NET_3X8_PORT),
    GALE_CATCHER("Gale catcher", true, items(ItemID.SWIFT_ALBATROSS_FEATHER),
        ObjectID.SAILING_GALE_CATCHER_DEACTIVATED, ObjectID.SAILING_GALE_CATCHER_ACTIVATED),
    FATHOM_PEARL("Fathom pearl", true, items(ItemID.NAILS_DRAGON, ItemID.ECHO_PEARL,
        ItemID.DRAGON_SHEET), ObjectID.SAILING_FATHOM_PEARL),
    CHUM_SPREADER("Chum spreader", true, items(ItemID.NARWHAL_HORN),
        ObjectID.CHUM_SPREADER_2X5A, ObjectID.CHUM_SPREADER_2X5B, ObjectID.CHUM_SPREADER_3X8A,
        ObjectID.CHUM_SPREADER_3X8B),

    // Its only option is Modify: boats teleport to it, so there is no click to block
    GREATER_TELEPORT_FOCUS("Greater teleport focus", false, items(ItemID.BOTTLED_STORM),
        ObjectID.SAILING_TELEPORTATION_FOCUS_GREATER),
    // Built from either size of Dragon keel parts, which also drop, so the parts stand for it
    DRAGON_KEEL("Dragon keel", false, items(ItemID.SAILING_BOAT_KEEL_PART_DRAGON),
        ObjectID.SAILING_KEEL_KANDARIN_2X5_DRAGON, ObjectID.SAILING_KEEL_KANDARIN_3X8_DRAGON),
    // The rosewood steering, a multiloc shown as in use or idle
    DRAGON_HELM("Dragon helm", false, items(ItemID.DRAGON_SHEET),
        ObjectID.SAILING_BOAT_STEERING_KANDARIN_1X3_ROSEWOOD, ObjectID.SAILING_BOAT_STEERING_KANDARIN_1X3_ROSEWOOD_IN_USE,
        ObjectID.SAILING_BOAT_STEERING_KANDARIN_1X3_ROSEWOOD_IDLE, ObjectID.SAILING_BOAT_STEERING_KANDARIN_2X5_ROSEWOOD,
        ObjectID.SAILING_BOAT_STEERING_KANDARIN_2X5_ROSEWOOD_IN_USE,
        ObjectID.SAILING_BOAT_STEERING_KANDARIN_2X5_ROSEWOOD_IDLE, ObjectID.SAILING_BOAT_STEERING_KANDARIN_3X8_ROSEWOOD,
        ObjectID.SAILING_BOAT_STEERING_KANDARIN_3X8_ROSEWOOD_IN_USE,
        ObjectID.SAILING_BOAT_STEERING_KANDARIN_3X8_ROSEWOOD_IDLE),
    // The mast only: its cotton sails are shared with the ironwood mast
    ROSEWOOD_MAST("Rosewood mast and cotton sails", false, items(ItemID.NAILS_DRAGON),
        ObjectID.SAILING_BOAT_SAIL_KANDARIN_1X3_ROSEWOOD, ObjectID.SAILING_BOAT_SAIL_KANDARIN_2X5_ROSEWOOD,
        ObjectID.SAILING_BOAT_SAIL_KANDARIN_3X8_ROSEWOOD),
    FREMENNIK_SAIL("Fremennik sail", false, items(ItemID.FREMENNIK_SAIL_KIT),
        ObjectID.SAILING_BOAT_SAIL_KANDARIN_1X3_FREMENNIK, ObjectID.SAILING_BOAT_SAIL_KANDARIN_2X5_FREMENNIK,
        ObjectID.SAILING_BOAT_SAIL_KANDARIN_3X8_FREMENNIK),
    GHOSTLY_SAIL("Ghostly sail", false, items(ItemID.GHOSTLY_SAIL_KIT),
        ObjectID.SAILING_BOAT_SAIL_KANDARIN_1X3_GHOST, ObjectID.SAILING_BOAT_SAIL_KANDARIN_2X5_GHOST,
        ObjectID.SAILING_BOAT_SAIL_KANDARIN_3X8_GHOST),
    // A multiloc shown as empty or holding cargo
    ROSEWOOD_CARGO_HOLD("Rosewood cargo hold", false, items(ItemID.NAILS_DRAGON),
        ObjectID.SAILING_BOAT_CARGO_HOLD_ROSEWOOD_RAFT, ObjectID.SAILING_BOAT_CARGO_HOLD_ROSEWOOD_RAFT_NO_CARGO,
        ObjectID.SAILING_BOAT_CARGO_HOLD_ROSEWOOD_RAFT_CARGO, ObjectID.SAILING_BOAT_CARGO_HOLD_ROSEWOOD_2X5,
        ObjectID.SAILING_BOAT_CARGO_HOLD_ROSEWOOD_2X5_NO_CARGO, ObjectID.SAILING_BOAT_CARGO_HOLD_ROSEWOOD_2X5_CARGO,
        ObjectID.SAILING_BOAT_CARGO_HOLD_ROSEWOOD_LARGE, ObjectID.SAILING_BOAT_CARGO_HOLD_ROSEWOOD_LARGE_NO_CARGO,
        ObjectID.SAILING_BOAT_CARGO_HOLD_ROSEWOOD_LARGE_CARGO);

    // Options that never use an interactive facility: looking at it, rebuilding it, turning it off or
    // taking its catch and ammunition back out
    private static final Set<String> SAFE_OPTIONS = Set.of(
        "examine", "remove", "walk here", "cancel", "modify", "check-ammunition", "reset-ammunition",
        "raise", "collect-from", "deactivate");

    private static final Map<Integer, SailingFacility> BY_OBJECT_ID;

    static
    {
        Map<Integer, SailingFacility> byObjectId = new HashMap<>();
        for (SailingFacility facility : values())
        {
            for (int objectId : facility.objectIds)
            {
                byObjectId.put(objectId, facility);
            }
        }
        BY_OBJECT_ID = Collections.unmodifiableMap(byObjectId);
    }

    private final String name;
    // Whether its options use it, so they are blocked while it is locked
    private final boolean interactive;
    // Every item it needs; it is locked while any of them is
    private final int[] itemIds;
    private final int[] objectIds;

    SailingFacility(String name, boolean interactive, int[] itemIds, int... objectIds)
    {
        this.name = name;
        this.interactive = interactive;
        this.itemIds = itemIds;
        this.objectIds = objectIds;
    }

    private static int[] items(int... itemIds)
    {
        return itemIds;
    }

    /**
     * The facility an object ID is, or null. Pass the impostor's ID for an object with impostors.
     */
    static SailingFacility byObjectId(int objectId)
    {
        return BY_OBJECT_ID.get(objectId);
    }

    /**
     * Whether an object is or can turn into a facility, so it is worth tracking.
     *
     * @param impostorIds the object's impostor IDs, or null if it has none
     */
    static boolean mayBeFacility(int objectId, int[] impostorIds)
    {
        if (BY_OBJECT_ID.containsKey(objectId))
        {
            return true;
        }
        if (impostorIds != null)
        {
            for (int impostorId : impostorIds)
            {
                if (BY_OBJECT_ID.containsKey(impostorId))
                {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Whether a menu option on this facility is blocked while it is locked. Only an interactive
     * facility's own options that use it are: passive parts are never blocked.
     */
    boolean blocks(MenuAction action, String option)
    {
        return interactive && PohFixture.isObjectOption(action) && !isSafeOption(option);
    }

    static boolean isSafeOption(String option)
    {
        return option != null && SAFE_OPTIONS.contains(Text.removeTags(option).trim().toLowerCase());
    }
}
