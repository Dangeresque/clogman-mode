package com.clogman;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.function.IntPredicate;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetType;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class GrandExchangeResultsTest
{
    /**
     * A widget of a type with an item ID, recording what was set on it.
     */
    private static class FakeWidget
    {
        final int type;
        final int itemId;
        final Map<String, Object> set = new HashMap<>();
        final Widget widget;

        FakeWidget(int type, int itemId)
        {
            this.type = type;
            this.itemId = itemId;
            this.widget = (Widget) Proxy.newProxyInstance(Widget.class.getClassLoader(), new Class<?>[]{Widget.class},
                (proxy, method, args) ->
                {
                    switch (method.getName())
                    {
                        case "getType":
                            return this.type;
                        case "getItemId":
                            return this.itemId;
                        case "setOpacity":
                        case "setTextColor":
                        case "setHidden":
                            set.put(method.getName(), args[0]);
                            return proxy;
                        default:
                            throw new AssertionError("Unexpected call of " + method);
                    }
                });
        }
    }

    private static FakeWidget background()
    {
        return new FakeWidget(WidgetType.RECTANGLE, -1);
    }

    private static FakeWidget name()
    {
        return new FakeWidget(WidgetType.TEXT, -1);
    }

    private static FakeWidget sprite(int itemId)
    {
        return new FakeWidget(WidgetType.GRAPHIC, itemId);
    }

    private static Widget[] widgets(FakeWidget... fakes)
    {
        Widget[] widgets = new Widget[fakes.length];
        for (int i = 0; i < fakes.length; i++)
        {
            widgets[i] = fakes[i] != null ? fakes[i].widget : null;
        }
        return widgets;
    }

    @Test
    public void anyWidgetOfAGroupLeadsToItsStart()
    {
        assertEquals(0, GrandExchangeResults.groupStart(0));
        assertEquals(0, GrandExchangeResults.groupStart(2));
        assertEquals(3, GrandExchangeResults.groupStart(3));
        assertEquals(3, GrandExchangeResults.groupStart(5));
        assertEquals(6, GrandExchangeResults.groupStart(7));
    }

    @Test
    public void negativeIndexHasNoGroup()
    {
        assertEquals(-1, GrandExchangeResults.groupStart(-1));
        assertEquals(-1, GrandExchangeResults.groupStart(-2));
        assertEquals(-1, GrandExchangeResults.groupStart(-3));
        // A click with param0 == -1 must not resolve to the first row
        Widget[] children = widgets(background(), name(), sprite(10));
        assertEquals(-1, GrandExchangeResults.itemId(children, GrandExchangeResults.groupStart(-1)));
    }

    @Test
    public void groupsWithoutAnItemAreNeverCheckedOrGreyedOut()
    {
        FakeWidget emptyName = name();
        FakeWidget lockedName = name();
        Widget[] children = widgets(background(), emptyName, null, background(), lockedName, sprite(10));
        java.util.List<Integer> checked = new java.util.ArrayList<>();

        GrandExchangeResults.greyOutLocked(children, id ->
        {
            checked.add(id);
            return true;
        });

        assertEquals(java.util.Collections.singletonList(10), checked);
        assertEquals(0, emptyName.set.size());
        assertEquals(GrandExchangeResults.LOCKED_TEXT_COLOR, lockedName.set.get("setTextColor"));
    }

    @Test
    public void itemIdIsFoundWhereverTheSpriteIs()
    {
        Widget[] children = widgets(background(), name(), sprite(10), background(), sprite(20), name());
        assertEquals(10, GrandExchangeResults.itemId(children, 0));
        assertEquals(20, GrandExchangeResults.itemId(children, 3));
    }

    @Test
    public void groupWithoutAnItemHasNoItemId()
    {
        Widget[] children = widgets(background(), name(), null, background(), name());
        assertEquals(-1, GrandExchangeResults.itemId(children, 0));
        // Incomplete trailing group
        assertEquals(-1, GrandExchangeResults.itemId(children, 3));
        assertEquals(-1, GrandExchangeResults.itemId(null, 0));
        assertEquals(-1, GrandExchangeResults.itemId(children, -3));
    }

    @Test
    public void lockedRowsAreGreyedOutNotHidden()
    {
        FakeWidget lockedBackground = background();
        FakeWidget lockedName = name();
        FakeWidget lockedSprite = sprite(10);
        FakeWidget openBackground = background();
        FakeWidget openName = name();
        FakeWidget openSprite = sprite(20);
        Widget[] children = widgets(lockedBackground, lockedName, lockedSprite, openBackground, openSprite, openName);

        GrandExchangeResults.greyOutLocked(children, id -> id == 10);

        assertEquals(GrandExchangeResults.LOCKED_TEXT_COLOR, lockedName.set.get("setTextColor"));
        assertEquals(GrandExchangeResults.LOCKED_SPRITE_OPACITY, lockedSprite.set.get("setOpacity"));
        assertEquals(0, lockedBackground.set.size());
        assertNull(lockedName.set.get("setHidden"));
        assertNull(lockedSprite.set.get("setHidden"));
        assertEquals(0, openBackground.set.size());
        assertEquals(0, openName.set.size());
        assertEquals(0, openSprite.set.size());
    }

    @Test
    public void spriteInTheMiddleIsGreyedOutToo()
    {
        FakeWidget lockedName = name();
        FakeWidget lockedSprite = sprite(30);
        GrandExchangeResults.greyOutLocked(widgets(background(), lockedSprite, lockedName), id -> id == 30);
        assertEquals(GrandExchangeResults.LOCKED_TEXT_COLOR, lockedName.set.get("setTextColor"));
        assertEquals(GrandExchangeResults.LOCKED_SPRITE_OPACITY, lockedSprite.set.get("setOpacity"));
    }

    @Test
    public void incompleteOrMissingResultsAreLeftAlone()
    {
        FakeWidget trailingName = name();
        GrandExchangeResults.greyOutLocked(widgets(background(), name(), sprite(10), background(), trailingName),
            id -> true);
        assertEquals(0, trailingName.set.size());
        GrandExchangeResults.greyOutLocked(null, id -> true);
        GrandExchangeResults.greyOutLocked(widgets(null, null, null), id -> true);
    }

    @Test
    public void clickedChildResolvesToItsGroupsItem()
    {
        Widget[] children = widgets(background(), name(), sprite(10), background(), name(), sprite(20));
        for (int clicked = 0; clicked < children.length; clicked++)
        {
            int expected = clicked < 3 ? 10 : 20;
            assertEquals(expected, GrandExchangeResults.itemId(children, GrandExchangeResults.groupStart(clicked)));
        }
    }

    private static final int SELL = 1;
    private static final IntPredicate LOCKED_10 = id -> id == 10;
    private static final IntPredicate MUST_NOT_BE_CALLED = id ->
    {
        throw new AssertionError("Checked item " + id);
    };

    @Test
    public void onlyTheConfirmButtonConfirmsAnOffer()
    {
        assertTrue(GrandExchangeResults.isOfferConfirm(InterfaceID.GeOffers.SETUP_CONFIRM));
        assertFalse(GrandExchangeResults.isOfferConfirm(InterfaceID.GeOffers.DETAILS_MODIFY));
        assertFalse(GrandExchangeResults.isOfferConfirm(-1));
    }

    @Test
    public void buyOfferForALockedItemIsBlocked()
    {
        assertTrue(GrandExchangeResults.blocksBuyOffer(GrandExchangeResults.OFFER_TYPE_BUY, 10, LOCKED_10));
    }

    @Test
    public void sellOfferIsNeverBlockedOrChecked()
    {
        assertFalse(GrandExchangeResults.blocksBuyOffer(SELL, 10, MUST_NOT_BE_CALLED));
    }

    @Test
    public void buyOfferForAnUnlockedItemIsAllowed()
    {
        assertFalse(GrandExchangeResults.blocksBuyOffer(GrandExchangeResults.OFFER_TYPE_BUY, 20, LOCKED_10));
    }

    @Test
    public void buyOfferWithoutAnItemIsNeverChecked()
    {
        assertFalse(GrandExchangeResults.blocksBuyOffer(GrandExchangeResults.OFFER_TYPE_BUY, 0, MUST_NOT_BE_CALLED));
        assertFalse(GrandExchangeResults.blocksBuyOffer(GrandExchangeResults.OFFER_TYPE_BUY, -1, MUST_NOT_BE_CALLED));
    }
}
