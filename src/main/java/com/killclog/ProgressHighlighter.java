package com.killclog;

import java.util.*;
import javax.annotation.Nullable;
import javax.swing.JLabel;
import lombok.Setter;
import net.runelite.client.hiscore.HiscoreSkill;
import net.runelite.client.ui.ColorScheme;

/**
 * Colors the cells for the completionist highlighter. Built with the label maps, which are filled before it; each call
 * brings the lookup's results.
 */
final class ProgressHighlighter
{
	private final Map<HiscoreSkill, JLabel> bossLabels;

	private final Map<HiscoreSkill, JLabel> activityLabels;
	private final Map<HiscoreSkill, JLabel> clueTierLabels;
	private final KillClogConfig config;
	// Combat Achievements' tasks by boss, once the game's are read.
	@Setter
	@Nullable
	private CaCards caCards;

	ProgressHighlighter(
		Map<HiscoreSkill, JLabel> bossLabels,
		Map<HiscoreSkill, JLabel> activityLabels,
		Map<HiscoreSkill, JLabel> clueTierLabels,
		KillClogConfig config)
	{
		this.bossLabels = bossLabels;
		this.activityLabels = activityLabels;
		this.clueTierLabels = clueTierLabels;
		this.config = config;
	}

	/**
	 * Color boss, activity and clue tier cells by clog completion progress; given the player's tasks, a boss's by its
	 * Combat Achievement tasks done instead (the clues and activities, which have none, keep the log's).
	 */
	void colorCellsByCompletion(HiscoreResult hiscoreResult, @Nullable ClogResult clogResult,
		@Nullable CombatAchievementResult tasks)
	{
		for (Map.Entry<HiscoreSkill, JLabel> entry : bossLabels.entrySet())
		{
			String hiscoreName = PanelData.hiscoreName(entry.getKey().getName());
			if (hiscoreResult.getKc(hiscoreName) <= 0)
			{
				continue;
			}
			if (tasks != null)
			{
				colorByTasks(entry.getValue(), hiscoreName, tasks);
			}
			else if (clogResult != null)
			{
				colorByCompletion(entry.getValue(), ClogService.bossToCategory(hiscoreName), clogResult);
			}
		}
		if (clogResult == null)
		{
			return;
		}
		colorClueTiers(hiscoreResult, clogResult);

		// Clue All adds up the six tiers' pages.
		JLabel clueAllLabel = activityLabels.get(HiscoreSkill.CLUE_SCROLL_ALL);
		int[] all = new int[2];
		for (String cat : PanelData.CLUE_CATEGORIES.values())
		{
			int[] counts = ClogHelper.clogCounts(cat, clogResult);
			if (counts != null)
			{
				all[0] += counts[0];
				all[1] += counts[1];
			}
		}
		if (clueAllLabel != null && all[1] > 0)
		{
			clueAllLabel.setForeground(ClogHelper.clogColor(all[0], all[1], config));
		}
	}

	/** Whether the game's task list is read, so a boss's tasks are known. */
	boolean knowsTasks()
	{
		return caCards != null && !caCards.all().isEmpty();
	}

	/** Recolor "--" cells to emptyClogColor when highlighter is active; without the log, only the bosses'. */
	void colorEmptyCells(boolean withLog)
	{
		for (Map<HiscoreSkill, JLabel> labels : withLog
			? Arrays.asList(bossLabels, activityLabels, clueTierLabels) : Collections.singletonList(bossLabels))
		{
			for (JLabel label : labels.values())
			{
				if (ColorScheme.LIGHT_GRAY_COLOR.equals(label.getForeground()))
				{
					label.setForeground(config.emptyClogColor());
				}
			}
		}
	}

	// Private helpers.

	/** A boss's tasks done over those that count, by the log's colors: a boss with none to do has done them all. */
	private void colorByTasks(JLabel label, String hiscoreName, CombatAchievementResult player)
	{
		int[] counts = caCards != null ? CaCards.counts(caCards.of(hiscoreName), player) : new int[2];
		label.setForeground(ClogHelper.clogColor(counts[0], counts[1], config));
	}

	private void colorClueTiers(HiscoreResult hiscoreResult, ClogResult clogResult)
	{
		for (Map.Entry<HiscoreSkill, String> entry : PanelData.CLUE_CATEGORIES.entrySet())
		{
			JLabel label = clueTierLabels.get(entry.getKey());
			if (label != null)
			{
				int score = hiscoreResult.getActivityScore(entry.getKey().getName());
				if (score > 0)
				{
					colorByCompletion(label, entry.getValue(), clogResult);
				}
			}
		}
	}

	private void colorByCompletion(JLabel label, String category, ClogResult clogResult)
	{
		// A kill count with no log for its page: the empty color.
		int[] counts = ClogHelper.clogCounts(category, clogResult);
		label.setForeground(counts == null ? config.emptyClogColor() : ClogHelper.clogColor(counts[0], counts[1], config));
	}
}
