package com.killclog;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

public class ClogResultTest
{
	@Test
	public void testRuneProfileWinnerKeepsFallbackAccountMetadata()
	{
		ClogResult temple = result(
			"TempleName",
			1,
			10,
			Collections.singletonMap("boss", Arrays.asList(new ClogResult.ClogItem(1, 1, null))),
			"2026-05-31 12:00:00",
			AccountType.GROUP_IRONMAN);

		Map<String, List<ClogResult.ClogItem>> rpItems = new HashMap<>();
		rpItems.put("boss", Arrays.asList(
			new ClogResult.ClogItem(1, 1, null),
			new ClogResult.ClogItem(2, 1, null),
			new ClogResult.ClogItem(3, 1, null),
			new ClogResult.ClogItem(4, 1, null),
			new ClogResult.ClogItem(5, 1, null),
			new ClogResult.ClogItem(6, 1, null),
			new ClogResult.ClogItem(7, 1, null)));
		ClogResult rp = result("RuneProfileName", 7, 10, rpItems, null, null);
		rp.markItemResolved(7, "Item 7");

		ClogResult picked = ClogResult.pickFullerProvider(temple, rp);

		assertEquals("RuneProfileName", picked.getPlayerName());
		assertEquals(7, picked.getUniqueObtained());
		assertEquals(Arrays.asList(1, 2, 3, 4, 5, 6, 7),
			ids(picked.getObtainedItems().get("boss")));
		assertNull(picked.getLastChanged());
		assertEquals(AccountType.GROUP_IRONMAN, picked.getProviderAccountType());
		assertTrue(picked.isItemResolved(7));
	}

	@Test
	public void testRuneProfileWinnerKeepsOwnProviderAccountMetadata()
	{
		ClogResult temple = result(
			"TempleName",
			1,
			10,
			Collections.singletonMap("boss", Arrays.asList(new ClogResult.ClogItem(1, 1, null))),
			"2026-05-31 12:00:00",
			AccountType.GROUP_IRONMAN);
		ClogResult rp = result(
			"RuneProfileName",
			2,
			10,
			Collections.singletonMap("boss", Arrays.asList(new ClogResult.ClogItem(2, 1, null),
				new ClogResult.ClogItem(3, 1, null))),
			null,
			AccountType.HARDCORE_GROUP_IRONMAN);

		ClogResult picked = ClogResult.pickFullerProvider(temple, rp);

		assertEquals("RuneProfileName", picked.getPlayerName());
		assertEquals(AccountType.HARDCORE_GROUP_IRONMAN, picked.getProviderAccountType());
	}

	// The fuller log wins by any margin, as on the website (Dylan 2026-10-27; TempleOSRS's old five-item lead is gone),
	// by the items it lists whatever count it states, and TempleOSRS wins a tie. The shared cases (LogChoiceCasesTest)
	// hold the rest of the rule.
	@Test
	public void testFullerProviderWinsByOneAndTempleWinsTie()
	{
		ClogResult temple = result(
			"TempleName",
			1,
			10,
			Collections.singletonMap("boss", Arrays.asList(new ClogResult.ClogItem(1, 1, null))),
			"2026-05-31 12:00:00",
			AccountType.IRONMAN);
		ClogResult rp = result(
			"RuneProfileName",
			1,
			10,
			Collections.singletonMap("boss", Arrays.asList(new ClogResult.ClogItem(2, 1, null),
				new ClogResult.ClogItem(3, 1, null))),
			null,
			null);

		assertEquals("RuneProfileName", ClogResult.pickFullerProvider(temple, rp).getPlayerName());
		rp = result("RuneProfileName", 9, 10,
			Collections.singletonMap("boss", Arrays.asList(new ClogResult.ClogItem(2, 1, null))), null, null);
		ClogResult tie = ClogResult.pickFullerProvider(temple, rp);
		assertEquals("TempleName", tie.getPlayerName());
		assertEquals("2026-05-31 12:00:00", tie.getLastChanged());
	}

	// pickFullest: the combine with the player's sync. Fullest leads, ties prefer the
	// player's own sync -- and a partial sync must never shrink the profile
	// below what providers prove.

