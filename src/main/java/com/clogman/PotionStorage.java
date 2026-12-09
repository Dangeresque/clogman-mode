package com.clogman;

import net.runelite.api.widgets.Widget;

/**
 * The bank's potion storage. Each stored potion is a row of five children of
 * Bankmain.POTIONSTORE_ITEMS: the row itself, which holds the Withdraw options but no item, then the
 * potion's sprite, its name, its dose count and its favourite button. Section headers sit between the
 * rows, so a row is found from the clicked child, never by counting in fives. The sprite's
 * "1 Dose" to "4 Dose" options only choose which dose is withdrawn, and the favourite button only
 * orders the list, so only the row's Withdraw options are ever blocked.
 */
final class PotionStorage
{
    private PotionStorage()
    {
    }

    /**
     * Item ID of the potion a click on this child is for: the child's own, else the sprite after it.
     * -1 if there is none, such as for a header or a click without a child.
     */
    static int itemId(Widget[] children, int index)
    {
        if (children == null || index < 0)
        {
            return -1;
        }
        for (int i = index; i <= index + 1 && i < children.length; i++)
        {
            if (children[i] != null && children[i].getItemId() > 0)
            {
                return children[i].getItemId();
            }
        }
        return -1;
    }
}
