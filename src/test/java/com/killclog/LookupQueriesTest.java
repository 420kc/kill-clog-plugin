package com.killclog;

import java.awt.image.BufferedImage;
import java.util.Collections;
import java.util.HashMap;
import org.junit.After;
import org.junit.Test;
import static org.junit.Assert.*;

public class LookupQueriesTest
{
	@After
	public void tearDown()
	{
		GimBadgeLoader.setGimBadges(null, null, null);
	}

	// Dylan 11/14: Dizana's quiver shows on the Combat Profile when the log holds it, or, for a log Kill Clog hasn't
	// seen, when the hiscores show a Sol Heredit kill.
	@Test
	public void dizanasQuiverIsHeldByTheLogOrASolHereditKill()
	{
		java.util.Map<String, java.util.List<ClogResult.ClogItem>> held = new HashMap<>();
		held.put("fortis_colosseum", Collections.singletonList(new ClogResult.ClogItem(PanelData.DIZANAS_QUIVER_ITEM_ID, 1, null)));
		ClogResult withQuiver = new ClogResult("test", held, Collections.emptyMap(), new HashMap<>(), null, null);
		HiscoreResult noKills = kills(0);
		assertTrue(LookupQueries.hasQuiver(noKills, withQuiver));
		assertTrue("an unsynced account's Sol Heredit kill", LookupQueries.hasQuiver(kills(3), null));
		assertFalse(LookupQueries.hasQuiver(noKills, clog(null)));
		assertFalse(LookupQueries.hasQuiver(null, null));

		// Maxed, the quiver joins the max cape as the infernal cape does: Dizana's max cape.
		assertEquals(PanelData.DIZANAS_QUIVER_ITEM_ID, LookupQueries.quiverItemId(kills(3), null));
		assertEquals(PanelData.DIZANAS_MAX_CAPE_ITEM_ID, LookupQueries.quiverItemId(kills(3, PanelData.MAX_TOTAL_LEVEL), null));
		assertEquals(PanelData.DIZANAS_MAX_CAPE_ITEM_ID, LookupQueries.quiverItemId(kills(0, PanelData.MAX_TOTAL_LEVEL), withQuiver));
		assertEquals(-1, LookupQueries.quiverItemId(kills(0, PanelData.MAX_TOTAL_LEVEL), null));
	}

	// The four awakened kills' tasks, as the game's list names them (Vardorvis Sleeper, Whispered, Leviathan Sleeper, Duke
	// Sucellus Sleeper): all four earn the ancient blood ornament kit, which only the last kill gives.
	@Test
	public void sanguineTorvaIsEachAwakenedKillTaskDone()
	{
		assertArrayEquals(new int[]{490, 499, 508, 517}, PanelData.AWAKENED_KILL_TASKS);
		assertEquals(net.runelite.api.gameval.ItemID.TORVA_HELM_SANGUINE, PanelData.SANGUINE_TORVA_FULL_HELM_ITEM_ID);
		for (int missing = -1; missing < 4; missing++)
		{
			int[] varps = new int[CaTasks.DONE_VARPS.length];
			for (int i = 0; i < 4; i++)
			{
				int task = PanelData.AWAKENED_KILL_TASKS[i];
				varps[task / 32] |= i == missing ? 0 : 1 << (task % 32);
			}
			CombatAchievementResult tasks = CombatAchievementResult.of(new java.util.EnumMap<>(CombatAchievementTier.class), null)
				.withTasks(varps, 0);
			assertEquals("missing " + missing, missing < 0, LookupQueries.sanguine(tasks));
		}
		assertFalse(LookupQueries.sanguine(null));
		assertFalse("tasks not known", LookupQueries.sanguine(
			CombatAchievementResult.of(new java.util.EnumMap<>(CombatAchievementTier.class), null)));
	}

	@Test
	public void eachPrestigeCapeIsTheItemItselfSoItsWikiLinkOpensItsPage()
	{
		// 11/15 review: the infernal max cape was 21284, its animation dummy, whose wiki lookup lands on the animation
		// item's page; the Combat Profile links each cape to the wiki now.
		assertEquals(net.runelite.api.gameval.ItemID.SKILLCAPE_MAX_INFERNALCAPE, PanelData.INFERNAL_MAX_CAPE_ITEM_ID);
		assertEquals(net.runelite.api.gameval.ItemID.SKILLCAPE_MAX, PanelData.MAX_CAPE_ITEM_ID);
		assertEquals(net.runelite.api.gameval.ItemID.INFERNAL_CAPE, PanelData.INFERNAL_CAPE_ITEM_ID);
		assertEquals(net.runelite.api.gameval.ItemID.SKILLCAPE_MAX_DIZANAS, PanelData.DIZANAS_MAX_CAPE_ITEM_ID);
		assertEquals(net.runelite.api.gameval.ItemID.DIZANAS_QUIVER_UNCHARGED, PanelData.DIZANAS_QUIVER_ITEM_ID);
		java.util.Map<String, Integer> zuk = new HashMap<>();
		zuk.put("TzKal-Zuk", 1);
		assertEquals(PanelData.INFERNAL_MAX_CAPE_ITEM_ID, LookupQueries.capeItemId(TestViews.hiscore(AccountType.REGULAR, zuk,
			new HashMap<>(), new HashMap<>(), new HashMap<>(), new HashMap<>(), PanelData.MAX_TOTAL_LEVEL, 0, 0, -1)));
	}

