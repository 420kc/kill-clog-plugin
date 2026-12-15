package com.killclog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.awt.Color;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.swing.JLabel;
import net.runelite.client.hiscore.HiscoreSkill;
import org.junit.Test;

public class ProgressHighlighterTest
{
	private static final Color PLAIN = Color.WHITE;
	private final KillClogConfig config = mock(KillClogConfig.class);
	private final Map<HiscoreSkill, JLabel> bosses = new LinkedHashMap<>();
	private final JLabel vorkath = label(HiscoreSkill.VORKATH);
	private final JLabel zulrah = label(HiscoreSkill.ZULRAH);
	private final JLabel scorpia = label(HiscoreSkill.SCORPIA);
	private final JLabel artio = label(HiscoreSkill.ARTIO);
	private final ProgressHighlighter highlighter = new ProgressHighlighter(bosses, new HashMap<>(), new HashMap<>(),
		config);

	{
		when(config.completedClogColor()).thenReturn(Color.GREEN);
		when(config.missing1Color()).thenReturn(Color.CYAN);
		when(config.inProgressClogColor()).thenReturn(Color.ORANGE);
		when(config.emptyClogColor()).thenReturn(Color.RED);
		// Vorkath's three tasks, Zulrah's one; Scorpia has none.
		CaTasks catalog = new CaTasks();
		TestViews.set(catalog, "monsters", Arrays.asList(
			new CaTasks.Monster("Vorkath", true, Arrays.asList(task(0), task(1), task(2))),
			new CaTasks.Monster("Zulrah", true, Collections.singletonList(task(3))),
			new CaTasks.Monster("Callisto", true, Arrays.asList(task(4), task(5)))));
		CaCards cards = new CaCards(null);
		cards.setTasks(catalog);
		highlighter.setCaCards(cards);
	}

	private JLabel label(HiscoreSkill skill)
	{
		JLabel label = new JLabel();
		label.setForeground(PLAIN);
		bosses.put(skill, label);
		return label;
	}

	private static CaTasks.Task task(int index)
	{
		return new CaTasks.Task(index, CombatAchievementTier.EASY, "Kill Count", "Task", "Do it.", 0);
	}

	private static HiscoreResult killed(String... bosses)
	{
		Map<String, Integer> kills = new HashMap<>();
		for (String boss : bosses)
		{
			kills.put(boss, 10);
		}
		return TestViews.hiscore(AccountType.REGULAR, kills, Collections.emptyMap(), Collections.emptyMap(),
			Collections.emptyMap(), Collections.emptyMap(), 0, 0, 0, -1);
	}

	private static CombatAchievementResult done(int... tasks)
	{
		int[] varps = new int[CaTasks.DONE_VARPS.length];
		for (int task : tasks)
		{
			varps[task / 32] |= 1 << task % 32;
		}
		return CombatAchievementResult.of(new EnumMap<>(CombatAchievementTier.class), null).withTasks(varps, 0);
	}

	@Test
	public void aBossTakesTheLogsColorsByItsTasksDone()
	{
		highlighter.colorCellsByCompletion(killed("Vorkath", "Zulrah", "Scorpia"), null, done(0, 3));
		assertEquals("one of three", Color.ORANGE, vorkath.getForeground());
		assertEquals("its only task", Color.GREEN, zulrah.getForeground());
		assertEquals("no tasks to do: all done", Color.GREEN, scorpia.getForeground());

		highlighter.colorCellsByCompletion(killed("Vorkath"), null, done(0, 1));
		assertEquals("one task away", Color.CYAN, vorkath.getForeground());
		highlighter.colorCellsByCompletion(killed("Vorkath"), null, done());
		assertEquals("none done", Color.RED, vorkath.getForeground());
	}

	@Test
	public void artioIsColoredByCallistosTasks()
	{
		// The game counts a kill of Artio toward Callisto's tasks; Artio has none of its own.
		highlighter.colorCellsByCompletion(killed("Artio"), null, done(4));
		assertEquals(Color.CYAN, artio.getForeground());
	}

	@Test
	public void withNoTasksKnownOrNoKillsABossKeepsItsColor()
	{
		highlighter.colorCellsByCompletion(killed("Vorkath"), null, null);
		highlighter.colorCellsByCompletion(killed(), null, done(0, 1, 2));
		assertEquals(PLAIN, vorkath.getForeground());
	}

	@Test
	public void whereThePlayersTasksArentKnownABossTakesItsLogsColors()
	{
		// A Temple log comes without tasks: its bosses keep the log's colors, never plain.
		ClogResult log = TestViews.log("Temple", Collections.singletonMap("vorkath", 3),
			Collections.singletonMap("vorkath", 3));
		highlighter.colorCellsByCompletion(killed("Vorkath"), log, null);
		assertEquals("the whole page", Color.GREEN, vorkath.getForeground());
		highlighter.colorCellsByCompletion(killed("Vorkath"), log, done());
		assertEquals("the tasks, given them", Color.RED, vorkath.getForeground());
	}

	@Test
	public void untilTheGamesTaskListIsReadNoBossesAreKnownByTasks()
	{
		// Before the first login nothing is read, and a boss of no tasks would read all done.
		ProgressHighlighter early = new ProgressHighlighter(bosses, new HashMap<>(), new HashMap<>(), config);
		early.setCaCards(new CaCards(null));
		assertFalse(early.knowsTasks());
		assertTrue(highlighter.knowsTasks());
	}

	@Test
	public void withoutTheLogOnlyTheBossesDashesReadEmpty()
	{
		// Tasks with no log: a boss of no kills has done none of its tasks, but a clue's count says nothing yet.
		Map<HiscoreSkill, JLabel> clues = new HashMap<>();
		JLabel elite = new JLabel();
		clues.put(HiscoreSkill.CLUE_SCROLL_ELITE, elite);
		ProgressHighlighter cells = new ProgressHighlighter(bosses, new HashMap<>(), clues, config);
		for (JLabel label : Arrays.asList(vorkath, elite))
		{
			label.setForeground(net.runelite.client.ui.ColorScheme.LIGHT_GRAY_COLOR);
		}
		cells.colorEmptyCells(false);
		assertEquals(Color.RED, vorkath.getForeground());
		assertEquals(net.runelite.client.ui.ColorScheme.LIGHT_GRAY_COLOR, elite.getForeground());
		cells.colorEmptyCells(true);
		assertEquals(Color.RED, elite.getForeground());
	}
}