	@Test
	public void testPartialSyncNeverShrinksBelowProviders()
	{
		// The killclog side carries a HIGHER varp counter (the account's true
		// unique count rides even a six-item partial payload) but fewer
		// actual items - the coverage race must count items, not varps.
		ClogResult provider = result("Provider", 1189, 1561,
			Collections.singletonMap("boss", Arrays.asList(
				new ClogResult.ClogItem(1, 1, null),
				new ClogResult.ClogItem(2, 1, null),
				new ClogResult.ClogItem(3, 1, null),
				new ClogResult.ClogItem(4, 1, null),
				new ClogResult.ClogItem(5, 1, null))),
			"2026-08-03 12:00:00", AccountType.REGULAR);
		ClogResult killclog = result("420 kc", 1500, 1561,
			Collections.singletonMap("abyssal_sire", Arrays.asList(
				new ClogResult.ClogItem(6, 1, null),
				new ClogResult.ClogItem(7, 1, null))),
			null, null).withSources(false, false, true);

		ClogResult picked = ClogResult.pickFullest(provider, killclog);

		assertEquals("Provider", picked.getPlayerName());
		assertEquals(1189, picked.getUniqueObtained());
		assertTrue("killclog returned data, provenance records it", picked.isFromKillclog());
	}

	@Test
	public void testProviderWinnerKeepsTheSyncsGroupIdentity()
	{
		ClogResult provider = result("Provider", 5, 10,
			Collections.singletonMap("boss", Arrays.asList(
				new ClogResult.ClogItem(1, 1, null),
				new ClogResult.ClogItem(2, 1, null))),
			"2026-08-03 12:00:00", AccountType.GROUP_IRONMAN);
		ClogResult killclog = result("Synced", 2, 10,
			Collections.singletonMap("boss", Collections.singletonList(
				new ClogResult.ClogItem(3, 1, null))),
			null, AccountType.HARDCORE_GROUP_IRONMAN).withSources(false, false, true);

		ClogResult picked = ClogResult.pickFullest(provider, killclog);

		assertEquals("Provider", picked.getPlayerName());
		assertTrue(picked.isFromKillclog());
		assertEquals(AccountType.HARDCORE_GROUP_IRONMAN, picked.getProviderAccountType());
	}

	@Test
	public void testFullSyncBeatsStaleProviderAndKeepsFallbackAccountType()
	{
		ClogResult provider = result("Provider", 1100, 1561,
			Collections.singletonMap("boss", Arrays.asList(new ClogResult.ClogItem(1, 1, null))),
			"2026-08-01 12:00:00", AccountType.IRONMAN);
		ClogResult killclog = result("420 kc", 1189, 1561,
			Collections.singletonMap("boss", Arrays.asList(
				new ClogResult.ClogItem(2, 1, null),
				new ClogResult.ClogItem(3, 1, null))),
			"2026-08-03 12:00:00", null).withSources(false, false, true);

		ClogResult picked = ClogResult.pickFullest(provider, killclog);

		assertEquals("420 kc", picked.getPlayerName());
		assertTrue(picked.isFromKillclog());
		assertEquals("winner without a type borrows the provider's",
			AccountType.IRONMAN, picked.getProviderAccountType());
	}

	@Test
	public void testTiePrefersTheSync()
	{
		ClogResult provider = result("Provider", 1189, 1561,
			Collections.singletonMap("boss", Arrays.asList(new ClogResult.ClogItem(1, 1, null))),
			"2026-08-03 12:00:00", null);
		ClogResult killclog = result("420 kc", 1189, 1561,
			Collections.singletonMap("boss", Arrays.asList(new ClogResult.ClogItem(2, 1, null))),
			null, null).withSources(false, false, true);

		ClogResult picked = ClogResult.pickFullest(provider, killclog);

		assertEquals("420 kc", picked.getPlayerName());
		assertTrue(picked.isFromKillclog());
	}

	@Test
	public void testFullestCombineNullLegs()
	{
		ClogResult provider = result("Provider", 5, 10,
			Collections.singletonMap("boss", Arrays.asList(new ClogResult.ClogItem(1, 1, null))),
			null, null);
		ClogResult killclog = result("420 kc", 5, 10,
			Collections.singletonMap("boss", Arrays.asList(new ClogResult.ClogItem(2, 1, null))),
			null, null).withSources(false, false, true);

		ClogResult providerOnly = ClogResult.pickFullest(provider, null);
		assertEquals("Provider", providerOnly.getPlayerName());
		assertFalse(providerOnly.isFromKillclog());
		ClogResult kcOnly = ClogResult.pickFullest(null, killclog);
		assertEquals("420 kc", kcOnly.getPlayerName());
		assertTrue(kcOnly.isFromKillclog());
		assertNull(ClogResult.pickFullest(null, null));
	}

