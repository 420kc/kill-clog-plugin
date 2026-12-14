package com.killclog;

import java.util.*;
import javax.inject.Singleton;
import net.runelite.api.Client;

/**
 * The Combat Achievement tiers as the running game has them, read from its tier-threshold varbits. The client is sent
 * the points each tier needs, and those say the whole catalog: a tier's step over the one below is that tier's total
 * points, so its task count is the step divided by its points per task. A Combat Achievement release moves the varbits
 * that day, so tiers worked out from here never trail the game as the fallback counts in {@link CombatAchievementTier}
 * or a site's older answer can.
 *
 * A Group Ironman group of two to five is sent thresholds without the tasks it is spared ({@link CaTasks#exempt}), so a
 * Group Ironman's catalog is counted from the game's task lists instead, as the game counts its own: the whole game's,
 * and each group size's own, the whole less what that size is spared. A player looked up is rated against their
 * group's when their rows' counts are one ({@link #groupOf}), else the whole game's.
 *
 * Read on the client thread and published whole through a volatile field, so a reader on another thread (RuneProfile's
 * parsing) sees one complete reading or none.
 */
@Singleton
final class CaCatalog
{
	// Each tier's tasks, by the group size that counts them: 0 the whole game's, 2 to 5 a Group Ironman group's.
	private volatile Map<Integer, Map<CombatAchievementTier, Integer>> totals;

	/**
	 * Read the six threshold varbits and work out each tier's task count, or for a Group Ironman count the task lists.
	 * An unusable reading (the zeros before login, a half-updated set) keeps the last one; a Group Ironman's before the
	 * lists are read stands as their own group's counts only, beside whatever else was read before.
	 */
	boolean capture(Client client, CaTasks tasks)
	{
		Map<CombatAchievementTier, Integer> thresholds = new EnumMap<>(CombatAchievementTier.class);
		for (CombatAchievementTier tier : CombatAchievementTier.values())
		{
			thresholds.put(tier, client.getVarbitValue(tier.thresholdVarbit));
		}

		Map<CombatAchievementTier, Integer> derived = deriveTotals(thresholds);
		if (derived == null)
		{
			return false;
		}
		int group = CaTasks.groupSize(client);
		if (group > 0)
		{
			Map<CombatAchievementTier, Integer> whole = tasks.counts(0);
			if (whole.size() != CombatAchievementTier.values().length)
			{
				// Until the lists are read, lowered thresholds are the group's own and say nothing of the whole game's.
				Map<Integer, Map<CombatAchievementTier, Integer>> own = new HashMap<>(totals != null ? totals : Map.of());
				own.put(group, Collections.unmodifiableMap(derived));
				totals = Collections.unmodifiableMap(own);
				return true;
			}
			derived = whole;
		}
		Map<Integer, Map<CombatAchievementTier, Integer>> bySize = new HashMap<>();
		bySize.put(0, Collections.unmodifiableMap(derived));
		for (int size = 2; size <= 5; size++)
		{
			Map<CombatAchievementTier, Integer> own = new EnumMap<>(derived);
			tasks.counts(size).forEach((tier, n) -> own.merge(tier, -n, Integer::sum));
			bySize.put(size, Collections.unmodifiableMap(own));
		}
		totals = Collections.unmodifiableMap(bySize);
		return true;
	}

	/** The whole game's per-tier task totals, or null before a valid capture. */
	Map<CombatAchievementTier, Integer> totals()
	{
		return totals(0);
	}

	/** A Group Ironman group's per-tier task totals, its size 2 to 5; any other size, the whole game's. */
	Map<CombatAchievementTier, Integer> totals(int groupSize)
	{
		Map<Integer, Map<CombatAchievementTier, Integer>> read = totals;
		return read == null ? null : read.getOrDefault(groupSize, read.get(0));
	}

	/**
	 * The Group Ironman group a source's per-tier counts are, 2 to 5, or 0 for the whole game's or any others: a Group
	 * Ironman's rows carry their group's own counts, the one way a source says the group.
	 */
	int groupOf(Map<CombatAchievementTier, Integer> sourceTotals)
	{
		Map<Integer, Map<CombatAchievementTier, Integer>> read = totals;
		for (int size = 2; read != null && size <= 5; size++)
		{
			if (sourceTotals.equals(read.get(size)))
			{
				return size;
			}
		}
		return 0;
	}

	void clear()
	{
		totals = null;
	}

	/**
	 * Thresholds to each tier's task count. A tier's step over the one below must be positive and divide evenly by its
	 * points per task; anything else is a half-read set and gives null.
	 */
	/* package */ static Map<CombatAchievementTier, Integer> deriveTotals(
		Map<CombatAchievementTier, Integer> thresholds)
	{
		Map<CombatAchievementTier, Integer> derived = new EnumMap<>(CombatAchievementTier.class);
		int prev = 0;
		for (CombatAchievementTier tier : CombatAchievementTier.values())
		{
			Integer threshold = thresholds.get(tier);
			if (threshold == null || threshold <= prev)
			{
				return null;
			}
			int step = threshold - prev;
			if (step % tier.pointsPerTask != 0)
			{
				return null;
			}
			derived.put(tier, step / tier.pointsPerTask);
			prev = threshold;
		}
		return derived;
	}
}
