package com.killclog;

import com.google.gson.*;
import java.util.*;
import java.util.stream.Collectors;
import javax.annotation.Nullable;
import lombok.*;

/**
 * A player's Combat Achievements, from the tasks done in each tier. Never changed once built.
 *
 * Tiers are worked out against the catalog as it is now: the game's own task counts from {@link CaCatalog} once read,
 * else the fallback counts. Tasks done are never taken back, so an answer a site gave before a Combat Achievement
 * release still has true counts and only the totals have moved. Worked out against the game's totals, a player who
 * dropped a tier on release day shows it at once, before they sync again.
 */
final class CombatAchievementResult
{
	private final Map<CombatAchievementTier, Integer> completed;
	private final Map<CombatAchievementTier, Integer> currentTotals;
	private final boolean liveCatalog;
	// Read from this client's game for the logged-in player (LocalCaCache), which no other source replaces.
	private final boolean fromGame;
	@Getter(AccessLevel.PACKAGE)
	private final int totalPoints;
	// Highest unlocked tier, or null if below Easy.
	@Getter(AccessLevel.PACKAGE)
	private final CombatAchievementTier tier;
	// Each task done, as the game's completion varps hold them (CaTasks); null where no source gave them.
	@Nullable
	@Getter(AccessLevel.PACKAGE)
	private final int[] taskVarps;
	// The player's Group Ironman group, 2 to 5, which spares it some tasks; 0 when none or not known.
	private final int groupSize;
	// The source's own per-tier counts, which say the group once the catalog is read; null for your own game's.
	@Nullable
	@Getter(AccessLevel.PACKAGE)
	private final Map<CombatAchievementTier, Integer> sourceTotals;

	private CombatAchievementResult(Map<CombatAchievementTier, Integer> completed,
									Map<CombatAchievementTier, Integer> liveTotals, boolean fromGame, @Nullable int[] taskVarps, int groupSize,
									@Nullable Map<CombatAchievementTier, Integer> sourceTotals)
	{
		this.taskVarps = taskVarps;
		this.groupSize = groupSize;
		this.sourceTotals = sourceTotals;
		this.completed = completed;
		this.liveCatalog = liveTotals != null && !liveTotals.isEmpty();
		this.fromGame = fromGame;

		Map<CombatAchievementTier, Integer> totals = new EnumMap<>(CombatAchievementTier.class);
		for (CombatAchievementTier loopTier : CombatAchievementTier.values())
		{
			Integer live = liveCatalog ? liveTotals.get(loopTier) : null;
			totals.put(loopTier, live != null ? live : loopTier.totalTasks);
		}
		this.currentTotals = totals;

		this.totalPoints = completed.entrySet().stream().mapToInt(e -> e.getValue() * e.getKey().pointsPerTask).sum();
		this.tier = isAllComplete()
			? CombatAchievementTier.GRANDMASTER
			: CombatAchievementTier.highestForPoints(totalPoints, currentTotals);
	}

	/** The points the next tier asks for, which the Points line counts toward. */
	int nextTierPoints()
	{
		return tierSpan()[1];
	}

	/**
	 * How far the points stand from the tier reached to the next, 0 to 1, as the game's bar fills (Elite's 1,100 to
	 * Master's 1,965: 1,415 points is 36%). Every task done stands at the end.
	 */
	double tierProgress()
	{
		int[] span = tierSpan();
		return span[1] > span[0] ? Math.min(1, (double) (totalPoints - span[0]) / (span[1] - span[0])) : 1;
	}

	/**
	 * The thresholds either side of the points: each tier's is every task's points in it and below, Grandmaster's every
	 * point, so a player with every task done stands in Grandmaster's span, at its end.
	 */
	private int[] tierSpan()
	{
		int start = 0;
		int threshold = 0;
		for (CombatAchievementTier loopTier : CombatAchievementTier.values())
		{
			start = threshold;
			threshold += currentTotals.getOrDefault(loopTier, loopTier.totalTasks) * loopTier.pointsPerTask;
			if (threshold > totalPoints)
			{
				break;
			}
		}
		return new int[]{start, threshold};
	}

	/** True when every task in every tier is completed against the current catalog. */
	boolean isAllComplete()
	{
		return Arrays.stream(CombatAchievementTier.values())
			.allMatch(t -> completed.getOrDefault(t, 0) >= currentTotals.getOrDefault(t, t.totalTasks));
	}

	/**
	 * Built from the tasks done in each tier (null reads as none) and the game's own task counts. When given, those
	 * decide the tiers and are the totals shown, because a site's answer and the fallback counts can trail a Combat
	 * Achievement release; a site's own totals are never kept.
	 */
	static CombatAchievementResult of(Map<CombatAchievementTier, Integer> completed,
									Map<CombatAchievementTier, Integer> liveTotals)
	{
		return build(completed, liveTotals, false, 0);
	}