	@Test
	public void testDuplicateHeavyPartialCannotOutcountDistinctItems()
	{
		// Three distinct items fanned across three categories each (nine
		// entries) vs five distinct items. Neither carries game counters, so
		// coverage falls back to counting -- which must count DISTINCT ids.
		Map<String, List<ClogResult.ClogItem>> kcItems = new HashMap<>();
		for (String cat : Arrays.asList("a", "b", "c"))
		{
			kcItems.put(cat, Arrays.asList(
				new ClogResult.ClogItem(1, 1, null),
				new ClogResult.ClogItem(2, 1, null),
				new ClogResult.ClogItem(3, 1, null)));
		}
		ClogResult killclog = new ClogResult("420 kc", kcItems,
			new HashMap<>(), new HashMap<>(), null, null);

		Map<String, List<ClogResult.ClogItem>> providerItems = new HashMap<>();
		providerItems.put("boss", Arrays.asList(
			new ClogResult.ClogItem(10, 1, null),
			new ClogResult.ClogItem(11, 1, null),
			new ClogResult.ClogItem(12, 1, null),
			new ClogResult.ClogItem(13, 1, null),
			new ClogResult.ClogItem(14, 1, null)));
		ClogResult provider = new ClogResult("Provider", providerItems,
			new HashMap<>(), new HashMap<>(), null, null);

		ClogResult picked = ClogResult.pickFullest(provider, killclog);
		assertEquals("5 distinct beats 3 distinct, despite 9 entries",
			"Provider", picked.getPlayerName());
	}

	@Test
	public void testCombinesNeverMutateCachedInstances()
	{
		// Cached provider objects are shared by overlapping lookups whose
		// legs can resolve differently, so combines must return copies and
		// leave the cached instance untouched.
		ClogResult temple = result("TempleName", 9, 10,
			Collections.singletonMap("boss", Arrays.asList(new ClogResult.ClogItem(1, 1, null))),
			"2026-08-03 12:00:00", null).withSources(true, false, false);
		ClogResult killclog = result("420 kc", 3, 10,
			Collections.singletonMap("boss", Arrays.asList(new ClogResult.ClogItem(2, 1, null))),
			null, null).withSources(false, false, true);

		// Combine A: killclog participates (equal coverage, the sync wins).
		ClogResult a = ClogResult.pickFullest(ClogResult.pickFullerProvider(temple, null), killclog);
		assertNotSame(temple, a);
		assertTrue(a.isFromKillclog());
		assertTrue(a.isFromTemple());

		// Combine B: provider-only race reusing the same cached instance.
		ClogResult b = ClogResult.pickFullerProvider(temple, null);
		assertNotSame(temple, b);
		assertFalse(b.isFromKillclog());

		// Combine C: putting the same Temple result in the second slot must
		// preserve its source stamp, not relabel it from argument position.
		ClogResult c = ClogResult.pickFullest(null, temple);
		assertNotSame(temple, c);
		assertTrue(c.isFromTemple());
		assertFalse(c.isFromKillclog());

		// The cached instance retains only its boundary stamp, and each
		// combine's copy keeps its own union without mutating that instance.
		assertTrue(temple.isFromTemple());
		assertFalse(temple.isFromRuneProfile());
		assertFalse(temple.isFromKillclog());
		assertTrue(a.isFromKillclog());
		assertFalse(b.isFromKillclog());

		// Shared name-resolution cache is the one deliberate cross-copy seam:
		// copies of the same cached source share one concurrent name map.
		b.markItemResolved(99, "Shared Name");
		assertEquals("Shared Name", c.getItemName(99));
	}

	@Test
	public void testFullestCombineCarriesProviderProvenance()
	{
		ClogResult temple = result("TempleName", 3, 10,
			Collections.singletonMap("boss", Arrays.asList(new ClogResult.ClogItem(1, 1, null))),
			"2026-08-03 12:00:00", null).withSources(true, false, false);
		ClogResult providerWinner = ClogResult.pickFullerProvider(temple, null);
		ClogResult killclog = result("420 kc", 9, 10,
			Collections.singletonMap("boss", Arrays.asList(new ClogResult.ClogItem(2, 1, null))),
			null, null).withSources(false, false, true);

		ClogResult picked = ClogResult.pickFullest(providerWinner, killclog);

		assertEquals("420 kc", picked.getPlayerName());
		assertTrue(picked.isFromKillclog());
		assertTrue("temple fed the race, provenance survives the combine", picked.isFromTemple());
		assertFalse(picked.isFromRuneProfile());
	}

