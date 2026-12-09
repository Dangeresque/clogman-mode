package com.clogman;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.function.IntUnaryOperator;
import java.util.function.Predicate;
import lombok.AllArgsConstructor;
import lombok.Getter;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.util.Text;

/**
 * The prayers unlocked by a Collection Log item. A prayer is restricted while the account has
 * unlocked it in game but its item is locked. Deadeye and Mystic Vigour are left out: their scrolls
 * are untradeable, so the account can only have them by getting the scroll, which fills the slot.
 */
@Getter
@AllArgsConstructor
enum PrayerRestriction
{
    RIGOUR("Rigour", ItemID.RAIDS_PRAYERSCROLL, "Dexterous prayer scroll",
        VarbitID.PRAYER_RIGOUR_UNLOCKED, VarbitID.PRAYER_RIGOUR, 24, true),
    AUGURY("Augury", ItemID.RAIDS_PRAYERSCROLL_AUGURY, "Arcane prayer scroll",
        VarbitID.PRAYER_AUGURY_UNLOCKED, VarbitID.PRAYER_AUGURY, 27, true),
    PRESERVE("Preserve", ItemID.RAIDS_PRAYERSCROLL_PRESERVE, "Torn prayer scroll",
        VarbitID.PRAYER_PRESERVE_UNLOCKED, VarbitID.PRAYER_PRESERVE, 28, true),
    // Replaces Piety for good, in the same slot and quick-prayer bit, so blocking it would leave
    // the player without either: it is only warned about
    ZEAL("Zeal", ItemID.TFA_ZEAL_REWARD, "Horn of Bran",
        VarbitID.PRAYER_ZEAL_UNLOCKED, VarbitID.PRAYER_ZEAL, 26, false);

    // The quick-prayer orb, on each of the minimap variants
    static final Set<Integer> ORB_GROUPS = Set.of(InterfaceID.ORBS, InterfaceID.ORBS_NOMAP,
        InterfaceID.ORBS_OSM, InterfaceID.ORBS_OSM_NOMAP);

    private final String prayerName;
    private final int itemId;
    private final String itemName;
    private final int unlockVarbit;
    // 1 while the prayer is on
    private final int activeVarbit;
    // The prayer's ID (param 630 of its prayer object), which is its bit in QUICKPRAYER_SELECTED
    private final int quickPrayerBit;
    private final boolean hardBlocked;

    /**
     * Whether a click on this interface can turn one of these prayers on.
     */
    static boolean isPrayerInterface(int groupId)
    {
        return groupId == InterfaceID.PRAYERBOOK || groupId == InterfaceID.QUICKPRAYER || ORB_GROUPS.contains(groupId);
    }

    boolean isQuickPrayer(int quickPrayersSelected)
    {
        return (quickPrayersSelected >>> quickPrayerBit & 1) == 1;
    }

    /**
     * The prayer a prayer book or quick-prayer menu target names, or null. Matched by name, not by
     * slot, so the game's prayer filters and RuneLite's reordering cannot move it.
     */
    static PrayerRestriction byName(String target)
    {
        if (target == null)
        {
            return null;
        }
        String name = Text.removeTags(target);
        for (PrayerRestriction prayer : values())
        {
            if (prayer.prayerName.equals(name))
            {
                return prayer;
            }
        }
        return null;
    }

    /**
     * The restricted prayers a click would turn on, or none if it is allowed. Only turning a
     * hard-blocked prayer on is caught: deactivating, setting up and toggling a quick-prayer off
     * are always allowed.
     *
     * @param groupId              the interface of the clicked widget
     * @param quickPrayersSelected QUICKPRAYER_SELECTED for the standard prayer book, 0 on another book
     */
    static List<PrayerRestriction> blockedByClick(int groupId, String option, String target,
        int quickPrayersSelected, Predicate<PrayerRestriction> isRestricted)
    {
        if (option == null || target == null)
        {
            return Collections.emptyList();
        }
        String action = Text.removeTags(option).toLowerCase();
        if (ORB_GROUPS.contains(groupId))
        {
            if (!action.equals("activate") || !Text.removeTags(target).equalsIgnoreCase("quick-prayers"))
            {
                return Collections.emptyList();
            }
            List<PrayerRestriction> selected = new ArrayList<>();
            for (PrayerRestriction prayer : values())
            {
                if (prayer.hardBlocked && prayer.isQuickPrayer(quickPrayersSelected) && isRestricted.test(prayer))
                {
                    selected.add(prayer);
                }
            }
            return selected;
        }

        PrayerRestriction prayer = byName(target);
        if (prayer == null || !prayer.hardBlocked)
        {
            return Collections.emptyList();
        }
        boolean turnsOn = groupId == InterfaceID.PRAYERBOOK && action.equals("activate")
            || groupId == InterfaceID.QUICKPRAYER && action.equals("toggle") && !prayer.isQuickPrayer(quickPrayersSelected);
        return turnsOn && isRestricted.test(prayer) ? Collections.singletonList(prayer) : Collections.emptyList();
    }

    /**
     * The restricted prayers that are on.
     */
    static List<PrayerRestriction> activeRestricted(IntUnaryOperator varbitValue, Predicate<PrayerRestriction> isRestricted)
    {
        List<PrayerRestriction> active = new ArrayList<>();
        for (PrayerRestriction prayer : values())
        {
            if (varbitValue.applyAsInt(prayer.activeVarbit) == 1 && isRestricted.test(prayer))
            {
                active.add(prayer);
            }
        }
        return active;
    }

    /**
     * Whether this chat option confirms giving up the Horn of Bran, which unlocks Zeal: "Yes." under
     * "This will remove your Horn of Bran. Are you sure you wish to proceed?".
     */
    static boolean isHornOfBranConfirm(String title, String option)
    {
        return plain(title).contains("remove your horn of bran") && plain(option).startsWith("yes");
    }

    private static String plain(String text)
    {
        return text == null ? "" : Text.removeTags(text.replace("<br>", " ")).replaceAll("\\s+", " ").trim().toLowerCase();
    }
}
