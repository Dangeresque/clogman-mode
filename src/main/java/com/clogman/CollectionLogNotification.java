package com.clogman;

import java.util.regex.Pattern;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.util.Text;

/**
 * Reads the game's two notices of a new collection log item: the chat message and the popup. The
 * game sends either, both or neither, as set by {@link VarbitID#OPTION_COLLECTION_NEW_ITEM}: bit 0
 * is the "Collection log - New addition notification" setting (chat) and bit 1 the "Collection log
 * - New addition popup" setting.
 */
final class CollectionLogNotification
{
    private static final String CHAT_PREFIX = "New item added to your collection log:";
    private static final String POPUP_TITLE = "Collection log";
    private static final String POPUP_PREFIX = "New item:";
    private static final Pattern LINE_BREAK = Pattern.compile("(?i)<br\\s*/?>");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private CollectionLogNotification()
    {
    }

    /**
     * The item named by a "New item added to your collection log: X" game message, or null if the
     * message is not one.
     */
    static String parseChatItemName(String message)
    {
        if (message == null)
        {
            return null;
        }
        String text = plainText(message);
        int start = text.indexOf(CHAT_PREFIX);
        return start < 0 ? null : nonEmpty(text.substring(start + CHAT_PREFIX.length()));
    }

    /**
     * The item named by the game's "Collection log" popup, whose body reads "New item:" then the
     * item on the next line, or null if the popup is another kind (a level-up, a combat task...).
     */
    static String parsePopupItemName(String title, String mainText)
    {
        if (title == null || mainText == null || !POPUP_TITLE.equalsIgnoreCase(plainText(title)))
        {
            return null;
        }
        String text = plainText(mainText);
        if (!text.regionMatches(true, 0, POPUP_PREFIX, 0, POPUP_PREFIX.length()))
        {
            return null;
        }
        return nonEmpty(text.substring(POPUP_PREFIX.length()));
    }

    /**
     * Whether the game tells the player about a new collection log item neither in chat nor in a
     * popup, given the value of {@link VarbitID#OPTION_COLLECTION_NEW_ITEM}.
     */
    static boolean isNotificationsDisabled(int optionValue)
    {
        return optionValue == 0;
    }

    private static String plainText(String text)
    {
        String spaced = LINE_BREAK.matcher(text).replaceAll(" ");
        return WHITESPACE.matcher(Text.removeTags(spaced)).replaceAll(" ").trim();
    }

    private static String nonEmpty(String text)
    {
        String trimmed = text.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
