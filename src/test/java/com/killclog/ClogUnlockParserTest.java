package com.killclog;

import org.junit.Test;
import static org.junit.Assert.*;

public class ClogUnlockParserTest
{
	@Test
	public void testParsesCollectionLogUnlockMessage()
	{
		assertEquals("Magus vestige", ClogUnlockParser.parseItemName(
			"New item added to your collection log: Magus vestige"));
	}

	@Test
	public void testParsesTaggedCollectionLogUnlockMessage()
	{
		assertEquals("Scurry", ClogUnlockParser.parseItemName(
			"<col=ff0000>New item added to your collection log: Scurry.</col>"));
	}

	@Test
	public void testIgnoresOtherGameMessages()
	{
		assertNull(ClogUnlockParser.parseItemName(
			"You have completed an elite Combat Achievement task."));
	}

	@Test
	public void testParsesClanBroadcastWithCountsAndNbsp()
	{
		// Verbatim shape from the 2026-07-16 client log: rank icon tag,
		// non-breaking space in the RSN, live counts in the tail.
		ClogUnlockParser.BroadcastUnlock unlock = ClogUnlockParser.parseClanBroadcast(
			"<img=2> 420 kc received a new collection log item: Venator tooth (1186/1706)");
		assertNotNull(unlock);
		assertEquals("420 kc", unlock.playerName);
		assertEquals("Venator tooth", unlock.itemName);
		assertEquals(1186, unlock.obtained);
		assertEquals(1706, unlock.total);
	}

	@Test
	public void testParsesClanBroadcastWithoutCounts()
	{
		ClogUnlockParser.BroadcastUnlock unlock = ClogUnlockParser.parseClanBroadcast(
			"Some Player received a new collection log item: Magus vestige");
		assertNotNull(unlock);
		assertEquals("Some Player", unlock.playerName);
		assertEquals("Magus vestige", unlock.itemName);
		assertEquals(-1, unlock.obtained);
		assertEquals(-1, unlock.total);
	}

	@Test
	public void testParsesKillCountMessages()
	{
		ClogUnlockParser.KillContext kc = ClogUnlockParser.parseKillCount(
			"Your Maggot King kill count is: <col=ff0000>421</col>");
		assertNotNull(kc);
		assertEquals("Maggot King", kc.boss);
		assertEquals(421, kc.kc);

		ClogUnlockParser.KillContext raid = ClogUnlockParser.parseKillCount(
			"Your completed <col=ff0000>Chambers of Xeric</col> count is: <col=ff0000>1,234</col>");
		assertNotNull(raid);
		assertEquals("Chambers of Xeric", raid.boss);
		assertEquals(1234, raid.kc);

		assertNull(ClogUnlockParser.parseKillCount(
			"New item added to your collection log: Venator tooth"));
	}

	@Test
	public void aCountInTheGamesColorMacroReadsAsInAColorTag()
	{
		// A lap count in the macro as RuneLite's own tests have it since 8/30; the game still writes counts with the tag.
		ClogUnlockParser.KillContext lap = ClogUnlockParser.parseKillCount(
			"Your Prifddinas Agility Course lap count is: @mes_hl_red@2</col>.");
		assertNotNull(lap);
		assertEquals("Prifddinas Agility Course", lap.boss);
		assertEquals(2, lap.kc);

		ClogUnlockParser.KillContext raid = ClogUnlockParser.parseKillCount(
			"Your completed @mes_hl_red@Chambers of Xeric</col> count is: @mes_hl_red@1,234</col>.");
		assertNotNull(raid);
		assertEquals("Chambers of Xeric", raid.boss);
		assertEquals(1234, raid.kc);

		assertNull(ClogUnlockParser.parseKillCount("Your Maggot King kill count is: 421</col>."));
	}

	@Test
	public void aLineWithNoCountWordsIsNoKillCount()
	{
		// A random event's reward, as RuneLite's testReward has it, and a streak in the macro: no boss, no kill.
		assertNull(ClogUnlockParser.parseKillCount("Your reward is: <col=ff0000>1</col> x <col=ff0000>Kebab</col>."));
		assertNull(ClogUnlockParser.parseKillCount("Your current streak is: @mes_hl_red@3</col>."));
		// A count word, or a completion before the name, still reads.
		assertNotNull(ClogUnlockParser.parseKillCount("Your Barrows chest count is: <col=ff0000>12</col>."));
		assertNotNull(ClogUnlockParser.parseKillCount("Your subdued <col=ff0000>Wintertodt</col> count is: <col=ff0000>5</col>."));
		// A completion before the name with no count word after it, as RuneLite's own fixture has it.
		ClogUnlockParser.KillContext challenge = ClogUnlockParser.parseKillCount(
			"Your completion count for TzHaar-Ket-Rak's First Challenge is: <col=ff0000>3</col>.");
		assertNotNull(challenge);
		assertEquals("TzHaar-Ket-Rak's First Challenge", challenge.boss);
	}

	@Test
	public void aMissedClueCountIsNoKill()
	{
		// It counts clues left unlooted, and the next item would take it as its kill.
		assertNull(ClogUnlockParser.parseKillCount("Your missed hard clue count is: <col=ff0000>142</col>."));
		assertNull(ClogUnlockParser.parseKillCount("Your missed elite clue count is: @mes_hl_red@64</col>."));
	}

	@Test
	public void anUnlockLineInTheGamesColorMacroKeepsItsItem()
	{
		// RuneLite's tag stripping leaves a macro, so an unlock line the game moved to one would name no item.
		assertEquals("Dragon pickaxe",
			ClogUnlockParser.parseItemName("New item added to your collection log: @mes_hl_red@Dragon pickaxe</col>"));
		assertEquals("dragon pickaxe", ClogUnlockParser.normalizeItemName("@mes_hl_red@Dragon  pickaxe</col>"));
		// Every macro goes, digits in its name too, and an @ that opens none stays.
		assertEquals("Dragon pickaxe",
			ClogUnlockParser.parseItemName("New item added to your collection log: @gr1@Dragon @mes_hl_red@pickaxe</col>"));
		assertEquals("me@there you@here", ClogUnlockParser.parseItemName("New item added to your collection log: me@there you@here"));
	}

	@Test
	public void testIgnoresOtherClanBroadcasts()
	{
		assertNull(ClogUnlockParser.parseClanBroadcast(
			"Some Player has reached a total level of 2000."));
		assertNull(ClogUnlockParser.parseClanBroadcast(
			"Some Player has received a drop: Dragon pickaxe (1,504,819 coins)."));
	}
}
