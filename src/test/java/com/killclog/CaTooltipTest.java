package com.killclog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.Test;
import org.mockito.AdditionalAnswers;

public class CaTooltipTest
{
	@Test
	public void aBossWithNoTasksReadsPlainAndDrawsNoBar()
	{
		// The Fractured Archive has no tasks: the game's list draws its name plain and no bar, never as done.
		CaTasks.Monster archive = new CaTasks.Monster("The Fractured Archive", true, Collections.emptyList());
		CaTasks.Monster vorkath = new CaTasks.Monster("Vorkath", true, Collections.singletonList(
			new CaTasks.Task(0, CombatAchievementTier.EASY, "Kill Count", "Task", "Do it.", 0)));
		Map<CombatAchievementTier, Integer> none = new java.util.EnumMap<>(CombatAchievementTier.class);
		CombatAchievementResult player = CombatAchievementResult.of(none, null)
			.withTasks(new int[CaTasks.DONE_VARPS.length], 0);

		CaTooltip card = new CaTooltip(false);
		card.setTasks(Collections.singletonList(archive), player);
		List<String> drawn = new ArrayList<>();
		int bars = paint(card, drawn);
		for (String line : Arrays.asList("The Fractured", "Archive"))
		{
			int at = drawn.indexOf(line + " " + NativeTooltip.labelColor.getRGB());
			assertTrue(line + " in the label color: " + drawn, at >= 0);
		}
		assertEquals("no bar", 0, bars);
		assertTrue("its card's count in the plain white: " + drawn, drawn.contains("0/0 " + NativeTooltip.valueColor.getRGB()));

		// A boss with a task still draws its four bar parts.
		card.setTasks(Collections.singletonList(vorkath), player);
		assertEquals(4, paint(card, new ArrayList<>()));
	}

	@Test
	public void aMonsterThatIsntABossCountsButHasNoTile()
	{
		// The game's Bosses list ends at Zulrah: Glough's task counts in the card's total, with no tile of its own.
		CaTasks.Monster vorkath = new CaTasks.Monster("Vorkath", true, Collections.singletonList(
			new CaTasks.Task(0, CombatAchievementTier.EASY, "Kill Count", "Task", "Do it.", 0)));
		CaTasks.Monster glough = new CaTasks.Monster("Glough", false, Collections.singletonList(
			new CaTasks.Task(1, CombatAchievementTier.EASY, "Kill Count", "Task", "Do it.", 0)));
		CaTooltip card = new CaTooltip(false);
		card.setTasks(Arrays.asList(vorkath, glough), CombatAchievementResult.of(
			new java.util.EnumMap<>(CombatAchievementTier.class), null).withTasks(new int[CaTasks.DONE_VARPS.length], 0));
		List<String> drawn = new ArrayList<>();
		assertEquals("one tile's bar", 4, paint(card, drawn));
		String text = drawn.toString();
		assertTrue(text, text.contains("Vorkath "));
		assertTrue(text, !text.contains("Glough"));
		assertTrue("both count: " + text, text.contains("0/2 "));
	}

	@Test
	public void aNamelessMonsterThatIsntABossLeavesTheBooksAlone()
	{
		CaTasks catalog = new CaTasks();
		CaCards cards = new CaCards(null, catalog);
		CaTasks.Task task = new CaTasks.Task(0, CombatAchievementTier.EASY, "Kill Count", "Task", "Do it.", 0);
		TestViews.set(catalog, "monsters", Arrays.asList(new CaTasks.Monster(null, false, Collections.singletonList(task)),
			new CaTasks.Monster("Vorkath", true, Collections.singletonList(task))));
		assertEquals(1, cards.of("Vorkath").size());
		assertEquals("no name names no boss", 0, cards.of("").size());
	}