	@Test
	public void testUnmarkedLocalResultNeverGainsSourceFromArgumentPosition()
	{
		ClogResult local = result("Local", 3, 10,
			Collections.singletonMap("boss", Collections.singletonList(
				new ClogResult.ClogItem(1, 1, null))), null, null);

		ClogResult providerSlot = ClogResult.pickFullerProvider(local, null);
		ClogResult killclogSlot = ClogResult.pickFullest(null, local);
		for (ClogResult picked : Arrays.asList(providerSlot, killclogSlot))
		{
			assertFalse(picked.isFromTemple());
			assertFalse(picked.isFromRuneProfile());
			assertFalse(picked.isFromKillclog());
		}
	}

	@Test
	public void testLocalSourceSurvivesCombinesWithoutClaimingWebPublication()
	{
		ClogResult original = result("Local", 1, 10,
			Collections.singletonMap("boss", Collections.singletonList(
				new ClogResult.ClogItem(1, 1, null))), null, null);
		ClogResult local = original.withLocalSource(true);
		ClogResult provider = result("Provider", 2, 10,
			Collections.singletonMap("boss", Arrays.asList(
				new ClogResult.ClogItem(1, 1, null), new ClogResult.ClogItem(2, 1, null))),
			null, null).withSources(true, false, false);
		for (ClogResult combined : Arrays.asList(
			ClogResult.pickFullerProvider(provider, local), ClogResult.pickFullerProvider(local, null),
			ClogResult.pickFullest(provider, local), ClogResult.pickFullest(local, provider),
			ClogResult.pickFullest(null, local), ClogResult.pickFullest(local, null)))
		{
			assertTrue(combined.isFromLocal());
			assertFalse(combined.isFromKillclog());
		}
		assertFalse("stamping must not mutate a shared result", original.isFromLocal());
		assertFalse(provider.isFromLocal());
	}

	@Test
	public void testAllStampedSourcesSurviveBothCombines()
	{
		ClogResult temple = result("Temple", 5, 10,
			Collections.singletonMap("boss", Collections.singletonList(
				new ClogResult.ClogItem(1, 1, null))), null, null)
			.withSources(true, false, false);
		ClogResult runeProfile = result("RuneProfile", 12, 10,
			Collections.singletonMap("boss", Collections.singletonList(
				new ClogResult.ClogItem(2, 1, null))), null, null)
			.withSources(false, true, false);
		ClogResult killclog = result("Kill Clog", 20, 10,
			Collections.singletonMap("boss", Collections.singletonList(
				new ClogResult.ClogItem(3, 1, null))), null, null)
			.withSources(false, false, true);

		ClogResult picked = ClogResult.pickFullest(
			ClogResult.pickFullerProvider(temple, runeProfile), killclog);
		assertTrue(picked.isFromTemple());
		assertTrue(picked.isFromRuneProfile());
		assertTrue(picked.isFromKillclog());
	}

	@Test
	public void aFullerProviderLogKeepsTheSyncsKills()
	{
		// A fresh install's sync holds few items, so TempleOSRS's log leads; the kills the sync knows still show.
		ClogResult temple = new ClogResult("Friend", Map.of("page", List.of(new ClogResult.ClogItem(1, 1, null),
			new ClogResult.ClogItem(2, 1, null), new ClogResult.ClogItem(3, 1, null))), Map.of(), new HashMap<>(), null, null)
			.withSources(true, false, false);
		ClogResult sync = new ClogResult("Friend", Map.of("page", List.of(
			new ClogResult.ClogItem(1, 1, null, 3116, "The Corrupted Gauntlet"))), Map.of(), new HashMap<>(), null, null)
			.withSources(false, false, true);
		sync.setHighGambles(7);
		ClogResult picked = ClogResult.pickFullest(temple, sync);
		assertEquals(3, picked.allObtained().size());
		assertEquals(3116, picked.allObtained().get(0).getObtainedAtKc());
		assertEquals("and what else only the sync knows comes with them", 7, picked.getHighGambles());
		assertEquals("the cached answers stay as they came", 0, temple.allObtained().get(0).getObtainedAtKc());
	}

