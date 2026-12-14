package com.killclog;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionListener;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.runelite.client.ui.FontManager;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ClogSummaryTooltipTest
{
	private static final int ICON = 13;
	private static final int ICON_STEP = 16;
	private static final int GREEN = new Color(0, 255, 0).getRGB();
	private static final int YELLOW = new Color(255, 255, 0).getRGB();
	// The middle row of a tile's bar, 65 to 71 down its frame.
	private static final int BAR_MIDDLE = 68;

	@Test
	public void theTierLadderReadsAReachedTierGreenAndTheNextOneRed()
	{
		// 1,150 of 1,700: rune is reached, dragon is not.
		ClogSummaryTooltip tip = painted(card(1150, 1700));
		Dimension idle = tip.getPreferredSize();
		int y = ladderY(tip);

		move(tip, ladderX(tip, 6) + 6, y);
		assertEquals("Rune: 1,100-1,199", tip.getHeaderHoverLineText());
		assertEquals(new Color(0, 255, 0), tip.getHeaderHoverLineColor());

		move(tip, ladderX(tip, 7) + 6, y);
		assertEquals("Dragon: 1,200-1,524 (50 more)", tip.getHeaderHoverLineText());
		assertEquals(new Color(255, 0, 0), tip.getHeaderHoverLineColor());

		move(tip, ladderX(tip, 8) + 6, y);
		assertEquals("Gilded: 1,525+ (375 more)", tip.getHeaderHoverLineText());

		// The readout row is always reserved, so hovering never resizes the card.
		assertEquals(idle, tip.getPreferredSize());
		move(tip, 1, 1);
		assertNull(tip.getHeaderHoverLineText());
	}

	@Test
	public void landingExactlyOnATierReachesIt()
	{
		ClogSummaryTooltip tip = painted(card(1100, 1700));
		move(tip, ladderX(tip, 6) + 6, ladderY(tip));
		assertEquals("Rune: 1,100-1,199", tip.getHeaderHoverLineText());
		assertEquals(new Color(0, 255, 0), tip.getHeaderHoverLineColor());
	}

	@Test
	public void unreachedTiersAreDimmedAndReachedOnesAreNot()
	{
		Map<String, BufferedImage> icons = new LinkedHashMap<>();
		for (String tier : ClogHelper.CLOG_TIERS)
		{
			icons.put(tier, tile(ICON, ICON, Color.MAGENTA));
		}
		ClogSummaryTooltip tip = new ClogSummaryTooltip();
		tip.setTierData(1150, 1700, icons);
		BufferedImage image = paint(tip);
		int y = ladderY(tip);
		assertEquals(Color.MAGENTA.getRGB(), image.getRGB(ladderX(tip, 0) + 6, y));
		assertEquals(Color.MAGENTA.getRGB(), image.getRGB(ladderX(tip, 6) + 6, y));
		assertNotEquals(Color.MAGENTA.getRGB(), image.getRGB(ladderX(tip, 7) + 6, y));
		assertNotEquals(Color.MAGENTA.getRGB(), image.getRGB(ladderX(tip, 8) + 6, y));
	}

	// Dylan 11/14: the tier's own icon beside its name, at the header's right.
	@Test
	public void theTiersIconStandsBesideItsNameInTheHeader()
	{
		Map<String, BufferedImage> icons = new LinkedHashMap<>();
		for (String tier : ClogHelper.CLOG_TIERS)
		{
			icons.put(tier, tile(ICON, ICON, tier.equals("rune") ? Color.CYAN : Color.MAGENTA));
		}
		ClogSummaryTooltip tip = new ClogSummaryTooltip();
		tip.setTierData(1150, 1700, icons);
		BufferedImage image = paint(tip);
		Point icon = null;
		for (int y = 0; y < NativeTooltip.getInset() + tip.getHeaderHeight() && icon == null; y++)
		{
			for (int x = 0; x < image.getWidth() && icon == null; x++)
			{
				icon = image.getRGB(x, y) == Color.CYAN.getRGB() ? new Point(x, y) : null;
			}
		}
		assertNotNull("rune's icon in the header", icon);
		assertTrue("at the header's right, with the tier's name", icon.x > image.getWidth() / 2);
	}

	@Test
	public void theHeaderNamesTheTierAtItsRight()
	{
		ClogSummaryTooltip tip = card(1150, 1700);
		assertEquals("Rune", tip.tierName());
		assertNull(card(99, 1700).tierName());
		// On the title's line and clear of it: the card holds both.
		int title = tip.getFontMetrics(tip.getTitleFont()).stringWidth("Collection Log");
		int word = tip.getFontMetrics(FontManager.getRunescapeFont()).stringWidth("Rune");
		assertTrue(tip.getPreferredSize().width >= 2 * NativeTooltip.getInset() + title + word);
	}

	@Test
	public void theTotalAndRankShareTheHeadersSecondLine()
	{
		// As a skill card's log and XP: the Obtained line under the title in the log's colors, the rank at its right.
		java.awt.Font small = FontManager.getRunescapeSmallFont();
		ClogSummaryTooltip tip = card(1150, 1700);
		tip.setRankBeside(1829);
		BufferedImage image = paint(tip);
		Point label = TestViews.textAt(image, "Obtained: ", small, NativeTooltip.labelColor);
		Point count = TestViews.textAt(image, "1150/1700", small, new Color(YELLOW));
		Point rank = TestViews.textAt(image, "1,829", small, NativeTooltip.valueColor);
		assertNotNull(label);
		assertNotNull(count);
		assertNotNull(rank);
		assertEquals(label.y, count.y);
		assertEquals(label.y, rank.y);
		assertTrue("at the right", rank.x > image.getWidth() / 2);
		// No total to show, the rank keeps its own line.
		ClogSummaryTooltip bare = new ClogSummaryTooltip();
		bare.setTitle("Collection Log");
		bare.setRankBeside(1829);
		assertNotNull(TestViews.textAt(paint(bare), "1,829", small, NativeTooltip.valueColor));
	}

	@Test
	public void theTabsStandThreeAcrossEachBarItsOwnShare()
	{
		ClogSummaryTooltip tip = card(1150, 1700);
		assertEquals("the total is no tile", 0, TestViews.tiles(paint(tip)).size());
		Map<String, int[]> tabs = new LinkedHashMap<>();
		tabs.put("Bosses", new int[]{1, 2});
		tabs.put("Raids", new int[]{0, 79});
		tabs.put("Clues", new int[]{470, 470});
		tabs.put("Minigames", new int[]{100, 261});
		tabs.put("Other", new int[]{1, 530});
		tip.setTabs(tabs, null);
		BufferedImage image = paint(tip);
		List<Point> tiles = TestViews.tiles(image);

		// Bosses, Raids and Clues, then Minigames and Other under them.
		assertEquals(5, tiles.size());
		assertEquals(tiles.get(0).y, tiles.get(2).y);
		assertEquals(tiles.get(0).x, tiles.get(3).x);
		assertEquals(GameTile.HEIGHT + GameTile.GAP, tiles.get(3).y - tiles.get(0).y);
		assertEquals(GameTile.WIDTH + GameTile.GAP, tiles.get(1).x - tiles.get(0).x);
		// 1 of 2 fills more than 100 of 261; none of 79 fills nothing; a complete tab is green end to end.
		assertTrue(barPixels(image, tiles.get(0), YELLOW) > barPixels(image, tiles.get(3), YELLOW));
		assertTrue(barPixels(image, tiles.get(3), YELLOW) > 0);
		assertEquals(0, barPixels(image, tiles.get(1), YELLOW) + barPixels(image, tiles.get(1), GREEN));
		assertEquals(0, barPixels(image, tiles.get(2), YELLOW));
		assertTrue(barPixels(image, tiles.get(2), GREEN) > GameTile.WIDTH / 2);
	}

	@Test
	public void aTabsTileIsTheGameOverviewsTile()
	{
		// Measured on the game's own Collection Log overview (interface 908, scripts 7809 and 7817), from the frame's top.
		ClogSummaryTooltip tip = card(1150, 1700);
		Map<String, int[]> tabs = new LinkedHashMap<>();
		tabs.put("Bosses", new int[]{214, 336});
		tabs.put("Raids", new int[]{0, 79});
		tabs.put("Clues", new int[]{0, 470});
		tabs.put("Minigames", new int[]{0, 261});
		tabs.put("Other", new int[]{0, 530});
		tip.setTabs(tabs, null);
		BufferedImage image = paint(tip);
		List<Point> tiles = TestViews.tiles(image);
		Point tile = tiles.get(0);
		// 90 by 81, 7 apart.
		assertEquals(97, tiles.get(1).x - tiles.get(0).x);
		assertEquals(88, tiles.get(3).y - tiles.get(0).y);

		// The name in the regular font, centred with the odd pixel to its right, its capitals from 4, a pixel clear of the
		// frame's top edge.
		int label = NativeTooltip.labelColor.getRGB();
		assertEquals(4, firstRow(image, tile, 0, 16, label));
		String[] names = {"Bosses", "Raids", "Clues"};
		for (int i = 0; i < names.length; i++)
		{
			BufferedImage alone = new BufferedImage(GameTile.WIDTH, 20, BufferedImage.TYPE_INT_ARGB);
			Graphics2D g = alone.createGraphics();
			g.setFont(FontManager.getRunescapeFont());
			g.setColor(Color.WHITE);
			g.drawString(names[i], (GameTile.WIDTH - g.getFontMetrics().stringWidth(names[i])) / 2, 15);
			g.dispose();
			Point at = tiles.get(i);
			for (int x = 0; x < GameTile.WIDTH; x++)
			{
				assertEquals(names[i] + "'s ink at column " + x, columnHas(alone, x, 0, 20, Color.WHITE.getRGB()),
					columnHas(image, at.x + x, at.y, at.y + 16, label));
			}
		}

		// The count's slash from 50; the bar 65 to 71, 9 in, its four parts' borders shared, 214 of 336 lighting 43.
		assertEquals(50, firstRow(image, tile, 40, 64, YELLOW));
		for (int x : new int[]{9, 27, 45, 63, 81})
		{
			assertEquals(Color.BLACK.getRGB(), image.getRGB(tile.x + x, tile.y + BAR_MIDDLE));
		}
		assertEquals(Color.BLACK.getRGB(), image.getRGB(tile.x + 20, tile.y + 65));
		assertEquals(Color.BLACK.getRGB(), image.getRGB(tile.x + 20, tile.y + 71));
		assertNotEquals(Color.BLACK.getRGB(), image.getRGB(tile.x + 20, tile.y + 72));
		assertEquals(43, barPixels(image, tile, YELLOW));
		assertEquals("none held lights nothing", 0, barPixels(image, tiles.get(1), YELLOW));
	}

	@Test
	public void eachTabShowsTheItemTheGameOverviewShowsForIt()
	{
		// Each tab's struct in the game cache (enum 2102, param 2229); Clues' is the overview's own clue scroll.
		assertEquals(Integer.valueOf(12819), ClogSummaryTooltip.TAB_SPRITES.get("Bosses"));
		assertEquals(Integer.valueOf(20997), ClogSummaryTooltip.TAB_SPRITES.get("Raids"));
		assertEquals(Integer.valueOf(30615), ClogSummaryTooltip.TAB_SPRITES.get("Clues"));
		assertEquals(Integer.valueOf(4509), ClogSummaryTooltip.TAB_SPRITES.get("Minigames"));
		assertEquals(Integer.valueOf(21439), ClogSummaryTooltip.TAB_SPRITES.get("Other"));
	}

	/** The first row, from {@code from} to {@code to} down a tile, with a pixel of the color, as rows down the tile. */
	private static int firstRow(BufferedImage image, Point tile, int from, int to, int rgb)
	{
		for (int y = from; y < to; y++)
		{
			for (int x = tile.x; x < tile.x + GameTile.WIDTH; x++)
			{
				if (image.getRGB(x, tile.y + y) == rgb)
				{
					return y;
				}
			}
		}
		return -1;
	}

	private static boolean columnHas(BufferedImage image, int x, int from, int to, int rgb)
	{
		for (int y = from; y < to; y++)
		{
			if (image.getRGB(x, y) == rgb)
			{
				return true;
			}
		}
		return false;
	}

	@Test
	public void everyThreeTilesAddARow()
	{
		ClogSummaryTooltip tip = card(1150, 1700);
		Map<String, int[]> tabs = new LinkedHashMap<>();
		tabs.put("Bosses", new int[]{290, 381});
		tabs.put("Raids", new int[]{60, 79});
		tabs.put("Clues", new int[]{0, 470});
		tip.setTabs(tabs, null);
		int oneRow = tip.getPreferredSize().height;
		tabs.put("Minigames", new int[]{120, 120});
		assertEquals(oneRow + GameTile.HEIGHT + GameTile.GAP, tip.getPreferredSize().height);
		tabs.put("Other", new int[]{1, 530});
		assertEquals(oneRow + GameTile.HEIGHT + GameTile.GAP, tip.getPreferredSize().height);
		assertEquals(5, TestViews.tiles(paint(tip)).size());
	}

	@Test
	public void theLastUpdateSitsInTheFooterWithTheSources()
	{
		ClogSummaryTooltip tip = card(1150, 1700);
		tip.showSources(CardSources.of(true, false, false, false, null, ""));
		int sourcesOnly = tip.getPreferredSize().height;
		tip.setSyncData("2 hours ago", false);
		// One more line under the same rule, not a second section.
		assertEquals(sourcesOnly + NativeTooltip.LINE_HEIGHT, tip.getPreferredSize().height);
		painted(tip);
	}

	@Test
	public void aCardWithNoTotalsPaintsNoLadder()
	{
		ClogSummaryTooltip tip = new ClogSummaryTooltip();
		tip.setTitle("Collection Log");
		assertTrue(TestViews.tiles(paint(tip)).isEmpty());
		move(tip, tip.getWidth() / 2, tip.getHeight() - 4);
		assertNull(tip.getHeaderHoverLineText());
	}

	@Test
	public void aTabTileOpensItsPagesOnceSomethingCanOpenThem()
	{
		Map<String, int[]> tabs = new LinkedHashMap<>();
		tabs.put("Bosses", new int[]{1, 2});
		tabs.put("Raids", new int[]{0, 3});
		ClogSummaryTooltip tip = card(1, 5);
		tip.setTabs(tabs, null);
		Dimension reading = tip.getPreferredSize();
		List<Point> tiles = TestViews.tiles(paint(tip));
		Point raids = tiles.get(1);
		for (Point tile : tiles)
		{
			assertEquals(-1, TestViews.tileAt(tip, "tiles", tile.x + 10, tile.y + 10));
		}

		List<String> opened = new ArrayList<>();
		tip.setOnOpenTab((press, tab) -> opened.add(tab));
		// Pressable tiles take no more room than the ones that only read.
		assertEquals(reading, tip.getPreferredSize());
		painted(tip);
		// Every tile is a tab's, opening its pages, and lightens under the mouse.
		assertEquals(0, TestViews.tileAt(tip, "tiles", tiles.get(0).x + 10, tiles.get(0).y + 10));
		assertEquals(1, TestViews.tileAt(tip, "tiles", raids.x + 10, raids.y + 10));
		int idle = paint(tip).getRGB(raids.x + 10, raids.y + 40);
		move(tip, raids.x + 10, raids.y + 10);
		assertNotEquals(idle, paint(tip).getRGB(raids.x + 10, raids.y + 40));
		for (java.awt.event.MouseListener listener : tip.getMouseListeners())
		{
			listener.mouseExited(new MouseEvent(tip, MouseEvent.MOUSE_EXITED, 0, 0, raids.x + 10, raids.y + 10, 0, false));
		}
		assertEquals("off the card, a repaint (a sprite loading late) lights nothing", idle,
			paint(tip).getRGB(raids.x + 10, raids.y + 40));
		move(tip, raids.x + 10, raids.y + 10);
		for (java.awt.event.MouseListener listener : tip.getMouseListeners())
		{
			listener.mousePressed(new MouseEvent(tip, MouseEvent.MOUSE_PRESSED, 0, 0, raids.x + 10, raids.y + 10, 1,
				false, MouseEvent.BUTTON1));
		}
		assertEquals(List.of("Raids"), opened);
	}

	private static ClogSummaryTooltip card(int obtained, int total)
	{
		ClogSummaryTooltip tip = new ClogSummaryTooltip();
		tip.setTierData(obtained, total, null);
		return tip;
	}

	private static ClogSummaryTooltip painted(ClogSummaryTooltip tip)
	{
		paint(tip);
		return tip;
	}

	private static BufferedImage paint(ClogSummaryTooltip tip)
	{
		Dimension size = tip.getPreferredSize();
		tip.setSize(size);
		BufferedImage image = new BufferedImage(size.width, size.height, BufferedImage.TYPE_INT_ARGB);
		Graphics2D graphics = image.createGraphics();
		tip.paint(graphics);
		graphics.dispose();
		return image;
	}

	/** How many pixels of a tile's bar, across its middle row, wear a colour. */
	private static int barPixels(BufferedImage image, Point tile, int rgb)
	{
		int count = 0;
		for (int x = tile.x; x < tile.x + GameTile.WIDTH; x++)
		{
			count += image.getRGB(x, tile.y + BAR_MIDDLE) == rgb ? 1 : 0;
		}
		return count;
	}

	private static int count(BufferedImage image, int rgb)
	{
		int found = 0;
		for (int y = 0; y < image.getHeight(); y++)
		{
			for (int x = 0; x < image.getWidth(); x++)
			{
				found += image.getRGB(x, y) == rgb ? 1 : 0;
			}
		}
		return found;
	}

	private static BufferedImage tile(int width, int height, Color color)
	{
		BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = image.createGraphics();
		g.setColor(color);
		g.fillRect(0, 0, width, height);
		g.dispose();
		return image;
	}

	/** The ladder is the last thing on a card with no tabs, items or sources. */
	private static int ladderY(ClogSummaryTooltip tip)
	{
		// The ladder stands under the completion, above the band that names its tiers: found as a pointer would.
		for (int y = 0; y < tip.getHeight(); y++)
		{
			move(tip, ladderX(tip, 0) + 6, y);
			if (tip.getHeaderHoverLineText() != null)
			{
				move(tip, 1, 1);
				return y + ICON / 2;
			}
		}
		throw new AssertionError("no tier ladder painted");
	}

	private static int ladderX(ClogSummaryTooltip tip, int tier)
	{
		int width = ClogHelper.CLOG_TIERS.length * ICON_STEP - (ICON_STEP - ICON);
		return (tip.getWidth() - width) / 2 + tier * ICON_STEP;
	}

	/** Where a source's icon answers the mouse, from its hover box. */
	private static java.awt.Rectangle sourceBox(ClogSummaryTooltip tip, String name) throws Exception
	{
		java.lang.reflect.Field hits = TooltipItemHover.class.getDeclaredField("hitBoxes");
		hits.setAccessible(true);
		for (Object hit : (List<?>) hits.get(tip.itemHover))
		{
			if (name.equals(TestViews.field(hit, "itemName")))
			{
				return TestViews.field(hit, "bounds");
			}
		}
		throw new AssertionError("no " + name);
	}

	private static boolean differs(BufferedImage a, BufferedImage b, java.awt.Rectangle box)
	{
		for (int y = box.y; y < box.y + box.height; y++)
		{
			for (int x = box.x; x < box.x + box.width; x++)
			{
				if (a.getRGB(x, y) != b.getRGB(x, y))
				{
					return true;
				}
			}
		}
		return false;
	}

	@Test
	public void aSourceIconIsDimUntilHovered() throws Exception
	{
		// Dylan 11/14: the sites that hold the log sit dim until the mouse is on one, which lights alone.
		ClogSummaryTooltip tip = card(1150, 1700);
		tip.showSources(CardSources.of(true, true, true, false, "Probe", ""));
		BufferedImage rest = paint(tip);
		java.awt.Rectangle killClog = sourceBox(tip, "Kill Clog");
		java.awt.Rectangle temple = sourceBox(tip, "TempleOSRS");
		move(tip, (int) killClog.getCenterX(), (int) killClog.getCenterY());
		BufferedImage lit = paint(tip);
		assertTrue("the hovered icon lights", differs(rest, lit, killClog));
		assertTrue("the others stay dim", !differs(rest, lit, temple));
	}

	@Test
	public void aSourceIconLightsOnlyWhereAPressOpensItsPage() throws Exception
	{
		// Shop rule: everything clickable answers the hover, and nothing else does (both 11/15 reviews).
		ClogSummaryTooltip off = card(1150, 1700);
		off.showSources(CardSources.of(false, false, true, false, "Probe", ""));
		off.setLinks(CardLinks.OFF);
		assertFalse("Card Links off: a hovered site opens nothing, so it stays dim", lightsWhenHovered(off, "Kill Clog", 0));

		ClogSummaryTooltip local = card(1150, 1700);
		local.showSources(CardSources.of(false, false, false, true, "Probe", ""));
		assertFalse("your own log read from the game has no page", lightsWhenHovered(local, "Local Collection Log", 0));

		ClogSummaryTooltip shift = card(1150, 1700);
		shift.showSources(CardSources.of(false, false, true, false, "Probe", ""));
		shift.setLinks(CardLinks.SHIFT);
		assertFalse("shift-click only: a plain hover stays dim", lightsWhenHovered(shift, "Kill Clog", 0));
		assertTrue("shift held over it: it lights", lightsWhenHovered(shift, "Kill Clog", InputEvent.SHIFT_DOWN_MASK));
	}

	/** Whether the named source's icon draws differently once the mouse moves onto it with these modifiers. */
	private static boolean lightsWhenHovered(ClogSummaryTooltip tip, String source, int modifiers) throws Exception
	{
		move(tip, 0, 0, 0);
		BufferedImage rest = paint(tip);
		java.awt.Rectangle box = sourceBox(tip, source);
		move(tip, (int) box.getCenterX(), (int) box.getCenterY(), modifiers);
		return differs(rest, paint(tip), box);
	}

	private static void move(ClogSummaryTooltip tip, int x, int y)
	{
		move(tip, x, y, 0);
	}

	private static void move(ClogSummaryTooltip tip, int x, int y, int modifiers)
	{
		for (MouseMotionListener listener : tip.getMouseMotionListeners())
		{
			listener.mouseMoved(new MouseEvent(tip, MouseEvent.MOUSE_MOVED,
				System.currentTimeMillis(), modifiers, x, y, 0, false, MouseEvent.NOBUTTON));
		}
	}

	@Test
	public void aShortShelfStartsAtTheLeft() throws Exception
	{
		ClogSummaryTooltip tip = card(1150, 1700);
		java.lang.reflect.Field rare = ClogSummaryTooltip.class.getDeclaredField("rare");
		rare.setAccessible(true);
		rare.set(tip, new ClogSummaryTooltip.Shelf(null, new int[]{20590}, new String[]{"Stale baguette"},
			new int[]{1}, null));
		painted(tip);
		java.lang.reflect.Field hits = TooltipItemHover.class.getDeclaredField("hitBoxes");
		hits.setAccessible(true);
		java.lang.reflect.Field bounds = TooltipItemHover.HitBox.class.getDeclaredField("bounds");
		bounds.setAccessible(true);
		int left = Integer.MAX_VALUE;
		for (Object hit : (List<?>) hits.get(tip.itemHover))
		{
			java.awt.Rectangle box = (java.awt.Rectangle) bounds.get(hit);
			if (box.width == CardBody.GRID_SPRITE)
			{
				left = Math.min(left, box.x);
			}
		}
		assertEquals(NativeTooltip.getInset(), left);
	}
}