	private static HiscoreResult kills(int solHeredit)
	{
		return kills(solHeredit, 0);
	}

	private static HiscoreResult kills(int solHeredit, int totalLevel)
	{
		java.util.Map<String, Integer> kcs = new HashMap<>();
		kcs.put(ColosseumGlory.BOSS_NAME, solHeredit);
		return TestViews.hiscore(AccountType.REGULAR, kcs, new HashMap<>(), new HashMap<>(), new HashMap<>(),
			new HashMap<>(), totalLevel, 0, 0, -1);
	}

	@Test
	public void testProviderAccountMetadataWinsTooltipLabel()
	{
		HiscoreResult regularHiscore = hiscore(AccountType.REGULAR);
		ClogResult providerGimClog = clog(AccountType.GROUP_IRONMAN);

		assertEquals("Group Ironman",
			AccountBadgeResolver.label(LookupQueries.accountDisplay(regularHiscore, providerGimClog)));
	}

	@Test
	public void testHiscoreWinsWhenProviderTypeIsNotGroupIronman()
	{
		HiscoreResult ironHiscore = hiscore(AccountType.IRONMAN);
		ClogResult providerRegularClog = clog(AccountType.REGULAR);

		assertEquals("Ironman", AccountBadgeResolver.label(LookupQueries.accountDisplay(ironHiscore, providerRegularClog)));
	}

	@Test
	public void testProviderRegularDoesNotAddVisibleLabel()
	{
		ClogResult providerRegularClog = clog(AccountType.REGULAR);

		assertNull(AccountBadgeResolver.label(LookupQueries.accountDisplay(null, providerRegularClog)));
	}

	@Test
	public void testHiscoreAccountTypeUsedWhenClogHasNoMetadata()
	{
		HiscoreResult ironHiscore = hiscore(AccountType.IRONMAN);
		ClogResult noTypeClog = clog(null);

		assertEquals("Ironman", AccountBadgeResolver.label(LookupQueries.accountDisplay(ironHiscore, noTypeClog)));
	}

	@Test
	public void testSpecialHiscoreTableNamesRegularPure()
	{
		HiscoreResult pureHiscore = hiscore(AccountType.REGULAR, HiscoreTable.ONE_DEFENCE);

		assertEquals("Pure", AccountBadgeResolver.label(LookupQueries.accountDisplay(pureHiscore, null)));
	}

	@Test
	public void testSpecialHiscoreTableNamesRegularSkiller()
	{
		HiscoreResult skillerHiscore = hiscore(AccountType.REGULAR, HiscoreTable.SKILLER);

		assertEquals("Skiller", AccountBadgeResolver.label(LookupQueries.accountDisplay(skillerHiscore, null)));
	}

	@Test
	public void testSpecialHiscoreTableDoesNotOverrideIronman()
	{
		HiscoreResult ironHiscore = hiscore(AccountType.IRONMAN, HiscoreTable.ONE_DEFENCE);

		assertEquals("Ironman", AccountBadgeResolver.label(LookupQueries.accountDisplay(ironHiscore, null)));
	}

	@Test
	public void testSyncLineNullStaysHidden()
	{
		assertNull(LookupQueries.syncLine(null, true));
	}