	@Test
	public void eachWildernessBossTakesItsPartnersTasksUnderEitherSpelling()
	{
		// A boss card asks by RuneLite's name, a panel cell by the hiscores'; both reach the same tasks.
		CaTasks catalog = new CaTasks();
		CaTasks.Task task = new CaTasks.Task(0, CombatAchievementTier.HARD, "Kill Count", "Task", "Do it.", 0);
		List<CaTasks.Monster> partners = new ArrayList<>();
		for (String partner : Arrays.asList("Callisto", "Vet'ion", "Venenatis"))
		{
			partners.add(new CaTasks.Monster(partner, true, Collections.singletonList(task)));
		}
		TestViews.set(catalog, "monsters", partners);
		CaCards cards = new CaCards(null, catalog);
		assertEquals("Callisto", cards.of("Artio").get(0).name);
		assertEquals("Vet'ion", cards.of("Calvar'ion").get(0).name);
		assertEquals("Vet'ion", cards.of("Cal'varion").get(0).name);
		assertEquals("Venenatis", cards.of("Spindel").get(0).name);
	}

	@Test
	public void aRaidModeTileShortensItsModeButAHoveredTaskKeepsEveryWord()
	{
		String description = "Kill the Great Olm in a solo raid: without taking any damage from its acid pools, falling "
			+ "crystals, lightning or teleport portals, and with no other player joining the raid at any point.";
		CaTasks.Monster mode = new CaTasks.Monster("Chambers of Xeric: Challenge Mode", true, Arrays.asList(
			new CaTasks.Task(0, CombatAchievementTier.GRANDMASTER, "Perfection", "Perfect Olm (Solo)", description, 0),
			new CaTasks.Task(1, CombatAchievementTier.ELITE, "Kill Count", "Olm Slayer", "Kill the Great Olm.", 0)));
		CombatAchievementResult player = CombatAchievementResult.of(new java.util.EnumMap<>(CombatAchievementTier.class),
			null).withTasks(new int[CaTasks.DONE_VARPS.length], 0);
		CaTooltip card = new CaTooltip(false);
		card.setTasks(Collections.singletonList(mode), player);
		List<String> drawn = new ArrayList<>();
		paint(card, drawn);
		assertTrue("the tile names its mode by initials: " + drawn, drawn.toString().contains("CM ")
			&& !drawn.toString().contains("Challenge"));

		card.showMonster(mode);
		java.awt.Dimension resting = card.getPreferredSize();
		TestViews.set(card, "hovered", mode.tasks.get(1));
		assertEquals("a short task's hover keeps the longest's room", resting, card.getPreferredSize());
		TestViews.set(card, "hovered", mode.tasks.get(0));
		drawn.clear();
		paint(card, drawn);
		StringBuilder text = new StringBuilder();
		String white = " " + NativeTooltip.valueColor.getRGB();
		for (String line : drawn)
		{
			if (line.endsWith(white))
			{
				text.append(line, 0, line.length() - white.length()).append(' ');
			}
		}
		assertTrue("every word of the task, over " + drawn.size() + " strings: " + drawn,
			text.toString().contains(description));
	}

	@Test
	public void theTaskUnderThePointerIsTintedAndNoOther()
	{
		CaTasks.Monster vorkath = new CaTasks.Monster("Vorkath", true, Arrays.asList(
			new CaTasks.Task(0, CombatAchievementTier.EASY, "Kill Count", "Vorkath Adept", "Kill Vorkath.", 0),
			new CaTasks.Task(1, CombatAchievementTier.HARD, "Restriction", "Stick 'em", "Use melee only.", 0)));
		CaTooltip card = new CaTooltip(true);
		card.setTasks(Collections.singletonList(vorkath), CombatAchievementResult.of(
			new java.util.EnumMap<>(CombatAchievementTier.class), null).withTasks(new int[CaTasks.DONE_VARPS.length], 0));
		card.showMonster(vorkath);
		TestViews.paint(card);
		java.util.Map<Integer, java.awt.Rectangle> boxes = TestViews.field(card.tiles, "boxes");
		java.awt.Rectangle first = boxes.get(boxes.size() - 2);
		java.awt.Rectangle second = boxes.get(boxes.size() - 1);
		TestViews.set(card.tiles, "pointer", new java.awt.Point(second.x + 40, second.y + 4));
		BufferedImage image = TestViews.paint(card);
		assertEquals("the second row, lighter, read",
			net.runelite.client.util.ColorUtil.colorLerp(NativeTooltip.tileFill(true), Color.WHITE, 0.05).getRGB(),
			image.getRGB(second.x + 1, second.y + 1));
		assertEquals("the first as it was", NativeTooltip.tileFill(false).getRGB(), image.getRGB(first.x + 1, first.y + 1));
		// The paint that found the pointer's task asks for one more, which shows its description in the box.
		java.awt.Font small = net.runelite.client.ui.FontManager.getRunescapeSmallFont();
		assertNull("the box's prompt until then", TestViews.textAt(image, "Use melee only.", small, NativeTooltip.valueColor));
		image = TestViews.paint(card);
		assertNotNull("the read task's description", TestViews.textAt(image, "Use melee only.", small,
			NativeTooltip.valueColor));
		assertNull("and no other's", TestViews.textAt(image, "Kill Vorkath.", small, NativeTooltip.valueColor));
	}

