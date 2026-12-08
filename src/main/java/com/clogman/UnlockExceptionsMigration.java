package com.clogman;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Moves the old "restrict" unlock rules to the Unlock Exceptions that replaced them. Those have
 * the opposite polarity, so each takes the inverse of its old value.
 *
 * RuneLite saves the default of every unset option before the plugin starts, so a new key always
 * has a value by the time this runs and only the old key tells whether the player changed it.
 * The old keys are no longer options, so they are only there if the player had them before.
 */
final class UnlockExceptionsMigration
{
    static final String DONE_KEY = "unlockExceptionsMigrated";

    // Old key -> new key
    static final Map<String, String> RENAMED_KEYS;

    static
    {
        Map<String, String> keys = new LinkedHashMap<>();
        keys.put("restrictCraftableUnlocks", "unlockCraftableClogItems");
        keys.put("restrictClueItems", "unlockAllClueItems");
        keys.put("restrictShopBuyable", "unlockAllShopBuyable");
        keys.put("restrictDropObtainable", "unlockAllDropObtainable");
        RENAMED_KEYS = Collections.unmodifiableMap(keys);
    }

    /**
     * The plugin's saved options, as ConfigManager keeps them.
     */
    interface Store
    {
        String get(String key);

        void set(String key, String value);

        void unset(String key);
    }

    private UnlockExceptionsMigration()
    {
    }

    /**
     * Migrates the old keys unless that has been done before. Returns whether any old key was
     * migrated; a new install is only marked as done.
     */
    static boolean migrate(Store store)
    {
        if (Boolean.parseBoolean(store.get(DONE_KEY)))
        {
            return false;
        }

        boolean migrated = false;
        for (Map.Entry<String, String> keys : RENAMED_KEYS.entrySet())
        {
            String oldValue = store.get(keys.getKey());
            if (oldValue != null)
            {
                store.set(keys.getValue(), String.valueOf(!Boolean.parseBoolean(oldValue)));
                store.unset(keys.getKey());
                migrated = true;
            }
        }
        store.set(DONE_KEY, "true");
        return migrated;
    }
}