	@Test
	public void aSyncLendsALogOnlyTheKillsItLacks()
	{
		ClogResult own = new ClogResult("Me", Map.of("page", List.of(new ClogResult.ClogItem(1, 1, "2026-01-01", 0, null),
			new ClogResult.ClogItem(2, 3, null, 50, "Zulrah"))), Map.of(), new HashMap<>(), null, null)
			.withLocalSource(true);
		ClogResult sync = new ClogResult("Other", Map.of("elsewhere", List.of(
			new ClogResult.ClogItem(1, 9, "2025-05-05", 3116, "The Corrupted Gauntlet"),
			new ClogResult.ClogItem(2, 3, null, 99, "Vorkath"), new ClogResult.ClogItem(3, 1, null, 5, "Scorpia"),
			// A second record of an item never moves the kill the first one gave.
			new ClogResult.ClogItem(1, 9, null, 7, "Zulrah"))),
			Map.of(), new HashMap<>(), "2026-12-08", AccountType.IRONMAN).withSources(false, false, true);
		sync.setUniqueObtained(900);
		ClogResult shown = own.withKillsFrom(sync);
		assertEquals(Map.of("page", List.of(new ClogResult.ClogItem(1, 1, "2026-01-01", 3116, "The Corrupted Gauntlet"),
			new ClogResult.ClogItem(2, 3, null, 50, "Zulrah"))), shown.getObtainedItems());
		assertEquals("Me", shown.getPlayerName());
		assertEquals(-1, shown.getUniqueObtained());
		assertNull(shown.getLastChanged());
		assertNull(shown.getProviderAccountType());
		assertTrue(shown.isFromLocal());
		assertFalse("lending a kill makes the sync no source of the log", shown.isFromKillclog());
		assertEquals("the log lent to is never changed", 0, own.allObtained().get(0).getObtainedAtKc());
		assertSame("nothing to lend leaves the log as it was", shown, shown.withKillsFrom(sync));

		ClogResult marked = own.withSources(true, true, true).withKillsFrom(sync);
		assertTrue("a copy keeps every source its log had",
			marked.isFromTemple() && marked.isFromRuneProfile() && marked.isFromKillclog() && marked.isFromLocal());
	}

	@Test
	public void anItemFilledFromAnEarlierRecordKeepsItsOwnDateAndKill()
	{
		ClogResult.ClogItem earlier = new ClogResult.ClogItem(1, 1, "2025-05-05", 40, "Zulrah");
		assertEquals(new ClogResult.ClogItem(1, 2, "2026-01-01", 99, "Vorkath"),
			new ClogResult.ClogItem(1, 2, "2026-01-01", 99, "Vorkath").filledFrom(earlier));
		assertEquals("what it doesn't know comes from the earlier record, the count and its boss together",
			new ClogResult.ClogItem(1, 2, "2025-05-05", 40, "Zulrah"), new ClogResult.ClogItem(1, 2, null).filledFrom(earlier));
		ClogResult.ClogItem alone = new ClogResult.ClogItem(1, 2, null);
		assertSame(alone, alone.filledFrom(null));
	}

	@Test
	public void ofTwoRecordsOfAnItemTheEarlierDatedLeadsWhicheverIsAskedFirst()
	{
		ClogResult.ClogItem early = new ClogResult.ClogItem(1, 1, "2024-01-01 00:00:00");
		ClogResult.ClogItem late = new ClogResult.ClogItem(1, 1, "2026-06-01 00:00:00", 57, "Zulrah");
		ClogResult.ClogItem bare = new ClogResult.ClogItem(1, 1, null);
		ClogResult.ClogItem unreadable = new ClogResult.ClogItem(1, 1, "last month");
		for (ClogResult.ClogItem led : List.of(early.earlier(late), late.earlier(early)))
		{
			assertEquals("2024-01-01 00:00:00", led.getDate());
			assertEquals("the kill only the other knew", 57, led.getObtainedAtKc());
		}
		assertEquals("2026-06-01 00:00:00", bare.earlier(late).getDate());
		assertEquals("2026-06-01 00:00:00", late.earlier(bare).getDate());
		assertEquals("a date nothing reads gives way", "2024-01-01 00:00:00", unreadable.earlier(early).getDate());
		assertEquals("2024-01-01 00:00:00", early.earlier(unreadable).getDate());
		assertNull(bare.earlier(bare).getDate());
	}

