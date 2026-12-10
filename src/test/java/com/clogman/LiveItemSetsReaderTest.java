package com.clogman;

import com.clogman.ClogIndex.ItemSet;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import net.runelite.api.Client;
import net.runelite.api.EnumComposition;
import net.runelite.api.ItemComposition;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class LiveItemSetsReaderTest
{
    // What a fake answers to a call it doesn't expect
    private static final Object UNEXPECTED = new Object();

    @SuppressWarnings("unchecked")
    private static <T> T fake(Class<T> type, java.util.function.BiFunction<String, Object[], Object> answer)
    {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) ->
        {
            Object result = answer.apply(method.getName(), args);
            if (result == UNEXPECTED)
            {
                throw new AssertionError("Unexpected call of " + method);
            }
            return result;
        });
    }

    private static EnumComposition enumOf(int[] keys, int[] values)
    {
        return fake(EnumComposition.class, (m, a) -> m.equals("getKeys") ? keys : m.equals("getIntVals") ? values : UNEXPECTED);
    }

    // Set 500 has no name
    private static Client client(Map<Integer, EnumComposition> enums)
    {
        return fake(Client.class, (method, args) ->
        {
            int id = (Integer) args[0];
            switch (method)
            {
                case "getEnum":
                    return enums.get(id);
                case "getItemDefinition":
                    return fake(ItemComposition.class, (m, a) -> !m.equals("getMembersName") ? UNEXPECTED
                        : id == 500 ? null : "Set " + id);
                default:
                    return UNEXPECTED;
            }
        });
    }

    private static String read(Map<Integer, EnumComposition> enums)
    {
        List<ItemSet> sets = LiveItemSetsReader.read(client(enums));
        return sets.stream().map(set -> set.itemId + ":" + set.name + ":" + set.pieceIds).collect(Collectors.joining(" "));
    }

    @Test
    public void readsEverySetWithItsPieces()
    {
        Map<Integer, EnumComposition> enums = new HashMap<>();
        enums.put(1034, enumOf(new int[]{31163, 21049, 600, 700}, new int[]{1443, 1670, 1700, 1800}));
        // Key -1 is the set itself
        enums.put(1443, enumOf(new int[]{-1, 0, 1, 2}, new int[]{31163, 25413, 25404, 25416}));
        enums.put(1670, enumOf(new int[]{-1, 0, 1, 2}, new int[]{21049, 21018, 21021, 21024}));
        // A set without pieces, and one whose enum is missing, are left out
        enums.put(1700, enumOf(new int[]{-1}, new int[]{600}));

        assertEquals("31163:Set 31163:[25413, 25404, 25416] 21049:Set 21049:[21018, 21021, 21024]", read(enums));
    }

    @Test
    public void noSetEnumMeansNoSets()
    {
        assertTrue(LiveItemSetsReader.read(client(new HashMap<>())).isEmpty());
    }

    @Test
    public void emptySetEnumMeansNoSets()
    {
        // An enum without entries has neither keys nor values
        Map<Integer, EnumComposition> enums = new HashMap<>();
        enums.put(1034, enumOf(null, null));
        assertEquals("", read(enums));
        enums.put(1034, enumOf(new int[]{31163}, null));
        assertEquals("", read(enums));
    }

    @Test
    public void oddSetIsLeftOutAndTheOthersKept()
    {
        Map<Integer, EnumComposition> enums = new HashMap<>();
        // 0 is no item, and the last key has no value
        enums.put(1034, enumOf(new int[]{100, 200, 300, 0, 400, 500, 900}, new int[]{10, 20, 30, 40, 50, 60}));
        enums.put(10, enumOf(new int[]{-1, 0}, new int[]{100, 1}));
        enums.put(20, enumOf(null, null));
        enums.put(30, enumOf(new int[]{-1, 0}, null));
        enums.put(40, enumOf(new int[]{-1, 0}, new int[]{0, 4}));
        // The last key has no value, and a piece of 0 is no item
        enums.put(50, enumOf(new int[]{-1, 0, 1, 2}, new int[]{400, 0, 5}));
        enums.put(60, enumOf(new int[]{-1, 0}, new int[]{500, 6}));

        assertEquals("100:Set 100:[1] 400:Set 400:[5] 500:Item set 500:[6]", read(enums));
    }
}
