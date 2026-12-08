package com.clogman;

import com.clogman.ClogIndex.LogSlot;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import net.runelite.api.Client;
import net.runelite.api.EnumComposition;
import net.runelite.api.ItemComposition;
import net.runelite.api.StructComposition;
import static org.junit.Assert.assertEquals;
import org.junit.Test;

public class LiveLogReaderTest
{
    @SuppressWarnings("unchecked")
    private static <T> T fake(Class<T> type, java.util.function.BiFunction<String, Object[], Object> answer)
    {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) ->
        {
            Object result = answer.apply(method.getName(), args);
            if (result == null)
            {
                throw new AssertionError("Unexpected call of " + method);
            }
            return result;
        });
    }

    @Test
    public void readsEverySlotOfEveryPage()
    {
        Map<Integer, int[]> enums = new HashMap<>();
        enums.put(2102, new int[]{500, 501});
        enums.put(10, new int[]{600});
        enums.put(11, new int[]{601});
        enums.put(20, new int[]{1, 2});
        enums.put(21, new int[]{2, 3});
        Map<Integer, Object> params = new HashMap<>();
        params.put(500 * 1000 + 683, 10);
        params.put(501 * 1000 + 683, 11);
        params.put(600 * 1000 + 690, 20);
        params.put(600 * 1000 + 689, "Boss");
        params.put(601 * 1000 + 690, 21);
        params.put(601 * 1000 + 689, "Raid");

        Client client = fake(Client.class, (method, args) ->
        {
            int id = (Integer) args[0];
            switch (method)
            {
                case "getEnum":
                    return fake(EnumComposition.class, (m, a) -> m.equals("getIntVals")
                        ? enums.get(id)
                        // Item 1 is shown as item 9, the others as themselves
                        : (Object) (id == 3721 && (Integer) a[0] == 1 ? 9 : -1));
                case "getStructComposition":
                    return fake(StructComposition.class, (m, a) -> params.get(id * 1000 + (Integer) a[0]));
                case "getItemDefinition":
                    return fake(ItemComposition.class, (m, a) -> m.equals("getMembersName") ? "Item " + id : null);
                default:
                    return null;
            }
        });

        List<LogSlot> slots = LiveLogReader.read(client);
        assertEquals("9:Item 9:Boss 2:Item 2:Boss 2:Item 2:Raid 3:Item 3:Raid", slots.stream()
            .map(slot -> slot.itemId + ":" + slot.name + ":" + slot.page).collect(Collectors.joining(" ")));
    }
}
