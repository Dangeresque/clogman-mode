package com.clogman;

import java.util.function.IntPredicate;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetType;

/**
 * The Grand Exchange search results, which come in groups of three widgets per item: a background,
 * the item's name and its sprite. Which of the last two is which is worked out rather than assumed.
 * Also decides when confirming a buy offer is blocked, which no route to an offer can skip.
 */
final class GrandExchangeResults
{
    static final int GROUP_SIZE = 3;
    // Grey for the name of a locked item
    static final int LOCKED_TEXT_COLOR = 0x808080;
    // 0 is opaque, 255 invisible
    static final int LOCKED_SPRITE_OPACITY = 150;
    // Value of VarbitID.GE_NEWOFFER_TYPE for a buy offer (1 is a sell offer)
    static final int OFFER_TYPE_BUY = 0;

    private GrandExchangeResults()
    {
    }

    /**
     * Index of the first widget of the group the widget at this index belongs to, or -1 for a
     * negative index (such as a click without a child widget).
     */
    static int groupStart(int index)
    {
        return index < 0 ? -1 : index - index % GROUP_SIZE;
    }

    /**
     * Item ID of the group starting at this index, or -1 if there is none.
     */
    static int itemId(Widget[] children, int start)
    {
        if (children == null || start < 0 || start + GROUP_SIZE > children.length)
        {
            return -1;
        }
        for (int i = start; i < start + GROUP_SIZE; i++)
        {
            if (children[i] != null && children[i].getItemId() > 0)
            {
                return children[i].getItemId();
            }
        }
        return -1;
    }

    /**
     * Whether a click on this component confirms an offer. "Buy again" from the history and
     * modifying an offer skip the search results, but every offer is confirmed here.
     */
    static boolean isOfferConfirm(int componentId)
    {
        return componentId == InterfaceID.GeOffers.SETUP_CONFIRM;
    }

    /**
     * Whether confirming this offer is blocked: a buy offer for a locked item. Sell offers are never
     * blocked.
     */
    static boolean blocksBuyOffer(int offerType, int itemId, IntPredicate isLocked)
    {
        return offerType == OFFER_TYPE_BUY && itemId > 0 && isLocked.test(itemId);
    }

    /**
     * Greys out the groups of locked items, leaving them in place so the results stay in order.
     */
    static void greyOutLocked(Widget[] children, IntPredicate isLocked)
    {
        if (children == null)
        {
            return;
        }
        for (int start = 0; start + GROUP_SIZE <= children.length; start += GROUP_SIZE)
        {
            int itemId = itemId(children, start);
            if (itemId > 0 && isLocked.test(itemId))
            {
                greyOut(children, start);
            }
        }
    }

    private static void greyOut(Widget[] children, int start)
    {
        for (int i = start; i < start + GROUP_SIZE; i++)
        {
            Widget widget = children[i];
            if (widget == null)
            {
                continue;
            }
            if (widget.getItemId() > 0)
            {
                widget.setOpacity(LOCKED_SPRITE_OPACITY);
            }
            else if (widget.getType() == WidgetType.TEXT)
            {
                widget.setTextColor(LOCKED_TEXT_COLOR);
            }
        }
    }
}