	@Test
	public void theLastUpdateReadsOnThePlayersOwnClock()
	{
		java.util.TimeZone before = java.util.TimeZone.getDefault();
		java.util.Locale locale = java.util.Locale.getDefault();
		try
		{
			java.util.Locale.setDefault(java.util.Locale.ENGLISH);
			// 01:20 UTC on Oct 6 is 8:20 PM on Oct 5 in Chicago.
			java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("America/Chicago"));
			assertEquals("Oct 5 '25", LookupQueries.syncLine("2025-10-06 01:20:41", true).substring(0, 9));
			assertEquals("Oct 5", ClogSummaryTooltip.shortDate("2025-10-06 01:20:41"));
			java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"));
			assertEquals("Oct 6", ClogSummaryTooltip.shortDate("2025-10-06 01:20:41"));
			assertNull(ClogSummaryTooltip.shortDate("not a date"));
			assertTrue(LookupQueries.isSyncStale("2025-10-06 01:20:41", 90));
			assertTrue(LookupQueries.isSyncStale(null, 90));
		}
		finally
		{
			java.util.TimeZone.setDefault(before);
			java.util.Locale.setDefault(locale);
		}
	}

	@Test
	public void testProviderGroupIronBadgeComesFromModiconCache()
	{
		BufferedImage gim = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
		GimBadgeLoader.setGimBadges(gim, null, null);

		assertSame(gim, AccountBadgeResolver.badge(LookupQueries.accountDisplay(
			hiscore(AccountType.REGULAR),
			clog(AccountType.GROUP_IRONMAN))));
	}

	private static HiscoreResult hiscore(AccountType accountType)
	{
		return hiscore(accountType, HiscoreTable.STANDARD);
	}

	private static HiscoreResult hiscore(AccountType accountType, HiscoreTable table)
	{
		return TestViews.hiscore(
			accountType,
			table,
			Collections.emptyMap(),
			Collections.emptyMap(),
			Collections.emptyMap(),
			Collections.emptyMap(),
			Collections.emptyMap(),
			0,
			0,
			0,
			0);
	}

	private static ClogResult clog(AccountType accountType)
	{
		return new ClogResult(
			"test",
			Collections.emptyMap(),
			Collections.emptyMap(),
			new HashMap<>(),
			null,
			accountType);
	}

	@Test
	public void daysAgoCountsRealHours()
	{
		java.util.TimeZone before = java.util.TimeZone.getDefault();
		try
		{
			java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("America/Chicago"));
			java.time.Instant now = java.time.Instant.now();
			String almostADay = now.minus(java.time.Duration.ofMinutes(23 * 60 + 30)).toString();
			String overADay = now.minus(java.time.Duration.ofMinutes(24 * 60 + 30)).toString();
			assertFalse(LookupQueries.syncLine(almostADay, false).contains("ago"));
			assertTrue(LookupQueries.syncLine(overADay, false).endsWith("(1d ago)"));
			assertFalse(LookupQueries.isSyncStale(almostADay, 1));
			assertTrue(LookupQueries.isSyncStale(overADay, 1));
		}
		finally
		{
			java.util.TimeZone.setDefault(before);
		}
	}

	@Test
	public void theBossTotalCountsTheFracturedArchiveOnceWhetherOrNotItsRowIsOut()
	{
		// The panel lists the raid, so its hiscore row is one of the list's and counts once: 72/72, never 73. (Moved
		// here from the PvM Summary's tests when its raid rows became tiles; the total never depended on them.)
		java.util.Map<String, Integer> kills = new HashMap<>();
		kills.put(PanelData.TFA_HISCORE, 4);
		HiscoreResult withRaid = TestViews.hiscore(AccountType.REGULAR, kills, Collections.emptyMap(),
			Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(), 0, 0, 0, -1);
		assertTrue(PanelData.tfaListed());
		assertEquals(PanelData.bossCount(), LookupQueries.bossTotal(withRaid));
		HiscoreResult without = TestViews.hiscore(AccountType.REGULAR, Collections.emptyMap(), Collections.emptyMap(),
			Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(), 0, 0, 0, -1);
		assertEquals(PanelData.bossCount(), LookupQueries.bossTotal(without));
		assertEquals(PanelData.bossCount(), LookupQueries.bossTotal(null));
	}

	@Test
	public void theMostKilledBossIsTheFirstOfATie()
	{
		java.util.Map<String, Integer> kcs = new java.util.LinkedHashMap<>();
		kcs.put("Zulrah", 0);
		kcs.put("Vorkath", 50);
		kcs.put("Cerberus", 50);
		kcs.put("Kraken", 12);
		HiscoreResult result = TestViews.hiscore(AccountType.REGULAR, kcs, new HashMap<>(), new HashMap<>(),
			new HashMap<>(), new HashMap<>(), 0, 0, 0, -1);
		assertEquals("Vorkath", LookupQueries.getMostKilledBoss(result));
		kcs.put("Cerberus", 51);
		assertEquals("Cerberus", LookupQueries.getMostKilledBoss(TestViews.hiscore(AccountType.REGULAR, kcs,
			new HashMap<>(), new HashMap<>(), new HashMap<>(), new HashMap<>(), 0, 0, 0, -1)));
		kcs.replaceAll((boss, kc) -> 0);
		assertNull(LookupQueries.getMostKilledBoss(TestViews.hiscore(AccountType.REGULAR, kcs, new HashMap<>(),
			new HashMap<>(), new HashMap<>(), new HashMap<>(), 0, 0, 0, -1)));
	}
}
