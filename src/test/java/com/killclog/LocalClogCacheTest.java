package com.killclog;

import com.google.gson.Gson;
import java.io.File;
import java.time.Instant;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class LocalClogCacheTest
{
	private static final long HASH = 77L;

	@Rule
	public TemporaryFolder temporaryFolder = new TemporaryFolder();

	// ── readiness and the account ──

	@Test
	public void nothingServesOrCapturesUntilTheFolderHasLoaded() throws Exception
	{
		CapturingScheduledExecutorService writer = new CapturingScheduledExecutorService();
		LocalClogCache cache = new LocalClogCache(new Gson(), writer);
		cache.open(() -> null);
		assertFalse("the store says no until its load lands", StoreLogin.activate(cache, "Tester", HASH));
		cache.cacheResult(clog("Zezima", categoryItems("zulrah", 1), obtainedItems("zulrah", 1)));
		assertFalse(cache.hasDataFor("Zezima"));
		writer.runQueued();
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		assertTrue(cache.folder().isDone());
		assertNull("a memory-only session has no folder", cache.folder().join());
	}

	@Test
	public void capturesNeedTheActivatedAccount() throws Exception
	{
		LocalClogCache cache = new LocalClogCache(new Gson(), new InlineScheduledExecutorService());
		cache.open(() -> null);
		assertFalse(cache.serving("Tester"));
		cache.cacheOwnLog(clog("Tester", categoryItems("zulrah", 1, 2), obtainedItems("zulrah", 1)));
		assertFalse("a capture before activation waits, as it waited for identity", cache.hasDataFor("Tester"));
		StoreLogin.logout(cache);
		assertFalse("and it landed nowhere else either", cache.hasDataFor("Tester"));
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		assertTrue(cache.serving("Tester"));
		cache.cacheOwnLog(clog("Tester", categoryItems("zulrah", 1, 2), obtainedItems("zulrah", 1)));
		assertTrue(cache.ownLogHasItems("Tester"));
		assertTrue(cache.ownLogReadyForActive());
		assertFalse("another name is another account", cache.serving("Someone"));
		assertFalse(StoreLogin.activate(cache, "Someone", -1L));
	}

	@Test
	public void logsAreFiledByAccountAndFollowANameChange() throws Exception
	{
		File dir = temporaryFolder.newFolder();
		LocalClogCache cache = onDisk(dir);
		assertTrue(StoreLogin.activate(cache, "Old Name", HASH));
		cache.cacheOwnLog(clog("Old Name", categoryItems("hats", 1, 2), obtainedItems("hats", 1)));
		File own = ownFile(dir, HASH);
		assertTrue(own.exists());
		PlayerClogData saved = new Gson().fromJson(Files.readString(own.toPath()), PlayerClogData.class);
		assertEquals("77", saved.ownerHash);
		assertEquals("Old Name", saved.playerName);

		StoreLogin.logout(cache);
		assertTrue(StoreLogin.activate(cache, "New Name", HASH));
		assertEquals("Old Name", cache.consumeRenameNotice());
		assertNull(cache.consumeRenameNotice());
		assertTrue(cache.ownLogHasItems("New Name"));
		assertEquals("New Name", new Gson().fromJson(Files.readString(own.toPath()), PlayerClogData.class).playerName);
		assertEquals("one file, renamed inside", 1, dir.list((d, n) -> n.endsWith(".json")).length);

		LocalClogCache restarted = onDisk(dir);
		assertTrue(StoreLogin.activate(restarted, "New Name", HASH));
		assertNull("no change, no notice", restarted.consumeRenameNotice());
		assertTrue(restarted.ownLogHasItems("New Name"));
	}

	@Test
	public void aLoginHeldBackAsNoOneIsTakenUpLater() throws Exception
	{
		// A login straight onto a League world: the main store serves no one under that login's number, then a hop
		// to the main game hands it the login itself.
		LocalClogCache cache = ready();
		Session login = new Session(7, "Tester", HASH);
		assertFalse(cache.serve(Session.none(login.getNumber())));
		assertFalse(cache.isActivePlayer("Tester"));
		assertTrue(cache.serve(login) || cache.serve(login));
		assertTrue(cache.isActivePlayer("Tester"));
		assertTrue(cache.servesAccount(login));
	}

	@Test
	public void theSyncPreflightNeedsThisSessionAccountAndName() throws Exception
	{
		LocalClogCache cache = memory("Tester");
		Session login = StoreLogin.session(cache, "Tester", HASH);
		assertTrue(cache.servesAccount(login));
		assertFalse(cache.servesAccount(new Session(login.getNumber(), "Tester", 78L)));
		assertFalse(cache.servesAccount(new Session(login.getNumber(), "Someone", HASH)));
		StoreLogin.logout(cache);
		assertFalse(cache.servesAccount(login));
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		assertFalse("a dead session never serves", cache.servesAccount(login));
		assertTrue(cache.servesAccount(StoreLogin.session(cache, "Tester", HASH)));
	}

	@Test
	public void aQueuedSaveStaysInTheAccountThatMadeIt() throws Exception
	{
		File dir = temporaryFolder.newFolder();
		CapturingScheduledDebounceService writer = new CapturingScheduledDebounceService();
		LocalClogCache cache = new LocalClogCache(new Gson(), writer);
		cache.open(() -> TestFolders.folder(dir));
		assertTrue(StoreLogin.activate(cache, "Shared", HASH));
		cache.cacheOwnLog(clog("Shared", categoryItems("hats", 1, 2), obtainedItems("hats", 1)));
		StoreLogin.logout(cache);
		assertTrue(StoreLogin.activate(cache, "Shared", 78L));
		writer.runQueued();
		assertTrue(ownFile(dir, HASH).exists());
		assertFalse("the next account's file is not written by the last one's capture", ownFile(dir, 78L).exists());
		assertFalse(cache.hasDataFor("Shared"));
	}

	@Test
	public void anUnreadableOwnLogIsKeptAsideAndSetupCanRetry() throws Exception
	{
		for (String damaged : List.of("", "{broken"))
		{
			File dir = temporaryFolder.newFolder();
			Files.writeString(ownFile(dir, HASH).toPath(), damaged);
			LocalClogCache cache = onDisk(dir);
			assertTrue(StoreLogin.activate(cache, "Tester", HASH));
			assertFalse(cache.hasDataFor("Tester"));
			File[] preserved = dir.listFiles((folder, name) -> name.startsWith(".unreadable-"));
			assertEquals(1, preserved.length);
			assertEquals(damaged, Files.readString(preserved[0].toPath()));
			cache.cacheOwnLog(clog("Tester", categoryItems("hats", 1), obtainedItems("hats", 1)));
			LocalClogCache restarted = onDisk(dir);
			assertTrue(StoreLogin.activate(restarted, "Tester", HASH));
			assertNotNull(restarted.ownLogForSync("Tester"));
		}
	}

	@Test
	public void aFolderStillHoldingTwoPointFourFilesLoadsTheOwnLogAndLeavesTheRestByteForByte() throws Exception
	{
		File dir = temporaryFolder.newFolder();
		LocalClogCache first = onDisk(dir);
		assertTrue(StoreLogin.activate(first, "Tester", HASH));
		first.cacheOwnLog(clog("Tester", categoryItems("hats", 1), obtainedItems("hats", 1)));
		// 2.4's name-keyed files and the old move's leftovers beside the own log, and an own-log name one folder down.
		Map<String, String> left = new HashMap<>();
		left.put("tester.json", "{\"playerName\":\"Tester\"}");
		left.put("stranger.json", "{}");
		left.put(".kill-clog-identity.json", "{}");
		left.put(".kill-clog-layout", "2");
		left.put(".displaced-77-before.json", "{}");
		left.put(".unreadable-old.json", "{broken");
		left.put("legacy/main.json", "{}");
		left.put("ca/main.json", "{}");
		left.put("ca/" + StoreFiles.ownFileName(Long.toString(HASH)), "{\"ca\":1}");
		for (Map.Entry<String, String> entry : left.entrySet())
		{
			File file = new File(dir, entry.getKey());
			file.getParentFile().mkdirs();
			Files.writeString(file.toPath(), entry.getValue());
		}
		LocalClogCache cache = onDisk(dir);
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		assertTrue(cache.hasDataFor("Tester"));
		for (Map.Entry<String, String> entry : left.entrySet())
		{
			assertEquals(entry.getKey(), entry.getValue(), Files.readString(new File(dir, entry.getKey()).toPath()));
		}
		assertEquals(1, dir.listFiles((folder, name) -> name.startsWith(".unreadable-")).length);
	}

	@Test
	public void anOwnLogNamedForAnotherAccountIsSetAsideAndTheRestLoad() throws Exception
	{
		File dir = temporaryFolder.newFolder();
		LocalClogCache first = onDisk(dir);
		assertTrue(StoreLogin.activate(first, "Other", 78L));
		first.cacheOwnLog(clog("Other", categoryItems("hats", 1), obtainedItems("hats", 1)));
		Files.copy(ownFile(dir, 78L).toPath(), ownFile(dir, HASH).toPath());
		LocalClogCache cache = onDisk(dir);
		assertTrue(StoreLogin.activate(cache, "Other", 78L));
		assertTrue(cache.hasDataFor("Other"));
		assertFalse(ownFile(dir, HASH).exists());
		assertEquals(1, dir.listFiles((folder, name) -> name.startsWith(".unreadable-")).length);
	}

	@Test
	public void aFreshInstallsFolderIsMadeOnLoad()
	{
		File dir = new File(temporaryFolder.getRoot(), "fresh-kill-clog");
		assertFalse(dir.exists());
		LocalClogCache cache = onDisk(dir);
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		assertTrue(dir.isDirectory());
	}

	// ── lookups and local alts ──

	@Test
	public void lookupsNeverEnterAnOwnLogAndAltsPreviewTheirOwn() throws Exception
	{
		File dir = temporaryFolder.newFolder();
		LocalClogCache cache = onDisk(dir);
		assertTrue(StoreLogin.activate(cache, "Alt", 78L));
		cache.cacheOwnLog(clog("Alt", categoryItems("hats", 1, 2), obtainedItems("hats", 1)));
		StoreLogin.logout(cache);
		assertTrue(StoreLogin.activate(cache, "Main", HASH));

		assertTrue("a local alt previews its own log", cache.ownLogHasItems("Alt"));
		cache.cacheResult(clog("Alt", categoryItems("hats", 1, 2), obtainedItems("hats", 1, 2)));
		assertEquals("a fresh lookup then serves", 2,
			cache.toClogResult("Alt", Collections.emptyMap()).getObtainedItems().get("hats").size());
		PlayerClogData alt = new Gson().fromJson(Files.readString(ownFile(dir, 78L).toPath()), PlayerClogData.class);
		assertEquals("the alt's own log is untouched", 1, alt.obtained.get("hats").size());
		assertTrue(new File(dir, "lookups/alt.json").exists());
		assertNull("lookups never ship", cache.ownLogForSync("Alt"));
	}

	@Test
	public void aNameTwoLocalAccountsCarryPreviewsNothing() throws Exception
	{
		File dir = temporaryFolder.newFolder();
		LocalClogCache cache = onDisk(dir);
		for (long hash : new long[]{78L, 79L})
		{
			assertTrue(StoreLogin.activate(cache, "Traded", hash));
			cache.cacheOwnLog(clog("Traded", categoryItems("hats", 1), obtainedItems("hats", 1)));
			StoreLogin.logout(cache);
		}
		LocalClogCache restarted = onDisk(dir);
		assertTrue(StoreLogin.activate(restarted, "Main", HASH));
		assertFalse(restarted.hasDataFor("Traded"));
		assertTrue("the account itself still gets its own", StoreLogin.activate(restarted, "Traded", 79L));
		assertTrue(restarted.ownLogHasItems("Traded"));
	}

	@Test
	public void lookupsAreCappedAndTheNewestReload() throws Exception
	{
		File dir = temporaryFolder.newFolder();
		LocalClogCache cache = onDisk(dir);
		assertTrue(StoreLogin.activate(cache, "Main", HASH));
		for (int i = 0; i < 68; i++)
		{
			cache.cacheResult(clog("Player " + i, categoryItems("hats", 1), obtainedItems("hats", 1)));
			new File(dir, "lookups/player_" + i + ".json").setLastModified(1_000_000L + i * 1000L);
		}
		assertFalse("the oldest fell out of memory", cache.hasDataFor("Player 0"));
		assertTrue(cache.hasDataFor("Player 67"));
		assertEquals("and its file went with it, before any restart", 64, new File(dir, "lookups").list().length);
		assertFalse(new File(dir, "lookups/player_0.json").exists());
		LocalClogCache restarted = onDisk(dir);
		assertTrue(StoreLogin.activate(restarted, "Main", HASH));
		assertTrue(restarted.hasDataFor("Player 67"));
		assertTrue(restarted.hasDataFor("Player 4"));
		assertFalse("only the newest 64 load", restarted.hasDataFor("Player 3"));
		assertFalse("and the cap holds on disk", new File(dir, "lookups/player_3.json").exists());
		assertTrue(new File(dir, "lookups/player_4.json").exists());
		assertEquals(64, new File(dir, "lookups").list().length);
	}

	// ── capture, merge and provenance ──

	@Test
	public void pendingHatDateSurvivesRestartAndOnlyReconcilesForItsOwner() throws Exception
	{
		File dir = temporaryFolder.newFolder();
		Gson gson = new Gson();
		LocalClogCache cache = onDisk(dir);
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		Map<String, List<Integer>> cats = categoryItems("hats", 2978, 2991, 2992);
		cache.cacheOwnLog(clog("Tester", cats, obtainedItems("hats", 2978)));
		String date = ClogDates.local(java.time.Instant.now().minusSeconds(60).toString());
		cache.rememberPendingUnlock("Tester", List.of(2991, 2992), date);
		cache.rememberPendingUnlock("Tester", List.of(2992, 2991), date);
		PlayerClogData saved = gson.fromJson(Files.readString(ownFile(dir, HASH).toPath()), PlayerClogData.class);
		assertEquals(1, saved.pendingUnlocks.size());
		LocalClogCache restarted = onDisk(dir);
		assertTrue(StoreLogin.activate(restarted, "Tester", HASH));
		restarted.cacheOwnLog(clog("Tester", cats, obtainedItems("hats", 2978, 2991)));
		ClogResult result = restarted.ownLogForSync("Tester");
		assertEquals(date, LookupQueries.getRecentItems(result, 5, id -> id).get(0).getDate());
		assertEquals(2991, LookupQueries.getRecentItems(result, 5, id -> id).get(0).getId());
		restarted.cacheOwnLog(clog("Tester", cats, obtainedItems("hats", 2978, 2991)));
		assertEquals(date, LookupQueries.getRecentItems(restarted.ownLogForSync("Tester"), 5, id -> id).get(0).getDate());
		Map<String, List<ClogResult.ClogItem>> wrongOwner = obtainedItems("hats", 2991);
		PendingClogUnlock.reconcile(saved.pendingUnlocks, wrongOwner, "other-owner");
		assertNull(wrongOwner.get("hats").get(0).getDate());
	}

	@Test
	public void pendingDatesRequireACompletedLocalBaseline() throws Exception
	{
		File dir = temporaryFolder.newFolder();
		Gson gson = new Gson();
		LocalClogCache cache = onDisk(dir);
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		Map<String, List<Integer>> cats = categoryItems("hats", 2978, 2991, 2992);
		cache.cacheResult(clog("Tester", cats, obtainedItems("hats", 2978)));
		cache.rememberPendingUnlock("Tester", List.of(2991, 2992));
		assertFalse("a provider copy makes no own log to hold it", ownFile(dir, HASH).exists());
		cache.cacheOwnLog(clog("Tester", cats, obtainedItems("hats", 2978)));
		cache.rememberPendingUnlock("Tester", List.of(2991, 2992));
		PlayerClogData saved = gson.fromJson(Files.readString(ownFile(dir, HASH).toPath()), PlayerClogData.class);
		assertEquals(1, saved.pendingUnlocks.size());
	}

	@Test
	public void shutdownFlushAndNewSessionShareTheExistingWriterQueue() throws Exception
	{
		File directory = temporaryFolder.newFolder();
		ScheduledThreadPoolExecutor writer = new ScheduledThreadPoolExecutor(1);
		CountDownLatch entered = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		try
		{
			LocalClogCache cache = new LocalClogCache(new Gson(), writer);
			cache.open(() -> TestFolders.folder(directory));
			cache.folder().get(3, TimeUnit.SECONDS);
			writer.execute(() ->
			{
				entered.countDown();
				try
				{
					assertTrue(release.await(3, TimeUnit.SECONDS));
				}
				catch (InterruptedException e)
				{
					Thread.currentThread().interrupt();
					throw new AssertionError(e);
				}
			});
			assertTrue(entered.await(3, TimeUnit.SECONDS));
			cache.cacheResult(clog("Tester", categoryItems("magus", 1, 2), obtainedItems("magus", 1)));
			cache.shutdown();
			assertFalse(writer.isShutdown());
			cache.cacheResult(clog("Tester", categoryItems("magus", 1, 2), obtainedItems("magus", 1, 2)));
			cache.shutdown();
			assertFalse(new File(directory, "lookups/tester.json").exists());
			release.countDown();
			writer.submit(() -> null).get(3, TimeUnit.SECONDS);
			LocalClogCache reloaded = onDisk(directory);
			assertTrue(reloaded.hasDataFor("Tester"));
			assertEquals(2, reloaded.toClogResult("Tester", Collections.emptyMap()).getObtainedItems().get("magus").size());
		}
		finally
		{
			release.countDown();
			writer.shutdownNow();
			assertTrue(writer.awaitTermination(3, TimeUnit.SECONDS));
		}
	}

	@Test
	public void testProviderAccountTypeSurvivesCachedRender() throws Exception
	{
		LocalClogCache cache = memory("Main");
		cache.cacheResult(new ClogResult("Rng Shango", Collections.emptyMap(), Collections.emptyMap(),
			new HashMap<>(), "2026-05-28 03:21:32", AccountType.GROUP_IRONMAN));
		ClogResult cached = cache.toClogResult("Rng Shango", Collections.emptyMap());
		assertNotNull(cached);
		assertEquals(AccountType.GROUP_IRONMAN, cached.getProviderAccountType());
	}

	@Test
	public void testPartialProviderResultPreservesCachedCategories() throws Exception
	{
		LocalClogCache cache = memory("Main");
		cache.cacheResult(clog("Fast 07", categoryItems("vetion", 1, 2, 3), obtainedItems("vetion", 1, 2),
			"2026-06-03 01:23:45", AccountType.GROUP_IRONMAN));
		cache.cacheResult(clog("Fast 07", categoryItems("venenatis", 4, 5, 6), obtainedItems("venenatis", 4)));

		ClogResult cached = cache.toClogResult("Fast 07", Collections.emptyMap());
		assertNotNull(cached);
		assertEquals(2, cached.getCategoryItems().size());
		assertEquals(2, cached.getObtainedItems().size());
		assertEquals(3, cached.getCategoryItems().get("vetion").size());
		assertEquals(3, cached.getCategoryItems().get("venenatis").size());
		assertEquals(2, cached.getObtainedItems().get("vetion").size());
		assertEquals(1, cached.getObtainedItems().get("venenatis").size());
		assertEquals("2026-06-03 01:23:45", cached.getLastChanged());
		assertEquals(AccountType.GROUP_IRONMAN, cached.getProviderAccountType());
	}

	@Test
	public void testMergeObtainedItemAddsItemToMappedCategories() throws Exception
	{
		LocalClogCache cache = memory("Fast 07");
		Map<String, List<Integer>> categories = new HashMap<>();
		categories.put("magus", itemList(1, 2, 3));
		categories.put("all_pets", itemList(2, 4));
		cache.cacheOwnLog(clog("Fast 07", categories, obtainedItems("magus", 1)));

		boolean changed = cache.mergeObtainedItem("Fast 07", 2, itemListAsStrings("magus", "all_pets"), categories, 0, null);

		ClogResult cached = cache.toClogResult("Fast 07", Collections.emptyMap());
		assertTrue(changed);
		assertEquals(2, cached.getObtainedItems().get("magus").size());
		assertEquals(1, cached.getObtainedItems().get("all_pets").size());
		assertEquals(2, cached.getObtainedItems().get("all_pets").get(0).getId());
	}

	@Test
	public void testMergeObtainedItemIsIdempotent() throws Exception
	{
		LocalClogCache cache = memory("Fast 07");
		Map<String, List<Integer>> categories = categoryItems("magus", 1, 2, 3);
		cache.cacheOwnLog(clog("Fast 07", categories, obtainedItems("magus", 1, 2)));
		assertFalse(cache.mergeObtainedItem("Fast 07", 2, itemListAsStrings("magus"), categories, 0, null));
		assertEquals(2, cache.toClogResult("Fast 07", Collections.emptyMap()).getObtainedItems().get("magus").size());
	}

	@Test
	public void testHasObtainedItemChecksMappedCategories() throws Exception
	{
		LocalClogCache cache = memory("Main");
		cache.cacheResult(clog("Fast 07", categoryItems("magus", 1, 2, 3), obtainedItems("magus", 1, 2)));
		assertTrue(cache.hasObtainedItem("Fast 07", 2, itemListAsStrings("magus")));
		assertFalse(cache.hasObtainedItem("Fast 07", 3, itemListAsStrings("magus")));
		assertFalse(cache.hasObtainedItem("Fast 07", 2, itemListAsStrings("venenatis")));
	}

	// ── live duplicates ──

	@Test
	public void aDuplicateShowsOnYourLogAndNeverInASync() throws Exception
	{
		LocalClogCache cache = memory("Tester");
		Map<String, List<Integer>> categories = new HashMap<>(categoryItems("zulrah", 1, 2));
		categories.put("all_pets", itemList(1));
		Map<String, List<ClogResult.ClogItem>> obtained = new HashMap<>(obtainedItems("zulrah", 1));
		obtained.putAll(obtainedItems("all_pets", 1));
		cache.cacheOwnLog(clog("Tester", categories, obtained));

		assertTrue(cache.addLiveDupe("Tester", 1, 3, List.of("zulrah", "all_pets")));
		assertTrue(cache.addLiveDupe("Tester", 1, 1, List.of("zulrah", "all_pets")));
		ClogResult shown = cache.toClogResult("Tester", Collections.emptyMap());
		assertEquals("the stack counts, added to what the log held", 5, count(shown, "zulrah", 1));
		assertEquals("one count for the item, on every page that holds it", 5, count(shown, "all_pets", 1));
		assertEquals("a sync carries only the game's own count", 1, count(cache.ownLogForSync("Tester"), "zulrah", 1));

		assertFalse("an item the log lacks waits for the game's unlock",
			cache.addLiveDupe("Tester", 2, 1, List.of("zulrah")));
		assertEquals(1, cache.toClogResult("Tester", Collections.emptyMap()).getObtainedItems().get("zulrah").size());
		assertFalse("another name never counts on your log", cache.addLiveDupe("Zezima", 1, 1, List.of("zulrah")));
		assertFalse(cache.addLiveDupe(null, 1, 1, List.of("zulrah")));
	}

	@Test
	public void aReadOfTheLogReplacesTheDuplicatesWithTheGamesCount() throws Exception
	{
		LocalClogCache cache = memory("Tester");
		Map<String, List<Integer>> categories = categoryItems("zulrah", 1);
		cache.cacheOwnLog(clog("Tester", categories, obtainedItems("zulrah", 1)));
		assertTrue(cache.addLiveDupe("Tester", 1, 4, List.of("zulrah")));
		cache.cacheOwnLog(clog("Zezima", categories, obtainedItems("zulrah", 1)));
		assertEquals("a capture refused replaces nothing", 5,
			count(cache.toClogResult("Tester", Collections.emptyMap()), "zulrah", 1));
		cache.cacheOwnLog(clog("Tester", categories, obtainedItems("zulrah", 1)));
		assertEquals("a read finding the log unchanged replaces them too", 1,
			count(cache.toClogResult("Tester", Collections.emptyMap()), "zulrah", 1));
		assertTrue(cache.addLiveDupe("Tester", 1, 4, List.of("zulrah")));
		Map<String, List<ClogResult.ClogItem>> read = new HashMap<>();
		read.put("zulrah", new ArrayList<>(List.of(new ClogResult.ClogItem(1, 3, null))));
		cache.cacheOwnLog(clog("Tester", categories, read));
		assertEquals(3, count(cache.toClogResult("Tester", Collections.emptyMap()), "zulrah", 1));
	}

	@Test
	public void duplicatesStayWithTheirAccountAndNeverReachALookup() throws Exception
	{
		LocalClogCache cache = memory("Tester");
		Map<String, List<Integer>> categories = categoryItems("zulrah", 1);
		cache.cacheOwnLog(clog("Tester", categories, obtainedItems("zulrah", 1)));
		cache.cacheResult(clog("Zezima", categories, obtainedItems("zulrah", 1)));
		assertTrue(cache.addLiveDupe("Tester", 1, 2, List.of("zulrah")));
		assertFalse("a lookup's copy never counts", cache.addLiveDupe("Zezima", 1, 1, List.of("zulrah")));
		cache.cacheResult(clog("Zezima", categories, obtainedItems("zulrah", 1)));
		assertEquals("a lookup landing keeps them", 3, count(cache.toClogResult("Tester", Collections.emptyMap()), "zulrah", 1));
		assertEquals("a lookup holding the same item shows its own count", 1,
			count(cache.toClogResult("Zezima", Collections.emptyMap()), "zulrah", 1));

		StoreLogin.logout(cache);
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		assertEquals("a new login starts from the log's count", 1,
			count(cache.toClogResult("Tester", Collections.emptyMap()), "zulrah", 1));
	}

	@Test
	public void aHardcoreRunsResetTakesItsDuplicatesWithIt() throws Exception
	{
		LocalClogCache cache = onDisk(temporaryFolder.newFolder());
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		Map<String, List<Integer>> categories = categoryItems("hats", 1, 2);
		cache.cacheOwnLog(clog("Tester", categories, obtainedItems("hats", 1)));
		assertFalse(stood(cache, "Tester", 5_000_000, -1));
		assertTrue(cache.addLiveDupe("Tester", 1, 400, List.of("hats")));
		assertFalse(stood(cache, "Tester", 5_000_100, -1));
		assertEquals("a run that goes on keeps them", 401, count(cache.toClogResult("Tester", Collections.emptyMap()), "hats", 1));
		assertTrue(stood(cache, "Tester", 1_154, -1));
		assertTrue(cache.mergeObtainedItem("Tester", 1, List.of("hats"), categories, 0, null));
		assertEquals("the new run's first copy is its only one", 1,
			count(cache.toClogResult("Tester", Collections.emptyMap()), "hats", 1));
	}

	private static int count(ClogResult result, String page, int itemId)
	{
		return result.getObtainedItems().get(page).stream().filter(item -> item.getId() == itemId)
			.findFirst().orElseThrow().getCount();
	}

	@Test
	public void onlyTheServedNameReachesItsOwnLog() throws Exception
	{
		LocalClogCache cache = onDisk(temporaryFolder.newFolder());
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		Map<String, List<Integer>> categories = Map.of("hats", itemList(1, 2));
		cache.cacheOwnLog(clog("Tester", categories, obtainedItems("hats")));
		assertFalse("another name never raises your totals", cache.updateTotalsUpward("Zezima", 99, 99));
		assertFalse(cache.updateTotalsUpward(null, 99, 99));
		assertFalse("another name never adds to your log",
			cache.mergeObtainedItem("Zezima", 2, List.of("hats"), categories, 0, null));
		assertNull("and never sends it", cache.ownLogForSync("Zezima"));
		assertTrue(cache.updateTotalsUpward("Tester", 99, 99));
		assertEquals(99, cache.ownLogForSync("Tester").getUniqueObtained());
	}

	@Test
	public void yourGambleCountOnlyRisesSurvivesARestartAndTheNextWalk() throws Exception
	{
		File dir = temporaryFolder.newFolder();
		LocalClogCache cache = onDisk(dir);
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		Map<String, List<Integer>> categories = Map.of("hats", itemList(1, 2));
		cache.cacheOwnLog(clog("Tester", categories, obtainedItems("hats")));
		assertEquals("unread until the varbit says", -1, cache.ownLogForSync("Tester").getHighGambles());
		assertFalse("another name never sets yours", cache.updateHighGamblesUpward("Zezima", 50));
		assertTrue("a counted zero is a count, as the game's page shows it", cache.updateHighGamblesUpward("Tester", 0));
		assertTrue(cache.updateHighGamblesUpward("Tester", 57));
		assertFalse("a reading before the login's varbits arrive never lowers it", cache.updateHighGamblesUpward("Tester", 0));
		cache.cacheOwnLog(clog("Tester", categories, obtainedItems("hats", 1)));
		assertEquals("a Collection Log walk doesn't carry the count, so it keeps it",
			57, cache.ownLogForSync("Tester").getHighGambles());
		assertEquals(57, cache.toClogResult("Tester", null).getHighGambles());
		LocalClogCache restarted = onDisk(dir);
		assertTrue(StoreLogin.activate(restarted, "Tester", HASH));
		assertEquals(57, restarted.ownLogForSync("Tester").getHighGambles());
	}

	@Test
	public void aLookupKeepsTheCountTheirSyncSentAndNoOtherNameGetsIt()
	{
		LocalClogCache cache = memory("Tester");
		ClogResult synced = clog("Zezima", categoryItems("barbarian_assault", 1), obtainedItems("barbarian_assault", 1));
		synced.setHighGambles(57);
		cache.cacheResult(synced);
		assertEquals("the cached lookup serves the count, as a fresh-cache lookup reads it",
			57, cache.toClogResult("Zezima", null).getHighGambles());
		cache.cacheResult(clog("Zezima", categoryItems("barbarian_assault", 1), obtainedItems("barbarian_assault", 1)));
		assertEquals("a provider's log that doesn't carry it keeps the one held",
			57, cache.toClogResult("Zezima", null).getHighGambles());
		cache.cacheResult(clog("Lynx Titan", categoryItems("barbarian_assault", 1), obtainedItems("barbarian_assault", 1)));
		assertEquals(-1, cache.toClogResult("Lynx Titan", null).getHighGambles());
	}

	@Test
	public void aHardcoreResetStartsTheOwnLogOverAndNothingElseDoes() throws Exception
	{
		File dir = temporaryFolder.newFolder();
		LocalClogCache cache = onDisk(dir);
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		Map<String, List<Integer>> categories = Map.of("hats", itemList(1, 2));
		cache.cacheOwnLog(clog("Tester", categories, obtainedItems("hats", 1, 2)));
		assertFalse("the first look", stood(cache, "Tester", 50_000, -1));
		assertFalse("XP that grows", stood(cache, "Tester", 60_000, -1));
		assertFalse("XP that stands", stood(cache, "Tester", 60_000, -1));
		assertFalse("no reading", stood(cache, "Tester", 0, -1));
		assertFalse("another name", stood(cache, "Zezima", 1_154, -1));
		assertEquals(2, cache.ownLogForSync("Tester").getObtainedItems().get("hats").size());
		assertNull(cache.ownLogForSync("Tester").getRunStartedAt());

		assertTrue("XP that falls is a reset", stood(cache, "Tester", 1_154, -1));
		ClogResult run = cache.ownLogForSync("Tester");
		assertTrue(run.getObtainedItems().isEmpty());
		assertNotNull(run.getRunStartedAt());
		assertEquals("the XP it started at", 1_154, run.getRunStartXp());
		assertFalse("the new run grows", stood(cache, "Tester", 1_200, -1));

		StoreLogin.logout(cache);
		LocalClogCache restarted = onDisk(dir);
		assertTrue(StoreLogin.activate(restarted, "Tester", HASH));
		assertEquals("the new run is what's saved", run.getRunStartedAt(),
			restarted.ownLogForSync("Tester").getRunStartedAt());
		assertEquals(1_154, restarted.ownLogForSync("Tester").getRunStartXp());
		assertTrue(restarted.ownLogForSync("Tester").getObtainedItems().isEmpty());
	}

	@Test
	public void aFreshRunsLogCanSyncOnceItHoldsAnItemBeforeItIsSetUp() throws Exception
	{
		LocalClogCache cache = onDisk(temporaryFolder.newFolder());
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		Map<String, List<Integer>> categories = Map.of("hats", itemList(1, 2));
		cache.cacheOwnLog(clog("Tester", categories, obtainedItems("hats", 1)));
		assertTrue(cache.ownLogReady("Tester"));
		stood(cache, "Tester", 5_000_000, -1);
		assertTrue(stood(cache, "Tester", 1_154, -1));
		assertFalse("a fresh run's log, not set up and empty, waits", cache.ownLogReady("Tester"));
		assertTrue(cache.mergeObtainedItem("Tester", 2, List.of("hats"), categories, 0, null));
		assertFalse(cache.ownLogSetUp("Tester"));
		assertTrue("its first item is enough to sync", cache.ownLogReady("Tester"));
	}

	@Test
	public void aHardcoreResetAcrossARelogIsStillSeen() throws Exception
	{
		File dir = temporaryFolder.newFolder();
		LocalClogCache cache = onDisk(dir);
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		cache.cacheOwnLog(clog("Tester", Map.of("hats", itemList(1, 2)), obtainedItems("hats", 1, 2)));
		assertFalse("the settle tick keeps its reading", stood(cache, "Tester", 5_000_000, -1));
		StoreLogin.logout(cache);

		LocalClogCache relogged = onDisk(dir);
		assertTrue(StoreLogin.activate(relogged, "Tester", HASH));
		assertTrue(stood(relogged, "Tester", 1_154, -1));
		assertTrue(relogged.ownLogForSync("Tester").getObtainedItems().isEmpty());
	}

	// A log set up after its world settled has no settle tick left to save its XP, so its first reading
	// is saved at once, or a reset across the next relog compared with 0 and went unseen.
	@Test
	public void aLogSetUpAfterItsWorldSettledStillSeesAResetAcrossARelog() throws Exception
	{
		File dir = temporaryFolder.newFolder();
		LocalClogCache cache = onDisk(dir);
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		cache.cacheOwnLog(clog("Tester", Map.of("hats", itemList(1, 2)), obtainedItems("hats", 1, 2)));
		assertFalse("a reading after the settle tick", stood(cache, "Tester", 5_000_000, -1));
		StoreLogin.logout(cache);

		LocalClogCache relogged = onDisk(dir);
		assertTrue(StoreLogin.activate(relogged, "Tester", HASH));
		assertTrue(stood(relogged, "Tester", 1_154, -1));
		assertTrue(relogged.ownLogForSync("Tester").getObtainedItems().isEmpty());
	}

	/** A provider's answer for the name: items 1 and 2 dated, beside {@code others} items the own log doesn't hold. */
	private static Map<String, List<ClogResult.ClogItem>> answerWith(int others)
	{
		List<ClogResult.ClogItem> items = new ArrayList<>(List.of(new ClogResult.ClogItem(1, 1, "2018-01-05 09:00:00"),
			new ClogResult.ClogItem(2, 1, "2019-03-02 10:00:00")));
		for (int id = 100; id < 100 + others; id++)
		{
			items.add(new ClogResult.ClogItem(id, 1, "2017-06-01 08:00:00"));
		}
		return Map.of("hats", items);
	}

	private static Map<Integer, String> ownDates(LocalClogCache cache)
	{
		Map<Integer, String> dates = new HashMap<>();
		cache.ownLogForSync("Tester").getObtainedItems().get("hats").forEach(item -> dates.put(item.getId(), item.getDate()));
		return dates;
	}

	// A name that changed hands: the provider still holds its last owner's log, and none of its dates are yours.
	@Test
	public void anAnswerListingManyItemsYourWholeLogLacksGivesYouNoDates() throws Exception
	{
		LocalClogCache cache = onDisk(temporaryFolder.newFolder());
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		cache.cacheOwnLog(clog("Tester", categoryItems("hats", 1, 2), obtainedItems("hats", 1, 2)));
		assertFalse(cache.mergeProviderDates("Tester", answerWith(26), Collections.emptySet()));
		assertNull(ownDates(cache).get(1));
		assertNull(ownDates(cache).get(2));
		// As many as the game files under second ids is still your own account's answer.
		assertTrue(cache.mergeProviderDates("Tester", answerWith(25), Collections.emptySet()));
		assertEquals("2018-01-05 09:00:00", ownDates(cache).get(1));
	}

	// Only your own log is read whole from the game: a looked-up player's stored log is their provider's answer, and
	// a fuller answer for them is just a newer one.
	@Test
	public void anotherPlayersAnswerIsNeverJudgedAsTheirNamesLastOwners() throws Exception
	{
		LocalClogCache cache = onDisk(temporaryFolder.newFolder());
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		cache.cacheOwnLog(clog("Tester", categoryItems("hats", 1, 2), obtainedItems("hats", 1, 2)));
		cache.cacheResult(clog("Someone Else", categoryItems("hats", 1, 2), obtainedItems("hats", 1, 2)));
		assertTrue(cache.anothersLog("Tester", answerWith(26)));
		assertFalse(cache.anothersLog("Someone Else", answerWith(26)));
		assertFalse(cache.anothersLog(null, answerWith(26)));
		assertTrue(cache.mergeProviderDates("Someone Else", answerWith(26), Collections.emptySet()));
	}

	// A run's log is short of the provider's for a while after a reset, and its own dates say which are the run's.
	@Test
	public void aHardcoreWorldsRunIsJudgedByItsDatesNeverByWhatItLacks() throws Exception
	{
		LocalClogCache cache = onDisk(temporaryFolder.newFolder());
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		cache.cacheOwnLog(clog("Tester", categoryItems("hats", 1, 2), obtainedItems("hats", 1, 2)));
		assertFalse(stood(cache, "Tester", 5_000_000, -1));
		assertTrue(stood(cache, "Tester", 1_154, -1));
		cache.cacheOwnLog(clog("Tester", categoryItems("hats", 1, 2), obtainedItems("hats", 1, 2)));
		assertTrue(cache.ownLogSetUp("Tester"));
		String sinceTheReset = java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")
			.withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.now().plusSeconds(60));
		List<ClogResult.ClogItem> items = new ArrayList<>(List.of(new ClogResult.ClogItem(1, 1, sinceTheReset),
			new ClogResult.ClogItem(2, 1, "2019-03-02 10:00:00")));
		for (int id = 100; id < 126; id++)
		{
			items.add(new ClogResult.ClogItem(id, 1, "2017-06-01 08:00:00"));
		}
		assertTrue(cache.mergeProviderDates("Tester", Map.of("hats", items), Collections.emptySet()));
		assertEquals("a date since the reset is the run's", sinceTheReset, ownDates(cache).get(1));
		assertNull("one from before it is the ended run's", ownDates(cache).get(2));
	}

	// A log this PC has only seen drops for, never read whole, can't judge an answer: it takes the dates as before.
	@Test
	public void aLogNeverReadWholeTakesTheAnswersDates() throws Exception
	{
		File dir = temporaryFolder.newFolder();
		LocalClogCache first = onDisk(dir);
		assertTrue(StoreLogin.activate(first, "Tester", HASH));
		first.cacheOwnLog(clog("Tester", categoryItems("hats", 1, 2), obtainedItems("hats", 1, 2)));
		java.nio.file.Path file = ownFile(dir, HASH).toPath();
		String saved = Files.readString(file);
		assertTrue(saved.contains("\"firstPartySetupComplete\":true"));
		Files.writeString(file, saved.replace("\"firstPartySetupComplete\":true", "\"firstPartySetupComplete\":false"));
		LocalClogCache cache = onDisk(dir);
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		assertTrue(cache.mergeProviderDates("Tester", answerWith(200), Collections.emptySet()));
	}

	@Test
	public void aProviderDateFillsOnlyAnItemHeldWithoutOne() throws Exception
	{
		LocalClogCache cache = onDisk(temporaryFolder.newFolder());
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		Map<String, List<ClogResult.ClogItem>> own = new HashMap<>();
		own.put("hats", new ArrayList<>(List.of(new ClogResult.ClogItem(1, 1, "2026-11-30 21:15:00"), new ClogResult.ClogItem(2, 1, null))));
		cache.cacheOwnLog(clog("Tester", categoryItems("hats", 1, 2), own));
		assertTrue(cache.mergeProviderDates("Tester", answerWith(0), Collections.emptySet()));
		assertEquals("the date held stays", "2026-11-30 21:15:00", ownDates(cache).get(1));
		assertEquals("2019-03-02 10:00:00", ownDates(cache).get(2));
	}

	// A page's key comes from the game's name for it, so a renamed page is a new key holding the same items.
	@Test
	public void anItemKeepsItsDateAndKillWhenItsPageIsRenamed() throws Exception
	{
		LocalClogCache cache = onDisk(temporaryFolder.newFolder());
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		cache.cacheOwnLog(clog("Tester", categoryItems("old_page", 1, 2), obtainedItems("old_page", 1)));
		assertTrue(cache.mergeObtainedItem("Tester", 2, List.of("old_page"), categoryItems("old_page", 1, 2), 57, "Zulrah"));
		ClogResult.ClogItem before = cache.ownLogForSync("Tester").getObtainedItems().get("old_page").get(1);
		assertNotNull(before.getDate());
		cache.cacheOwnLog(clog("Tester", categoryItems("new_page", 1, 2), obtainedItems("new_page", 1, 2)));
		ClogResult.ClogItem after = cache.ownLogForSync("Tester").getObtainedItems().get("new_page").get(1);
		assertEquals(before.getDate(), after.getDate());
		assertEquals(57, after.getObtainedAtKc());
		assertEquals("Zulrah", after.getObtainedFrom());
	}

	/** A Hardcore Worlds reading the game gives for as long as one takes to stand; whether it started the log over. */
	static boolean stood(LocalClogCache cache, String name, long xp, int counted)
	{
		boolean reset = false;
		for (int tick = 0; tick < 5; tick++)
		{
			reset |= cache.startOverOnReset(name, xp, counted);
		}
		return reset;
	}

	// Which page a re-read met first decided the date, so a log's date could move later, on the site too.
	@Test
	public void anItemDatedTwiceOnTwoPagesKeepsTheEarlierDateOnBoth() throws Exception
	{
		for (int pair = 0; pair < 40; pair++)
		{
			String first = "a" + pair;
			String second = "b" + pair * 7;
			LocalClogCache cache = onDisk(temporaryFolder.newFolder());
			assertTrue(StoreLogin.activate(cache, "Tester", HASH));
			Map<String, List<Integer>> pages = Map.of(first, itemList(1), second, itemList(1));
			Map<String, List<ClogResult.ClogItem>> dated = new HashMap<>();
			dated.put(first, new ArrayList<>(List.of(new ClogResult.ClogItem(1, 1, "2026-06-01 00:00:00"))));
			dated.put(second, new ArrayList<>(List.of(new ClogResult.ClogItem(1, 1, "2024-01-01 00:00:00", 57, "Zulrah"))));
			cache.cacheOwnLog(clog("Tester", pages, dated));
			Map<String, List<ClogResult.ClogItem>> bare = new HashMap<>();
			bare.put(first, new ArrayList<>(List.of(new ClogResult.ClogItem(1, 1, null))));
			bare.put(second, new ArrayList<>(List.of(new ClogResult.ClogItem(1, 1, null))));
			cache.cacheOwnLog(clog("Tester", pages, bare));
			for (String page : List.of(first, second))
			{
				ClogResult.ClogItem item = cache.ownLogForSync("Tester").getObtainedItems().get(page).get(0);
				assertEquals(first + " and " + second, "2024-01-01 00:00:00", item.getDate());
				assertEquals(57, item.getObtainedAtKc());
			}
		}
	}

	private LocalClogCache hardcoreAt(File dir, long xp, int counted) throws Exception
	{
		LocalClogCache cache = onDisk(dir);
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		cache.cacheOwnLog(clog("Tester", Map.of("hats", itemList(1, 2)), obtainedItems("hats", 1, 2)));
		assertFalse(stood(cache, "Tester", xp, counted));
		StoreLogin.logout(cache);
		LocalClogCache relogged = onDisk(dir);
		assertTrue(StoreLogin.activate(relogged, "Tester", HASH));
		return relogged;
	}

	// The run ended and the next one grew past it on another PC: the XP is higher here, and only the log's count says.
	@Test
	public void aResetMadeOnAnotherPcIsSeenByTheGamesOwnCount() throws Exception
	{
		LocalClogCache cache = hardcoreAt(temporaryFolder.newFolder(), 5_000_000, 50);
		assertTrue(stood(cache, "Tester", 6_000_000, 30));
		assertTrue(cache.ownLogForSync("Tester").getObtainedItems().isEmpty());
		assertNotNull(cache.ownLogForSync("Tester").getRunStartedAt());
		assertFalse("the new run's count is its own from here", stood(cache, "Tester", 6_000_100, 31));
		assertTrue("and its own reset is seen the same way", stood(cache, "Tester", 7_000_000, 0));
	}

	@Test
	public void aCountASlotOrTwoLowerIsNoReset() throws Exception
	{
		LocalClogCache cache = hardcoreAt(temporaryFolder.newFolder(), 5_000_000, 50);
		assertFalse(stood(cache, "Tester", 5_000_000, 48));
		assertTrue(stood(cache, "Tester", 5_000_000, 47));
	}

	// One odd reading used to start the log over for good: a low XP, and then a count read low or high.
	@Test
	public void oneOddReadingLowOrHighIsNoResetAndIsNeverKept() throws Exception
	{
		LocalClogCache cache = hardcoreAt(temporaryFolder.newFolder(), 5_000_000, 50);
		long[][] odd = {{1_154, 50}, {5_000_000, 0}, {5_000_000, 1237}, {900_000_000, 50}, {1_154, 0}, {1_154, -1}};
		for (long[] reading : odd)
		{
			for (int ticks = 1; ticks < 5; ticks++)
			{
				String said = reading[0] + " XP and a count of " + reading[1] + " for " + ticks + " ticks";
				for (int tick = 0; tick < ticks; tick++)
				{
					assertFalse(said, cache.startOverOnReset("Tester", reading[0], (int) reading[1]));
				}
				assertFalse(said + ", then the true one", stood(cache, "Tester", 5_000_000, 50));
			}
		}
		assertEquals(2, cache.ownLogForSync("Tester").getObtainedItems().get("hats").size());
		assertNull(cache.ownLogForSync("Tester").getRunStartedAt());
		assertFalse("a slot the game retired", stood(cache, "Tester", 5_000_000, 49));
	}

	@Test
	public void aResetIsTakenFromTheFifthReadingRunning() throws Exception
	{
		LocalClogCache cache = hardcoreAt(temporaryFolder.newFolder(), 5_000_000, 50);
		for (int tick = 1; tick < 5; tick++)
		{
			assertFalse("reading " + tick, cache.startOverOnReset("Tester", 1_154 + tick, 0));
		}
		assertTrue(cache.startOverOnReset("Tester", 1_160, 0));
		assertEquals("the XP it started at is the lowest of the five", 1_155,
			cache.ownLogForSync("Tester").getRunStartXp());
		assertFalse("once", cache.startOverOnReset("Tester", 1_161, 0));
	}

	// Four odd readings before a hop and one after it were five running: the ticks between, while the world had not
	// settled, handed nothing over and broke no streak.
	@Test
	public void aTickWithNoReadingEndsTheStreak() throws Exception
	{
		LocalClogCache cache = hardcoreAt(temporaryFolder.newFolder(), 5_000_000, 50);
		for (int tick = 0; tick < 4; tick++)
		{
			assertFalse(cache.startOverOnReset("Tester", 1_154, 0));
		}
		assertFalse("the world has not settled", cache.startOverOnReset("Tester", 0, -1));
		assertFalse("the next reading is the first of its own streak", cache.startOverOnReset("Tester", 1_154, 0));
		assertEquals(2, cache.ownLogForSync("Tester").getObtainedItems().get("hats").size());
		assertTrue("and five running still say so", stood(cache, "Tester", 1_154, 0));
	}

	// 2.8.7 saw this one; a count that had to fall too missed it for good, and the next walk dated the new run's
	// items from the ended one.
	@Test
	public void aRunThatEndedAndGrewBackToTheSameCountElsewhereIsAReset() throws Exception
	{
		LocalClogCache cache = hardcoreAt(temporaryFolder.newFolder(), 5_000_000, 2);
		assertTrue("the XP is lower and stays lower", stood(cache, "Tester", 40_000, 2));
		assertTrue(cache.ownLogForSync("Tester").getObtainedItems().isEmpty());
		assertNotNull(cache.ownLogForSync("Tester").getRunStartedAt());
		assertFalse(stood(cache, "Tester", 41_000, 4));

		LocalClogCache higher = hardcoreAt(temporaryFolder.newFolder(), 5_000_000, 2);
		assertTrue("or to a higher one", stood(higher, "Tester", 40_000, 9));
	}

	@Test
	public void aCountTheGameHasNotSaidIsNoFall() throws Exception
	{
		LocalClogCache cache = hardcoreAt(temporaryFolder.newFolder(), 5_000_000, 50);
		assertFalse(stood(cache, "Tester", 5_000_000, -1));
		assertFalse(stood(cache, "Tester", 5_000_100, -1));
		assertFalse("and the count held is still there to fall from", stood(cache, "Tester", 5_000_200, 48));
		assertTrue(stood(cache, "Tester", 5_000_300, 47));
	}

	// Another login's readings never carry a streak into this one's.
	@Test
	public void aStreakBelongsToOneLog() throws Exception
	{
		LocalClogCache cache = hardcoreAt(temporaryFolder.newFolder(), 5_000_000, 50);
		for (int tick = 0; tick < 4; tick++)
		{
			assertFalse(cache.startOverOnReset("Tester", 1_154, 0));
		}
		StoreLogin.logout(cache);
		assertTrue(StoreLogin.activate(cache, "Other", HASH + 1));
		cache.cacheOwnLog(clog("Other", Map.of("hats", itemList(1, 2)), obtainedItems("hats", 1, 2)));
		assertFalse(stood(cache, "Other", 2_000, 0));
		StoreLogin.logout(cache);
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		assertFalse("one more reading is the first of a new streak", cache.startOverOnReset("Tester", 3_000, 0));
	}

	@Test
	public void aCountThatRoseIsKeptForTheNextLoginWithoutTheXpRising() throws Exception
	{
		File dir = temporaryFolder.newFolder();
		LocalClogCache cache = hardcoreAt(dir, 5_000_000, 50);
		assertFalse(stood(cache, "Tester", 5_000_000, 60));
		StoreLogin.logout(cache);
		LocalClogCache relogged = onDisk(dir);
		assertTrue(StoreLogin.activate(relogged, "Tester", HASH));
		assertTrue(stood(relogged, "Tester", 6_000_000, 55));
	}

	// Before the game has said its count, or on a log saved before Kill Clog kept it, the XP decides as it always did.
	@Test
	public void withoutACountTheXpDecides() throws Exception
	{
		assertTrue(stood(hardcoreAt(temporaryFolder.newFolder(), 5_000_000, 50), "Tester", 1_154, -1));
		assertTrue(stood(hardcoreAt(temporaryFolder.newFolder(), 5_000_000, -1), "Tester", 1_154, 0));
		assertFalse(stood(hardcoreAt(temporaryFolder.newFolder(), 5_000_000, -1), "Tester", 6_000_000, 0));
	}

	// A new run's log takes no provider date from before its reset, the ended run's included.
	@Test
	public void aNewRunTakesNoDateFromBeforeItsReset() throws Exception
	{
		LocalClogCache cache = onDisk(temporaryFolder.newFolder());
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		Map<String, List<Integer>> categories = Map.of("hats", itemList(1, 2));
		cache.cacheOwnLog(clog("Tester", categories, obtainedItems("hats", 1)));
		stood(cache, "Tester", 5_000_000, -1);
		assertTrue(stood(cache, "Tester", 1_154, -1));
		Map<String, List<ClogResult.ClogItem>> undated = new HashMap<>();
		undated.put("hats", new java.util.ArrayList<>(List.of(new ClogResult.ClogItem(1, 1, null),
			new ClogResult.ClogItem(2, 1, null))));
		cache.cacheOwnLog(clog("Tester", categories, undated));
		assertNotNull("the walk keeps the run", cache.ownLogForSync("Tester").getRunStartedAt());

		String later = ClogDates.local(Instant.now().plusSeconds(60).toString());
		Map<String, List<ClogResult.ClogItem>> provider = new HashMap<>();
		provider.put("hats", List.of(new ClogResult.ClogItem(1, 1, "2026-09-01 10:00:00"),
			new ClogResult.ClogItem(2, 1, later)));
		assertTrue(cache.mergeProviderDates("Tester", provider, Collections.emptySet()));
		Map<Integer, String> dates = new HashMap<>();
		for (ClogResult.ClogItem item : cache.ownLogForSync("Tester").getObtainedItems().get("hats"))
		{
			dates.put(item.getId(), item.getDate());
		}
		assertNull("the ended run's date stays out", dates.get(1));
		assertEquals("a date in this run heals", later, dates.get(2));
	}

	@Test
	public void aCatchUpStampIsNoDateAndComesOffAnItemThatTookOne() throws Exception
	{
		// Dylan 11/7: turning TempleOSRS's plugin back on dated 12 of 420 kc's items at 05:52:16; two his log held
		// undated took it and led his Recent as today's. Five or more items sharing a second are a catch-up.
		Map<String, List<ClogResult.ClogItem>> answer = new HashMap<>();
		List<ClogResult.ClogItem> batch = new java.util.ArrayList<>();
		for (int id = 1; id <= ClogDates.CHECK_BATCH; id++)
		{
			batch.add(new ClogResult.ClogItem(id, 1, "2026-11-07 05:52:16"));
		}
		batch.add(new ClogResult.ClogItem(6, 1, "2026-10-20 13:45:58"));
		batch.add(new ClogResult.ClogItem(7, 1, "2026-10-21 08:00:00"));
		batch.add(new ClogResult.ClogItem(8, 1, "2026-10-21 08:00:00"));
		answer.put("hats", batch);
		answer.put("all_pets", List.of(new ClogResult.ClogItem(2, 1, "2026-11-07 05:52:16")));
		assertEquals("five items share the second; one repeated on a second page counts once", Set.of("2026-11-07T05:52:16Z"),
			ClogDates.checkStamps(answer));
		answer.put("hats", batch.subList(1, batch.size()));
		assertEquals("four left under five, with the repeat", Set.of(), ClogDates.checkStamps(answer));

		LocalClogCache cache = onDisk(temporaryFolder.newFolder());
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		Map<String, List<ClogResult.ClogItem>> held = new HashMap<>();
		held.put("hats", new java.util.ArrayList<>(List.of(new ClogResult.ClogItem(1, 1, "2026-11-07 05:52:16"),
			new ClogResult.ClogItem(2, 1, "2026-11-05 20:41:34"), new ClogResult.ClogItem(3, 1, null))));
		cache.cacheOwnLog(clog("Tester", Map.of("hats", itemList(1, 2, 3)), held));
		Map<String, List<ClogResult.ClogItem>> provider = new HashMap<>();
		provider.put("hats", List.of(new ClogResult.ClogItem(3, 1, "2026-10-01 09:00:00")));
		assertTrue(cache.mergeProviderDates("Tester", provider, Set.of("2026-11-07T05:52:16Z")));
		Map<Integer, String> dates = new HashMap<>();
		for (ClogResult.ClogItem item : cache.ownLogForSync("Tester").getObtainedItems().get("hats"))
		{
			dates.put(item.getId(), item.getDate());
		}
		assertNull("a date taken from a catch-up comes off", dates.get(1));
		assertEquals("Kill Clog's own date stays", "2026-11-05 20:41:34", dates.get(2));
		assertEquals("a real dated reading still fills a gap", "2026-10-01 09:00:00", dates.get(3));
	}

	// A lookup kept from before 2.8.0 held Temple's stamps, and the stripped answer took them back from it.
	@Test
	public void aLookupKeptWithStampsNeverRefillsThem() throws Exception
	{
		LocalClogCache cache = ready();
		List<ClogResult.ClogItem> stamped = new java.util.ArrayList<>();
		List<ClogResult.ClogItem> stripped = new java.util.ArrayList<>();
		for (int id = 1; id <= ClogDates.CHECK_BATCH; id++)
		{
			stamped.add(new ClogResult.ClogItem(id, 1, "2025-07-03 22:28:14"));
			stripped.add(new ClogResult.ClogItem(id, 1, null));
		}
		stamped.add(new ClogResult.ClogItem(6, 1, "2026-10-20 13:45:58"));
		stripped.add(new ClogResult.ClogItem(6, 1, null));
		cache.cacheResult(clog("Marni", Map.of("hats", itemList(1, 2, 3, 4, 5, 6)), Map.of("hats", stamped)));
		cache.cacheResult(clog("Marni", Map.of("hats", itemList(1, 2, 3, 4, 5, 6)), Map.of("hats", stripped)),
			Set.of("2025-07-03T22:28:14Z"));
		Map<Integer, String> dates = new HashMap<>();
		cache.toClogResult("Marni", null).getObtainedItems().get("hats").forEach(item -> dates.put(item.getId(), item.getDate()));
		assertNull("a stamp stays off", dates.get(1));
		assertEquals("a real date a later answer lacks still carries over", "2026-10-20 13:45:58", dates.get(6));
	}

	@Test
	public void aHealedDateMovesTheLastUpdatedStamp() throws Exception
	{
		LocalClogCache cache = onDisk(temporaryFolder.newFolder());
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		Map<String, List<ClogResult.ClogItem>> undated = new HashMap<>();
		undated.put("hats", new java.util.ArrayList<>(List.of(new ClogResult.ClogItem(1, 1, null),
			new ClogResult.ClogItem(2, 1, null))));
		cache.cacheOwnLog(clog("Tester", Map.of("hats", itemList(1, 2)), undated));
		assertNull(cache.toClogResult("Tester", Collections.emptyMap()).getLastChanged());
		Map<String, List<ClogResult.ClogItem>> provider = new HashMap<>();
		provider.put("hats", List.of(new ClogResult.ClogItem(1, 1, "2025-03-01 10:00:00"),
			new ClogResult.ClogItem(2, 1, "2024-01-01 10:00:00")));
		assertTrue(cache.mergeProviderDates("Tester", provider, Collections.emptySet()));
		assertEquals("the newest healed date", "2025-03-01 10:00:00",
			cache.toClogResult("Tester", Collections.emptyMap()).getLastChanged());
	}

	@Test
	public void liveUnlockTotalsFollowGameCountersInEitherEventOrder() throws Exception
	{
		for (int initial : List.of(0, 5))
		{
			for (boolean counterFirst : List.of(false, true))
			{
				File dir = temporaryFolder.newFolder();
				LocalClogCache cache = onDisk(dir);
				assertTrue(StoreLogin.activate(cache, "Tester", HASH));
				Map<String, List<Integer>> categories = Map.of("hats", itemList(1, 2), "other", itemList(1));
				ClogResult baseline = clog("Tester", categories, obtainedItems("hats"));
				baseline.setUniqueObtained(initial);
				cache.cacheOwnLog(baseline);
				if (counterFirst) cache.updateTotalsUpward("Tester", initial + 1, 100);
				cache.mergeObtainedItem("Tester", 1, List.of("hats", "other"), categories, 42, "Boss");
				if (!counterFirst) cache.updateTotalsUpward("Tester", initial + 1, 100);
				// A duplicate notification and a lagging counter cannot add another slot.
				cache.mergeObtainedItem("Tester", 1, List.of("hats", "other"), categories, 0, null);
				cache.updateTotalsUpward("Tester", initial, 100);
				ClogResult payload = cache.ownLogForSync("Tester");
				assertEquals(initial + 1, payload.getUniqueObtained());
				assertNotNull(payload.getObtainedItems().get("hats").get(0).getDate());
				assertEquals(42, payload.getObtainedItems().get("hats").get(0).getObtainedAtKc());
				cache.mergeObtainedItem("Tester", 2, List.of("hats"), categories, 0, null);
				cache.updateTotalsUpward("Tester", initial + 2, 100);
				LocalClogCache restarted = onDisk(dir);
				assertTrue(StoreLogin.activate(restarted, "Tester", HASH));
				assertEquals(initial + 2, restarted.ownLogForSync("Tester").getUniqueObtained());
			}
		}
	}

	@Test
	public void testMergeObtainedItemRequiresExistingCache() throws Exception
	{
		LocalClogCache cache = memory("Fast 07");
		assertFalse(cache.mergeObtainedItem("Fast 07", 2, itemListAsStrings("magus"), categoryItems("magus", 1, 2, 3), 0, null));
	}

	@Test
	public void testCategoryResyncPreservesLiveProvenance() throws Exception
	{
		LocalClogCache cache = memory("Fast 07");
		Map<String, List<Integer>> categories = categoryItems("vorkath", 1, 2, 3);
		cache.cacheOwnLog(clog("Fast 07", categories, obtainedItems("vorkath", 1)));
		cache.mergeObtainedItem("Fast 07", 2, itemListAsStrings("vorkath"), categories, 421, "Vorkath");

		// A later chalice capture rebuilds the log with bare items; the
		// wholesale replace must not cost the drop its provenance.
		Map<String, List<ClogResult.ClogItem>> bare = new HashMap<>();
		bare.put("vorkath", new ArrayList<>(List.of(
			new ClogResult.ClogItem(1, 1, null),
			new ClogResult.ClogItem(2, 1, null))));
		cache.cacheOwnLog(clog("Fast 07", categories, bare));

		ClogResult.ClogItem survived = obtainedItem(cache, "Fast 07", "vorkath", 2);
		assertEquals(421, survived.getObtainedAtKc());
		assertEquals("Vorkath", survived.getObtainedFrom());
		assertNotNull(survived.getDate());
	}

	@Test
	public void testProviderRefreshPreservesLiveProvenance() throws Exception
	{
		LocalClogCache cache = memory("Fast 07");
		Map<String, List<Integer>> categories = categoryItems("vorkath", 1, 2, 3);
		cache.cacheOwnLog(clog("Fast 07", categories, obtainedItems("vorkath", 1)));
		cache.mergeObtainedItem("Fast 07", 2, itemListAsStrings("vorkath"), categories, 421, "Vorkath");

		Map<String, List<ClogResult.ClogItem>> providerObtained = new HashMap<>();
		providerObtained.put("vorkath", new ArrayList<>(List.of(
			new ClogResult.ClogItem(1, 1, null),
			new ClogResult.ClogItem(2, 1, "2026-07-19 10:00:00"))));
		cache.cacheResult(clog("Fast 07", categories, providerObtained));

		// The live unlock marked item 2, so its record is inviolable.
		ClogResult.ClogItem survived = obtainedItem(cache, "Fast 07", "vorkath", 2);
		assertNotNull(survived.getDate());
		assertNotEquals("2026-07-19 10:00:00", survived.getDate());
		assertEquals(421, survived.getObtainedAtKc());
		assertEquals("Vorkath", survived.getObtainedFrom());
	}

	@Test
	public void testOverlayRacingLiveUnlocksNeverDropsItems() throws Exception
	{
		// The provider-date overlay lands on an HTTP completion thread while
		// live unlocks merge from the client thread; neither may lose the other.
		for (int round = 0; round < 25; round++)
		{
			LocalClogCache cache = memory("Fast 07");
			List<Integer> all = new ArrayList<>();
			for (int i = 1; i <= 260; i++)
			{
				all.add(i);
			}
			Map<String, List<Integer>> categories = new HashMap<>();
			categories.put("vorkath", all);
			Map<String, List<ClogResult.ClogItem>> seeded = new HashMap<>();
			List<ClogResult.ClogItem> seedItems = new ArrayList<>();
			List<ClogResult.ClogItem> dated = new ArrayList<>();
			for (int i = 1; i <= 200; i++)
			{
				seedItems.add(new ClogResult.ClogItem(i, 1, null));
				dated.add(new ClogResult.ClogItem(i, 1, "2026-07-19 10:00:00"));
			}
			seeded.put("vorkath", seedItems);
			cache.cacheOwnLog(clog("Fast 07", categories, seeded));
			Map<String, List<ClogResult.ClogItem>> providerDates = new HashMap<>();
			providerDates.put("vorkath", dated);

			CountDownLatch start = new CountDownLatch(1);
			Thread overlay = new Thread(() ->
			{
				try
				{
					start.await();
				}
				catch (InterruptedException e)
				{
					Thread.currentThread().interrupt();
					return;
				}
				cache.mergeProviderDates("Fast 07", providerDates, Collections.emptySet());
			});
			overlay.start();
			start.countDown();
			for (int id = 201; id <= 260; id++)
			{
				cache.mergeObtainedItem("Fast 07", id, itemListAsStrings("vorkath"), categories, id, "Vorkath");
			}
			overlay.join();
			assertEquals("round " + round, 260,
				cache.toClogResult("Fast 07", Collections.emptyMap()).getObtainedItems().get("vorkath").size());
		}
	}

	@Test
	public void testNewestObtainedDateSkipsBareItems() throws Exception
	{
		Map<String, List<ClogResult.ClogItem>> obtained = new HashMap<>();
		obtained.put("slayer", new ArrayList<>(List.of(
			new ClogResult.ClogItem(1, 1, "2026-07-12 17:18:29"),
			new ClogResult.ClogItem(2, 1, "2026-07-17 02:02:05"))));
		List<ClogResult.ClogItem> bare = new ArrayList<>(List.of(new ClogResult.ClogItem(3, 1, null)));
		obtained.put("brutus", bare);
		assertEquals("2026-07-17 02:02:05", LocalClogCache.newestObtainedDate(obtained));
		assertNull(LocalClogCache.newestObtainedDate(new HashMap<>()));
		assertNull(LocalClogCache.newestObtainedDate(Collections.singletonMap("brutus", bare)));
	}

	// Own-log marking: the sync payload's provenance boundary.

	@Test
	public void providerResultsNeverEnterTheLoggedInPlayersOwnLog() throws Exception
	{
		LocalClogCache cache = memory("Zezima");
		final int[] notified = {0};
		cache.setOwnLogChangedListener(() -> notified[0]++);
		cache.cacheResult(clog("Zezima", categoryItems("zulrah", 1, 2, 3), obtainedItems("zulrah", 1, 2)));
		assertEquals("provider writes never fire the sync trigger", 0, notified[0]);
		assertFalse("they make no own log", cache.hasDataFor("Zezima"));
		assertNull(cache.ownLogForSync("Zezima"));
		assertFalse("and a live unlock needs the account's own log", cache.mergeObtainedItem("Zezima", 3,
			itemListAsStrings("zulrah"), categoryItems("zulrah", 1, 2, 3), 0, null));

		cache.cacheOwnLog(clog("Zezima", categoryItems("zulrah", 1, 2, 3), obtainedItems("zulrah", 1)));
		cache.cacheResult(clog("Zezima", categoryItems("zulrah", 1, 2, 3), obtainedItems("zulrah", 1, 2)));
		assertEquals("a later provider copy changes nothing", 1,
			cache.ownLogForSync("Zezima").getObtainedItems().get("zulrah").size());
		cache.mergeObtainedItem("Zezima", 3, itemListAsStrings("zulrah"), categoryItems("zulrah", 1, 2, 3), 0, null);
		assertEquals(2, notified[0]);
		assertEquals(2, cache.ownLogForSync("Zezima").getObtainedItems().get("zulrah").size());
		assertEquals(2, cache.toClogResult("Zezima", Collections.emptyMap()).getObtainedItems().get("zulrah").size());
	}

	@Test
	public void testAWalkMarksEverythingAndFiresTheTrigger() throws Exception
	{
		LocalClogCache cache = memory("Zezima");
		final int[] notified = {0};
		cache.setOwnLogChangedListener(() -> notified[0]++);
		cache.cacheOwnLog(clog("Zezima", categoryItems("zulrah", 1, 2, 3), obtainedItems("zulrah", 1, 2)));
		assertEquals("the chalice walk schedules a push like any capture", 1, notified[0]);
		assertEquals(2, cache.ownLogForSync("Zezima").getObtainedItems().get("zulrah").size());
	}

	@Test
	public void providerRefreshesCannotTouchACapturedRecord() throws Exception
	{
		LocalClogCache cache = memory("Zezima");
		cache.cacheOwnLog(clog("Zezima", categoryItems("zulrah", 1, 2, 3), new HashMap<>()));
		cache.mergeObtainedItem("Zezima", 1, itemListAsStrings("zulrah"), categoryItems("zulrah", 1, 2, 3), 420, "Zulrah");

		Map<String, List<ClogResult.ClogItem>> providerObtained = new HashMap<>();
		providerObtained.put("zulrah", new ArrayList<>(List.of(
			new ClogResult.ClogItem(1, 99, "2026-01-01 00:00:00"),
			new ClogResult.ClogItem(2, 1, "2026-01-01 00:00:00"))));
		cache.cacheResult(clog("Zezima", categoryItems("zulrah", 1, 2, 3), providerObtained));
		Map<String, List<ClogResult.ClogItem>> staleObtained = new HashMap<>();
		staleObtained.put("zulrah", new ArrayList<>(List.of(new ClogResult.ClogItem(2, 1, "2026-01-01 00:00:00"))));
		cache.cacheResult(clog("Zezima", categoryItems("zulrah", 1, 2, 3), staleObtained));

		ClogResult payload = cache.ownLogForSync("Zezima");
		assertEquals(1, payload.getObtainedItems().get("zulrah").size());
		ClogResult.ClogItem kept = payload.getObtainedItems().get("zulrah").get(0);
		assertEquals(1, kept.getId());
		assertEquals("client-observed quantity survives", 1, kept.getCount());
		assertEquals("provenance survives", 420, kept.getObtainedAtKc());
		assertEquals("the panel shows the own log", 1,
			cache.toClogResult("Zezima", Collections.emptyMap()).getObtainedItems().get("zulrah").size());
	}

	@Test
	public void aCaptureInOneCategoryCarriesNoProviderRecordFromAnother() throws Exception
	{
		LocalClogCache cache = memory("Zezima");
		Map<String, List<Integer>> categories = new HashMap<>();
		categories.put("clue_b", itemList(1, 5));
		categories.put("boss_a", itemList(1, 6));
		Map<String, List<ClogResult.ClogItem>> providerObtained = new HashMap<>();
		providerObtained.put("clue_b", new ArrayList<>(List.of(new ClogResult.ClogItem(1, 99, "2026-01-01 00:00:00"))));
		cache.cacheResult(clog("Zezima", categories, providerObtained));
		cache.cacheOwnLog(clog("Zezima", categories, new HashMap<>()));
		cache.mergeObtainedItem("Zezima", 1, itemListAsStrings("boss_a"), categories, 420, "Boss A");

		ClogResult payload = cache.ownLogForSync("Zezima");
		assertNull("the provider-only category ships nothing", payload.getObtainedItems().get("clue_b"));
		assertEquals(1, payload.getObtainedItems().get("boss_a").get(0).getCount());
	}

	@Test
	public void testEmptyFirstCaptureShipsNoProviderItems() throws Exception
	{
		LocalClogCache cache = memory("Newbie");
		cache.cacheOwnLog(clog("Newbie", categoryItems("zulrah", 1, 2, 3), new HashMap<>()));
		cache.cacheResult(clog("Newbie", categoryItems("zulrah", 1, 2, 3), obtainedItems("zulrah", 1, 2)));
		ClogResult payload = cache.ownLogForSync("Newbie");
		assertNotNull(payload);
		assertTrue("provider items cannot ride a zero-capture log", payload.getObtainedItems().isEmpty());
		assertFalse(cache.ownLogHasItems("Newbie"));
	}

	@Test
	public void testOwnLogPresenceIsPayloadAware() throws Exception
	{
		LocalClogCache cache = memory("Zezima");
		cache.cacheResult(clog("Zezima", categoryItems("zulrah", 1, 2, 3), obtainedItems("zulrah", 1, 2),
			"2026-08-01 00:00:00", AccountType.REGULAR));
		assertFalse(cache.ownLogHasItems("Zezima"));
		assertFalse(cache.ownLogSetUp("Zezima"));

		cache.cacheOwnLog(clog("Zezima", categoryItems("zulrah", 1, 2, 3), new HashMap<>(),
			"2026-08-01 00:00:00", AccountType.REGULAR));
		assertTrue("an empty walk completes setup", cache.ownLogSetUp("Zezima"));
		assertFalse("but carries nothing", cache.ownLogHasItems("Zezima"));
		assertTrue("and syncs as it is", cache.ownLogReadyForActive());
		cache.mergeObtainedItem("Zezima", 3, itemListAsStrings("zulrah"), categoryItems("zulrah", 1, 2, 3), 0, null);
		assertTrue(cache.ownLogHasItems("Zezima"));
		assertTrue(cache.ownLogReadyForActive());
	}

	@Test
	public void testEmptyFirstCaptureIsNotAPayload() throws Exception
	{
		LocalClogCache cache = memory("Fresh Acct");
		cache.cacheOwnLog(clog("Fresh Acct", new HashMap<>(), new HashMap<>(),
			"2026-08-01 00:00:00", AccountType.REGULAR));
		assertTrue("an empty first walk still completes local setup", cache.hasDataFor("Fresh Acct"));
		assertTrue(cache.ownLogSetUp("Fresh Acct"));
		assertNotNull(cache.toClogResult("Fresh Acct", new HashMap<>()));
		assertFalse("an empty first walk must not read as a sendable payload", cache.ownLogHasItems("Fresh Acct"));
	}

	@Test
	public void testSessionEndAndRequestCommitHaveOneAtomicOrder() throws Exception
	{
		LocalClogCache cache = new LocalClogCache(new Gson(), new NoopScheduledExecutorService());
		Session epoch = Session.none(0);
		CountDownLatch commitEntered = new CountDownLatch(1);
		CountDownLatch releaseCommit = new CountDownLatch(1);
		CountDownLatch logoutStarted = new CountDownLatch(1);
		ExecutorService workers = Executors.newFixedThreadPool(2);
		try
		{
			Future<String> committed = workers.submit(() -> cache.commitIfSessionCurrent(epoch, () ->
			{
				commitEntered.countDown();
				try
				{
					releaseCommit.await(1, TimeUnit.SECONDS);
				}
				catch (InterruptedException e)
				{
					Thread.currentThread().interrupt();
				}
				return "enqueued";
			}));
			assertTrue(commitEntered.await(1, TimeUnit.SECONDS));
			Future<?> logout = workers.submit(() ->
			{
				logoutStarted.countDown();
				StoreLogin.logout(cache);
			});
			assertTrue(logoutStarted.await(1, TimeUnit.SECONDS));
			assertFalse("logout waits behind an already-committed enqueue", logout.isDone());
			releaseCommit.countDown();
			assertEquals("enqueued", committed.get(1, TimeUnit.SECONDS));
			logout.get(1, TimeUnit.SECONDS);
			assertNull("the ended epoch cannot enqueue another request", cache.commitIfSessionCurrent(epoch, () -> "late"));
		}
		finally
		{
			releaseCommit.countDown();
			workers.shutdownNow();
		}
	}

	// ── helpers ──

	private static LocalClogCache memory(String player)
	{
		LocalClogCache cache = new LocalClogCache(new Gson(), new InlineScheduledExecutorService());
		cache.open(() -> null);
		assertTrue(StoreLogin.activate(cache, player, HASH));
		return cache;
	}

	/** Open, in memory, nobody logged in. */
	static LocalClogCache ready()
	{
		LocalClogCache cache = new LocalClogCache(new Gson(), new InlineScheduledExecutorService());
		cache.open(() -> null);
		return cache;
	}

	@Test
	public void aLoginReadsItsOwnLogFreshSoAnotherClientsDropsSurvive() throws Exception
	{
		File dir = temporaryFolder.newFolder();
		Map<String, List<Integer>> categories = Map.of("hats", itemList(1, 2));
		LocalClogCache first = onDisk(dir);
		assertTrue(StoreLogin.activate(first, "Tester", HASH));
		first.cacheOwnLog(clog("Tester", categories, obtainedItems("hats")));
		// A second client starts for an alt and loads the folder as it is now.
		LocalClogCache second = onDisk(dir);
		// The first plays on: a drop, dated, at its kill count.
		assertTrue(first.mergeObtainedItem("Tester", 1, List.of("hats"), categories, 42, "Boss"));
		StoreLogin.logout(first);
		// The account logs into the second client, whose next capture rewrites the log.
		assertTrue(StoreLogin.activate(second, "Tester", HASH));
		second.cacheOwnLog(clog("Tester", categories, obtainedItems("hats", 1)));
		ClogResult.ClogItem drop = obtainedItem(onDisk(dir), "Tester", "hats", 1);
		assertEquals("the drop's kill count, which a page capture can't recover", 42, drop.getObtainedAtKc());
		assertNotNull(drop.getDate());
	}

	@Test
	public void aFreshReadFromTheLastLoginNeverCountsForTheNext() throws Exception
	{
		CapturingScheduledExecutorService writer = new CapturingScheduledExecutorService();
		LocalClogCache cache = new LocalClogCache(new Gson(), writer);
		File dir = temporaryFolder.newFolder();
		cache.open(() -> TestFolders.folder(dir));
		writer.runQueued();
		assertFalse(cache.serve(new Session(1, "Tester", HASH)));
		// A relog onto the same account while the last login's fresh read is still on the disk thread.
		Session next = new Session(2, "Tester", HASH);
		assertFalse(cache.serve(next));
		writer.runQueued();
		assertFalse("the next login waits for a fresh read of its own", cache.serve(next));
		writer.runQueued();
		assertTrue(cache.serve(next));
	}

	@Test
	public void aCaptureNotYetWrittenOutlivesTheNextLoginsFreshRead() throws Exception
	{
		File dir = temporaryFolder.newFolder();
		Map<String, List<Integer>> categories = Map.of("hats", itemList(1, 2));
		LocalClogCache before = onDisk(dir);
		assertTrue(StoreLogin.activate(before, "Tester", HASH));
		before.cacheOwnLog(clog("Tester", categories, obtainedItems("hats", 1)));
		CapturingScheduledDebounceService writer = new CapturingScheduledDebounceService();
		LocalClogCache cache = new LocalClogCache(new Gson(), writer);
		cache.open(() -> TestFolders.folder(dir));
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		assertTrue(cache.mergeObtainedItem("Tester", 2, List.of("hats"), categories, 7, "Boss"));
		StoreLogin.logout(cache);
		// The drop's save is still waiting out its debounce when the account logs in again.
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		assertTrue("the older copy on disk never replaces it", cache.hasObtainedItem("Tester", 2, List.of("hats")));
		writer.runQueued();
		assertTrue(cache.hasObtainedItem("Tester", 2, List.of("hats")));
		assertTrue(onDisk(dir).hasObtainedItem("Tester", 2, List.of("hats")));
	}

	static LocalClogCache onDisk(File dir)
	{
		LocalClogCache cache = new LocalClogCache(new Gson(), new InlineScheduledExecutorService());
		cache.open(() -> TestFolders.folder(dir));
		return cache;
	}

	static File ownFile(File dir, long hash)
	{
		return new File(dir, StoreFiles.ownFileName(Long.toString(hash)));
	}

	private static ClogResult.ClogItem obtainedItem(LocalClogCache cache, String playerName, String category, int itemId)
	{
		for (ClogResult.ClogItem item : cache.toClogResult(playerName, Collections.emptyMap()).getObtainedItems().get(category))
		{
			if (item.getId() == itemId)
			{
				return item;
			}
		}
		return null;
	}

	static ClogResult clog(String playerName, Map<String, List<Integer>> categories,
		Map<String, List<ClogResult.ClogItem>> obtained)
	{
		return clog(playerName, categories, obtained, null, null);
	}

	private static ClogResult clog(String playerName, Map<String, List<Integer>> categories,
		Map<String, List<ClogResult.ClogItem>> obtained, String lastChanged, AccountType accountType)
	{
		return new ClogResult(playerName, obtained, categories, new HashMap<>(), lastChanged, accountType);
	}

	static Map<String, List<Integer>> categoryItems(String category, int... itemIds)
	{
		Map<String, List<Integer>> categories = new HashMap<>();
		categories.put(category, itemList(itemIds));
		return categories;
	}

	private static List<Integer> itemList(int... itemIds)
	{
		List<Integer> items = new ArrayList<>();
		for (int itemId : itemIds)
		{
			items.add(itemId);
		}
		return items;
	}

	private static List<String> itemListAsStrings(String... items)
	{
		List<String> result = new ArrayList<>();
		Collections.addAll(result, items);
		return result;
	}

	static Map<String, List<ClogResult.ClogItem>> obtainedItems(String category, int... itemIds)
	{
		Map<String, List<ClogResult.ClogItem>> obtained = new HashMap<>();
		List<ClogResult.ClogItem> items = new ArrayList<>();
		for (int itemId : itemIds)
		{
			items.add(new ClogResult.ClogItem(itemId, 1, null));
		}
		obtained.put(category, items);
		return obtained;
	}

	// A file that parses but holds an empty slot where an item belongs is damaged like any other: it is set aside, and
	// every other account's log in the folder still loads.
	@Test
	public void aSavedLogHoldingAnEmptySlotIsSetAsideAndTheOthersStillLoad() throws Exception
	{
		File dir = temporaryFolder.newFolder();
		LocalClogCache first = onDisk(dir);
		for (long hash = HASH; hash < HASH + 6; hash++)
		{
			assertTrue(StoreLogin.activate(first, "Tester " + hash, hash));
			first.cacheOwnLog(clog("Tester " + hash, categoryItems("hats", 2978), obtainedItems("hats", 2978)));
			StoreLogin.logout(first);
		}
		java.nio.file.Path file = ownFile(dir, HASH + 2).toPath();
		String saved = Files.readString(file);
		String damaged = saved.replaceFirst("\"hats\":\\[\\{[^\\]]*\\]", "\"hats\":[null]");
		assertFalse(saved.equals(damaged));
		Files.writeString(file, damaged);

		LocalClogCache cache = onDisk(dir);
		for (long hash = HASH; hash < HASH + 6; hash++)
		{
			assertTrue(StoreLogin.activate(cache, "Tester " + hash, hash));
			assertEquals(hash != HASH + 2, cache.ownLogHasItems("Tester " + hash));
			StoreLogin.logout(cache);
		}
		assertEquals(1, dir.list((folder, name) -> name.startsWith(".unreadable-")).length);
	}

	@Test
	public void aLogDamagedSinceTheFolderLoadedIsSetAsideAtTheNextLogin() throws Exception
	{
		File dir = temporaryFolder.newFolder();
		LocalClogCache cache = onDisk(dir);
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		cache.cacheOwnLog(clog("Tester", categoryItems("hats", 2978), obtainedItems("hats", 2978)));
		StoreLogin.logout(cache);
		Files.writeString(ownFile(dir, HASH).toPath(), "{broken");
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		String[] aside = dir.list((folder, name) -> name.startsWith(".unreadable-"));
		assertEquals("the damaged bytes are kept aside", 1, aside.length);
		assertTrue("and the copy in memory still serves", cache.ownLogHasItems("Tester"));
	}

	// A page of the log's own list that is no list loaded, then failed every sync and every look at the log.
	@Test
	public void aSavedLogWhoseListOfPagesIsDamagedIsSetAsideToo() throws Exception
	{
		for (String page : new String[]{"null", "[2978,null]"})
		{
			File dir = temporaryFolder.newFolder();
			LocalClogCache cache = onDisk(dir);
			assertTrue(StoreLogin.activate(cache, "Tester", HASH));
			cache.cacheOwnLog(clog("Tester", categoryItems("hats", 2978), obtainedItems("hats", 2978)));
			StoreLogin.logout(cache);
			File file = ownFile(dir, HASH);
			String saved = Files.readString(file.toPath());
			// The list of pages comes before the obtained items in a saved log, so the first "hats" is its page.
			int at = saved.indexOf("\"hats\":[2978]");
			assertTrue(saved, at > 0 && saved.indexOf("\"categories\"") < at && at < saved.indexOf("\"obtained\""));
			Files.writeString(file.toPath(), saved.substring(0, at) + "\"hats\":" + page + saved.substring(at + 13));

			LocalClogCache reloaded = onDisk(dir);
			assertTrue(StoreLogin.activate(reloaded, "Tester", HASH));
			assertEquals(page, 1, dir.list((folder, name) -> name.startsWith(".unreadable-")).length);
			assertFalse(reloaded.ownLogHasItems("Tester"));
			assertNull("as a log never saved: nothing left to fail on", reloaded.toClogResult("Tester", Map.of()));
		}
	}

	@Test
	public void aFreshReadOfALogRenamedOnAnotherClientLeavesTheOldNameToNobody() throws Exception
	{
		File dir = temporaryFolder.newFolder();
		LocalClogCache a = onDisk(dir);
		assertTrue(StoreLogin.activate(a, "Old Name", HASH));
		a.cacheOwnLog(clog("Old Name", categoryItems("hats", 2978), obtainedItems("hats", 2978)));
		StoreLogin.logout(a);
		LocalClogCache b = onDisk(dir);
		assertTrue(StoreLogin.activate(b, "Main", 79L));
		StoreLogin.logout(b);
		// The account comes back as New Name on the first client, then logs in on the second.
		assertTrue(StoreLogin.activate(a, "New Name", HASH));
		StoreLogin.logout(a);
		assertTrue(StoreLogin.activate(b, "New Name", HASH));
		StoreLogin.logout(b);
		assertFalse("a stranger who takes the old name is never served this account's log", b.hasDataFor("Old Name"));
		assertTrue(b.hasDataFor("New Name"));
	}

	@Test
	public void eachLoginReadsWhatAnotherClientSavedSinceOnTheRealDiskThread() throws Exception
	{
		// The store's own disk thread, as the plugin runs it: the read lands later, behind any save it queued.
		File dir = temporaryFolder.newFolder();
		LocalClogCache played = new LocalClogCache(new Gson());
		LocalClogCache other = new LocalClogCache(new Gson());
		played.open(() -> TestFolders.folder(dir));
		other.open(() -> TestFolders.folder(dir));
		try
		{
			assertTrue(StoreLogin.activate(played, "Tester", HASH));
			played.cacheOwnLog(clog("Tester", categoryItems("hats", 2978, 2991), obtainedItems("hats", 2978)));
			StoreLogin.logout(played);
			String first = awaitSaved(dir, null);
			assertTrue("the other client takes up the account", StoreLogin.activate(other, "Tester", HASH));
			assertNotNull("with what the first one saved", obtainedItem(other, "Tester", "hats", 2978));
			StoreLogin.logout(other);

			// Played again on the first client: the next login on the other reads it fresh, not its earlier copy.
			assertTrue(StoreLogin.activate(played, "Tester", HASH));
			played.cacheOwnLog(clog("Tester", categoryItems("hats", 2978, 2991), obtainedItems("hats", 2978, 2991)));
			StoreLogin.logout(played);
			awaitSaved(dir, first);
			assertTrue(StoreLogin.activate(other, "Tester", HASH));
			assertNotNull(obtainedItem(other, "Tester", "hats", 2991));
		}
		finally
		{
			played.shutdown();
			other.shutdown();
		}
	}

	@Test
	public void aLeagueStoreOpenedBeforeTheMainFolderWaitsForIt() throws Exception
	{
		// A League world can log in while the main store is still loading: its store waits for the main folder and
		// opens its own under it, rather than staying in memory all session with its captures never written.
		File dir = temporaryFolder.newFolder();
		java.util.concurrent.CompletableFuture<net.runelite.client.util.Filepath> main = new java.util.concurrent.CompletableFuture<>();
		LocalClogCache league = LocalClogCache.league(new Gson(), main, "league-x");
		try
		{
			Thread.sleep(200);
			assertFalse(league.folder().isDone());
			main.complete(TestFolders.folder(dir));
			assertNotNull(league.folder().get(5, TimeUnit.SECONDS));
			assertTrue(new File(dir, "leagues/league-x").isDirectory());
		}
		finally
		{
			league.shutdown();
		}
	}

	/**
	 * Waits for the debounced save on the store's own thread to put the account's file in place anew; its contents. It
	 * reads the file only once the folder says the file was replaced, never on a timer: on Windows a read of the file
	 * makes the save's replace fail, and the save tries again 5 s later, then 10 s, so reading every 25 ms once ran
	 * this wait past 15 s.
	 */
	private static String awaitSaved(File dir, String before) throws Exception
	{
		long until = System.currentTimeMillis() + 15000;
		File own = ownFile(dir, HASH);
		try (WatchService watch = FileSystems.getDefault().newWatchService())
		{
			own.getParentFile().toPath().register(watch, StandardWatchEventKinds.ENTRY_CREATE,
				StandardWatchEventKinds.ENTRY_MODIFY);
			// A save that landed before the watch began shows in this first read; one after it, in an event.
			boolean replaced = true;
			while (true)
			{
				String now = replaced && own.isFile() ? Files.readString(own.toPath()) : null;
				if (now != null && !now.equals(before))
				{
					return now;
				}
				long left = until - System.currentTimeMillis();
				assertTrue("the save landed within 15 s", left > 0);
				WatchKey key = watch.poll(left, TimeUnit.MILLISECONDS);
				replaced = false;
				if (key != null)
				{
					// The save writes a temporary file beside it first: only an event for the account's file itself, or
					// the folder's word that it dropped events, which could have been that one.
					for (WatchEvent<?> event : key.pollEvents())
					{
						replaced |= event.kind() == StandardWatchEventKinds.OVERFLOW
							|| own.getName().equals(String.valueOf(event.context()));
					}
					key.reset();
				}
			}
		}
	}

	@Test
	public void aSavedCopyOwnsEachOfItsCollections() throws Exception
	{
		PlayerClogData src = new PlayerClogData();
		src.obtained = new java.util.HashMap<>();
		src.categories = new java.util.HashMap<>();
		src.pageCounts = new java.util.HashMap<>();
		src.pageCountsUnsent = new java.util.HashSet<>();
		src.pendingUnlocks = new java.util.ArrayList<>();
		java.lang.reflect.Method copy = LocalClogCache.class.getDeclaredMethod("shallowCopy", PlayerClogData.class);
		copy.setAccessible(true);
		PlayerClogData made = (PlayerClogData) copy.invoke(null, src);
		assertNotSame(src.obtained, made.obtained);
		assertNotSame(src.categories, made.categories);
		assertNotSame(src.pageCounts, made.pageCounts);
		assertNotSame(src.pageCountsUnsent, made.pageCountsUnsent);
		assertNotSame(src.pendingUnlocks, made.pendingUnlocks);
	}
}
