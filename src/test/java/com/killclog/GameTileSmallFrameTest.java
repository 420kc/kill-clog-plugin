package com.killclog;

import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import net.runelite.client.util.ImageUtil;
import org.junit.Test;
import static org.junit.Assert.assertEquals;

/** The small tile's baked frame draws what 2.9.0's nine-slice in Java drew, pixel for pixel, wherever the box sits. */
public class GameTileSmallFrameTest
{
	@Test
	public void theBakedSmallFrameDrawsWhatTheNineSliceDrew()
	{
		BufferedImage frame = ImageUtil.loadImageResource(GameTile.class, "game-tile-frame.png");
		BufferedImage icon = new BufferedImage(15, 15, BufferedImage.TYPE_INT_ARGB);
		icon.setRGB(7, 7, 0xFF00FF00);
		for (boolean hovered : new boolean[]{false, true})
		{
			for (Rectangle box : new Rectangle[]{new Rectangle(0, 0, 24, 24), new Rectangle(5, 7, 24, 24),
				new Rectangle(13, 2, 24, 24)})
			{
				BufferedImage old = new BufferedImage(40, 40, BufferedImage.TYPE_INT_ARGB);
				Graphics2D g = old.createGraphics();
				g.setColor(NativeTooltip.tileFill(hovered));
				g.fillRect(box.x, box.y, box.width, box.height);
				int fw = frame.getWidth();
				int fh = frame.getHeight();
				int k = 3;
				int[][] cols = {{0, k, box.x, k}, {k, fw - k, box.x + k, box.width - 2 * k}, {fw - k, fw, box.x + box.width - k, k}};
				int[][] rows = {{0, k, box.y, k}, {k, fh - k, box.y + k, box.height - 2 * k}, {fh - k, fh, box.y + box.height - k, k}};
				for (int[] col : cols)
				{
					for (int[] row : rows)
					{
						g.drawImage(frame, col[2], row[2], col[2] + col[3], row[2] + row[3], col[0], row[0], col[1], row[1], null);
					}
				}
				g.drawImage(icon, box.x + (box.width - 15) / 2, box.y + (box.height - 15) / 2, null);
				g.dispose();

				BufferedImage now = new BufferedImage(40, 40, BufferedImage.TYPE_INT_ARGB);
				g = now.createGraphics();
				GameTile.small(g, box, icon, hovered);
				g.dispose();
				int differing = 0;
				for (int y = 0; y < 40; y++)
				{
					for (int x = 0; x < 40; x++)
					{
						differing += old.getRGB(x, y) != now.getRGB(x, y) ? 1 : 0;
					}
				}
				assertEquals("pixels that differ at " + box + " hovered " + hovered, 0, differing);
			}
		}
	}
}
