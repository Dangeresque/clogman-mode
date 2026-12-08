package com.clogman;

import java.util.HashMap;
import java.util.Map;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class UnlockExceptionsMigrationTest
{
    private final Map<String, String> config = new HashMap<>();
    private final UnlockExceptionsMigration.Store store = new UnlockExceptionsMigration.Store()
    {
        @Override
        public String get(String key)
        {
            return config.get(key);
        }

        @Override
        public void set(String key, String value)
        {
            config.put(key, value);
        }

        @Override
        public void unset(String key)
        {
            config.remove(key);
        }
    };

    /**
     * What RuneLite saves for every unset option before the plugin starts.
     */
    private void saveNewDefaults()
    {
        config.putIfAbsent("unlockCraftableClogItems", "true");
        config.putIfAbsent("unlockAllClueItems", "false");
        config.putIfAbsent("unlockAllShopBuyable", "false");
        config.putIfAbsent("unlockAllDropObtainable", "false");
    }

    private void assertNoOldKeys()
    {
        for (String oldKey : UnlockExceptionsMigration.RENAMED_KEYS.keySet())
        {
            assertNull(oldKey, config.get(oldKey));
        }
    }

    @Test
    public void customizedOldSettingsAreInverted()
    {
        // The opposite of every old default
        config.put("restrictCraftableUnlocks", "true");
        config.put("restrictClueItems", "false");
        config.put("restrictShopBuyable", "false");
        config.put("restrictDropObtainable", "false");
        saveNewDefaults();

        assertTrue(UnlockExceptionsMigration.migrate(store));

        assertEquals("false", config.get("unlockCraftableClogItems"));
        assertEquals("true", config.get("unlockAllClueItems"));
        assertEquals("true", config.get("unlockAllShopBuyable"));
        assertEquals("true", config.get("unlockAllDropObtainable"));
        assertNoOldKeys();
        assertEquals("true", config.get(UnlockExceptionsMigration.DONE_KEY));
    }

    @Test
    public void oldDefaultsGiveTheNewDefaults()
    {
        // RuneLite saved the old defaults too, so they are there even if never changed
        config.put("restrictCraftableUnlocks", "false");
        config.put("restrictClueItems", "true");
        config.put("restrictShopBuyable", "true");
        config.put("restrictDropObtainable", "true");
        saveNewDefaults();

        assertTrue(UnlockExceptionsMigration.migrate(store));

        assertEquals("true", config.get("unlockCraftableClogItems"));
        assertEquals("false", config.get("unlockAllClueItems"));
        assertEquals("false", config.get("unlockAllShopBuyable"));
        assertEquals("false", config.get("unlockAllDropObtainable"));
        assertNoOldKeys();
    }

    @Test
    public void onlyTheOldKeysThatAreThereAreMoved()
    {
        config.put("restrictClueItems", "false");
        saveNewDefaults();

        assertTrue(UnlockExceptionsMigration.migrate(store));

        assertEquals("true", config.get("unlockAllClueItems"));
        assertEquals("true", config.get("unlockCraftableClogItems"));
        assertEquals("false", config.get("unlockAllShopBuyable"));
        assertNoOldKeys();
    }

    @Test
    public void newInstallOnlyMarksItDone()
    {
        saveNewDefaults();
        Map<String, String> before = new HashMap<>(config);

        assertFalse(UnlockExceptionsMigration.migrate(store));

        before.put(UnlockExceptionsMigration.DONE_KEY, "true");
        assertEquals(before, config);
        // And it doesn't look again
        config.put("restrictClueItems", "false");
        assertFalse(UnlockExceptionsMigration.migrate(store));
        assertEquals("false", config.get("unlockAllClueItems"));
    }

    @Test
    public void migratedAlreadyChangesNothing()
    {
        config.put(UnlockExceptionsMigration.DONE_KEY, "true");
        // An old key that somehow came back, e.g. from another profile
        config.put("restrictClueItems", "false");
        config.put("unlockAllClueItems", "false");
        Map<String, String> before = new HashMap<>(config);

        assertFalse(UnlockExceptionsMigration.migrate(store));
        assertEquals(before, config);
    }

    @Test
    public void resettingTheOptionsAfterwardsKeepsTheDefaults()
    {
        config.put("restrictClueItems", "false");
        saveNewDefaults();
        UnlockExceptionsMigration.migrate(store);
        assertEquals("true", config.get("unlockAllClueItems"));

        // Resetting the plugin's options puts back the defaults of its options only
        config.put("unlockAllClueItems", "false");
        assertFalse(UnlockExceptionsMigration.migrate(store));
        assertEquals("false", config.get("unlockAllClueItems"));
    }

    @Test
    public void everyOldKeyHasANewOne()
    {
        assertEquals(4, UnlockExceptionsMigration.RENAMED_KEYS.size());
        for (Map.Entry<String, String> keys : UnlockExceptionsMigration.RENAMED_KEYS.entrySet())
        {
            assertTrue(keys.getKey().startsWith("restrict"));
            assertTrue(keys.getValue().startsWith("unlock"));
        }
    }
}