	// A sync known whole after TempleOSRS's fuller log last changed: what the shared cases can't say of it.
	private static ClogResult items(String name, int count, String lastChanged)
	{
		List<ClogResult.ClogItem> held = new ArrayList<>();
		for (int id = 1; id <= count; id++)
		{
			held.add(new ClogResult.ClogItem(id, 1, null));
		}
		return result(name, count, 10, Collections.singletonMap("boss", held), lastChanged, null);
	}

	private static ClogResult wholeSync(int count, String day)
	{
		ClogResult sync = items("Sync", count, null);
		sync.wholeOn = day;
		return sync.withSources(false, false, true);
	}

	@Test
	public void anOutdatedTempleLogLeadsNothingAndTakesItsEhcWithIt()
	{
		ClogResult temple = items("Temple", 30, "2026-11-08 11:00:00").withSources(true, false, false);
		temple.setTempleEhp(420.5);
		temple.setTempleEhc(69.25);

		ClogResult shown = ClogResult.pick(temple, null,
			wholeSync(2, "2026-11-24T00:00:00Z"));

		assertEquals("Sync", shown.getPlayerName());
		assertEquals(2, shown.allObtained().size());
		assertFalse("as a lookup TempleOSRS had no log for", shown.isFromTemple());
		assertTrue(shown.isFromKillclog());
		// EHP is from TempleOSRS's stats for the name; EHC is its figure for the log just set aside.
		assertEquals(420.5, shown.getTempleEhp(), 0);
		assertEquals(-1, shown.getTempleEhc(), 0);
		// The same log changed since the sync was whole leads, and keeps both.
		ClogResult newer = items("Temple", 30, "2026-11-30 11:00:00").withSources(true, false, false);
		newer.setTempleEhp(420.5);
		newer.setTempleEhc(69.25);
		assertEquals(69.25, ClogResult.pick(newer, null,
			wholeSync(2, "2026-11-24T00:00:00Z")).getTempleEhc(), 0);
		// The inputs are as they were.
		assertEquals(30, temple.allObtained().size());
		assertTrue(temple.isFromTemple());
		assertEquals(69.25, temple.getTempleEhc(), 0);
	}

	@Test
	public void anItemListedOnTwoPagesCountsOnce()
	{
		// 13 items the sync lacks, each on two pages: 13, not 26, so not another account's.
		Map<String, List<ClogResult.ClogItem>> pages = new HashMap<>();
		for (String page : Arrays.asList("boss", "raid"))
		{
			List<ClogResult.ClogItem> listed = new ArrayList<>();
			for (int id = 1001; id <= 1013; id++)
			{
				listed.add(new ClogResult.ClogItem(id, 1, null));
			}
			pages.put(page, listed);
		}
		ClogResult temple = result("Temple", 13, 10, pages, "2026-11-08 11:00:00", null)
			.withSources(true, false, false);
		temple.setTempleEhc(69.25);

		ClogResult shown = ClogResult.pick(temple, null, wholeSync(2, "2026-11-24T00:00:00Z"));

		assertTrue(shown.isFromTemple());
		assertEquals(69.25, shown.getTempleEhc(), 0);
	}

	@Test
	public void anotherAccountsTempleLogNamesNoAccountType()
	{
		ClogResult temple = result("Temple", 30, 10, items("Temple", 30, null).getObtainedItems(),
			"2026-11-08 11:00:00", AccountType.HARDCORE_IRONMAN).withSources(true, false, false);

		assertNull(ClogResult.pick(temple, null, wholeSync(2, "2026-11-24T00:00:00Z")).getProviderAccountType());
		// The sync's own type stays.
		ClogResult typed = wholeSync(2, "2026-11-24T00:00:00Z").withAccountType(AccountType.IRONMAN);
		assertEquals(AccountType.IRONMAN, ClogResult.pick(temple, null, typed).getProviderAccountType());
	}

	@Test
	public void whatThisPcCapturedIsNeverJudgedOutdated()
	{
		ClogResult local = items("Local", 30, "2026-11-08 11:00:00").withLocalSource(true);
		ClogResult sync = wholeSync(2, "2026-11-24T00:00:00Z");

		assertEquals("Local", ClogResult.pick(local, null, sync).getPlayerName());
	}

