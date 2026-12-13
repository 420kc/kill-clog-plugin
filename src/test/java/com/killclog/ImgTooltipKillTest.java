package com.killclog;

import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.List;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.FontManager;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.mock;

/** The kill an item arrived on, drawn in its boss card's hover band beside the item's name. */
public class ImgTooltipKillTest
{
	private static final Font SMALL = FontManager.getRunescapeSmallFont();
	private static final Color GREEN = new Color(0, 255, 0);
	private static final String LONG = "Bottomless milk bucket (empty)";

	private static ImgTooltip card(Map<Integer, Integer> kills)
	{
		Map<Integer, String> names = Map.of(1, LONG, 2, "Nid", 3, "Spirit shield", 4, "Pet");
		TooltipData data = TooltipData.builder().name("Brutus").obtainedCount(3).totalItems(4)
			.allItemIds(Arrays.asList(1, 2, 3, 4)).obtainedIds(Set.of(1, 2, 3)).obtainedCounts(Map.of(1, 1, 2, 1, 3, 1))
			.itemNames(names).kills(kills).build();
		ImgTooltip tip = new ImgTooltip();
		assertTrue(Cells.configure(tip, data, mock(ItemManager.class), true, true));
		TestViews.paint(tip);
		return tip;
	}

	private static BufferedImage hovering(ImgTooltip tip, int itemId)
	{
		for (Object hit : TestViews.<List<?>>field(tip.itemHover, "hitBoxes"))
		{
			if (TestViews.<Integer>field(hit, "itemId") == itemId)
			{
				Rectangle at = TestViews.field(hit, "bounds");
				MouseEvent moved = new MouseEvent(tip, MouseEvent.MOUSE_MOVED, 0, 0, at.x + 2, at.y + 2, 0, false);
				for (MouseMotionListener listener : tip.getMouseMotionListeners())
				{
					listener.mouseMoved(moved);
				}
				return TestViews.paint(tip);
			}
		}
		throw new AssertionError("no hit box for " + itemId);
	}

	@Test
	public void theKillSitsAtTheBandsRightInTheHeadersColors()
	{
		ImgTooltip tip = card(Map.of(2, 1234));
		BufferedImage image = hovering(tip, 2);
		FontMetrics fm = tip.getFontMetrics(SMALL);
		int right = image.getWidth() - NativeTooltip.getInset();
		Point label = TestViews.textAt(image, "KC: ", SMALL, NativeTooltip.labelColor);
		Point value = TestViews.textAt(image, "1,234", SMALL, NativeTooltip.valueColor);
		assertNotNull("the label is drawn", label);
		assertNotNull("the kill is drawn", value);
		assertEquals("right-aligned to the band", right, value.x + fm.stringWidth("1,234"));
		assertEquals(label.y, value.y);
		assertEquals("the value follows the label and its space", label.x + fm.stringWidth("KC: "), value.x);
		Point name = TestViews.textAt(image, "Nid", SMALL, GREEN);
		assertEquals("the name stays at the left", NativeTooltip.getInset(), name.x);
		assertEquals("on the kill's line", label.y, name.y);
	}

	@Test
	public void aLongNameGivesWayToTheKillAndNeverRunsIntoIt()
	{
		ImgTooltip tip = card(Map.of(1, 87));
		BufferedImage image = hovering(tip, 1);
		FontMetrics fm = tip.getFontMetrics(SMALL);
		Point label = TestViews.textAt(image, "KC: ", SMALL, NativeTooltip.labelColor);
		assertNotNull(label);
		int band = image.getWidth() - 2 * NativeTooltip.getInset();
		String shown = TitleTooltip.fitHeaderText(fm, LONG, band - fm.stringWidth("KC: 87") - 8);
		assertNotEquals("the whole name doesn't fit beside the kill", LONG, shown);
		Point name = TestViews.textAt(image, shown, SMALL, GREEN);
		assertNotNull("the name is cut to what fits", name);
		assertTrue("a gap before the kill", name.x + fm.stringWidth(shown) + 8 <= label.x);
	}

	@Test
	public void anItemWithNoKillKeptDrawsTheBandAsBefore()
	{
		BufferedImage withKills = hovering(card(Map.of(1, 87, 2, 1234)), 3);
		BufferedImage without = hovering(card(Collections.emptyMap()), 3);
		assertNull(TestViews.textAt(withKills, "KC: ", SMALL, NativeTooltip.labelColor));
		assertEquals("the card keeps its size", without.getWidth(), withKills.getWidth());
		assertEquals(without.getHeight(), withKills.getHeight());
		for (int y = 0; y < without.getHeight(); y++)
		{
			for (int x = 0; x < without.getWidth(); x++)
			{
				assertEquals("same pixels at " + x + "," + y, without.getRGB(x, y), withKills.getRGB(x, y));
			}
		}
	}
}
