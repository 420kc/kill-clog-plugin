package com.killclog;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.event.MouseMotionListener;
import java.awt.event.MouseWheelEvent;
import java.awt.event.MouseWheelListener;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.runelite.client.ui.FontManager;
import org.junit.Test;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class ClogTabTooltipTest
{
	private static final int LINE = NativeTooltip.LINE_HEIGHT;
	// A notch of the wheel: a row of tiles.
	private static final int ROW = GameTile.PAGE_HEIGHT + GameTile.GAP;

	@Test
	public void aLongTabScrollsARowOfTilesANotchAndStopsAtItsEnds()
	{
		ClogTabTooltip card = painted(card(57));
		Point first = firstTile(card);
		assertEquals(0, TestViews.tileAt(card, "tiles", first.x + 10, first.y + 10));
		assertEquals(1, TestViews.tileAt(card, "tiles", first.x + GameTile.PAGE_WIDTH + GameTile.GAP + 10, first.y + 10));
		// Two pages, 138 wide and 8 apart, fill the row three tiles take.
		List<Point> pages = TestViews.tiles(image(card), GameTile.PAGE_WIDTH, GameTile.PAGE_HEIGHT);
		assertEquals(146, pages.get(1).x - pages.get(0).x);
		assertEquals(69, pages.get(2).y - pages.get(0).y);

		wheel(card, first.y + 10, 1);
		assertEquals(ROW, TestViews.offset(card.scroll));
		// The mouse stayed put, so once the card repaints the page that scrolled under it is the one a press opens.
		List<Integer> opened = new ArrayList<>();
		card.setOnOpenPage((press, page) -> opened.add(page));
		painted(card);
		press(card, first.x + 10, first.y + 10);
		assertEquals(Arrays.asList(2), opened);

		wheel(card, first.y + 10, 50);
		assertEquals(range(card), TestViews.offset(card.scroll));
		wheel(card, first.y + 10, -50);
		assertEquals(0, TestViews.offset(card.scroll));
	}

	@Test
	public void theRailScrollsTheTabOnAPressOrADragAndOpensNoPage()
	{
		// For a player without a scroll wheel (2.7.3): the rail is a scroll bar.
		// A tile opens what its card held when it was painted, so the pages are given their way to open first.
		List<Integer> opened = new ArrayList<>();
		ClogTabTooltip card = card(57);
		card.setOnOpenPage((press, page) -> opened.add(page));
		painted(card);
		Point first = firstTile(card);
		int top = first.y;
		int rail = card.getWidth() - NativeTooltip.getInset() - CardBody.RAIL_WIDTH;
		int bottom = top + CardBody.WINDOW - 2;
		assertTrue("the grab zone takes the rail's gap too", CardBody.onRail(card, new Point(rail - CardBody.RAIL_GAP, top + 5)));
		assertTrue("and stops there", !CardBody.onRail(card, new Point(rail - CardBody.RAIL_GAP - 1, top + 5)));
		assertTrue(!CardBody.onRail(card, new Point(rail / 2, top + 5)));

		// A press low on the track jumps the window there, and opens no page under it.
		press(card, rail, bottom);
		release(card, rail, bottom);
		assertEquals(range(card), TestViews.offset(card.scroll));
		assertEquals(new ArrayList<>(), opened);

		// The thumb, taken where it sits, follows the pointer back to the top and stops there.
		painted(card);
		press(card, rail, bottom - 2);
		drag(card, rail, -100);
		assertEquals(0, TestViews.offset(card.scroll));
		release(card, rail, -100);
		assertEquals(new ArrayList<>(), opened);

		// A press on a tile still opens its page.
		painted(card);
		press(card, first.x + 10, first.y + 10);
		assertEquals(1, opened.size());

		// A pinned card stays open through a press on its rail, and closes on one anywhere else.
		assertTrue(TooltipController.onCardRail(new MouseEvent(card, MouseEvent.MOUSE_PRESSED, 0, 0, rail, top + 5, 1,
			false, MouseEvent.BUTTON1)));
		assertTrue(!TooltipController.onCardRail(new MouseEvent(card, MouseEvent.MOUSE_PRESSED, 0, 0, rail / 2, top + 5,
			1, false, MouseEvent.BUTTON1)));
	}

	@Test
	public void aShortTabShowsWholeAndALongOneScrollsSevenPixelsWiderForItsRail()
	{
		ClogTabTooltip whole = painted(card(4));
		wheel(whole, firstTile(whole).y, 3);
		assertEquals(0, TestViews.offset(whole.scroll));
		assertEquals(4, TestViews.tiles(image(whole), GameTile.PAGE_WIDTH, GameTile.PAGE_HEIGHT).size());
		assertEquals(whole.getPreferredSize().width + 7, card(57).getPreferredSize().width);
	}

	@Test
	public void aDragOnOneSideOfAComparisonMovesTheOtherAndTheThumbLightsUnderThePointer()
	{
		ClogTabTooltip blue = painted(card(57));
		ClogTabTooltip red = painted(card(57));
		TitleTooltip.scrollTogether(blue, red);
		int top = firstTile(blue).y;
		int rail = blue.getWidth() - NativeTooltip.getInset() - CardBody.RAIL_WIDTH;
		press(blue, rail, top + CardBody.WINDOW - 2);
		release(blue, rail, top + CardBody.WINDOW - 2);
		assertEquals(range(blue), TestViews.offset(blue.scroll));
		assertEquals("the other side follows the drag", TestViews.offset(blue.scroll), TestViews.offset(red.scroll));

		// The thumb, now at the bottom, draws brighter while the pointer is on the rail.
		int y = top + CardBody.WINDOW - 4;
		move(blue, rail / 2, y);
		int dim = pixel(blue, rail + 1, y);
		move(blue, rail, y);
		assertTrue("brighter under the pointer", brightness(pixel(blue, rail + 1, y)) > brightness(dim));
	}

	@Test
	public void aGridCardsRailNeverReachesItsLastColumn() throws Exception
	{
		ImgTooltip grid = new ImgTooltip();
		grid.setTitle("Sixty");
		List<Integer> ids = new ArrayList<>();
		for (int i = 1; i <= 60; i++)
		{
			ids.add(i);
		}
		grid.setObtained(0, 60);
		grid.setItems(60, ids, java.util.Collections.emptySet(), java.util.Collections.emptyMap(),
			java.util.Collections.emptyMap(), null);
		java.awt.Dimension size = grid.getPreferredSize();
		grid.setSize(size);
		Graphics2D graphics = new BufferedImage(size.width, size.height, BufferedImage.TYPE_INT_ARGB).createGraphics();
		grid.paint(graphics);
		graphics.dispose();
		java.lang.reflect.Field field = TooltipItemHover.class.getDeclaredField("hitBoxes");
		field.setAccessible(true);
		java.lang.reflect.Field bounds = TooltipItemHover.HitBox.class.getDeclaredField("bounds");
		bounds.setAccessible(true);
		List<?> boxes = (List<?>) field.get(grid.itemHover);
		java.lang.reflect.Field range = CardBody.Scroll.class.getDeclaredField("range");
		range.setAccessible(true);
		assertTrue("the grid scrolls, so it has a rail to stay clear of", (int) range.get(grid.scroll) > 0 && !boxes.isEmpty());
		for (Object box : boxes)
		{
			java.awt.Rectangle r = (java.awt.Rectangle) bounds.get(box);
			for (int x = r.x; x < r.x + r.width; x++)
			{
				assertTrue("an item's pixel is never the rail's", !CardBody.onRail(grid, new Point(x, r.y + r.height / 2)));
			}
		}
	}

	private static void move(ClogTabTooltip card, int x, int y)
	{
		for (java.awt.event.MouseMotionListener listener : card.getMouseMotionListeners())
		{
			listener.mouseMoved(new MouseEvent(card, MouseEvent.MOUSE_MOVED, 0, 0, x, y, 0, false));
		}
	}

	private static int pixel(ClogTabTooltip card, int x, int y)
	{
		BufferedImage image = new BufferedImage(card.getWidth(), card.getHeight(), BufferedImage.TYPE_INT_ARGB);
		Graphics2D graphics = image.createGraphics();
		card.paint(graphics);
		graphics.dispose();
		return image.getRGB(x, y);
	}

	private static int brightness(int rgb)
	{
		return ((rgb >> 16) & 0xff) + ((rgb >> 8) & 0xff) + (rgb & 0xff);
	}

	@Test
	public void aComparisonsTwoSidesStayOnTheSamePages()
	{
		ClogTabTooltip blue = painted(card(57));
		ClogTabTooltip red = painted(card(57));
		TitleTooltip.scrollTogether(blue, red);
		wheel(blue, firstTile(blue).y, 2);
		assertEquals(2 * ROW, TestViews.offset(red.scroll));
		wheel(red, firstTile(red).y, -1);
		assertEquals(ROW, TestViews.offset(blue.scroll));
	}

	@Test
	public void aCopyHoldsEveryPageAndTheCardOnScreenStaysWhereItWas()
	{
		ClogTabTooltip card = painted(card(57));
		Point first = firstTile(card);
		wheel(card, first.y + 5, 1);
		painted(card);
		Dimension shown = card.getSize();
		int range = range(card);
		BufferedImage copy = TooltipController.cardImage(card);
		// Every page at full height in place of the window, and no rail beside them.
		assertEquals(shown.height + range, copy.getHeight());
		assertEquals(shown.width - CardBody.RAIL_GAP - CardBody.RAIL_WIDTH, copy.getWidth());
		assertEquals(shown, card.getSize());
		assertEquals(ROW, TestViews.offset(card.scroll));
		assertEquals("the page under the pointer is still the one in view", 2,
			TestViews.tileAt(card, "tiles", first.x + 10, first.y + 10));
		wheel(card, first.y + 5, 1);
		assertEquals("and the wheel still moves it", 2 * ROW, TestViews.offset(card.scroll));
	}

	@Test
	public void aCopyOfAComparisonHoldsBothCardsWhole()
	{
		ClogTabTooltip blue = card(57);
		ClogTabTooltip red = card(57);
		SideBySideTooltip pair = new SideBySideTooltip("Blue", blue, "Red", red);
		Dimension shown = pair.getPreferredSize();
		pair.setSize(shown);
		pair.doLayout();
		Graphics2D graphics = new BufferedImage(shown.width, shown.height, BufferedImage.TYPE_INT_ARGB).createGraphics();
		pair.paint(graphics);
		graphics.dispose();
		BufferedImage copy = TooltipController.cardImage(pair);
		assertEquals(shown.height + range(blue), copy.getHeight());
		assertEquals(shown, pair.getSize());
		assertEquals("each card on screen keeps its window", shown.height, pair.getPreferredSize().height);
	}

	@Test
	public void aCopyOfAScrolledGridHoldsEveryRow()
	{
		ImgTooltip grid = new ImgTooltip();
		grid.setTitle("Sixty");
		List<Integer> ids = new ArrayList<>();
		for (int i = 1; i <= 60; i++)
		{
			ids.add(i);
		}
		grid.setObtained(0, 60);
		grid.setItems(60, ids, java.util.Collections.emptySet(), java.util.Collections.emptyMap(),
			java.util.Collections.emptyMap(), null);
		Dimension shown = grid.getPreferredSize();
		grid.setSize(shown);
		Graphics2D graphics = new BufferedImage(shown.width, shown.height, BufferedImage.TYPE_INT_ARGB).createGraphics();
		grid.paint(graphics);
		graphics.dispose();
		assertTrue("the grid scrolls", CardBody.onRail(grid, new Point(shown.width - NativeTooltip.getInset() - 1,
			shown.height / 2)));
		BufferedImage copy = TooltipController.cardImage(grid);
		assertTrue("the copy runs past the window", copy.getHeight() > shown.height + CardBody.GRID_CELL);
		assertEquals(shown, grid.getSize());
		assertTrue("the card on screen still scrolls", CardBody.onRail(grid, new Point(shown.width - NativeTooltip.getInset() - 1,
			shown.height / 2)));
	}

	@Test
	public void cornerTilesSitOnTheTitlesLineTheFirstAtTheRightEachOpeningItsOwn()
	{
		ClogTabTooltip bare = card(5);
		ClogTabTooltip card = card(5);
		int[] presses = new int[2];
		BufferedImage icon = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
		card.addCorner(new TitleTooltip.Corner(() -> icon, "Combat Achievements", false, press -> presses[0]++));
		// An icon not loaded yet draws no tile and leaves no gap.
		card.addCorner(new TitleTooltip.Corner(() -> null, "not loaded", false, press -> fail("a tile with no icon")));
		card.addCorner(new TitleTooltip.Corner(() -> icon, "Collection Log", true, press -> presses[1]++));
		// No line more: the tiles share the title's, and the card is wide enough to keep them clear of it.
		assertEquals(bare.getPreferredSize().height, card.getPreferredSize().height);
		assertTrue(card.getPreferredSize().width >= 2 * NativeTooltip.getInset() + card.headerTextWidth()
			+ TitleTooltip.HEADER_CORNER_GAP + 2 * 24 + 3);

		List<Integer> opened = new ArrayList<>();
		card.setOnOpenPage((press, page) -> opened.add(page));
		painted(card);
		int right = card.getWidth() - NativeTooltip.getInset();
		int middle = NativeTooltip.getInset() + 9;
		press(card, right - 12, middle);
		assertArrayEquals("the first tile is the far right's", new int[]{1, 0}, presses);
		// The next sits to its left, a 3 px gap between: its own left column answers, the gap doesn't.
		press(card, right - 24 - 1, middle);
		assertArrayEquals("the gap", new int[]{1, 0}, presses);
		press(card, right - 2 * 24 - 3, middle);
		assertArrayEquals("the next tile's left column", new int[]{1, 1}, presses);
		press(card, right - 2 * (24 + 3) - 12, middle);
		press(card, 5, NativeTooltip.getInset() + 2);
		assertArrayEquals(new int[]{1, 1}, presses);
		assertTrue(opened.isEmpty());
		press(card, firstTile(card).x + 10, firstTile(card).y + 10);
		assertEquals(Arrays.asList(0), opened);
	}

	@Test
	public void pageTilesWearTheLogsRedYellowAndGreen()
	{
		ClogTabTooltip card = new ClogTabTooltip();
		card.setTab("Bosses", new int[]{22, 50}, 50);
		card.setPages(new String[]{"Zulrah", "Vorkath", "Obor"}, new int[]{10, 3, 0}, new int[]{10, 10, 10}, null);
		java.util.Set<Integer> shown = colors(card);
		for (java.awt.Color color : new java.awt.Color[]{TitleTooltip.CLOG_GREEN, TitleTooltip.CLOG_YELLOW, TitleTooltip.CLOG_RED})
		{
			assertTrue(color.toString(), shown.contains(color.getRGB()));
		}
	}

	@Test
	public void pageTilesWearTheirProgressionColorsWhenTheHighlighterIsOn()
	{
		// Back from 2.7.8's page rows (the shop's two color ladders): a page is one log page, so with the highlighter
		// on its tile wears the player's progression color; off, the log's red, yellow and green.
		java.awt.Color done = new java.awt.Color(1, 2, 3);
		java.awt.Color oneLeft = new java.awt.Color(4, 5, 6);
		java.awt.Color going = new java.awt.Color(7, 8, 9);
		java.awt.Color none = new java.awt.Color(10, 11, 12);
		KillClogConfig progress = new KillClogConfig()
		{
			@Override
			public java.awt.Color completedClogColor()
			{
				return done;
			}

			@Override
			public java.awt.Color missing1Color()
			{
				return oneLeft;
			}

			@Override
			public java.awt.Color inProgressClogColor()
			{
				return going;
			}

			@Override
			public java.awt.Color emptyClogColor()
			{
				return none;
			}
		};
		ClogTabTooltip card = new ClogTabTooltip();
		card.setTab("Bosses", null, 40);
		card.setPages(new String[]{"Zulrah", "Vorkath", "Obor", "Bryophyta"}, new int[]{10, 9, 3, 0},
			new int[]{10, 10, 10, 10}, progress);
		java.util.Set<Integer> shown = colors(card);
		for (java.awt.Color color : new java.awt.Color[]{done, oneLeft, going, none})
		{
			assertTrue(color.toString(), shown.contains(color.getRGB()));
		}
		assertFalse(shown.contains(TitleTooltip.CLOG_YELLOW.getRGB()));
	}

	@Test
	public void afterAScrollTheTileUnderTheStillMouseIsTheHoveredOne()
	{
		// Hover a tile, scroll a row under the still mouse: the tile that slid under it is the one lit and hovered,
		// so moving onto the first tile's new place repaints it rather than leaving the other lit.
		int[] repaints = {0};
		ClogTabTooltip card = new ClogTabTooltip()
		{
			@Override
			public void repaint(long tm, int x, int y, int width, int height)
			{
				repaints[0]++;
			}
		};
		String[] names = new String[20];
		Arrays.fill(names, "Vorkath");
		int[] total = new int[20];
		Arrays.fill(total, 9);
		card.setTab("Bosses", new int[]{0, 180}, 180);
		card.setPages(names, new int[20], total, null);
		card.setOnOpenPage((press, page) ->
		{
		});
		painted(card);
		Point first = firstTile(card);
		Point under = new Point(first.x + 10, first.y + ROW + 10);
		move(card, under.x, under.y);
		assertEquals(2, TestViews.hoveredRow(card, "tiles"));
		wheel(card, under.y, 1);
		painted(card);
		assertEquals("page 4 slid under the mouse", 4, TestViews.hoveredRow(card, "tiles"));
		repaints[0] = 0;
		move(card, under.x, under.y - ROW);
		assertEquals(2, TestViews.hoveredRow(card, "tiles"));
		assertTrue("moving onto page 2's new place repaints", repaints[0] > 0);
	}

	@Test
	public void aTileScrolledOutOfViewNeverOpens()
	{
		ClogTabTooltip card = painted(card(57));
		List<Integer> opened = new ArrayList<>();
		card.setOnOpenPage((press, page) -> opened.add(page));
		Point first = firstTile(card);
		wheel(card, first.y + 10, 1);
		painted(card);
		// Page 0 scrolled up above the window; the card's rows above the window are where it would be.
		press(card, first.x + 10, first.y - ROW + 10);
		assertFalse(opened.contains(0));
	}

	private static java.util.Set<Integer> colors(ClogTabTooltip card)
	{
		Dimension size = card.getPreferredSize();
		card.setSize(size);
		BufferedImage image = new BufferedImage(size.width, size.height, BufferedImage.TYPE_INT_ARGB);
		Graphics2D graphics = image.createGraphics();
		card.paint(graphics);
		graphics.dispose();
		java.util.Set<Integer> colors = new java.util.HashSet<>();
		for (int y = 0; y < size.height; y++)
		{
			for (int x = 0; x < size.width; x++)
			{
				colors.add(image.getRGB(x, y));
			}
		}
		return colors;
	}

	@Test
	public void aPageTilesNameCountAndBarKeepTheirRows()
	{
		ClogTabTooltip card = new ClogTabTooltip();
		card.setTab("Bosses", new int[]{214, 336}, 34);
		card.setPages(new String[]{"Vorkath", "Brimhaven Agility Arena"}, new int[]{214, 0}, new int[]{336, 5}, null);
		BufferedImage image = image(painted(card));
		Point tile = firstTile(card);
		// A one-line name's capitals from 11, the count's slash from 34, the bar 49 to 55.
		assertEquals(11, firstRow(image, tile, NativeTooltip.labelColor.getRGB()));
		int yellow = new Color(255, 255, 0).getRGB();
		assertEquals(34, firstRow(image, tile, yellow));
		assertEquals(Color.BLACK.getRGB(), image.getRGB(tile.x + 20, tile.y + 49));
		assertEquals(Color.BLACK.getRGB(), image.getRGB(tile.x + 20, tile.y + 55));
		// Its 120 px bar lit as the game's overview lights one: 1 + 214 * 119 / 336 = 76, each border taking one.
		int lit = 0;
		for (int x = tile.x; x < tile.x + GameTile.PAGE_WIDTH; x++)
		{
			lit += image.getRGB(x, tile.y + 52) == yellow ? 1 : 0;
		}
		assertEquals(73, lit);
		// A lit part fills its track to the border it shares: the first part's last column.
		assertEquals(yellow, image.getRGB(tile.x + 9 + 29, tile.y + 52));
		// An unlit part's track reaches its border too: the last part's last column.
		assertEquals(NativeTooltip.railTrack(GameTile.BAR_TRACK).getRGB(), image.getRGB(tile.x + 9 + 119, tile.y + 52));
		// A name too wide to keep 4 px clear of the frame takes two lines, from 3 down to its count.
		Point second = TestViews.tiles(image, GameTile.PAGE_WIDTH, GameTile.PAGE_HEIGHT).get(1);
		assertEquals(5, firstRow(image, second, NativeTooltip.labelColor.getRGB()));
		// The count centred as the game centres text, the odd pixel to its right.
		BufferedImage alone = new BufferedImage(GameTile.PAGE_WIDTH, 20, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = alone.createGraphics();
		g.setFont(FontManager.getRunescapeFont());
		g.setColor(Color.WHITE);
		g.drawString("214/336", (GameTile.PAGE_WIDTH - g.getFontMetrics().stringWidth("214/336")) / 2, 15);
		g.dispose();
		for (int x = 0; x < GameTile.PAGE_WIDTH; x++)
		{
			boolean want = false;
			boolean got = false;
			for (int y = 0; y < 20; y++)
			{
				want |= alone.getRGB(x, y) == Color.WHITE.getRGB();
				got |= y < 16 && image.getRGB(tile.x + x, tile.y + 30 + y) == yellow;
			}
			assertEquals("the count's ink at column " + x, want, got);
		}
	}

	/** The first row down a tile with a pixel of the color, as rows down the tile. */
	private static int firstRow(BufferedImage image, Point tile, int rgb)
	{
		for (int y = 0; y < GameTile.PAGE_HEIGHT; y++)
		{
			for (int x = tile.x; x < tile.x + GameTile.PAGE_WIDTH; x++)
			{
				if (image.getRGB(x, tile.y + y) == rgb)
				{
					return y;
				}
			}
		}
		return -1;
	}

	private static ClogTabTooltip card(int pages)
	{
		String[] names = new String[pages];
		int[] obtained = new int[pages];
		int[] total = new int[pages];
		Arrays.fill(names, "Thermonuclear Smoke Devil");
		Arrays.fill(total, 9);
		ClogTabTooltip card = new ClogTabTooltip();
		card.setTab("Bosses", new int[]{12, 34}, 34);
		card.setPages(names, obtained, total, null);
		// Pages answer a press once something can open them.
		card.setOnOpenPage((press, page) ->
		{
		});
		return card;
	}

	private static ClogTabTooltip painted(ClogTabTooltip card)
	{
		Dimension size = card.getPreferredSize();
		card.setSize(size);
		Graphics2D graphics = new BufferedImage(size.width, size.height, BufferedImage.TYPE_INT_ARGB).createGraphics();
		card.paint(graphics);
		graphics.dispose();
		return card;
	}
	/** The top-left of the first page tile in view. */
	private static Point firstTile(ClogTabTooltip card)
	{
		return TestViews.tiles(image(card), GameTile.PAGE_WIDTH, GameTile.PAGE_HEIGHT).get(0);
	}

	private static BufferedImage image(ClogTabTooltip card)
	{
		BufferedImage image = new BufferedImage(card.getWidth(), card.getHeight(), BufferedImage.TYPE_INT_ARGB);
		Graphics2D graphics = image.createGraphics();
		card.paint(graphics);
		graphics.dispose();
		return image;
	}

	/** How far the tab's tiles can scroll. */
	private static int range(ClogTabTooltip card)
	{
		return TestViews.field(card.scroll, "range");
	}

	private static void wheel(ClogTabTooltip card, int y, int notches)
	{
		for (MouseWheelListener listener : card.getMouseWheelListeners())
		{
			listener.mouseWheelMoved(new MouseWheelEvent(card, MouseEvent.MOUSE_WHEEL, 0, 0, 5, y, 0, false,
				MouseWheelEvent.WHEEL_UNIT_SCROLL, 3, notches));
		}
	}

	private static void press(ClogTabTooltip card, int y)
	{
		press(card, 5, y);
	}

	private static void press(ClogTabTooltip card, int x, int y)
	{
		for (MouseListener listener : card.getMouseListeners())
		{
			listener.mousePressed(new MouseEvent(card, MouseEvent.MOUSE_PRESSED, 0, 0, x, y, 1, false, MouseEvent.BUTTON1));
		}
	}

	private static void drag(ClogTabTooltip card, int x, int y)
	{
		for (MouseMotionListener listener : card.getMouseMotionListeners())
		{
			listener.mouseDragged(new MouseEvent(card, MouseEvent.MOUSE_DRAGGED, 0, 0, x, y, 0, false, MouseEvent.BUTTON1));
		}
	}

	private static void release(ClogTabTooltip card, int x, int y)
	{
		for (MouseListener listener : card.getMouseListeners())
		{
			listener.mouseReleased(new MouseEvent(card, MouseEvent.MOUSE_RELEASED, 0, 0, x, y, 1, false, MouseEvent.BUTTON1));
		}
	}
}
