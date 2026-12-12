package com.killclog;

import java.util.*;
import javax.annotation.*;
import lombok.*;

/**
 * Parsed hiscore data for a player. Every projection (withRow, withKill, withRanks) is one constructor call over all
 * the fields, so a field added later can't be left out of one.
 */
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@With(AccessLevel.PRIVATE)
public class HiscoreResult
{
	/** No ranks, and none known: what a projection shows when its leaderboard is missing. */
	// Empty maps that answer a null name as missing (-1), as a row without ranks always has; Map.of() would throw.
	private static final HiscoreResult NO_RANKS = new HiscoreResult(null, HiscoreTable.STANDARD, Collections.emptyMap(),
		Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(),
		Collections.emptyMap(), Collections.emptyMap(), 0, -1, 0, -1, false, false, null, null);

	@Getter
	private final AccountType accountType;
	@Getter(AccessLevel.PACKAGE)
	private final HiscoreTable hiscoreTable;
	@Getter
	private final Map<String, Integer> bossKills;
	private final Map<String, Integer> bossRanks;
	private final Map<String, Integer> activityScores;
	private final Map<String, Integer> activityRanks;
	private final Map<String, Integer> skillLevels;
	private final Map<String, Integer> skillRanks;
	private final Map<String, Long> skillXps;
	@Getter
	private final int totalLevel;
	@Getter
	private final long totalXp;
	/** Unrounded, so the Combat Summary can show what RuneLite's Hiscore panel calls Exact Combat Level. */
	@Getter
	private final double combatLevelExact;
	@Getter
	private final int overallRank;
	@Getter(AccessLevel.PACKAGE)
	private final boolean rankDataAvailable;

	/** Another leaderboard's row that trails this player's stats, like a Hardcore's after the death. */
	@Getter(AccessLevel.PACKAGE)
	private final boolean frozen;

	/**
	 * Whether this lookup's own answers make the account an Ironman now: true when its Ironman row was
	 * level with the regular one or ahead of it, or RuneLite named the type, false when the Ironman row
	 * trailed, and null when either board didn't answer. It stays with the lookup, so later caches can't
	 * change it.
	 */
	@Getter(AccessLevel.PACKAGE)
	@Setter(AccessLevel.PACKAGE)
	@With(AccessLevel.NONE)
	private Boolean ironmanNow;

	/** Whether this lookup's Hardcore row trails its Ironman row: the account died as a Hardcore, then played on as an
	 *  Ironman. False when level, null when either board didn't answer. */
	@Getter(AccessLevel.PACKAGE)
	@Setter(AccessLevel.PACKAGE)
	@With(AccessLevel.NONE)
	private Boolean diedAsHardcore;

	public HiscoreResult(AccountType accountType, HiscoreTable hiscoreTable,
		Map<String, Integer> bossKills, Map<String, Integer> bossRanks,
		Map<String, Integer> activityScores, Map<String, Integer> activityRanks,
		Map<String, Integer> skillLevels, Map<String, Integer> skillRanks,
		Map<String, Long> skillXps, int totalLevel, long totalXp,
		double combatLevel, int overallRank)
	{
		this(accountType, hiscoreTable != null ? hiscoreTable : HiscoreTable.STANDARD, orEmpty(bossKills),
			orEmpty(bossRanks), orEmpty(activityScores), orEmpty(activityRanks), orEmpty(skillLevels), orEmpty(skillRanks),
			orEmpty(skillXps), totalLevel, totalXp, combatLevel, overallRank, true, false, null, null);
	}

	private static <V> Map<String, V> orEmpty(@Nullable Map<String, V> map)
	{
		return map != null ? map : Collections.emptyMap();
	}

	/** The whole combat level every cell and comparison uses. */
	public int getCombatLevel()
	{
		return (int) Math.floor(combatLevelExact);
	}

	public int getKc(String bossName)
	{
		return bossKills.getOrDefault(bossName, -1);
	}

	/** Whether the hiscores carry this boss's row at all, ranked or not: a new boss's is there from Jagex's update. */
	boolean hasBossRow(String bossName)
	{
		return bossKills.containsKey(bossName);
	}

	/** Another leaderboard's whole row under this player's own type and table, so a Hardcore
	 *  who died reads their Hardcore stats as they stood at the death. */
	HiscoreResult withRow(HiscoreResult row)
	{
		return new HiscoreResult(accountType, hiscoreTable, row.bossKills, row.bossRanks, row.activityScores,
			row.activityRanks, row.skillLevels, row.skillRanks, row.skillXps, row.totalLevel, row.totalXp,
			row.combatLevelExact, row.overallRank, row.rankDataAvailable, row.totalXp < totalXp, ironmanNow, diedAsHardcore);
	}

	/** This row with a boss's count as the game just stated it, when that is higher: the hiscores catch up later. */
	HiscoreResult withKill(String bossName, int kc)
	{
		if (kc <= getKc(bossName))
		{
			return this;
		}
		Map<String, Integer> kills = new LinkedHashMap<>(bossKills);
		kills.put(bossName, kc);
		return withBossKills(kills);
	}

	/** A display-only projection. A missing table blanks ranks, never stats or identity. */
	HiscoreResult withRanks(HiscoreResult ranks)
	{
		HiscoreResult r = ranks != null ? ranks : NO_RANKS;
		return new HiscoreResult(accountType, hiscoreTable, bossKills, r.bossRanks, activityScores, r.activityRanks,
			skillLevels, r.skillRanks, skillXps, totalLevel, totalXp, combatLevelExact, r.overallRank,
			r.rankDataAvailable, false, ironmanNow, diedAsHardcore);
	}

	public int getRank(String bossName)
	{
		return bossRanks.getOrDefault(bossName, -1);
	}

	public int getActivityScore(String name)
	{
		return activityScores.getOrDefault(name, -1);
	}

	public int getActivityRank(String name)
	{
		return activityRanks.getOrDefault(name, -1);
	}

	public int getSkillLevel(String name)
	{
		return skillLevels.getOrDefault(name, -1);
	}

	public int getSkillRank(String name)
	{
		return skillRanks.getOrDefault(name, -1);
	}

	public long getSkillXp(String name)
	{
		return skillXps.getOrDefault(name, -1L);
	}
}
