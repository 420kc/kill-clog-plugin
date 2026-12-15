package com.killclog;

import java.awt.event.MouseEvent;
import java.util.*;
import java.util.function.Consumer;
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
	private static final Map<String, String> RENAMED = new HashMap<>();

	static
	{
		for (String[] row : CatalogTsv.rows(CaCards.class, "ca-bosses.tsv", 2))
		{
			RENAMED.put(row[0], row[1]);
		}
	}

	private final TooltipController tooltipController;
	// The game's tasks once read.
	@Setter
	@Nullable
	private CaTasks tasks;

	/** Every monster with tasks, in the game's order; none before the game's are read. */
	List<CaTasks.Monster> all()
	{
		return tasks != null ? tasks.monsters() : Collections.emptyList();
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

	/** Opens these monsters' card where the owner's was, its way back named {@code backLabel}. */
	void open(JLabel owner, MouseEvent press, List<CaTasks.Monster> monsters, CombatAchievementResult player,
		String backLabel, Consumer<MouseEvent> back)
	{
		if (monsters.size() == 1)
		{
			openTasks(owner, press, monsters.get(0), player, backLabel, back);
			return;
		}
		CaTooltip card = new CaTooltip();
		card.setComponent(owner);
		card.setTasks(monsters, player);
		card.setOnOpenMonster((tile, i) -> openTasks(owner, tile, monsters.get(i), player, "< Combat Achievements",
			again -> open(owner, again, monsters, player, backLabel, back)));
		pin(owner, press, TitleTooltip.withBack(card, backLabel, back));
	}

	private void openTasks(JLabel owner, MouseEvent press, CaTasks.Monster monster, CombatAchievementResult player,
		String backLabel, Consumer<MouseEvent> back)
	{
		CaTooltip card = new CaTooltip();
		card.setComponent(owner);
		card.setTasks(Collections.singletonList(monster), player);
		card.showMonster(monster);
		pin(owner, press, TitleTooltip.withBack(card, backLabel, back));
	}

	/** The way back to the card the owner opens itself. */
	Consumer<MouseEvent> backToOwner(JLabel owner)
	{
		return back -> pin(owner, back, owner.createToolTip());
	}

	private void pin(JLabel owner, MouseEvent press, JToolTip card)
	{
		tooltipController.pinTooltipFromPress(owner, (JPanel) owner.getParent(), press, card);
	}
}
