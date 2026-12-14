package com.killclog;

import static org.junit.Assert.assertEquals;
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
	private final ProgressHighlighter highlighter = new ProgressHighlighter(bosses, new HashMap<>(), new HashMap<>(),
		config);

	{
		when(config.highlightTasks()).thenReturn(true);
		when(config.completedClogColor()).thenReturn(Color.GREEN);
		when(config.missing1Color()).thenReturn(Color.CYAN);
		when(config.inProgressClogColor()).thenReturn(Color.ORANGE);
		when(config.emptyClogColor()).thenReturn(Color.RED);
		// Vorkath's three tasks, Zulrah's one; Scorpia has none.
		CaTasks catalog = new CaTasks();
		TestViews.set(catalog, "monsters", Arrays.asList(
			new CaTasks.Monster("Vorkath", true, Arrays.asList(task(0), task(1), task(2))),
			new CaTasks.Monster("Zulrah", true, Collections.singletonList(task(3)))));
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
		assertEquals("no tasks to do: its plain color", PLAIN, scorpia.getForeground());

		highlighter.colorCellsByCompletion(killed("Vorkath"), null, done(0, 1));
		assertEquals("one task away", Color.CYAN, vorkath.getForeground());
		highlighter.colorCellsByCompletion(killed("Vorkath"), null, done());
		assertEquals("none done", Color.RED, vorkath.getForeground());
	}

	@Test
	public void withNoTasksKnownOrNoKillsABossKeepsItsColor()
	{
		highlighter.colorCellsByCompletion(killed("Vorkath"), null, null);
		highlighter.colorCellsByCompletion(killed(), null, done(0, 1, 2));
		assertEquals(PLAIN, vorkath.getForeground());

		// The log's setting leaves the tasks alone.
		when(config.highlightTasks()).thenReturn(false);
		highlighter.colorCellsByCompletion(killed("Vorkath"), null, done(0, 1, 2));
		assertEquals(PLAIN, vorkath.getForeground());
	}
}
