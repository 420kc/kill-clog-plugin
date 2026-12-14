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
	}
}
