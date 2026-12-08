package com.clogman;

import com.clogman.ClogmanPlugin.RestrictionData;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class DataCheckTest
{
    private static final Gson GSON = new Gson();

    private static JsonArray array(Integer... values)
    {
        return GSON.toJsonTree(values).getAsJsonArray();
    }

    /**
     * 100 collection log items with IDs from 1, and 100 derived items made from one each with IDs
     * from 1001, at index id - 1001.
     */
    static JsonObject json()
    {
        JsonObject clogItems = new JsonObject();
        JsonArray derivedItems = new JsonArray();
        for (int i = 1; i <= 100; i++)
        {
            addClogItem(clogItems, i);
            addDerivedItem(derivedItems, 1000 + i, i);
        }
        JsonObject data = new JsonObject();
        data.addProperty("schemaVersion", 2);
        data.addProperty("revision", 5);
        data.addProperty("generated", "2026-12-08T00:00:00Z");
        data.add("collectionLogItems", clogItems);
        data.add("derivedItems", derivedItems);
        return data;
    }

    private static void addClogItem(JsonObject clogItems, int id)
    {
        JsonObject item = new JsonObject();
        item.addProperty("name", "Item " + id);
        item.add("tabs", GSON.toJsonTree(new String[]{"Bosses"}));
        item.add("all_ids", array(id));
        clogItems.add("" + id, item);
    }

    private static void addDerivedItem(JsonArray derivedItems, int id, int needs)
    {
        JsonObject item = new JsonObject();
        item.addProperty("name", "Item " + id);
        item.add("item_ids", array(id));
        item.add("clog_dependencies", sets(array(needs)));
        derivedItems.add(item);
    }

    private static JsonArray sets(JsonArray... sets)
    {
        JsonArray array = new JsonArray();
        for (JsonArray set : sets)
        {
            array.add(set);
        }
        return array;
    }

    private static RestrictionData parse(JsonObject json)
    {
        return GSON.fromJson(json, RestrictionData.class);
    }

    private static String problem(Consumer<JsonObject> change)
    {
        JsonObject json = json();
        change.accept(json);
        return DataCheck.findProblem(parse(json), parse(json()));
    }

    private static JsonObject clog(JsonObject json)
    {
        return json.getAsJsonObject("collectionLogItems");
    }

    private static JsonArray derived(JsonObject json)
    {
        return json.getAsJsonArray("derivedItems");
    }

    /**
     * Removes the derived items with IDs from first to last.
     */
    private static void removeDerived(JsonObject json, int first, int last)
    {
        for (int id = last; id >= first; id--)
        {
            derived(json).remove(id - 1001);
        }
    }

    private static String clogProblem(Consumer<JsonObject> change)
    {
        return problem(json -> change.accept(clog(json).getAsJsonObject("7")));
    }

    private static String derivedProblem(Consumer<JsonObject> change)
    {
        return problem(json -> change.accept(derived(json).get(6).getAsJsonObject()));
    }

    @Test
    public void ordinaryDataHasNoProblem()
    {
        assertNull(problem(json -> { }));
        assertNull(problem(json ->
        {
            addClogItem(clog(json), 500);
            addDerivedItem(derived(json), 2000, 500);
            clog(json).remove("100");
            removeDerived(json, 1100, 1100);
        }));
        // Optional, and an empty list of sets means it is free if drops count
        assertNull(clogProblem(item -> item.remove("all_ids")));
        assertNull(clogProblem(item -> item.add("craftable_from", sets(array(1, 2), array(3)))));
        assertNull(clogProblem(item -> item.addProperty("shop_buyable", true)));
        assertNull(derivedProblem(item -> item.add("clog_dependencies_drop_free", sets())));
        assertNull(derivedProblem(item -> item.addProperty("drop_obtainable", true)));
        assertNull(problem(json -> json.addProperty("revision", 0)));
    }

    @Test
    public void bundledDataPassesItsOwnCheck() throws Exception
    {
        try (InputStream is = ClogmanPlugin.class.getResourceAsStream("/clog_restrictions.json"))
        {
            RestrictionData bundled = RestrictionData.parse(GSON, new InputStreamReader(is, StandardCharsets.UTF_8));
            assertNull(DataCheck.findProblem(bundled, bundled));
        }
    }

    @Test
    public void incompleteData()
    {
        assertEquals("incomplete", DataCheck.findProblem(null, parse(json())));
        assertEquals("incomplete", problem(json -> json.remove("collectionLogItems")));
        assertEquals("incomplete", problem(json -> json.remove("derivedItems")));
        assertEquals("incomplete", problem(json -> json.add("collectionLogItems", new JsonObject())));
        assertEquals("incomplete", problem(json -> json.add("derivedItems", new JsonArray())));
    }

    @Test
    public void formatOfAnotherVersionOfThePlugin()
    {
        assertEquals("unknown format 1", problem(json -> json.addProperty("schemaVersion", 1)));
        assertEquals("unknown format 3", problem(json -> json.addProperty("schemaVersion", 3)));
        assertEquals("unknown format 0", problem(json -> json.remove("schemaVersion")));
    }

    @Test
    public void negativeRevision()
    {
        assertEquals("invalid revision -1", problem(json -> json.addProperty("revision", -1)));
    }

    @Test
    public void brokenCollectionLogItems()
    {
        assertNotNull(problem(json -> clog(json).add("7", JsonNull.INSTANCE)));
        assertNotNull(problem(json -> clog(json).add("0", clog(json).get("7"))));
        assertNotNull(problem(json -> clog(json).add("-7", clog(json).get("7"))));
        assertNotNull(clogProblem(item -> item.remove("name")));
        assertNotNull(clogProblem(item -> item.addProperty("name", " ")));
        assertNotNull(clogProblem(item -> item.remove("tabs")));
        assertNotNull(clogProblem(item -> item.add("tabs", array((Integer) null))));
        assertNotNull(clogProblem(item -> item.add("all_ids", array(7, null))));
        assertNotNull(clogProblem(item -> item.add("all_ids", array(7, 0))));
        assertNotNull(clogProblem(item -> item.add("all_ids", array(7, -1))));
        assertNotNull(clogProblem(item -> item.add("craftable_from", sets(array()))));
        assertNotNull(clogProblem(item -> item.add("craftable_from", sets(array(99999)))));
        assertNotNull(clogProblem(item -> item.add("craftable_from", sets(array((Integer) null)))));
    }

    @Test
    public void brokenDerivedItems()
    {
        assertNotNull(problem(json -> derived(json).set(6, JsonNull.INSTANCE)));
        assertNotNull(derivedProblem(item -> item.remove("name")));
        assertNotNull(derivedProblem(item -> item.remove("item_ids")));
        assertNotNull(derivedProblem(item -> item.add("item_ids", array())));
        assertNotNull(derivedProblem(item -> item.add("item_ids", array(1007, null))));
        assertNotNull(derivedProblem(item -> item.add("item_ids", array(1007, -5))));
        for (String field : new String[]{"clog_dependencies", "clog_dependencies_drop_free"})
        {
            assertNotNull(derivedProblem(item -> item.add(field, sets(array(1), array()))));
            assertNotNull(derivedProblem(item -> item.add(field, sets(array(1, 99999)))));
            assertNotNull(derivedProblem(item -> item.add(field, sets(array(1, null)))));
        }
        // Dependencies are primary collection log IDs, not derived items
        assertNotNull(derivedProblem(item -> item.add("clog_dependencies", sets(array(1008)))));
        assertNotNull(derivedProblem(item -> item.remove("clog_dependencies")));
        assertNotNull(derivedProblem(item -> item.add("clog_dependencies", sets())));
        assertNotNull(derivedProblem(item -> item.add("clog_dependencies", GSON.toJsonTree(new Integer[][]{null}))));
        assertEquals("derived item Item 1007", derivedProblem(item -> item.add("item_ids", array())));
    }

    @Test
    public void tooFewCollectionLogItems()
    {
        Consumer<JsonObject> dropTen = json ->
        {
            for (int i = 91; i <= 100; i++)
            {
                clog(json).remove("" + i);
            }
            removeDerived(json, 1091, 1100);
        };
        assertNull(problem(dropTen));
        assertEquals("too few collection log items", problem(dropTen.andThen(json ->
        {
            clog(json).remove("90");
            removeDerived(json, 1090, 1090);
            // Others don't make up for those we know
            addClogItem(clog(json), 500);
            addClogItem(clog(json), 501);
        })));
    }

    @Test
    public void tooFewDerivedItems()
    {
        Consumer<JsonObject> dropHalf = json -> removeDerived(json, 1051, 1100);
        assertNull(problem(dropHalf));
        assertEquals("too few derived items", problem(dropHalf.andThen(json -> removeDerived(json, 1050, 1050))));
    }

    @Test
    public void tooManyItems()
    {
        Integer[] ids = new Integer[200];
        for (int i = 0; i < ids.length; i++)
        {
            ids[i] = 5000 + i;
        }
        // There are 200 already. Item 1007 loses its own ID here, so 399 in all
        assertNull(derivedProblem(item -> item.add("item_ids", array(ids))));
        assertEquals("too many items", problem(json ->
        {
            derived(json).get(6).getAsJsonObject().add("item_ids", array(ids));
            derived(json).get(7).getAsJsonObject().add("item_ids", array(1008, 6000, 6001));
        }));
        assertEquals("too many items", problem(json ->
        {
            clog(json).getAsJsonObject("7").add("all_ids", array(ids));
            addClogItem(clog(json), 6000);
        }));
    }

    @Test
    public void onlyAHigherRevisionIsNewer()
    {
        assertTrue(DataCheck.isNewer(data(1), data(0)));
        assertTrue(DataCheck.isNewer(data(10), data(9)));
        assertFalse(DataCheck.isNewer(data(3), data(3)));
        assertFalse(DataCheck.isNewer(data(2), data(3)));
        assertFalse(DataCheck.isNewer(data(0), data(0)));
    }

    static RestrictionData data(int revision)
    {
        RestrictionData data = new RestrictionData();
        data.schemaVersion = RestrictionData.SCHEMA_VERSION;
        data.revision = revision;
        return data;
    }
}
