package com.killclog;

import java.util.*;

/** One player's Collection Log as {@link LocalClogCache} keeps it on disk, a JSON file per player. */
class PlayerClogData implements Cloneable
{
	String playerName;
	String lastChanged;
	// The account whose own log this is, by its hash: a file loads only under its own name, <hash>.json
	// (LocalClogCache.load), so a name change can't move a log to another account. Null for a lookup.
	String ownerHash;
	AccountType providerAccountType;
	int uniqueObtained = -1;
	int uniqueTotal = -1;
	// The Barbarian Assault page's High-level Gambles, as the game's varbit counts them; -1 until read.
	int highGambles = -1;
	// The counts only the game's own pages show (PageCounts), label to count, the newest reading; null until one.
	Map<String, Integer> pageCounts;
	// The ones read since killclog.com last took a sync: only these go, so another PC's older reading never replaces a
	// newer one there. Null when none.
	Set<String> pageCountsUnsent;
	Map<String, List<Integer>> categories;
	Map<String, List<ClogResult.ClogItem>> obtained;
	List<PendingClogUnlock> pendingUnlocks;
	/**
	 * Whether this client completed the full Collection Log Search walk. False (and a missing or null field in an
	 * older file) keeps provider-only and live-unlock-only stores in setup.
	 * The name is the one every saved log carries, so it stays as it is.
	 */
	boolean firstPartySetupComplete;
	// Hardcore Worlds: the character's total XP and the game's own Collection Log count as last seen there, and when
	// a reset started this log over and at what XP (null and 0 for the first run). Both are the highest reading that
	// stood, and a reset is read against them (LocalClogCache.startOverOnReset).
	long overallXp;
	int runCount;
	String runStartedAt;
	long runStartXp;

	/** Every field as it stands; the caller copies the collections it must not share. */
	@Override
	protected PlayerClogData clone()
	{
		try
		{
			return (PlayerClogData) super.clone();
		}
		catch (CloneNotSupportedException e)
		{
			throw new AssertionError(e);
		}
	}
}
