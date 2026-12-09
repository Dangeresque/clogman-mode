package com.clogman;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Stroke;
import java.util.Set;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.DecorativeObject;
import net.runelite.api.GameObject;
import net.runelite.api.Point;
import net.runelite.api.TileObject;
import net.runelite.api.WorldView;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.outline.ModelOutlineRenderer;

/**
 * Greys out locked objects in the 3D world: a translucent fill over the object, a padlock on it
 * and, while hovered, a red outline. It only draws over the scene, so no model is changed, and it
 * works the same with the GPU and 117 HD plugins. Every position comes from the object's own
 * methods, which project through the object's WorldView.
 */
class WorldObjectOverlay extends Overlay
{
    private static final Color FILL_COLOR = new Color(40, 40, 40, 80);
    private static final Color BORDER_COLOR = new Color(170, 50, 50, 160);
    private static final Color LOCK_COLOR = new Color(220, 40, 40);
    private static final Stroke BORDER_STROKE = new BasicStroke(1f);
    private static final Stroke SHACKLE_STROKE = new BasicStroke(2f);

    private final Client client;
    private final ClogmanPlugin plugin;
    private final ClogmanConfig config;
    private final ModelOutlineRenderer outlineRenderer;

    @Inject
    WorldObjectOverlay(Client client, ClogmanPlugin plugin, ClogmanConfig config, ModelOutlineRenderer outlineRenderer)
    {
        this.client = client;
        this.plugin = plugin;
        this.config = config;
        this.outlineRenderer = outlineRenderer;
        setPosition(OverlayPosition.DYNAMIC);
        setLayer(OverlayLayer.ABOVE_SCENE);
    }

    @Override
    public Dimension render(Graphics2D graphics)
    {
        if (!config.restrictPohFixtures() || !plugin.isStandardWorld())
        {
            return null;
        }
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        Point mouse = client.getMouseCanvasPosition();
        for (Set<TileObject> inView : plugin.getTrackedObjects())
        {
            for (TileObject object : inView)
            {
                render(graphics, object, mouse);
            }
        }
        return null;
    }

    private void render(Graphics2D graphics, TileObject object, Point mouse)
    {
        WorldView worldView = object.getWorldView();
        if (worldView == null || object.getPlane() != worldView.getPlane() || plugin.lockedPohFixture(object) == null)
        {
            return;
        }
        // The hull follows the model; the clickbox is boxier but is what the mouse hits
        Shape clickbox = object.getClickbox();
        Shape hull = convexHull(object);
        Shape area = hull != null ? hull : clickbox;
        if (area == null)
        {
            return;
        }
        graphics.setColor(FILL_COLOR);
        graphics.fill(area);
        Stroke stroke = graphics.getStroke();
        graphics.setColor(BORDER_COLOR);
        graphics.setStroke(BORDER_STROKE);
        graphics.draw(area);
        graphics.setStroke(stroke);

        // Centred on the model itself: a text location sits on the floor, and ignores a wall
        // decoration's offset from its wall
        Rectangle bounds = area.getBounds();
        if (bounds.width > 0 && bounds.height > 0)
        {
            drawLock(graphics, (int) bounds.getCenterX(), (int) bounds.getCenterY());
        }

        Shape hoverTarget = clickbox != null ? clickbox : area;
        if (mouse != null && hoverTarget.contains(mouse.getX(), mouse.getY()))
        {
            outlineRenderer.drawOutline(object, 2, LOCK_COLOR, 2);
        }
    }

    private static Shape convexHull(TileObject object)
    {
        if (object instanceof GameObject)
        {
            return ((GameObject) object).getConvexHull();
        }
        if (object instanceof DecorativeObject)
        {
            return ((DecorativeObject) object).getConvexHull();
        }
        return null;
    }

    // A 10 by 12 padlock centred here
    private static void drawLock(Graphics2D graphics, int x, int y)
    {
        Stroke stroke = graphics.getStroke();
        graphics.setColor(LOCK_COLOR);
        graphics.setStroke(SHACKLE_STROKE);
        graphics.drawArc(x - 3, y - 6, 6, 8, 0, 180);
        graphics.setStroke(stroke);
        graphics.fillRect(x - 5, y - 1, 10, 7);
        graphics.setColor(Color.BLACK);
        graphics.fillRect(x - 1, y + 1, 2, 3);
    }
}
