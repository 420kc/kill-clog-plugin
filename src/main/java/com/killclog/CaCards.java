package com.killclog;

import java.awt.Component;
import java.awt.event.MouseEvent;
import java.util.*;
import javax.annotation.Nullable;
import javax.swing.*;
import lombok.*;

/**
 * Combat Achievements' cards and the way between them: every boss's from the Combat Profile, a boss's own from its
 * Collection Log card. Several bosses open as their tiles, one straight to its tasks, each leading back where it came
 * from.
 */
@RequiredArgsConstructor
class CaCards
{
	private static final Map<String, String> RENAMED = CatalogTsv.map(CaCards.class, "ca-bosses.tsv");

	private final TooltipController tooltipController;
	// The game's tasks, none until read.
	private final CaTasks tasks;

	/** Every monster with tasks, in the game's order; none before the game's are read. */
	List<CaTasks.Monster> all()
	{
		return tasks.monsters();
	}

	/**
	 * A Collection Log boss's Combat Achievements bosses with tasks: its own name's and its modes'. Either spelling
	 * Kill Clog meets reads the same (RuneLite's "Calvar'ion", the hiscores' "Cal'varion").
	 */
	List<CaTasks.Monster> of(String bossName)
	{
		String hiscoreName = PanelData.hiscoreName(bossName);
		String name = plain(RENAMED.getOrDefault(hiscoreName, hiscoreName));
		List<CaTasks.Monster> found = new ArrayList<>();
		for (CaTasks.Monster m : all())
		{
			String own = m.boss ? plain(m.name) : null;
			if (own != null && !m.tasks.isEmpty() && (own.equals(name) || own.startsWith(name + ":")))
			{
				found.add(m);
			}
		}
		return found;
	}

	private static String plain(String name)
	{
		String lower = name.toLowerCase(Locale.ROOT);
		return lower.startsWith("the ") ? lower.substring(4) : lower;
	}

	/**
	 * The player's tasks, from the tiers shown (their own game's, else the fuller of their sync's and RuneProfile's):
	 * the reading that says which are done; null, none known. Tiers shown without a task list (a sync from before it
	 * sent one, which a tie goes to) take the other source's at the same points: the same reading.
	 */
	@Nullable
	static CombatAchievementResult withTasks(@Nullable CombatAchievementResult ca, @Nullable ClogResult clog)
	{
		CombatAchievementResult synced = clog != null ? clog.getSyncedCa() : null;
		CombatAchievementResult shown = CombatAchievementResult.shown(ca, synced);
		if (shown == null || shown.getTaskVarps() != null)
		{
			return shown;
		}
		CombatAchievementResult other = shown == ca ? synced : ca;
		return other != null && other.getTotalPoints() == shown.getTotalPoints() && other.getTaskVarps() != null ? other : null;
	}

	/** These monsters' tasks that count for the player: {done, all}. */
	static int[] counts(List<CaTasks.Monster> monsters, CombatAchievementResult player)
	{
		int[] counts = new int[2];
		for (CaTasks.Monster m : monsters)
		{
			for (CaTasks.Task task : player.counted(m))
			{
				counts[0] += player.done(task) ? 1 : 0;
				counts[1]++;
			}
		}
		return counts;
	}

	/**
	 * Opens these monsters' card where the owner's was, its corner's way back {@code home}: from the Combat Profile, the
	 * profile; from a boss's book ({@code home} null), the game's Collection Log, where the book was, turning that card
	 * back over. From its tiles, a monster's tasks, their way back to the tiles.
	 */
	void open(JLabel owner, MouseEvent press, List<CaTasks.Monster> monsters, CombatAchievementResult player,
		@Nullable TitleTooltip.Corner home)
	{
		JPanel cell = (JPanel) owner.getParent();
		JToolTip from = whole(press);
		TitleTooltip.Corner back = home != null ? home : new TitleTooltip.Corner(() -> CardSprites.clogBook,
			"Collection Log", false, again -> tooltipController.pinTooltipFromPress(owner, cell, again, from));
		CaTooltip card;
		if (monsters.size() == 1)
		{
			card = tasks(owner, monsters.get(0), player);
		}
		else
		{
			card = new CaTooltip(false);
			card.setComponent(owner);
			card.setTasks(monsters, player);
			card.setOnOpenMonster((tile, i) -> tooltipController.pinTooltipFromPress(owner, cell, tile,
				TitleTooltip.withCorner(tasks(owner, monsters.get(i), player), new TitleTooltip.Corner(
					() -> CardSprites.caBook, "Combat Achievements", false, again -> open(owner, again, monsters, player, back)))));
		}
		card.addCorner(back);
		tooltipController.pinTooltipFromPress(owner, cell, press, card);
	}

	/** The whole card a press landed on: a comparison's pair, not the side. */
	private static JToolTip whole(MouseEvent press)
	{
		JToolTip card = null;
		for (Component c = press.getComponent(); c != null; c = c.getParent())
		{
			if (c instanceof JToolTip)
			{
				card = (JToolTip) c;
			}
		}
		return card;
	}

	private static CaTooltip tasks(JLabel owner, CaTasks.Monster monster, CombatAchievementResult player)
	{
		CaTooltip card = new CaTooltip(true);
		card.setComponent(owner);
		card.setTasks(Collections.singletonList(monster), player);
		card.showMonster(monster);
		return card;
	}
}
