package com.clogman;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class ClogmanConfigTest
{
    private static Map<String, ConfigItem> items()
    {
        Map<String, ConfigItem> items = new HashMap<>();
        for (Method method : ClogmanConfig.class.getMethods())
        {
            ConfigItem item = method.getAnnotation(ConfigItem.class);
            if (item != null)
            {
                items.put(item.keyName(), item);
            }
        }
        return items;
    }

    @Test
    public void unlockExceptionsAreTheMigratedKeysInTheirSection()
    {
        Map<String, ConfigItem> items = items();
        Set<String> inSection = new HashSet<>();
        items.forEach((key, item) ->
        {
            if (item.section().equals(ClogmanConfig.unlockExceptionsSection))
            {
                inSection.add(key);
            }
        });
        assertEquals(new HashSet<>(UnlockExceptionsMigration.RENAMED_KEYS.values()), inSection);
        for (String oldKey : UnlockExceptionsMigration.RENAMED_KEYS.keySet())
        {
            assertTrue(oldKey + " is still an option", !items.containsKey(oldKey));
        }
    }

    @Test
    public void descriptionsNameTheirDefault()
    {
        Map<String, ConfigItem> items = items();
        assertTrue(items.get("restrictGrandExchange").description().endsWith("Default: On."));
        assertTrue(items.get("restrictItemUsage").description().endsWith("Default: On."));
        assertTrue(items.get("restrictBankWithdraw").description().endsWith("Default: On."));
        assertTrue(items.get("restrictPrayers").description().endsWith("Default: On."));
        assertTrue(items.get("restrictPohFixtures").description().endsWith("Default: On."));
        assertTrue(items.get("restrictSailingFacilities").description().endsWith("Default: On."));
        assertTrue(items.get("unlockCraftableClogItems").description().endsWith("Default: On."));
        assertTrue(items.get("unlockAllClueItems").description().endsWith("Default: Off."));
        assertTrue(items.get("unlockAllShopBuyable").description().endsWith("Default: Off."));
        assertTrue(items.get("unlockAllDropObtainable").description().endsWith("Default: Off."));
        assertTrue(items.get("keepUpToDate").description().endsWith("Default: On."));
    }

    @Test
    public void keepUpToDateIsInDataUpdates() throws Exception
    {
        assertEquals(ClogmanConfig.dataUpdatesSection, items().get("keepUpToDate").section());
        Field field = ClogmanConfig.class.getField("dataUpdatesSection");
        assertEquals("Data Updates", field.getAnnotation(ConfigSection.class).name());
        assertEquals(2, field.getAnnotation(ConfigSection.class).position());
    }

    @Test
    public void restrictPohFixturesIsTheFifthRestriction()
    {
        ConfigItem item = items().get("restrictPohFixtures");
        assertEquals("Restrict POH Fixtures", item.name());
        assertEquals(ClogmanConfig.restrictionsSection, item.section());
        assertEquals(4, item.position());
        assertTrue(new ClogmanConfig()
        {
        }.restrictPohFixtures());
    }

    @Test
    public void restrictSailingFacilitiesIsTheSixthRestriction()
    {
        ConfigItem item = items().get("restrictSailingFacilities");
        assertEquals("Restrict Sailing Facilities", item.name());
        assertEquals(ClogmanConfig.restrictionsSection, item.section());
        assertEquals(5, item.position());
        assertTrue(new ClogmanConfig()
        {
        }.restrictSailingFacilities());
    }

    @Test
    public void unlockExceptionsSectionStartsClosed() throws Exception
    {
        Field field = ClogmanConfig.class.getField("unlockExceptionsSection");
        assertTrue(field.getAnnotation(ConfigSection.class).closedByDefault());
        assertEquals("Unlock Exceptions", field.getAnnotation(ConfigSection.class).name());
    }
}
