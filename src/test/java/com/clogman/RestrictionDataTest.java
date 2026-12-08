package com.clogman;

import com.clogman.ClogmanPlugin.ClogItem;
import com.clogman.ClogmanPlugin.DerivedItem;
import com.clogman.ClogmanPlugin.RestrictionData;
import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class RestrictionDataTest
{
    private static final Gson GSON = new Gson();

    private static RestrictionData parse(String json)
    {
        return RestrictionData.parse(GSON, new StringReader(json));
    }

    private static RestrictionData bundled() throws Exception
    {
        try (InputStream is = ClogmanPlugin.class.getResourceAsStream("/clog_restrictions.json"))
        {
            assertNotNull("bundled data is missing", is);
            return RestrictionData.parse(GSON, new InputStreamReader(is, StandardCharsets.UTF_8));
        }
    }

    private static final String SAMPLE = "{\"schemaVersion\":2,\"revision\":7,\"generated\":\"2026-12-08T00:00:00Z\","
        + "\"stats\":{\"anything\":1},"
        + "\"collectionLogItems\":{"
        + "\"6571\":{\"name\":\"Uncut onyx\",\"tabs\":[\"TzHaar\"],\"all_ids\":[6571],\"shop_buyable\":true},"
        + "\"6573\":{\"name\":\"Onyx\",\"tabs\":[\"Chambers of Xeric\"],\"all_ids\":[6573],\"craftable_from\":[[6571]]}},"
        + "\"derivedItems\":["
        + "{\"name\":\"Tormented bracelet\",\"item_ids\":[19544],\"clog_dependencies\":[[6573,19529]]},"
        + "{\"name\":\"Bloodbark body\",\"item_ids\":[25398],\"clog_dependencies\":[[1],[2]],"
        + "\"drop_obtainable\":true,\"clog_dependencies_drop_free\":[]}]}";

    @Test
    public void readsTheV2Format()
    {
        RestrictionData data = parse(SAMPLE);
        assertEquals(2, data.schemaVersion);
        assertEquals(7, data.revision);
        assertEquals("2026-12-08T00:00:00Z", data.generated);

        ClogItem onyx = data.collectionLogItems.get(6573);
        assertEquals("Onyx", onyx.name);
        assertEquals(Collections.singletonList(Collections.singletonList(6571)), onyx.getCraftableFrom());
        assertFalse(onyx.isShopBuyable());
        assertTrue(data.collectionLogItems.get(6571).isShopBuyable());

        assertEquals(2, data.derivedItems.size());
        DerivedItem bracelet = data.derivedItems.get(0);
        assertEquals("Tormented bracelet", bracelet.name);
        assertEquals(Collections.singletonList(19544), bracelet.getAllItemIds());
        assertEquals(Collections.singletonList(Arrays.asList(6573, 19529)), bracelet.getClogDependencies());
        // No drop-free list means the same dependencies either way
        assertEquals(bracelet.getClogDependencies(), bracelet.getEffectiveDependencies(true));

        DerivedItem body = data.derivedItems.get(1);
        assertTrue(body.isDropObtainable());
        assertEquals(2, body.getEffectiveDependencies(false).size());
        // An empty drop-free list means unrestricted while drops count as free
        assertTrue(body.getEffectiveDependencies(true).isEmpty());
    }

    @Test(expected = JsonParseException.class)
    public void otherSchemaVersionIsRejected()
    {
        parse(SAMPLE.replace("\"schemaVersion\":2", "\"schemaVersion\":3"));
    }

    @Test(expected = JsonParseException.class)
    public void v1DataIsRejected()
    {
        parse("{\"version\":\"1.6.0\",\"collectionLogItems\":{},\"derivedItems\":{}}");
    }

    @Test(expected = JsonParseException.class)
    public void missingDerivedItemsIsRejected()
    {
        parse("{\"schemaVersion\":2,\"revision\":0,\"collectionLogItems\":{}}");
    }

    @Test(expected = JsonParseException.class)
    public void emptyFileIsRejected()
    {
        parse("");
    }

    @Test
    public void bundledDataIsTheV2Bootstrap() throws Exception
    {
        RestrictionData data = bundled();
        assertEquals(RestrictionData.SCHEMA_VERSION, data.schemaVersion);
        assertEquals(0, data.revision);
        assertTrue(data.collectionLogItems.size() > 1000);
        assertTrue(data.derivedItems.size() > 500);

        // Examples from docs/BLOCKING_RULES.md
        assertEquals("Onyx", data.collectionLogItems.get(6573).name);
        assertEquals(Collections.singletonList(Collections.singletonList(6571)),
            data.collectionLogItems.get(6573).getCraftableFrom());
        // Same-named slots stay separate
        for (int graceful : new int[]{11850, 21061, 30045})
        {
            assertEquals("Graceful hood", data.collectionLogItems.get(graceful).name);
        }
    }

    @Test
    public void bundledDataGivesEveryIdOneOwner() throws Exception
    {
        RestrictionData data = bundled();
        ClogIndex index = new ClogIndex(data.collectionLogItems, data.derivedItems);
        Set<Integer> seen = new HashSet<>();
        data.collectionLogItems.forEach((primaryId, item) ->
        {
            for (int id : item.getAllIds())
            {
                assertTrue("ID " + id + " is in two collection log items", seen.add(id));
                assertNull(index.findDerived(id));
            }
        });
        for (DerivedItem derived : data.derivedItems)
        {
            for (int id : derived.getAllItemIds())
            {
                assertTrue("ID " + id + " has two owners", seen.add(id));
                assertSame(derived, index.findDerived(id));
            }
        }

        DerivedItem bracelet = index.findDerived(19544);
        assertEquals("Tormented bracelet", bracelet.name);
        assertTrue(bracelet.getClogDependencies().contains(Arrays.asList(6573, 19529)));
    }
}
