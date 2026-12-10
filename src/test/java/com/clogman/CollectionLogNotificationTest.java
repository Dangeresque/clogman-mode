package com.clogman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class CollectionLogNotificationTest
{
    @Test
    public void chatMessageNamesTheItem()
    {
        assertEquals("Granite dust", CollectionLogNotification.parseChatItemName(
            "New item added to your collection log: <col=ef1020>Granite dust</col>"));
        assertEquals("Granite dust", CollectionLogNotification.parseChatItemName(
            "New item added to your collection log: Granite dust"));
    }

    @Test
    public void chatItemNameKeepsItsOwnColons()
    {
        assertEquals("Book of the dead: chapter 1", CollectionLogNotification.parseChatItemName(
            "New item added to your collection log: <col=ef1020>Book of the dead: chapter 1</col>"));
    }

    @Test
    public void otherChatMessagesNameNothing()
    {
        assertNull(CollectionLogNotification.parseChatItemName("Your Granite dust count is: 12."));
        assertNull(CollectionLogNotification.parseChatItemName("New item added to your collection log:"));
        assertNull(CollectionLogNotification.parseChatItemName("New item added to your collection log: <col=ef1020></col>"));
        assertNull(CollectionLogNotification.parseChatItemName(""));
        assertNull(CollectionLogNotification.parseChatItemName(null));
    }

    @Test
    public void popupNamesTheItemOnItsSecondLine()
    {
        assertEquals("Granite dust", CollectionLogNotification.parsePopupItemName(
            "Collection log", "New item:<br><col=ffffff>Granite dust</col>"));
        assertEquals("Granite dust", CollectionLogNotification.parsePopupItemName(
            "<col=ff981f>collection LOG</col>", "new ITEM:<BR>  Granite   dust  "));
        assertEquals("Book of the dead: chapter 1", CollectionLogNotification.parsePopupItemName(
            "Collection log", "New item:<br>Book of the dead: chapter 1"));
        assertEquals("Granite dust", CollectionLogNotification.parsePopupItemName(
            "Collection log", "New item:<br>Granite<br/>dust"));
    }

    @Test
    public void otherPopupsNameNothing()
    {
        assertNull(CollectionLogNotification.parsePopupItemName(
            "Combat Task Completed!", "Task Completed: <col=ffffff>Noxious Foe</col>"));
        assertNull(CollectionLogNotification.parsePopupItemName(
            "Level up!", "Congratulations, you've just advanced a Mining level."));
        assertNull(CollectionLogNotification.parsePopupItemName("Collection log", "Collection log completed!"));
        assertNull(CollectionLogNotification.parsePopupItemName("Collection log", "New item:<br><col=ffffff></col>"));
    }

    @Test
    public void popupWithoutTextNamesNothing()
    {
        assertNull(CollectionLogNotification.parsePopupItemName(null, "New item:<br>Granite dust"));
        assertNull(CollectionLogNotification.parsePopupItemName("Collection log", null));
        assertNull(CollectionLogNotification.parsePopupItemName("", ""));
        assertNull(CollectionLogNotification.parsePopupItemName("Collection log", ""));
    }

    @Test
    public void notificationsAreOffOnlyWhenNeitherChatNorPopupIsOn()
    {
        assertTrue(CollectionLogNotification.isNotificationsDisabled(0));
        assertFalse(CollectionLogNotification.isNotificationsDisabled(1)); // chat
        assertFalse(CollectionLogNotification.isNotificationsDisabled(2)); // popup
        assertFalse(CollectionLogNotification.isNotificationsDisabled(3)); // both
    }
}
