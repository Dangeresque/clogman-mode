package com.clogman;

import net.runelite.api.Client;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetItem;
import net.runelite.client.ui.overlay.WidgetItemOverlay;

import javax.inject.Inject;
import java.awt.*;

/**
 * Overlay that dims locked items in the inventory, the bank, the bank's potion storage and worn
 * equipment
 */
public class ClogmanOverlay extends WidgetItemOverlay
{
    private final Client client;
    private final ClogmanPlugin plugin;
    private final ClogmanConfig config;

    @Inject
    public ClogmanOverlay(Client client, ClogmanPlugin plugin, ClogmanConfig config)
    {
        this.client = client;
        this.plugin = plugin;
        this.config = config;

        showOnInventory();
        showOnBank();
        // Each stored potion's sprite is an item widget, so it is drawn like a bank item
        drawAfterLayer(net.runelite.api.gameval.InterfaceID.Bankmain.POTIONSTORE_ITEMS);
        showOnEquipment();
        // The bank's worn items view draws each item inside its slot's own layer
        for (int slot : WornItems.bankSlotComponents())
        {
            drawAfterLayer(slot);
        }
    }

    @Override
    public void renderItemOverlay(Graphics2D graphics, int itemId, WidgetItem widgetItem)
    {
        // Non-standard worlds (PvP Arena, Deadman, etc.) hand out temporary or
        // separate loadouts unrelated to the account's real unlocks - never dim there
        // isLockedInGame counts a noted or placeholder item as the item itself
        if (plugin.isStandardWorld() && plugin.isLockedInGame(itemId))
        {
            Rectangle bounds = widgetItem.getCanvasBounds();
            if (bounds == null)
            {
                return;
            }

            // Determine opacity based on where item is displayed
            int opacity;
            Widget widget = widgetItem.getWidget();
            if (widget != null && isInBank(widget))
            {
                opacity = config.bankOpacity();
            }
            else
            {
                opacity = config.inventoryOpacity();
            }

            // Draw a semi-transparent overlay to dim the item
            Color dimColor = new Color(0, 0, 0, 255 - opacity);
            graphics.setColor(dimColor);
            graphics.fill(bounds);
        }
    }

    private boolean isInBank(Widget widget)
    {
        // Bank item container is group 12 (WidgetID.BANK_GROUP_ID)
        int groupId = widget.getParentId() >> 16;
        return groupId == 12;
    }
}
