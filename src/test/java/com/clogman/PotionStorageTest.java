package com.clogman;

import java.lang.reflect.Proxy;
import net.runelite.api.widgets.Widget;
import static org.junit.Assert.assertEquals;
import org.junit.Test;

public class PotionStorageTest
{
    private static final int ANTI_VENOM_PLUS = 12913;
    private static final int SUPER_COMBAT = 12695;

    private static Widget widget(int itemId)
    {
        return (Widget) Proxy.newProxyInstance(Widget.class.getClassLoader(), new Class<?>[]{Widget.class},
            (proxy, method, args) ->
            {
                if (method.getName().equals("getItemId"))
                {
                    return itemId;
                }
                throw new AssertionError("Unexpected call of " + method);
            });
    }

    // A header, then two potion rows: row, sprite, name, doses, favourite button
    private static final Widget[] CHILDREN = {
        widget(-1), widget(-1),
        widget(-1), widget(ANTI_VENOM_PLUS), widget(-1), widget(-1), widget(-1),
        widget(-1), widget(SUPER_COMBAT), widget(-1), widget(-1), widget(-1),
    };

    @Test
    public void aRowIsForThePotionInTheSpriteAfterIt()
    {
        assertEquals(ANTI_VENOM_PLUS, PotionStorage.itemId(CHILDREN, 2));
        assertEquals(SUPER_COMBAT, PotionStorage.itemId(CHILDREN, 7));
    }

    @Test
    public void theSpriteIsForItsOwnPotion()
    {
        assertEquals(ANTI_VENOM_PLUS, PotionStorage.itemId(CHILDREN, 3));
        assertEquals(SUPER_COMBAT, PotionStorage.itemId(CHILDREN, 8));
    }

    @Test
    public void rowsAreNotFoundByCountingInFives()
    {
        // The header shifts the rows, so a fixed group of five would mix two potions up
        assertEquals(-1, PotionStorage.itemId(CHILDREN, 0));
        assertEquals(-1, PotionStorage.itemId(CHILDREN, 4));
        assertEquals(-1, PotionStorage.itemId(CHILDREN, 10));
    }

    @Test
    public void missingChildrenAreNoPotion()
    {
        assertEquals(-1, PotionStorage.itemId(null, 2));
        assertEquals(-1, PotionStorage.itemId(CHILDREN, -1));
        assertEquals(-1, PotionStorage.itemId(CHILDREN, CHILDREN.length));
        assertEquals(-1, PotionStorage.itemId(CHILDREN, CHILDREN.length - 1));
        assertEquals(-1, PotionStorage.itemId(new Widget[]{null, null}, 0));
    }
}
