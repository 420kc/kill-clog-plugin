package com.killclog;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.function.*;
import net.runelite.client.game.ItemManager;
import net.runelite.client.util.ImageUtil;

/**
 * Kill Clog's own icons, bundled or drawn: the plugin icon, the three source icons (Kill Clog, RuneProfile,
 * TempleOSRS) and the search row's magnifiers.
 */
final class KillClogIcons
{
	private static final String ICON_RESOURCE = "/com/killclog/icon.png";
	private static final String RUNEPROFILE_SOURCE_RESOURCE =
		"/com/killclog/runeprofile-source.png";
	private static final String TEMPLE_SOURCE_RESOURCE =
		"/com/killclog/temple-source.png";

	private KillClogIcons()
	{
	}

	static BufferedImage pluginIcon()
	{
		return loadImageResource(ICON_RESOURCE);
	}

	static BufferedImage pluginIconOrCollectionLog(ItemManager itemManager)
	{
		BufferedImage icon = pluginIcon();
		return icon != null ? icon : itemManager.getImage(PanelData.COLLECTION_LOG_ITEM_ID, 1, false);
	}

	static BufferedImage resizedPluginIcon(int width, int height, ItemManager itemManager)
	{
		BufferedImage icon = pluginIconOrCollectionLog(itemManager);
		return icon != null ? ImageUtil.resizeImage(icon, width, height) : null;
	}

	static BufferedImage killClogSourceIcon(int size)
	{
		return fitToSquare(pluginIcon(), size);
	}

	static BufferedImage runeProfileSourceIcon(int size)
	{
		return fitToSquare(loadImageResource(RUNEPROFILE_SOURCE_RESOURCE), size);
	}

	static BufferedImage templeSourceIcon(int size)
	{
		return fitToSquare(loadImageResource(TEMPLE_SOURCE_RESOURCE), size);
	}

	private static BufferedImage fitToSquare(BufferedImage image, int size)
	{
		if (image == null || size <= 0)
		{
			return null;
		}
		float scale = Math.min(size / (float) image.getWidth(), size / (float) image.getHeight());
		int width = Math.max(1, Math.round(image.getWidth() * scale));
		int height = Math.max(1, Math.round(image.getHeight() * scale));
		return centered(ImageUtil.resizeImage(image, width, height), size);
	}

	/** The image this tall, its width kept in proportion. */
	static BufferedImage toHeight(BufferedImage image, int height)
	{
		return ImageUtil.resizeImage(image, Math.max(1, Math.round(image.getWidth() * height / (float) image.getHeight())), height);
	}

	/** The image in the middle of a clear square this size. */
	static BufferedImage centered(BufferedImage image, int size)
	{
		BufferedImage canvas = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g2 = canvas.createGraphics();
		try
		{
			g2.drawImage(image, (size - image.getWidth()) / 2, (size - image.getHeight()) / 2, null);
		}
		finally
		{
			g2.dispose();
		}
		return canvas;
	}

	/** Each pixel that shows, recolored from its ARGB; clear pixels stay clear. */
	static BufferedImage recolor(BufferedImage image, IntUnaryOperator argb)
	{
		BufferedImage out = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_ARGB);
		for (int y = 0; y < image.getHeight(); y++)
		{
			for (int x = 0; x < image.getWidth(); x++)
			{
				int pixel = image.getRGB(x, y);
				if (pixel >>> 24 != 0)
				{
					out.setRGB(x, y, argb.applyAsInt(pixel));
				}
			}
		}
		return out;
	}

	private static BufferedImage loadImageResource(String resource)
	{
		try
		{
			return ImageUtil.loadImageResource(KillClogIcons.class, resource);
		}
		catch (RuntimeException ignored)
		{
			// Only a broken jar lacks a bundled icon; the sidebar button then wears the Collection Log item instead.
			return null;
		}
	}

	/** Paints a 15x15 split-color magnifying glass: the left half blue with its handle down-left, the right half red. */
	static BufferedImage makeCompareIcon(Color left, Color right, float brightness)
	{
		return lens(g ->
		{
			g.setClip(0, 0, 7, 15);
			glass(g, brighten(left, brightness), -1);
			g.setClip(7, 0, 15, 15);
			glass(g, brighten(right, brightness), 1);
		});
	}

	/** Paints a 15x15 single-color magnifying glass for compact icon buttons. */
	static BufferedImage makeSearchIcon(Color color, float brightness)
	{
		return lens(g -> glass(g, brighten(color, brightness), 1));
	}

	/** A magnifying glass's 15x15 canvas, antialiased, with its 1.5 px stroke, painted by {@code paint}. */
	private static BufferedImage lens(Consumer<Graphics2D> paint)
	{
		BufferedImage img = new BufferedImage(15, 15, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setStroke(new BasicStroke(1.5f));
		paint.accept(g);
		g.dispose();
		return img;
	}

	/** The lens, center (7,5) and radius 4, and its handle toward {@code side}: -1 down-left, 1 down-right. */
	private static void glass(Graphics2D g, Color color, int side)
	{
		g.setColor(color);
		g.drawOval(3, 1, 8, 8);
		g.drawLine(7 + 3 * side, 8, 7 + 6 * side, 11);
	}

	private static Color brighten(Color c, float factor)
	{
		int r = Math.min(255, (int) (c.getRed() * factor));
		int g = Math.min(255, (int) (c.getGreen() * factor));
		int b = Math.min(255, (int) (c.getBlue() * factor));
		return new Color(r, g, b, c.getAlpha());
	}
}
