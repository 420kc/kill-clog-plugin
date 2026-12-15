package com.killclog;

import java.awt.FontMetrics;
import java.awt.image.BufferedImage;
import net.runelite.client.ui.FontManager;
import org.junit.Test;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class GameTileWrapTest
{
	private static final FontMetrics FM = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).createGraphics()
		.getFontMetrics(FontManager.getRunescapeFont());
	// A Combat Achievements boss tile's room for its name: the tile less its padding either side.
	private static final int ROOM = 90 - 2 * 4;

	@Test
	public void aNameWrapsAtItsSpaces()
	{
		assertArrayEquals(new String[]{"Phosani's", "Nightmare"}, GameTile.wrap("Phosani's Nightmare", FM, ROOM));
		assertArrayEquals(new String[]{"TzTok-Jad"}, GameTile.wrap("TzTok-Jad", FM, ROOM));
	}

	@Test
	public void aWordTooWideKeepsWhatComesBeforeItsFirstHyphen()
	{
		assertTrue(FM.stringWidth("TzHaar-Ket-Rak's") > ROOM);
		assertArrayEquals(new String[]{"TzHaar", "Challenges"}, GameTile.wrap("TzHaar-Ket-Rak's Challenges", FM, ROOM));
	}

	@Test
	public void aWordTooWideWithNoHyphenIsCutShort()
	{
		String word = "Supercalifragilisticexpialidocious";
		String[] lines = GameTile.wrap(word, FM, ROOM);
		assertTrue(lines[0], lines.length == 1 && lines[0].endsWith("...") && FM.stringWidth(lines[0]) <= ROOM);
		// As much of the word as fits: one letter more would not.
		int kept = lines[0].length() - 3;
		assertTrue(FM.stringWidth(word.substring(0, kept + 1) + "...") > ROOM);
	}

	@Test
	public void aNameTooTallForItsTileShortensItsModeToInitials()
	{
		// Four lines would run into the count: the mode reads as the raid tile's CM.
		assertArrayEquals(new String[]{"Chambers of", "Xeric: CM"},
			GameTile.nameLines("Chambers of Xeric: Challenge Mode", FM, ROOM));
		// Three lines fit, so a mode that does keeps its words.
		assertArrayEquals(new String[]{"Theatre of", "Blood: Hard", "Mode"},
			GameTile.nameLines("Theatre of Blood: Hard Mode", FM, ROOM));
		// Two spaces after the colon draw, as one.
		assertArrayEquals(new String[]{"Chambers of", "Xeric: CM"},
			GameTile.nameLines("Chambers of Xeric:  Challenge Mode", FM, ROOM));
	}

	@Test
	public void aTasksDescriptionKeepsEveryWordWhateverItsLines()
	{
		// Only a tile's name gives its mode up: a task's description, colon and all, wraps whole however long it runs.
		String olm = "Kill the Great Olm in a solo raid without taking damage from any of the following: Teleport portals,"
			+ " Fire Walls, Healing pools, Crystal Bombs, Crystal Burst or Prayer Orbs.";
		assertEquals(olm, String.join(" ", GameTile.wrap(olm, FM, ROOM)));
		// The game's tab before a description, and its space after, draw nothing.
		assertEquals(olm, String.join(" ", GameTile.wrap("\t" + olm + " ", FM, ROOM)));
	}

	@Test
	public void aSmallTileKeepsOnlyTheFramesBorderItsCornersOpen()
	{
		// The book's 24 px box: the frame's 3 px border whole, the big tile's diagonal corners left out, so inside the
		// border every pixel is the tile's fill.
		BufferedImage image = new BufferedImage(24, 24, BufferedImage.TYPE_INT_ARGB);
		java.awt.Graphics2D g = image.createGraphics();
		GameTile.small(g, new java.awt.Rectangle(0, 0, 24, 24), new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB), false);
		g.dispose();
		int fill = NativeTooltip.tileFill(false).getRGB();
		for (int y = 3; y < 21; y++)
		{
			for (int x = 3; x < 21; x++)
			{
				boolean bracket = (x == 3 || x == 20 || y == 3 || y == 20) && (x < 5 || x > 18) && (y < 5 || y > 18);
				if (!bracket)
				{
					assertEquals("(" + x + ", " + y + ")", fill, image.getRGB(x, y));
				}
			}
		}
	}
}
