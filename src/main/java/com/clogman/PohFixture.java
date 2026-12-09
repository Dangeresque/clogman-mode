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
 * Player-owned house fixtures that only a Collection Log item can build. A fixture is locked while
 * its item is locked, whoever's house it is in. Only these POH object IDs are matched: the Desert
 * Treasure altar, the Wilderness obelisks and the Digsite pendant mounts are never touched.
 */
@Getter
enum PohFixture
{
    // Built with Anti-venom(4), which needs Zulrah's scales
    ORNATE_REJUVENATION_POOL("Ornate rejuvenation pool", ItemID.ANTIVENOM4,
        ObjectID.POH_POOL_REGENERATION, ObjectID.XMAS20_POH_POOL_REGENERATION, ObjectID.LEAGUE_4_POH_POOL_REJUVENATION),
    // A house's occult altar is spawned as POH_ALTAR_OCCULT, which shows one of these by spellbook
    OCCULT_ALTAR("Occult altar", ItemID.PHARAOHS_SCEPTRE,
        ObjectID.POH_ALTAR_OCCULT_STANDARD, ObjectID.POH_ALTAR_OCCULT_ANCIENT, ObjectID.POH_ALTAR_OCCULT_LUNAR,
        ObjectID.POH_ALTAR_OCCULT_ARCEUUS),
    ANCIENT_ALTAR("Ancient altar", ItemID.PHARAOHS_SCEPTRE, ObjectID.POH_ALTAR_ANCIENT),
    WILDERNESS_OBELISK("Wilderness obelisk", ItemID.WILD_CAVE_OBELISK_CRYSTAL, ObjectID.POH_WILDERNESS_OBELISK),
    // Wall decorations, one per left-click destination. 33416-33418 and 33420 are Digsite pendants.
    MOUNTED_XERICS_TALISMAN("Mounted Xeric's talisman", ItemID.XERIC_TALISMAN_EMPTY,
        ObjectID.POH_AMULET_XERIC_LOOKOUT, ObjectID.POH_AMULET_XERIC_GLADE, ObjectID.POH_AMULET_XERIC_INFERNO,
        ObjectID.POH_AMULET_XERIC_HEART, ObjectID.POH_AMULET_XERIC_HONOUR, ObjectID.POH_AMULET_XERIC);

    // Options that never use the fixture. Revert and Remove-decorations take a cosmetic pool back
    // apart, so, like the item verbs that extract resources, they are never blocked.
    private static final Set<String> SAFE_OPTIONS = Set.of(
        "examine", "remove", "revert", "remove-decorations", "walk here", "cancel");

    private static final Map<Integer, PohFixture> BY_OBJECT_ID;

    static
    {
        Map<Integer, PohFixture> byObjectId = new HashMap<>();
        for (PohFixture fixture : values())
        {
            for (int objectId : fixture.objectIds)
            {
                byObjectId.put(objectId, fixture);
            }
        }
        BY_OBJECT_ID = Collections.unmodifiableMap(byObjectId);
    }

    private final String name;
    // The Collection Log or derived item that builds it
    private final int itemId;
    private final int[] objectIds;

    PohFixture(String name, int itemId, int... objectIds)
    {
        this.name = name;
        this.itemId = itemId;
        this.objectIds = objectIds;
    }

    /**
     * The fixture an object ID is, or null. Pass the impostor's ID for an object with impostors.
     */
    static PohFixture byObjectId(int objectId)
    {
        return BY_OBJECT_ID.get(objectId);
    }

    /**
     * Whether an object is or can turn into a fixture, so it is worth tracking.
     *
     * @param impostorIds the object's impostor IDs, or null if it has none
     */
    static boolean mayBeFixture(int objectId, int[] impostorIds)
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
     * Whether a menu option uses an object, as opposed to examining, removing or walking to it.
     */
    static boolean isBlockedOption(MenuAction action, String option)
    {
        return isObjectOption(action) && !isSafeOption(option);
    }

    static boolean isObjectOption(MenuAction action)
    {
        return action == MenuAction.GAME_OBJECT_FIRST_OPTION || action == MenuAction.GAME_OBJECT_SECOND_OPTION
            || action == MenuAction.GAME_OBJECT_THIRD_OPTION || action == MenuAction.GAME_OBJECT_FOURTH_OPTION
            || action == MenuAction.GAME_OBJECT_FIFTH_OPTION;
    }

    static boolean isSafeOption(String option)
    {
        return option != null && SAFE_OPTIONS.contains(Text.removeTags(option).trim().toLowerCase());
    }
}