	@Test
	public void aBossWithElevenTasksScrollsInTheWindowAsOneWithTwentyAndANotchMovesOneTask()
	{
		CombatAchievementResult player = CombatAchievementResult.of(new java.util.EnumMap<>(CombatAchievementTier.class),
			null).withTasks(new int[CaTasks.DONE_VARPS.length], 0);
		int[] heights = new int[2];
		CaTooltip eleven = null;
		for (int n : new int[]{11, 20})
		{
			List<CaTasks.Task> tasks = new ArrayList<>();
			for (int i = 0; i < n; i++)
			{
				tasks.add(new CaTasks.Task(i, CombatAchievementTier.HARD, "Kill Count", "Task " + i, "Do it.", 0));
			}
			CaTasks.Monster boss = new CaTasks.Monster("Vorkath", true, tasks);
			CaTooltip card = new CaTooltip(true);
			card.setTasks(Collections.singletonList(boss), player);
			card.showMonster(boss);
			TestViews.paint(card);
			heights[n == 11 ? 0 : 1] = card.getPreferredSize().height;
			eleven = n == 11 ? card : eleven;
		}
		assertEquals("every scrolled card the window's height", heights[1], heights[0]);
		for (java.awt.event.MouseWheelListener listener : eleven.getMouseWheelListeners())
		{
			listener.mouseWheelMoved(new java.awt.event.MouseWheelEvent(eleven, java.awt.event.MouseEvent.MOUSE_WHEEL, 0, 0,
				5, 200, 0, false, java.awt.event.MouseWheelEvent.WHEEL_UNIT_SCROLL, 3, 1));
		}
		assertEquals("a notch, one task's row", 34, (int) TestViews.field(eleven.scroll, "offset"));
	}

	/** Paints the card, recording each string with its color; returns how many bar parts it framed. */
	private static int paint(CaTooltip card, List<String> drawn)
	{
		Dimension size = card.getPreferredSize();
		card.setSize(size);
		BufferedImage image = new BufferedImage(size.width, size.height, BufferedImage.TYPE_INT_ARGB);
		Graphics2D real = image.createGraphics();
		Graphics2D g = mock(Graphics2D.class, AdditionalAnswers.delegatesTo(real));
		Color[] color = {null};
		doAnswer(call ->
		{
			color[0] = call.getArgument(0);
			real.setColor(color[0]);
			return null;
		}).when(g).setColor(org.mockito.ArgumentMatchers.any());
		doAnswer(call ->
		{
			drawn.add(call.getArgument(0) + " " + color[0].getRGB());
			return null;
		}).when(g).drawString(anyString(), anyInt(), anyInt());
		int[] bars = {0};
		doAnswer(call ->
		{
			// A bar part's frame is 6 px tall, its fill inside it.
			bars[0] += (int) call.getArgument(3) == 6 ? 1 : 0;
			real.drawRect(call.getArgument(0), call.getArgument(1), call.getArgument(2), call.getArgument(3));
			return null;
		}).when(g).drawRect(anyInt(), anyInt(), anyInt(), anyInt());
		// Its parts paint on copies of the graphics: they record too, and leave the one image to the end.
		doReturn(g).when(g).create();
		doNothing().when(g).dispose();
		card.paint(g);
		real.dispose();
		return bars[0];
	}
}