	@Test
	public void aLastChangeNothingReadsLeavesTheFullestLogLeading()
	{
		ClogResult sync = wholeSync(2, "2026-11-24T00:00:00Z");
		for (String changed : new String[]{null, "", "last month", "2026-11-08", "1999-01-01 00:00:00", "2026-11-24 00:00:00"})
		{
			ClogResult temple = items("Temple", 30, changed).withSources(true, false, false);
			assertEquals(String.valueOf(changed), "Temple", ClogResult.pick(temple, null, sync).getPlayerName());
		}
		// A time with its zone reads as itself.
		assertEquals("Sync", ClogResult.pick(
			items("Temple", 30, "2026-11-24T02:00:00+03:00").withSources(true, false, false), null, sync).getPlayerName());
	}

	private static ClogResult result(
		String name,
		int obtainedCount,
		int totalCount,
		Map<String, List<ClogResult.ClogItem>> obtained,
		String lastChanged,
		AccountType accountType)
	{
		Map<String, List<Integer>> categories = new HashMap<>();
		categories.put("boss", Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8, 9, 10));
		ClogResult result = new ClogResult(name, obtained, categories, new HashMap<>(), lastChanged, accountType);
		result.setUniqueObtained(obtainedCount);
		result.setUniqueTotal(totalCount);
		return result;
	}

	private static List<Integer> ids(List<ClogResult.ClogItem> items)
	{
		return Arrays.asList(
			items.get(0).getId(),
			items.get(1).getId(),
			items.get(2).getId(),
			items.get(3).getId(),
			items.get(4).getId(),
			items.get(5).getId(),
			items.get(6).getId());
	}

	@Test
	public void copiedPagesShareNoListWithTheOriginal()
	{
		Map<String, List<Integer>> pages = new HashMap<>();
		pages.put("vorkath", new java.util.ArrayList<>(Arrays.asList(1, 2)));
		Map<String, List<Integer>> copy = ClogResult.copyPages(pages);
		copy.get("vorkath").add(3);
		assertEquals(Arrays.asList(1, 2), pages.get("vorkath"));
		assertEquals(Arrays.asList(1, 2, 3), copy.get("vorkath"));
	}

	@Test
	public void laidOnTheGamesPagesAnItemKeepsItsKillWhicheverRecordOfItWins()
	{
		int mask = 26241;
		Map<String, List<Integer>> pages = new HashMap<>();
		pages.put("vardorvis", Arrays.asList(mask));
		pages.put("the_whisperer", Arrays.asList(mask));
		for (boolean datedFirst : new boolean[]{true, false})
		{
			ClogResult.ClogItem dated = new ClogResult.ClogItem(mask, 1, "2026-12-01");
			ClogResult.ClogItem killed = new ClogResult.ClogItem(mask, 1, null, 812, "Vardorvis");
			Map<String, List<ClogResult.ClogItem>> obtained = new java.util.LinkedHashMap<>();
			obtained.put(datedFirst ? "vardorvis" : "the_whisperer", Collections.singletonList(datedFirst ? dated : killed));
			obtained.put(datedFirst ? "the_whisperer" : "vardorvis", Collections.singletonList(datedFirst ? killed : dated));
			ClogResult laid = new ClogResult("Tester", obtained, pages, new HashMap<>(), null, null).onPages(pages, id -> id);
			for (ClogResult.ClogItem item : laid.getObtainedItems().get("vardorvis"))
			{
				assertEquals("the dated record wins and keeps the kill", "2026-12-01", item.getDate());
				assertEquals(812, item.getObtainedAtKc());
				assertEquals("Vardorvis", item.getObtainedFrom());
			}
		}
	}

	@Test
	public void aRecordThatKeptItsOwnKillKeepsItWhateverTheOtherKept()
	{
		ClogResult.ClogItem own = new ClogResult.ClogItem(26241, 1, "2026-12-01", 812, "Vardorvis");
		for (ClogResult.ClogItem other : Arrays.asList(new ClogResult.ClogItem(26241, 1, null),
			new ClogResult.ClogItem(26241, 1, null, 90, "Whisperer")))
		{
			ClogResult.ClogItem kept = own.withKillOf(other);
			assertEquals(812, kept.getObtainedAtKc());
			assertEquals("Vardorvis", kept.getObtainedFrom());
			assertEquals("2026-12-01", kept.getDate());
		}
	}
}
