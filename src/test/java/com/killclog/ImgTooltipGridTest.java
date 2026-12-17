package com.killclog;

import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import net.runelite.client.game.ItemManager;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;

/** A boss card's items start at its left margin, as the game's Collection Log lays them out at any width. */
public class ImgTooltipGridTest
{
	private static List<Rectangle> items(String boss)
	{
		TooltipData data = TooltipData.builder().name(boss).obtainedCount(1).totalItems(5)
			.allItemIds(Arrays.asList(1, 2, 3, 4, 5)).obtainedIds(Set.of(1)).obtainedCounts(Map.of(1, 1))
			.itemNames(Map.of(1, "a", 2, "b", 3, "c", 4, "d", 5, "e")).build();
		ImgTooltip tip = new ImgTooltip();
		assertTrue(Cells.configure(tip, data, mock(ItemManager.class), true, true));
		TestViews.paint(tip);
		List<Rectangle> boxes = new ArrayList<>();
		for (Object hit : TestViews.<List<?>>field(tip.itemHover, "hitBoxes"))
		{
			boxes.add(TestViews.field(hit, "bounds"));
		}
		boxes.add(new Rectangle(tip.getWidth(), 0, 0, 0));
		return boxes;
	}

	@Test
	public void aCardWiderThanItsColumnsKeepsTheRoomAtTheGridsRight()
	{
		// A long name made the card a few pixels wider than its columns, and the grid sat centered in it, in from the
		// left margin every other card's grid starts at.
		for (String boss : new String[]{"Vorkath", "Theatre of Blood: Hard Mode", "Tombs of Amascut: Expert Mode"})
		{
			List<Rectangle> boxes = items(boss);
			int width = boxes.remove(boxes.size() - 1).x;
			assertEquals(boss + " starts at the margin", NativeTooltip.getInset(), boxes.get(0).x);
			TreeSet<Integer> columns = new TreeSet<>();
			boxes.forEach(box -> columns.add(box.x));
			int spare = width - NativeTooltip.getInset() - (columns.last() + CardBody.GRID_SPRITE);
			assertTrue(boss + " leaves less than a column at the right: " + spare, spare >= 0 && spare < CardBody.GRID_CELL);
		}
	}

	@Test
	public void aCornerTileKeepsClearOfTheTitleNotTheLinesUnderIt()
	{
		// The tiles sit on the title's line only: a long PB line under a short name (Nightmare's) widened the card by
		// the book's width, the room left over at the grid's right.
		ImgTooltip bare = new ImgTooltip();
		ImgTooltip booked = new ImgTooltip();
		java.awt.image.BufferedImage icon = new java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB);
		for (ImgTooltip tip : new ImgTooltip[]{bare, booked})
		{
			tip.setTitle("Nightmare");
			tip.addInfoLine("KC: ", "530", NativeTooltip.valueColor);
			tip.setInfoLinePair("PB (6+ players): ", "3:35.40", NativeTooltip.valueColor);
		}
		booked.addCorner(new TitleTooltip.Corner(() -> icon, "Combat Achievements", false, MouseEvent::consume));
		assertEquals(bare.getPreferredSize().width, booked.getPreferredSize().width);
		// A long name still pays for its tile.
		bare.setTitle("Thermonuclear Smoke Devil");
		booked.setTitle("Thermonuclear Smoke Devil");
		assertTrue(booked.getPreferredSize().width >= 2 * NativeTooltip.getInset() + booked.titleArea().width
			+ TitleTooltip.HEADER_CORNER_GAP + 24);
		// And for each tile more, exactly: a tile and its 3 px gap, so the second never reaches the title.
		booked.addCorner(new TitleTooltip.Corner(() -> icon, "Combat Profile", true, MouseEvent::consume));
		assertEquals(2 * NativeTooltip.getInset() + booked.titleArea().width + TitleTooltip.HEADER_CORNER_GAP + 2 * 24 + 3,
			booked.getPreferredSize().width);
	}
}
