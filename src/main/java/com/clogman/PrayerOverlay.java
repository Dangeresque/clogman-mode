package com.clogman;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Stroke;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.Point;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.tooltip.Tooltip;
import net.runelite.client.ui.overlay.tooltip.TooltipManager;

/**
 * Marks restricted prayers in the prayer book and the quick-prayer setup. It only draws over them,
 * so nothing is resized, moved or hidden.
 */
class PrayerOverlay extends Overlay
{
    private static final Color LOCK_COLOR = new Color(220, 40, 40);
    private static final Color WARN_COLOR = new Color(255, 176, 0);
    private static final Stroke LOCK_STROKE = new BasicStroke(1.5f);
    private static final Stroke WARN_STROKE = new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER,
        10f, new float[]{3f, 2f}, 0f);
    private static final String ZEAL_TOOLTIP =
        "Zeal is allowed (replaces Piety), but Horn of Bran is not in your collection log.";

    private final Client client;
    private final ClogmanPlugin plugin;
    private final ClogmanConfig config;
    private final TooltipManager tooltipManager;

    @Inject
    PrayerOverlay(Client client, ClogmanPlugin plugin, ClogmanConfig config, TooltipManager tooltipManager)
    {
        this.client = client;
        this.plugin = plugin;
        this.config = config;
        this.tooltipManager = tooltipManager;
        setPosition(OverlayPosition.DYNAMIC);
        setLayer(OverlayLayer.MANUAL);
        drawAfterInterface(InterfaceID.PRAYERBOOK);
        drawAfterInterface(InterfaceID.QUICKPRAYER);
    }

    @Override
    public Dimension render(Graphics2D graphics)
    {
        if (!config.restrictPrayers() || !plugin.isStandardWorld())
        {
            return null;
        }
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        for (int id = InterfaceID.Prayerbook.PRAYER1; id <= InterfaceID.Prayerbook.PRAYER30; id++)
        {
            mark(graphics, client.getWidget(id));
        }
        Widget quickPrayers = client.getWidget(InterfaceID.Quickprayer.BUTTONS);
        Widget[] buttons = quickPrayers != null && !quickPrayers.isHidden() ? quickPrayers.getDynamicChildren() : null;
        if (buttons != null)
        {
            for (Widget button : buttons)
            {
                mark(graphics, button);
            }
        }
        return null;
    }

    private void mark(Graphics2D graphics, Widget widget)
    {
        if (widget == null || widget.isHidden())
        {
            return;
        }
        PrayerRestriction prayer = PrayerRestriction.byName(widget.getName());
        if (prayer == null || !plugin.isPrayerRestricted(prayer))
        {
            return;
        }
        Rectangle bounds = widget.getBounds();
        if (bounds == null || bounds.width <= 0 || bounds.height <= 0)
        {
            return;
        }
        if (prayer.isHardBlocked())
        {
            graphics.setColor(new Color(0, 0, 0, 255 - config.inventoryOpacity()));
            graphics.fill(bounds);
            drawLock(graphics, bounds.x + bounds.width - 9, bounds.y + 1);
        }
        else
        {
            drawWarning(graphics, bounds);
            Point mouse = client.getMouseCanvasPosition();
            if (mouse != null && bounds.contains(mouse.getX(), mouse.getY()))
            {
                tooltipManager.add(new Tooltip(ZEAL_TOOLTIP));
            }
        }
    }

    // An 8 by 9 padlock with its top left corner here
    private static void drawLock(Graphics2D graphics, int x, int y)
    {
        Stroke stroke = graphics.getStroke();
        graphics.setColor(LOCK_COLOR);
        graphics.setStroke(LOCK_STROKE);
        graphics.drawArc(x + 1, y, 6, 7, 0, 180);
        graphics.setStroke(stroke);
        graphics.fillRect(x, y + 4, 8, 5);
    }

    // A dashed border and a "!" badge in the top right corner, with no fill
    private static void drawWarning(Graphics2D graphics, Rectangle bounds)
    {
        Stroke stroke = graphics.getStroke();
        graphics.setColor(WARN_COLOR);
        graphics.setStroke(WARN_STROKE);
        graphics.drawRect(bounds.x, bounds.y, bounds.width - 1, bounds.height - 1);
        graphics.setStroke(stroke);
        int x = bounds.x + bounds.width - 9;
        int y = bounds.y + 1;
        graphics.fillOval(x, y, 8, 8);
        graphics.setColor(Color.BLACK);
        graphics.fillRect(x + 3, y + 1, 2, 4);
        graphics.fillRect(x + 3, y + 6, 2, 1);
    }
}