	/** Your own game's counts for the logged-in player, which no other source replaces (LocalCaCache). */
	static CombatAchievementResult fromGame(Map<CombatAchievementTier, Integer> completed,
		Map<CombatAchievementTier, Integer> liveTotals)
	{
		return build(completed, liveTotals, true, 0);
	}

	private static CombatAchievementResult build(Map<CombatAchievementTier, Integer> completed,
		Map<CombatAchievementTier, Integer> liveTotals, boolean fromGame, int groupSize)
	{
		Map<CombatAchievementTier, Integer> c = new EnumMap<>(CombatAchievementTier.class);
		if (completed != null)
		{
			c.putAll(completed);
		}
		return new CombatAchievementResult(c, liveTotals, fromGame, null, groupSize, null);
	}

	/**
	 * Tier rows as RuneProfile sends them and killclog.com serves a player's sync: each a tier's name, its
	 * completed tasks and the game's count. The catalog's counts stand in for those, a Group Ironman group's own where
	 * the rows' are a group's, so they are rated as their game rates them. Null when no row names a tier; a count of the
	 * wrong shape throws, so a garbled answer never reads as none done.
	 */
	@Nullable
	static CombatAchievementResult fromRows(JsonArray rows, @Nullable CaCatalog catalog)
	{
		Map<CombatAchievementTier, Integer> completed = new EnumMap<>(CombatAchievementTier.class);
		Map<CombatAchievementTier, Integer> totals = new EnumMap<>(CombatAchievementTier.class);
		for (JsonObject row : Json.objects(rows))
		{
			CombatAchievementTier tier = row.has("name") ? CombatAchievementTier.fromName(row.get("name").getAsString()) : null;
			if (tier != null)
			{
				completed.put(tier, Json.strictInt(row, "completed"));
				totals.put(tier, Json.strictInt(row, "total"));
			}
		}
		int group = catalog != null ? catalog.groupOf(totals) : 0;
		return completed.isEmpty() ? null
			: new CombatAchievementResult(completed, catalog != null ? catalog.totals(group) : null, false, null, group, totals);
	}

	/** The rows your sync sends: every tier's tasks done and the game's count for it. */
	JsonArray toRows()
	{
		JsonArray rows = new JsonArray();
		for (CombatAchievementTier loopTier : CombatAchievementTier.values())
		{
			JsonObject row = new JsonObject();
			row.addProperty("name", loopTier.name().toLowerCase(Locale.ROOT));
			row.addProperty("completed", completed.getOrDefault(loopTier, 0));
			row.addProperty("total", currentTotals.get(loopTier));
			rows.add(row);
		}
		return rows;
	}

	/**
	 * The tiers a card shows: yours from your own game, once this login has read it. Anyone else's, and yours until
	 * then (the reading kept from an earlier login), are the fuller of what was fetched and their own Kill Clog sync,
	 * by points, ties going to the sync, as the fullest log leads, so a sync they stopped never stands over
	 * RuneProfile's later answer. A character's tasks only grow while it plays, so the fuller is the newer; a Hardcore
	 * Worlds reset or a retired task can leave RuneProfile's older reading the fuller until it updates.
	 */
	@Nullable
	static CombatAchievementResult shown(@Nullable CombatAchievementResult fetched, @Nullable CombatAchievementResult synced)
	{
		return fetched != null && (fetched.fromGame || synced == null || fetched.totalPoints > synced.totalPoints)
			? fetched : synced;
	}

	/**
	 * This result worked out again against the game's totals for this group, or itself when it already used them. A
	 * cached result is built once and served until it ages out, so one built before the catalog was read (or across a
	 * release) is put right as it is read rather than served stale.
	 */
	CombatAchievementResult rebasedOn(Map<CombatAchievementTier, Integer> liveTotals, int group)
	{
		if (liveTotals == null || liveTotals.isEmpty())
		{
			return this;
		}
		if (liveCatalog && currentTotals.equals(liveTotals) && group == groupSize)
		{
			return this;
		}
		return new CombatAchievementResult(completed, liveTotals, fromGame, taskVarps, group, sourceTotals);
	}

	/** This result with each task's completion, as the game's varps hold them, and the player's group (0, none known). */
	CombatAchievementResult withTasks(@Nullable int[] varps, int groupSize)
	{
		return varps == null ? this : new CombatAchievementResult(completed, liveCatalog ? currentTotals : null, fromGame,
			varps.clone(), groupSize, sourceTotals);
	}

	/** Whether the player has done this task. */
	boolean done(CaTasks.Task task)
	{
		return CaTasks.done(taskVarps, task.index);
	}

	/** Whether the player's Group Ironman group is spared this task. */
	boolean spared(CaTasks.Task task)
	{
		return CaTasks.exempt(task, groupSize);
	}

	/** The monster's tasks that count for this player: all but those their group is spared, as the game counts them. */
	List<CaTasks.Task> counted(CaTasks.Monster monster)
	{
		return monster.tasks.stream().filter(task -> !spared(task)).collect(Collectors.toList());
	}

	/** The group a spared task is spared for, as its note names it. */
	int getGroupSize()
	{
		return groupSize;
	}
}
