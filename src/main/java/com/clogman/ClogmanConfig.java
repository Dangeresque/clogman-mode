package com.clogman;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;
import net.runelite.client.config.Range;

@ConfigGroup("clogman")
public interface ClogmanConfig extends Config
{
    @ConfigSection(
        name = "Restrictions",
        description = "Where locked items are restricted",
        position = 0
    )
    String restrictionsSection = "restrictions";

    // Every option here relaxes the rules when ticked, so none of them can
    // be mistaken for a restriction like the ones in the section above.
    @ConfigSection(
        name = "Unlock Exceptions",
        description = "Ways an item can count as unlocked without being in your collection log. Unticked is strict",
        position = 1,
        closedByDefault = true
    )
    String unlockExceptionsSection = "unlockExceptions";

    @ConfigSection(
        name = "Data Updates",
        description = "Where the list of restricted items comes from",
        position = 2
    )
    String dataUpdatesSection = "dataUpdates";

    @ConfigSection(
        name = "Notifications",
        description = "Configure unlock notifications",
        position = 3
    )
    String notificationsSection = "notifications";

    @ConfigSection(
        name = "Visual",
        description = "Configure visual appearance",
        position = 4
    )
    String visualSection = "visual";

    // === RESTRICTIONS SECTION ===

    @ConfigItem(
        keyName = "restrictGrandExchange",
        name = "Restrict Grand Exchange",
        description = "Grey out locked items in Grand Exchange search results and block buying them. Default: On.",
        section = restrictionsSection,
        position = 0
    )
    default boolean restrictGrandExchange()
    {
        return true;
    }

    @ConfigItem(
        keyName = "restrictItemUsage",
        name = "Restrict Item Usage",
        description = "Block wearing, eating, using and other actions that gain value from locked items. Default: On.",
        section = restrictionsSection,
        position = 1
    )
    default boolean restrictItemUsage()
    {
        return true;
    }

    @ConfigItem(
        keyName = "restrictBankWithdraw",
        name = "Restrict Bank Withdraw",
        description = "Block withdrawing locked items from the bank. Default: On.",
        section = restrictionsSection,
        position = 2
    )
    default boolean restrictBankWithdraw()
    {
        return true;
    }

    @ConfigItem(
        keyName = "restrictPrayers",
        name = "Restrict Prayers",
        description = "Block activating Rigour, Augury and Preserve while their prayer scroll is locked, and warn about Zeal and the Horn of Bran while the horn is locked. Default: On.",
        section = restrictionsSection,
        position = 3
    )
    default boolean restrictPrayers()
    {
        return true;
    }

    @ConfigItem(
        keyName = "restrictPohFixtures",
        name = "Restrict POH Fixtures",
        description = "Grey out and block using house fixtures built from locked items, such as the ornate rejuvenation pool, occult and ancient altars, obelisk and mounted Xeric's talisman, in any player's house. Default: On.",
        section = restrictionsSection,
        position = 4
    )
    default boolean restrictPohFixtures()
    {
        return true;
    }

    @ConfigItem(
        keyName = "restrictSailingFacilities",
        name = "Restrict Sailing Facilities",
        description = "Grey out and block using boat facilities built from locked items, such as the dragon cannon, on any boat, and mark locked parts of your own boat, such as a dragon keel, without blocking them. Default: On.",
        section = restrictionsSection,
        position = 5
    )
    default boolean restrictSailingFacilities()
    {
        return true;
    }

    // === UNLOCK EXCEPTIONS SECTION ===
    // These replace the old restrict* unlock rules, which had the opposite
    // polarity. UnlockExceptionsMigration carries old settings over.

    @ConfigItem(
        keyName = "unlockCraftableClogItems",
        name = "Unlock When Craftable",
        description = "A collection log item unlocks once you have unlocked the collection log items needed to craft it, e.g. Onyx from Uncut onyx. Default: On.",
        section = unlockExceptionsSection,
        position = 0
    )
    default boolean unlockCraftableClogItems()
    {
        return true;
    }

    @ConfigItem(
        keyName = "unlockAllClueItems",
        name = "Unlock All Clue Items",
        description = "Unlock every Treasure Trail collection log item, and items made only from them. Default: Off.",
        section = unlockExceptionsSection,
        position = 1
    )
    default boolean unlockAllClueItems()
    {
        return false;
    }

    @ConfigItem(
        keyName = "unlockAllShopBuyable",
        name = "Unlock All Shop-Buyable Items",
        description = "Unlock collection log items sold in a shop, e.g. Uncut onyx for Tokkul. Default: Off.",
        section = unlockExceptionsSection,
        position = 2
    )
    default boolean unlockAllShopBuyable()
    {
        return false;
    }

    @ConfigItem(
        keyName = "unlockAllDropObtainable",
        name = "Unlock All Drop-Obtainable Derived Items",
        description = "Unlock derived items that also drop directly, e.g. Splitbark body from the Chaos Fanatic. Never applies to collection log items. Default: Off.",
        section = unlockExceptionsSection,
        position = 3
    )
    default boolean unlockAllDropObtainable()
    {
        return false;
    }

    // === DATA UPDATES SECTION ===

    @ConfigItem(
        keyName = "keepUpToDate",
        name = "Keep Data Up To Date",
        description = "Once a day, download the latest list of restricted items from GitHub instead of waiting for a plugin update. New data is only used while logged out. Default: On.",
        section = dataUpdatesSection,
        position = 0
    )
    default boolean keepUpToDate()
    {
        return true;
    }

    // === NOTIFICATIONS SECTION ===

    @ConfigItem(
        keyName = "chatMessageOnUnlock",
        name = "Chat Message on Unlock",
        description = "Send a chat message when an item is unlocked",
        section = notificationsSection,
        position = 0
    )
    default boolean chatMessageOnUnlock()
    {
        return true;
    }

    @ConfigItem(
        keyName = "showNewlyAvailable",
        name = "Show Newly Available Items",
        description = "Send a chat message listing the additional items an unlock makes available",
        section = notificationsSection,
        position = 1
    )
    default boolean showNewlyAvailable()
    {
        return true;
    }

    @ConfigItem(
        keyName = "showUnlockPopup",
        name = "Show Unlock Popup",
        description = "Show an on-screen popup beneath the collection log popup listing the additional items an unlock makes available",
        section = notificationsSection,
        position = 2
    )
    default boolean showUnlockPopup()
    {
        return true;
    }

    // === VISUAL SECTION ===

    @ConfigItem(
        keyName = "inventoryOpacity",
        name = "Inventory Dim Opacity",
        description = "Opacity level for locked items in inventory (0 = invisible, 255 = fully visible)",
        section = visualSection,
        position = 0
    )
    @Range(min = 0, max = 255)
    default int inventoryOpacity()
    {
        return 100;
    }

    @ConfigItem(
        keyName = "bankOpacity",
        name = "Bank Dim Opacity",
        description = "Opacity level for locked items in bank (0 = invisible, 255 = fully visible)",
        section = visualSection,
        position = 1
    )
    @Range(min = 0, max = 255)
    default int bankOpacity()
    {
        return 100;
    }

    @ConfigItem(
        keyName = "showChatIcon",
        name = "Show Chat Icon",
        description = "Display the Clogman icon before your name in chat",
        section = visualSection,
        position = 2
    )
    default boolean showChatIcon()
    {
        return false;
    }
}
