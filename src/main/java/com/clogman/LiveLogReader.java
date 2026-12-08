package com.clogman;

import com.clogman.ClogIndex.LogSlot;
import java.util.ArrayList;
import java.util.List;
import net.runelite.api.Client;
import net.runelite.api.EnumComposition;
import net.runelite.api.StructComposition;

/**
 * Reads which items the collection log has from the game itself, so that items it has gained are
 * known about before the bundled data is updated.
 */
class LiveLogReader
{
    // The log's tabs (Bosses, Raids, ...), each a struct with an enum of its pages, each in turn a
    // struct with a name and an enum of its items
    private static final int ENUM_TABS = 2102;
    private static final int PARAM_TAB_PAGES = 683;
    private static final int PARAM_PAGE_NAME = 689;
    private static final int PARAM_PAGE_ITEMS = 690;

    // Items that the log shows as another item
    private static final int ENUM_REPLACEMENTS = 3721;

    private LiveLogReader()
    {
    }

    /**
     * Every slot of the log, in order. An item that is on several pages comes up once for each.
     * Must be called on the client thread.
     */
    static List<LogSlot> read(Client client)
    {
        EnumComposition replacements = client.getEnum(ENUM_REPLACEMENTS);
        List<LogSlot> slots = new ArrayList<>();
        for (int tabId : client.getEnum(ENUM_TABS).getIntVals())
        {
            StructComposition tab = client.getStructComposition(tabId);
            for (int pageId : client.getEnum(tab.getIntValue(PARAM_TAB_PAGES)).getIntVals())
            {
                StructComposition page = client.getStructComposition(pageId);
                String pageName = page.getStringValue(PARAM_PAGE_NAME);
                for (int listedId : client.getEnum(page.getIntValue(PARAM_PAGE_ITEMS)).getIntVals())
                {
                    int replacement = replacements.getIntValue(listedId);
                    int itemId = replacement > 0 ? replacement : listedId;
                    slots.add(new LogSlot(itemId, client.getItemDefinition(itemId).getMembersName(), pageName));
                }
            }
        }
        return slots;
    }
}
