package com.clogman;

import com.clogman.ClogIndex.ItemSet;
import java.util.ArrayList;
import java.util.List;
import net.runelite.api.Client;
import net.runelite.api.EnumComposition;
import net.runelite.api.ItemComposition;

/**
 * Reads the Grand Exchange item sets from the game itself. The wiki has no recipe for packing a
 * set, so the data doesn't know them.
 */
class LiveItemSetsReader
{
    // Set item -> an enum of its pieces, the one the Item Sets interfaces use. In that enum key -1
    // is the set item itself and keys 0 and up are its pieces.
    private static final int ENUM_SETS = 1034;

    private LiveItemSetsReader()
    {
    }

    /**
     * Every item set with its pieces, leaving out any the game lists oddly. Must be called on the
     * client thread.
     */
    static List<ItemSet> read(Client client)
    {
        List<ItemSet> sets = new ArrayList<>();
        EnumComposition setEnum = client.getEnum(ENUM_SETS);
        // An enum without entries has neither keys nor values
        int[] setIds = setEnum != null ? setEnum.getKeys() : null;
        int[] pieceEnumIds = setEnum != null ? setEnum.getIntVals() : null;
        if (setIds == null || pieceEnumIds == null)
        {
            return sets;
        }

        for (int i = 0; i < Math.min(setIds.length, pieceEnumIds.length); i++)
        {
            List<Integer> pieceIds = pieceIds(client.getEnum(pieceEnumIds[i]));
            if (setIds[i] > 0 && !pieceIds.isEmpty())
            {
                sets.add(new ItemSet(setIds[i], name(client, setIds[i]), pieceIds));
            }
        }
        return sets;
    }

    private static List<Integer> pieceIds(EnumComposition pieceEnum)
    {
        List<Integer> pieceIds = new ArrayList<>();
        int[] keys = pieceEnum != null ? pieceEnum.getKeys() : null;
        int[] values = pieceEnum != null ? pieceEnum.getIntVals() : null;
        if (keys == null || values == null)
        {
            return pieceIds;
        }
        for (int j = 0; j < Math.min(keys.length, values.length); j++)
        {
            if (keys[j] >= 0 && values[j] > 0)
            {
                pieceIds.add(values[j]);
            }
        }
        return pieceIds;
    }

    private static String name(Client client, int itemId)
    {
        ItemComposition item = client.getItemDefinition(itemId);
        String name = item != null ? item.getMembersName() : null;
        return name != null ? name : "Item set " + itemId;
    }
}
