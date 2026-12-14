package com.killclog;

import com.google.gson.Gson;
import java.io.IOException;
import java.lang.reflect.Field;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import net.runelite.api.clan.ClanTitle;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

/**
 * Parsing, cache-path, and intercepted HTTP tests for RuneProfile CA + Collection Log responses.
 */
public class RuneProfileServiceTest
{
	@Rule
	public TemporaryFolder temporaryFolder = new TemporaryFolder();

	private RuneProfileService service;

	@Before
	public void setUp()
	{
		service = new RuneProfileService(null, new Gson(), null);
	}

	@Test
	public void testParseAccountSummaryCarriesAccountTypeAndCa()
	{
		String json = "{\"username\":\"gim\",\"accountType\":"
			+ "{\"id\":5,\"key\":\"hardcore_group_ironman\",\"name\":\"Hardcore Group Ironman\"},"
			+ "\"combatAchievements\":["
			+ "{\"id\":1,\"name\":\"Easy\",\"completed\":41,\"total\":41},"
			+ "{\"id\":2,\"name\":\"Medium\",\"completed\":12,\"total\":60}"
			+ "]}";
		RuneProfileService.RuneProfileSummary summary = service.parseAccountSummary(json);
		assertNotNull(summary);
		assertEquals(AccountType.HARDCORE_GROUP_IRONMAN, summary.accountType);
		assertNotNull(summary.combatAchievements);
		assertEquals(CombatAchievementTier.EASY, summary.combatAchievements.getTier());
		assertEquals(41, TestViews.completed(summary.combatAchievements, CombatAchievementTier.EASY));
	}

	@Test
	public void testParseAccountSummaryFallsBackToId()
	{
		String json = "{\"accountType\":{\"id\":4,\"key\":\"new-gim-key\"},\"combatAchievements\":[]}";
		RuneProfileService.RuneProfileSummary summary = service.parseAccountSummary(json);
		assertNotNull(summary);
		assertEquals(AccountType.GROUP_IRONMAN, summary.accountType);
	}

	@Test
	public void testParseAccountSummaryNameOnlyAccountType()
	{
		String json = "{\"accountType\":{\"name\":\"Ultimate Ironman\"},\"combatAchievements\":[]}";
		RuneProfileService.RuneProfileSummary summary = service.parseAccountSummary(json);
		assertNotNull(summary);
		assertEquals(AccountType.ULTIMATE_IRONMAN, summary.accountType);
	}

	@Test
	public void testSummary404CooldownKeepsCachedSuccess() throws Exception
	{
		CombatAchievementResult ca = CombatAchievementResult.of(
			Collections.singletonMap(CombatAchievementTier.EASY, 41), null);
		RuneProfileService.RuneProfileSummary cached =
			new RuneProfileService.RuneProfileSummary(AccountType.GROUP_IRONMAN, ca, null, null);

		summaryCache().put("cached", cached);
		longCache("summaryFetchTimes").put("cached", 0L);
		longCache("summaryNotFoundTimes").put("cached", System.currentTimeMillis());

		assertSame(ca, service.lookup("cached").join());
	}

	@Test
	public void aCachedGroupmateHealsAgainstTheirGroupsCounts() throws Exception
	{
		// A group of four's rows, every task it counts done: Grandmaster against its own counts, Master against the whole.
		Map<CombatAchievementTier, Integer> whole = new EnumMap<>(CombatAchievementTier.class);
		Map<CombatAchievementTier, Integer> four = new EnumMap<>(CombatAchievementTier.class);
		StringBuilder rows = new StringBuilder();
		for (CombatAchievementTier tier : CombatAchievementTier.values())
		{
			whole.put(tier, tier.totalTasks);
			four.put(tier, tier.totalTasks - (tier == CombatAchievementTier.MASTER ? 9 : 0));
			rows.append(rows.length() == 0 ? "" : ",").append("{\"name\":\"").append(tier.name().toLowerCase())
				.append("\",\"completed\":").append(four.get(tier)).append(",\"total\":").append(four.get(tier)).append('}');
		}
		CaCatalog catalog = new CaCatalog();
		TestViews.set(catalog, "totals", Map.of(0, whole, 4, four));
		// Looked up before your first login reads the catalog: no group known yet, so Master against the whole game.
		CombatAchievementResult early = service.parseCombatAchievements("{\"data\":[" + rows + "]}");
		assertEquals(0, early.getGroupSize());
		summaryCache().put("early", new RuneProfileService.RuneProfileSummary(AccountType.GROUP_IRONMAN, early, null, null));
		longCache("summaryFetchTimes").put("early", System.currentTimeMillis());
		TestViews.inject(service, catalog);
		CombatAchievementResult mate = service.parseCombatAchievements("{\"data\":[" + rows + "]}");
		assertEquals(CombatAchievementTier.GRANDMASTER, mate.getTier());
		summaryCache().put("mate", new RuneProfileService.RuneProfileSummary(AccountType.GROUP_IRONMAN, mate, null, null));
		longCache("summaryFetchTimes").put("mate", System.currentTimeMillis());
		assertEquals(CombatAchievementTier.GRANDMASTER, service.getCached("mate").getTier());
		// Once it's read, the early answer reads their group's, as a fresh one does.
		CombatAchievementResult healed = service.getCached("early");
		assertEquals(4, healed.getGroupSize());
		assertEquals(CombatAchievementTier.GRANDMASTER, healed.getTier());
		assertEquals((int) four.get(CombatAchievementTier.MASTER), TestViews.total(healed, CombatAchievementTier.MASTER));
	}

	@Test
	public void testCachedSummaryHealsAgainstLiveCatalog() throws Exception
	{
		// The release-day cache hole: a Grandmaster verdict computed before
		// the catalog captured sits in the summary cache for its TTL. Reads
		// must rebase it against the current catalog with no new HTTP
		// response (the null http client here would fail any request).
		Map<CombatAchievementTier, Integer> full = new EnumMap<>(CombatAchievementTier.class);
		for (CombatAchievementTier tier : CombatAchievementTier.values())
		{
			full.put(tier, tier.totalTasks);
		}
		CombatAchievementResult stale = CombatAchievementResult.of(full, null);
		assertEquals(CombatAchievementTier.GRANDMASTER, stale.getTier());

		summaryCache().put("cbc",
			new RuneProfileService.RuneProfileSummary(AccountType.GROUP_IRONMAN, stale, null, null));
		longCache("summaryFetchTimes").put("cbc", System.currentTimeMillis());

		Map<CombatAchievementTier, Integer> expanded = new EnumMap<>(full);
		expanded.put(CombatAchievementTier.GRANDMASTER,
			full.get(CombatAchievementTier.GRANDMASTER) + 8);
		TestViews.inject(service, TestViews.caCatalog(expanded));

		CombatAchievementResult healed = service.lookup("cbc").join();
		assertEquals(CombatAchievementTier.MASTER, healed.getTier());
		assertFalse(healed.isAllComplete());
		assertEquals(CombatAchievementTier.MASTER, service.getCached("cbc").getTier());
	}

	@Test
	public void testClog404CooldownKeepsCachedSuccess() throws Exception
	{
		ClogResult cached = new ClogResult(
			"cached",
			Collections.emptyMap(),
			Collections.emptyMap(),
			Collections.emptyMap(),
			null,
			AccountType.GROUP_IRONMAN
		);

		clogCache().put("cached", cached);
		longCache("clogFetchTimes").put("cached", 0L);
		longCache("clogNotFoundTimes").put("cached", System.currentTimeMillis());
		longCache("summaryNotFoundTimes").put("cached", System.currentTimeMillis());

		assertSame(cached, service.lookupClog("cached").join());
	}

	@Test
	public void testParsePointsAndTier()
	{
		String json = "{\"data\":["
			+ "{\"id\":1,\"name\":\"Easy\",\"completed\":41,\"total\":41},"
			+ "{\"id\":2,\"name\":\"Medium\",\"completed\":64,\"total\":64}"
			+ "]}";
		CombatAchievementResult r = service.parseCombatAchievements(json);
		assertNotNull(r);
		assertEquals(169, r.getTotalPoints());
		assertEquals(CombatAchievementTier.MEDIUM, r.getTier());
		assertEquals(41, TestViews.completed(r, CombatAchievementTier.EASY));
		assertEquals(64, TestViews.total(r, CombatAchievementTier.MEDIUM));
	}

	@Test
	public void testParseGrandmasterReward()
	{
		String json = "{\"data\":["
			+ "{\"name\":\"Easy\",\"completed\":41,\"total\":41},"
			+ "{\"name\":\"Medium\",\"completed\":64,\"total\":64},"
			+ "{\"name\":\"Hard\",\"completed\":89,\"total\":89},"
			+ "{\"name\":\"Elite\",\"completed\":166,\"total\":166},"
			+ "{\"name\":\"Master\",\"completed\":173,\"total\":173},"
			+ "{\"name\":\"Grandmaster\",\"completed\":122,\"total\":122}"
			+ "]}";
		CombatAchievementResult r = service.parseCombatAchievements(json);
		assertNotNull(r);
		assertEquals(CombatAchievementTier.GRANDMASTER, r.getTier());
		assertTrue(r.isAllComplete());
	}

	@Test
	public void testParseMissingCompletedTreatedAsZero()
	{
		String json = "{\"data\":[{\"name\":\"Easy\",\"total\":33}]}";
		CombatAchievementResult r = service.parseCombatAchievements(json);
		assertNotNull(r);
		assertEquals(0, TestViews.completed(r, CombatAchievementTier.EASY));
		assertEquals(0, r.getTotalPoints());
		assertNull(r.getTier());
	}

	@Test
	public void testParseMissingDataKey()
	{
		assertNull(service.parseCombatAchievements("{\"error\":\"not found\"}"));
	}

	@Test
	public void testParseDataNotArray()
	{
		assertNull(service.parseCombatAchievements("{\"data\":{}}"));
	}

	@Test
	public void testParseEmptyData()
	{
		assertNull(service.parseCombatAchievements("{\"data\":[]}"));
	}

	@Test
	public void testParseUnrecognizedTiersOnly()
	{
		assertNull(service.parseCombatAchievements("{\"data\":[{\"name\":\"Legendary\",\"completed\":5}]}"));
	}

	@Test
	public void testParseGarbage()
	{
		assertNull(service.parseCombatAchievements("not json"));
		assertNull(service.parseCombatAchievements(""));
	}

	@Test
	public void testParseClogBasic()
	{
		String json = "{\"obtained\":42,\"total\":1500,\"tabs\":["
			+ "{\"name\":\"Bosses\",\"pages\":["
			+ "{\"name\":\"Zulrah\",\"items\":["
			+ "{\"id\":12921,\"name\":\"Tanzanite fang\",\"quantity\":2},"
			+ "{\"id\":12922,\"name\":\"Magic fang\",\"quantity\":0},"
			+ "{\"id\":12927,\"name\":\"Serpentine visage\",\"quantity\":1}"
			+ "]}"
			+ "]}"
			+ "]}";
		ClogResult r = service.parseCollectionLog("TestPlayer", json);
		assertNotNull(r);
		assertTrue(r.isFromRuneProfile());
		assertFalse(r.isFromTemple());
		assertFalse(r.isFromKillclog());
		assertEquals("TestPlayer", r.getPlayerName());
		assertEquals(42, r.getUniqueObtained());
		assertEquals(1500, r.getUniqueTotal());

		// Category key: "Zulrah" -> "zulrah"
		Map<String, List<Integer>> cats = r.getCategoryItems();
		assertTrue(cats.containsKey("zulrah"));
		assertEquals(3, cats.get("zulrah").size());

		// Only items with quantity > 0 appear in obtainedItems.
		Map<String, List<ClogResult.ClogItem>> obtained = r.getObtainedItems();
		assertTrue(obtained.containsKey("zulrah"));
		assertEquals(2, obtained.get("zulrah").size());
		assertEquals(12921, obtained.get("zulrah").get(0).getId());
		assertEquals(2, obtained.get("zulrah").get(0).getCount());
	}

	@Test
	public void testParseClogMultipleTabs()
	{
		String json = "{\"obtained\":5,\"total\":100,\"tabs\":["
			+ "{\"name\":\"Bosses\",\"pages\":["
			+ "{\"name\":\"Vorkath\",\"items\":[{\"id\":1,\"name\":\"Dragonbone necklace\",\"quantity\":1}]}"
			+ "]},"
			+ "{\"name\":\"Raids\",\"pages\":["
			+ "{\"name\":\"Chambers of Xeric\",\"items\":["
			+ "{\"id\":2,\"name\":\"Twisted bow\",\"quantity\":0},"
			+ "{\"id\":3,\"name\":\"Dragon claws\",\"quantity\":1}"
			+ "]}"
			+ "]}"
			+ "]}";
		ClogResult r = service.parseCollectionLog("multi", json);
		assertNotNull(r);
		assertEquals(2, r.getCategoryItems().size());
		assertTrue(r.getCategoryItems().containsKey("vorkath"));
		assertTrue(r.getCategoryItems().containsKey("chambers_of_xeric"));
		assertEquals(1, r.getObtainedItems().get("vorkath").size());
		assertEquals(1, r.getObtainedItems().get("chambers_of_xeric").size());
	}

	@Test
	public void testParseClogAllZeroCatalogIsUnsynced()
	{
		// RuneProfile returns this full catalog skeleton when no player snapshot exists.
		String json = "{\"obtained\":0,\"total\":50,\"tabs\":["
			+ "{\"name\":\"Bosses\",\"pages\":["
			+ "{\"name\":\"Cerberus\",\"items\":["
			+ "{\"id\":1,\"name\":\"Primordial crystal\",\"quantity\":0},"
			+ "{\"id\":2,\"name\":\"Pegasian crystal\",\"quantity\":0}"
			+ "]}"
			+ "]}"
			+ "]}";
		assertTrue(service.parseCollectionLog("dry", json).getObtainedItems().isEmpty());
	}

	@Test
	public void testParseClogRootZeroWithPositiveItemRemainsData()
	{
		String json = "{\"obtained\":0,\"total\":50,\"tabs\":["
			+ "{\"name\":\"Bosses\",\"pages\":["
			+ "{\"name\":\"Cerberus\",\"items\":["
			+ "{\"id\":1,\"name\":\"Primordial crystal\",\"quantity\":1}"
			+ "]}"
			+ "]}"
			+ "]}";
		ClogResult result = service.parseCollectionLog("inconsistent-root", json);
		assertNotNull(result);
		assertTrue(result.isFromRuneProfile());
		assertEquals(1, result.getObtainedItems().get("cerberus").size());
	}

	@Test
	public void aGarbledItemIdFailsTheWholeLogRatherThanReadingAsItemZero()
	{
		String json = "{\"obtained\":1,\"total\":5,\"tabs\":[{\"name\":\"Bosses\",\"pages\":[{\"name\":\"Zilyana\",\"items\":["
			+ "{\"id\":{},\"name\":\"A\",\"quantity\":1},{\"id\":2,\"name\":\"B\",\"quantity\":1}]}]}]}";
		assertNull(service.parseCollectionLog("garbled", json));
	}

	@Test
	public void testParseClogPositiveRootWithoutPositiveItemsIsInvalid()
	{
		String json = "{\"obtained\":1,\"total\":50,\"tabs\":["
			+ "{\"name\":\"Bosses\",\"pages\":["
			+ "{\"name\":\"Cerberus\",\"items\":["
			+ "{\"id\":1,\"name\":\"Primordial crystal\",\"quantity\":0}"
			+ "]}"
			+ "]}"
			+ "]}";
		assertNull(service.parseCollectionLog("invalid", json));
	}

	@Test
	public void yourOwnTiersAreRuneProfilesUntilTheGameHasBeenReadOnThisPc() throws Exception
	{
		AtomicInteger requests = new AtomicInteger();
		OkHttpClient client = cannedClient(200, "{\"accountType\":{\"id\":0,\"key\":\"normal\"},"
			+ "\"combatAchievements\":[{\"name\":\"Easy\",\"completed\":41,\"total\":41}]}", requests);
		LocalCaCache local = new LocalCaCache(new Gson(), new InlineScheduledExecutorService());
		local.open(TestFolders.folder(temporaryFolder.newFolder()));
		local.serve(new Session(1, "Self Probe", 1L));
		service = new RuneProfileService(client, new Gson(), local);
		try
		{
			// Logged in, nothing kept from an earlier session, the world not yet settled: RuneProfile's stand in.
			assertEquals(41, TestViews.completed(service.lookup("Self Probe").join(), CombatAchievementTier.EASY));
			// The game answers, and from then on only the game speaks for you.
			local.cacheResult("Self Probe", 1L, Map.of(CombatAchievementTier.EASY, 3), null, 0);
			assertEquals(3, TestViews.completed(service.lookup("Self Probe").join(), CombatAchievementTier.EASY));
		}
		finally
		{
			client.dispatcher().executorService().shutdownNow();
			client.connectionPool().evictAll();
		}
	}

	@Test
	public void aRuneProfileAnswerLandingAfterTheGameWasReadNeverReplacesIt() throws Exception
	{
		// A new PC: nothing kept, so the login's lookup waits on RuneProfile, which is slow.
		CountDownLatch release = new CountDownLatch(1);
		OkHttpClient client = clanClient(chain -> release.await(5, TimeUnit.SECONDS));
		LocalCaCache local = new LocalCaCache(new Gson(), new InlineScheduledExecutorService());
		local.open(TestFolders.folder(temporaryFolder.newFolder()));
		local.serve(new Session(1, "Self Probe", 1L));
		service = new RuneProfileService(client, new Gson(), local);
		try
		{
			CompletableFuture<CombatAchievementResult> asked = service.lookup("Self Probe");
			// The world settles and the game is read while that answer is still out.
			local.cacheResult("Self Probe", 1L, Map.of(CombatAchievementTier.EASY, 3), null, 0);
			release.countDown();
			CombatAchievementResult late = asked.get(5, TimeUnit.SECONDS);
			assertNotNull("the late answer is the game's, not RuneProfile's none", late);
			assertEquals(3, TestViews.completed(late, CombatAchievementTier.EASY));
		}
		finally
		{
			release.countDown();
			client.dispatcher().executorService().shutdownNow();
			client.connectionPool().evictAll();
		}
	}

	@Test
	public void testActivePlayerKeepsLocalDataButLearnsRuneProfilePresence() throws Exception
	{
		AtomicInteger requests = new AtomicInteger();
		OkHttpClient client = cannedClient(200, "{\"accountType\":{\"id\":4,\"key\":\"group_ironman\"},"
			+ "\"combatAchievements\":[{\"name\":\"Easy\",\"completed\":41,\"total\":41}]}", requests);
		service = new RuneProfileService(client, new Gson(), activeLocalCa("Self Probe", 3));

		try
		{
			assertFalse(service.hasProfile("Self Probe"));
			CombatAchievementResult ca = service.lookup("Self Probe").join();
			assertEquals(3, TestViews.completed(ca, CombatAchievementTier.EASY));

			awaitProfile("Self Probe", true);
			// RuneProfile's view of the account never reaches the player's own badge.
			assertNull(service.getCachedAccountType("Self Probe"));
			assertEquals(3, TestViews.completed(service.lookup("self probe").join(), CombatAchievementTier.EASY));
			assertEquals(1, requests.get());
		}
		finally
		{
			client.dispatcher().executorService().shutdownNow();
			client.connectionPool().evictAll();
		}
	}

	@Test
	public void testTheSummaryCarriesTheClansName()
	{
		RuneProfileService.RuneProfileSummary withClan = service.parseAccountSummary(
			"{\"clan\":{\"name\":\"Log Chasers\",\"rank\":40,\"icon\":24,\"title\":\"Recruit\"}}");
		assertEquals("Log Chasers", withClan.clan);
		assertEquals("the title's id picks its clan-chat icon", 24, withClan.clanTitle.getId());
		assertEquals("Recruit", withClan.clanTitle.getName());
		assertNull("a clan without a title has no icon", service.parseAccountSummary(
			"{\"clan\":{\"name\":\"Log Chasers\"}}").clanTitle);
		assertNull(service.parseAccountSummary("{\"clan\":null}"));
		assertNull(service.parseAccountSummary("{\"clan\":{\"name\":\"  \"}}"));
	}

	@Test
	public void testAPlayersClanAndTitleComeFromRuneProfilesSummary() throws Exception
	{
		summaryCache().put("lynx titan", new RuneProfileService.RuneProfileSummary(null, null, "Clannabis",
			new ClanTitle(-3, "Deputy Owner")));
		Map<String, Long> fetched = cache("summaryFetchTimes");
		fetched.put("lynx titan", System.currentTimeMillis());
		assertEquals("Clannabis", service.clan("Lynx Titan"));
		assertEquals(-3, service.clanTitle("Lynx Titan").getId());
		assertNull(service.clan("Nobody"));
		assertNull(service.clanTitle("Nobody"));
	}

	@Test
	public void testHasProfileMatchesTheCanonicalSpellingOfATypedName() throws Exception
	{
		assertFalse(service.hasProfile(null));
		assertFalse(service.hasProfile("420 kc"));
		summaryCache().put("420 kc", new RuneProfileService.RuneProfileSummary(AccountType.IRONMAN, null, null, null));
		assertTrue(service.hasProfile("420 KC"));
		assertTrue(service.hasProfile("420_kc"));
		assertFalse(service.hasProfile("421 kc"));
	}

	@Test
	public void testActivePlayerWithoutARuneProfileIsNotCredited() throws Exception
	{
		AtomicInteger requests = new AtomicInteger();
		OkHttpClient client = cannedClient(404, "{\"error\":\"Account not found\"}", requests);
		service = new RuneProfileService(client, new Gson(), activeLocalCa("Self Probe", 3));

		try
		{
			service.lookup("Self Probe").join();
			long deadline = System.currentTimeMillis() + 5000;
			while (longCache("summaryNotFoundTimes").get("self probe") == null
				&& System.currentTimeMillis() < deadline)
			{
				Thread.sleep(10);
			}
			assertNotNull(longCache("summaryNotFoundTimes").get("self probe"));
			assertFalse(service.hasProfile("Self Probe"));

			// The hour-long negative cache absorbs the next self lookup.
			service.lookup("Self Probe").join();
			assertEquals(1, requests.get());
		}
		finally
		{
			client.dispatcher().executorService().shutdownNow();
			client.connectionPool().evictAll();
		}
	}

	private LocalCaCache activeLocalCa(String player, int easyCompleted) throws IOException
	{
		LocalCaCache local = new LocalCaCache(new Gson(), new InlineScheduledExecutorService());
		local.open(TestFolders.folder(temporaryFolder.newFolder()));
		local.serve(new Session(1, player, 1L));
		local.cacheResult(player, 1L, Map.of(CombatAchievementTier.EASY, easyCompleted), null, 0);
		return local;
	}

	@Test
	public void theClanStaysWithItsLookupWhateverItsAgeUntilRuneProfileHasNoProfile() throws Exception
	{
		// 2.6.2: a Player Summary hovered more than five minutes after its lookup (A q p Weed, 10/13) lost its clan,
		// because the clan was read only while the answer was fresh enough to skip asking again.
		// Held under the shared name key, as every answer is stored (RsnInputPolicy.key).
		summaryCache().put("a q p weed", new RuneProfileService.RuneProfileSummary(AccountType.IRONMAN, null,
			"Iron Clan", new ClanTitle(24, "Recruit")));
		longCache("summaryFetchTimes").put("a q p weed", System.currentTimeMillis() - 66 * 60 * 1000);
		assertEquals("Iron Clan", service.clan("A q p Weed"));
		assertEquals("any spelling finds it", "Iron Clan", service.clan("A_q_p_Weed"));
		assertEquals(24, service.clanTitle("A q p Weed").getId());
		assertTrue(service.hasProfile("a q p weed"));
		assertEquals("a comparison's badge reads the same answer", AccountType.IRONMAN,
			service.getCachedAccountType("A q p Weed"));

		// The stale answer is asked again; RuneProfile no longer holding the player clears it.
		AtomicInteger requests = new AtomicInteger();
		service = new RuneProfileService(cannedClient(404, "{}", requests), new Gson(), null);
		summaryCache().put("a q p weed", new RuneProfileService.RuneProfileSummary(AccountType.IRONMAN, null,
			"Iron Clan", new ClanTitle(24, "Recruit")));
		longCache("summaryFetchTimes").put("a q p weed", System.currentTimeMillis() - 66 * 60 * 1000);
		service.lookup("a q p weed").get(5, TimeUnit.SECONDS);
		assertEquals(1, requests.get());
		assertNull(service.clan("A q p Weed"));
		assertFalse(service.hasProfile("A q p Weed"));
		assertNull("no spelling keeps the gone profile's clan", service.clan("A_q_p_Weed"));
		assertNull(service.getCachedAccountType("A q p Weed"));
		assertNull("its freshness goes with it", longCache("summaryFetchTimes").get("a q p weed"));

		// A new answer replaces what the name held, so the older clan and type never stand for it.
		service = new RuneProfileService(cannedClient(200, "{\"accountType\":{\"id\":0,\"key\":\"normal\"},"
			+ "\"clan\":{\"name\":\"New Clan\",\"rank\":40,\"icon\":24,\"title\":\"Recruit\"}}", requests), new Gson(), null);
		summaryCache().put("a q p weed", new RuneProfileService.RuneProfileSummary(AccountType.IRONMAN, null,
			"Old Clan", new ClanTitle(24, "Recruit")));
		longCache("summaryFetchTimes").put("a q p weed", System.currentTimeMillis() - 66 * 60 * 1000);
		service.lookup("A_q_p_Weed").get(5, TimeUnit.SECONDS);
		assertEquals("New Clan", service.clan("a q p weed"));
		assertEquals("New Clan", service.clan("A_q_p_Weed"));
		assertEquals(AccountType.REGULAR, service.getCachedAccountType("a_q_p_weed"));
	}

	@Test
	public void twoSpellingsAnsweringAtOnceLeaveOneAnswer() throws Exception
	{
		// Asked together, two spellings of one name are one lookup: one request, and one answer held for both.
		AtomicInteger requests = new AtomicInteger();
		CountDownLatch release = new CountDownLatch(1);
		OkHttpClient client = clanClient(chain ->
		{
			requests.incrementAndGet();
			release.await(5, TimeUnit.SECONDS);
		});
		service = new RuneProfileService(client, new Gson(), null);
		CompletableFuture<?> spaced = service.lookup("a q p weed");
		CompletableFuture<?> underscored = service.lookup("a_q_p_weed");
		release.countDown();
		CompletableFuture.allOf(underscored, spaced).get(5, TimeUnit.SECONDS);
		assertEquals(1, requests.get());
		assertEquals(1, summaryCache().size());
		assertEquals("New Clan", service.clan("A_q_p_Weed"));
		assertEquals("held under the one shared key", Collections.singleton("a q p weed"), summaryCache().keySet());
	}

	private static String task(int index, boolean done)
	{
		return "{\"index\":" + index + ",\"tierId\":1,\"name\":\"T\",\"completed\":" + done + ",\"exempt\":false}";
	}

	private static final String TASKS = "{\"totalPoints\":6,\"tierReached\":null,\"data\":[" + task(0, true) + ","
		+ task(1, false) + "," + task(33, true) + "," + task(127, true) + "," + task(654, true) + "]}";

	@Test
	public void runeProfilesTaskListReadsAsTheGamesVarps()
	{
		int[] varps = service.parseTasks(TASKS);
		assertEquals("the game's 21 varps", CaTasks.DONE_VARPS.length, varps.length);
		assertTrue(CaTasks.done(varps, 0));
		assertFalse(CaTasks.done(varps, 1));
		assertTrue(CaTasks.done(varps, 33));
		assertTrue("bit 31 of the fourth varp", CaTasks.done(varps, 127));
		assertTrue(CaTasks.done(varps, 654));
		assertTrue("a task past the game's varps today widens them", CaTasks.done(service.parseTasks(
			"{\"data\":[" + task(700, true) + "]}"), 700));
		assertNull("none done, as RuneProfile answers an account it holds no tasks for",
			service.parseTasks("{\"totalPoints\":0,\"data\":[" + task(0, false) + "]}"));
		for (String bad : new String[]{"{}", "{\"data\":{}}", "[]", "{\"data\":[1]}",
			"{\"data\":[{\"completed\":true}]}", "{\"data\":[{\"index\":3,\"completed\":\"yes\"}]}",
			"{\"data\":[{\"index\":-1,\"completed\":true}]}", "{\"data\":[{\"index\":2.5,\"completed\":true}]}",
			"{\"data\":[{\"index\":2048,\"completed\":true}]}", "{\"data\":[{\"index\":\"3\",\"completed\":true}]}"})
		{
			try
			{
				service.parseTasks(bad);
				fail(bad + " is no reading, never none done");
			}
			catch (RuntimeException expected)
			{
				// garbled
			}
		}
	}

	@Test
	public void aLookupAsksRuneProfileWhichTasksAreDoneOnlyWhereItsTiersHaveSome() throws Exception
	{
		AtomicInteger summaries = new AtomicInteger();
		AtomicInteger taskLists = new AtomicInteger();
		int[] taskCode = {200};
		String[] summary = {"{\"combatAchievements\":[{\"name\":\"Easy\",\"completed\":4,\"total\":41}]}"};
		OkHttpClient client = new OkHttpClient.Builder()
			.addInterceptor(chain ->
			{
				boolean list = chain.request().url().encodedPath().endsWith("/combat-achievements/tasks");
				(list ? taskLists : summaries).incrementAndGet();
				return new Response.Builder()
					.request(chain.request())
					.protocol(Protocol.HTTP_1_1)
					.code(list ? taskCode[0] : 200)
					.message("canned")
					.body(ResponseBody.create(MediaType.parse("application/json"), list ? TASKS : summary[0]))
					.build();
			})
			.build();
		service = new RuneProfileService(client, new Gson(), null);
		try
		{
			CombatAchievementResult read = service.lookup("Task Probe").join();
			assertEquals(4, TestViews.completed(read, CombatAchievementTier.EASY));
			assertTrue(CaTasks.done(read.getTaskVarps(), 654));
			assertTrue("and held with the tiers", CaTasks.done(service.getCached("Task Probe").getTaskVarps(), 33));
			service.lookup("Task Probe").join();
			assertEquals("asked once, then held as the summary is", 1, taskLists.get());

			taskCode[0] = 500;
			CombatAchievementResult failed = service.lookup("Failing Probe").join();
			assertEquals("a failed list leaves the tiers", 4, TestViews.completed(failed, CombatAchievementTier.EASY));
			assertNull(failed.getTaskVarps());

			summary[0] = "{\"combatAchievements\":[{\"name\":\"Easy\",\"completed\":0,\"total\":41}]}";
			int asked = taskLists.get();
			assertNull(service.lookup("New Probe").join().getTaskVarps());
			assertEquals("no tasks done, nothing to ask", asked, taskLists.get());
		}
		finally
		{
			client.dispatcher().executorService().shutdownNow();
			client.connectionPool().evictAll();
		}
	}

	@Test
	public void aSlowTaskListNeverCostsTheTiersAndLandsForTheNextLookup() throws Exception
	{
		CountDownLatch release = new CountDownLatch(1);
		OkHttpClient client = new OkHttpClient.Builder()
			.addInterceptor(chain ->
			{
				boolean list = chain.request().url().encodedPath().endsWith("/combat-achievements/tasks");
				if (list)
				{
					try
					{
						release.await(10, TimeUnit.SECONDS);
					}
					catch (InterruptedException e)
					{
						Thread.currentThread().interrupt();
					}
				}
				return new Response.Builder()
					.request(chain.request())
					.protocol(Protocol.HTTP_1_1)
					.code(200)
					.message("canned")
					.body(ResponseBody.create(MediaType.parse("application/json"), list ? TASKS
						: "{\"combatAchievements\":[{\"name\":\"Easy\",\"completed\":4,\"total\":41}]}"))
					.build();
			})
			.build();
		service = new RuneProfileService(client, new Gson(), null);
		try
		{
			long start = System.currentTimeMillis();
			CombatAchievementResult read = service.lookup("Slow Probe").get(LookupFanout.CA_TIMEOUT_SECONDS, TimeUnit.SECONDS);
			assertTrue("inside the lookup's wait", System.currentTimeMillis() - start < LookupFanout.CA_TIMEOUT_SECONDS * 1000L);
			assertEquals(4, TestViews.completed(read, CombatAchievementTier.EASY));
			assertNull(read.getTaskVarps());
			release.countDown();
			long deadline = System.currentTimeMillis() + 5000;
			while (service.getCached("Slow Probe").getTaskVarps() == null && System.currentTimeMillis() < deadline)
			{
				Thread.sleep(10);
			}
			assertTrue("landed later, held for the next lookup", CaTasks.done(service.getCached("Slow Probe").getTaskVarps(), 0));
		}
		finally
		{
			release.countDown();
			client.dispatcher().executorService().shutdownNow();
			client.connectionPool().evictAll();
		}
	}

	@Test
	public void aGroupmatesTaskListKeepsTheGroupTheirRowsSay() throws Exception
	{
		// A group of four's rows, every task it counts done: Master less the nine tasks it is spared.
		Map<CombatAchievementTier, Integer> whole = new EnumMap<>(CombatAchievementTier.class);
		Map<CombatAchievementTier, Integer> four = new EnumMap<>(CombatAchievementTier.class);
		StringBuilder rows = new StringBuilder();
		for (CombatAchievementTier tier : CombatAchievementTier.values())
		{
			whole.put(tier, tier.totalTasks);
			four.put(tier, tier.totalTasks - (tier == CombatAchievementTier.MASTER ? 9 : 0));
			rows.append(rows.length() == 0 ? "" : ",").append("{\"name\":\"").append(tier.name().toLowerCase())
				.append("\",\"completed\":").append(four.get(tier)).append(",\"total\":").append(four.get(tier)).append('}');
		}
		CaCatalog catalog = new CaCatalog();
		TestViews.set(catalog, "totals", Map.of(0, whole, 4, four));
		String summary = "{\"combatAchievements\":[" + rows + "]}";
		OkHttpClient client = new OkHttpClient.Builder()
			.addInterceptor(chain ->
			{
				boolean list = chain.request().url().encodedPath().endsWith("/combat-achievements/tasks");
				return new Response.Builder()
					.request(chain.request())
					.protocol(Protocol.HTTP_1_1)
					.code(200)
					.message("canned")
					.body(ResponseBody.create(MediaType.parse("application/json"), list ? TASKS : summary))
					.build();
			})
			.build();
		service = new RuneProfileService(client, new Gson(), null);
		TestViews.inject(service, catalog);
		try
		{
			CombatAchievementResult read = service.lookup("Mate Probe").join();
			assertTrue(CaTasks.done(read.getTaskVarps(), 654));
			assertEquals("the lookup's task list keeps their group", 4, read.getGroupSize());
			assertEquals("and so does the one held", 4, service.getCached("Mate Probe").getGroupSize());
		}
		finally
		{
			client.dispatcher().executorService().shutdownNow();
			client.connectionPool().evictAll();
		}
	}

	/** Answers every RuneProfile summary with a clan named for the spelling asked, after {@code before} runs. */
	private static OkHttpClient clanClient(InterruptibleStep before)
	{
		return new OkHttpClient.Builder()
			.addInterceptor(chain ->
			{
				try
				{
					before.run(chain);
				}
				catch (InterruptedException e)
				{
					Thread.currentThread().interrupt();
				}
				String clan = chain.request().url().toString().contains("_") ? "Old Clan" : "New Clan";
				return new Response.Builder()
					.request(chain.request())
					.protocol(Protocol.HTTP_1_1)
					.code(200)
					.message("canned")
					.body(ResponseBody.create(MediaType.parse("application/json"),
						"{\"clan\":{\"name\":\"" + clan + "\",\"rank\":40,\"icon\":24,\"title\":\"Recruit\"}}"))
					.build();
			})
			.build();
	}

	private interface InterruptibleStep
	{
		void run(okhttp3.Interceptor.Chain chain) throws InterruptedException;
	}

	private static OkHttpClient cannedClient(int code, String body, AtomicInteger requests)
	{
		return new OkHttpClient.Builder()
			.addInterceptor(chain ->
			{
				requests.incrementAndGet();
				return new Response.Builder()
					.request(chain.request())
					.protocol(Protocol.HTTP_1_1)
					.code(code)
					.message("canned")
					.body(ResponseBody.create(MediaType.parse("application/json"), body))
					.build();
			})
			.build();
	}

	private void awaitProfile(String player, boolean expected) throws InterruptedException
	{
		long deadline = System.currentTimeMillis() + 5000;
		while (service.hasProfile(player) != expected && System.currentTimeMillis() < deadline)
		{
			Thread.sleep(10);
		}
		assertEquals(expected, service.hasProfile(player));
	}

	@Test
	public void testAllZeroClogIsHealthyNegativeAndKeepsAccountIdentity() throws Exception
	{
		AtomicInteger summaryRequests = new AtomicInteger();
		AtomicInteger clogRequests = new AtomicInteger();
		CountDownLatch clogStarted = new CountDownLatch(1);
		CountDownLatch releaseClog = new CountDownLatch(1);
		String summaryJson = "{\"accountType\":{\"id\":6,"
			+ "\"key\":\"unranked_group_ironman\",\"name\":\"Unranked Group Ironman\"},"
			+ "\"combatAchievements\":[]}";
		String zeroClogJson = "{\"obtained\":0,\"total\":1717,\"tabs\":["
			+ "{\"name\":\"Bosses\",\"pages\":["
			+ "{\"name\":\"Cerberus\",\"items\":["
			+ "{\"id\":1,\"name\":\"Primordial crystal\",\"quantity\":0}"
			+ "]}"
			+ "]}"
			+ "]}";
		OkHttpClient client = new OkHttpClient.Builder()
			.addInterceptor(chain ->
			{
				boolean clog = chain.request().url().encodedPath().endsWith("/collection-log");
				String body = clog ? zeroClogJson : summaryJson;
				(clog ? clogRequests : summaryRequests).incrementAndGet();
				if (clog)
				{
					clogStarted.countDown();
					try
					{
						if (!releaseClog.await(5, TimeUnit.SECONDS))
						{
							throw new IOException("Timed out waiting to release clog response");
						}
					}
					catch (InterruptedException e)
					{
						Thread.currentThread().interrupt();
						throw new IOException(e);
					}
				}
				return new Response.Builder()
					.request(chain.request())
					.protocol(Protocol.HTTP_1_1)
					.code(200)
					.message("OK")
					.body(ResponseBody.create(MediaType.parse("application/json"), body))
					.build();
			})
			.build();
		service = new RuneProfileService(client, new Gson(), null);

		try
		{
			service.lookup("BigWhiteCroc").join();
			assertEquals(AccountType.UNRANKED_GROUP_IRONMAN,
				service.getCachedAccountType("BigWhiteCroc"));

			ClogResult stale = new ClogResult("BigWhiteCroc", Collections.emptyMap(),
				Collections.emptyMap(), Collections.emptyMap(), null, null);
			clogCache().put("bigwhitecroc", stale);
			longCache("clogFetchTimes").put("bigwhitecroc", 0L);
			longCache("clogFailures").put("bigwhitecroc", 0L);
			recordBreakerFailure();
			recordBreakerFailure();
			assertTrue(hasRecentFailure());

			CompletableFuture<ClogResult> lookup = service.lookupClog("BigWhiteCroc");
			assertTrue(clogStarted.await(5, TimeUnit.SECONDS));
			releaseClog.countDown();
			assertNull(lookup.join());
			assertFalse(clogCache().containsKey("bigwhitecroc"));
			assertFalse(longCache("clogFetchTimes").containsKey("bigwhitecroc"));
			assertFalse(longCache("clogFailures").containsKey("bigwhitecroc"));
			assertNotNull(longCache("clogNotFoundTimes").get("bigwhitecroc"));
			assertEquals(AccountType.UNRANKED_GROUP_IRONMAN,
				service.getCachedAccountType("BigWhiteCroc"));

			// The negative cache serves the second lookup without another request.
			assertNull(service.lookupClog("BigWhiteCroc").join());
			assertEquals(1, summaryRequests.get());
			assertEquals(1, clogRequests.get());
			for (long failure : recentFailures())
			{
				assertEquals(0L, failure);
			}
		}
		finally
		{
			client.dispatcher().executorService().shutdownNow();
			client.connectionPool().evictAll();
		}
	}

	@Test
	public void testParseClogItemNamesResolved()
	{
		String json = "{\"obtained\":1,\"total\":10,\"tabs\":["
			+ "{\"name\":\"Bosses\",\"pages\":["
			+ "{\"name\":\"Zulrah\",\"items\":["
			+ "{\"id\":12921,\"name\":\"Tanzanite fang\",\"quantity\":1},"
			+ "{\"id\":12922,\"quantity\":0}"  // missing name field
			+ "]}"
			+ "]}"
			+ "]}";
		ClogResult r = service.parseCollectionLog("names", json);
		assertNotNull(r);
		// Item 12921 has a name and is considered resolved.
		assertTrue(r.isItemResolved(12921));
		// Item 12922 has no name field and remains unresolved.
		assertFalse(r.isItemResolved(12922));
	}

	@Test
	public void testParseClogNullLastChanged()
	{
		String json = "{\"obtained\":1,\"total\":10,\"tabs\":["
			+ "{\"name\":\"Bosses\",\"pages\":["
			+ "{\"name\":\"Graardor\",\"items\":[{\"id\":1,\"name\":\"B\",\"quantity\":1}]}"
			+ "]}"
			+ "]}";
		ClogResult r = service.parseCollectionLog("nodate", json);
		assertNotNull(r);
		assertNull(r.getLastChanged());
		assertNull(r.getProviderAccountType());
	}

	@Test
	public void testParseClogEmptyTabs()
	{
		assertNull(service.parseCollectionLog("empty", "{\"obtained\":0,\"total\":0,\"tabs\":[]}"));
	}

	@Test
	public void testParseClogEmptyCatalogPageIsInvalid()
	{
		String json = "{\"obtained\":0,\"total\":50,\"tabs\":["
			+ "{\"name\":\"Bosses\",\"pages\":["
			+ "{\"name\":\"Cerberus\",\"items\":[]}"
			+ "]}"
			+ "]}";
		assertNull(service.parseCollectionLog("empty-page", json));
	}

	@Test
	public void testParseClogMissingTabs()
	{
		assertNull(service.parseCollectionLog("none", "{\"obtained\":0,\"total\":0}"));
	}

	@Test
	public void testParseClogTabsNotArray()
	{
		assertNull(service.parseCollectionLog("bad", "{\"tabs\":{}}"));
	}

	@Test
	public void testParseClogGarbage()
	{
		assertNull(service.parseCollectionLog("x", "not json at all"));
		assertNull(service.parseCollectionLog("x", ""));
	}

	@Test
	public void testParseClogMalformedItems()
	{
		// Non-object item entries are skipped.
		String json = "{\"obtained\":1,\"total\":5,\"tabs\":["
			+ "{\"name\":\"Bosses\",\"pages\":["
			+ "{\"name\":\"Zilyana\",\"items\":[42,{\"id\":1,\"name\":\"A\",\"quantity\":1}]}"
			+ "]}"
			+ "]}";
		ClogResult r = service.parseCollectionLog("partial", json);
		assertNotNull(r);
		assertEquals(1, r.getObtainedItems().get("zilyana").size());
	}

	@Test
	public void testParseClogPageMissingName()
	{
		// Pages without names are ignored.
		String json = "{\"obtained\":0,\"total\":0,\"tabs\":["
			+ "{\"name\":\"Bosses\",\"pages\":["
			+ "{\"items\":[{\"id\":1,\"name\":\"X\",\"quantity\":1}]}"
			+ "]}"
			+ "]}";
		ClogResult r = service.parseCollectionLog("nopage", json);
		// No valid pages means empty categories, so parsing returns null.
		assertNull(r);
	}

	@Test
	public void testNormalizePageKeySimple()
	{
		assertEquals("zulrah", ClogService.bossToCategory("Zulrah"));
		assertEquals("vorkath", ClogService.bossToCategory("Vorkath"));
		assertEquals("cerberus", ClogService.bossToCategory("Cerberus"));
	}

	@Test
	public void testNormalizePageKeySpaces()
	{
		assertEquals("dagannoth_kings", ClogService.bossToCategory("Dagannoth Kings"));
		assertEquals("chambers_of_xeric", ClogService.bossToCategory("Chambers of Xeric"));
		assertEquals("theatre_of_blood", ClogService.bossToCategory("Theatre of Blood"));
	}

	@Test
	public void testNormalizePageKeyApostrophe()
	{
		// Kree'arra has an override because naive normalization gives "kreearra".
		assertEquals("kree_arra", ClogService.bossToCategory("Kree'arra"));
		// Other apostrophes strip normally, joining adjacent characters.
		assertEquals("kril_tsutsaroth", ClogService.bossToCategory("K'ril Tsutsaroth"));
	}

	@Test
	public void testNormalizePageKeyThePrefix()
	{
		// "The Hueycoatl" and "The Royal Titans" strip "The" by override.
		assertEquals("hueycoatl", ClogService.bossToCategory("The Hueycoatl"));
		assertEquals("royal_titans", ClogService.bossToCategory("The Royal Titans"));
		// Other "The" names keep it through normal normalization.
		assertEquals("the_nightmare", ClogService.bossToCategory("The Nightmare"));
		assertEquals("the_gauntlet", ClogService.bossToCategory("The Gauntlet"));
	}

	@Test
	public void testNormalizePageKeyCommanderZilyana()
	{
		assertEquals("commander_zilyana", ClogService.bossToCategory("Commander Zilyana"));
	}

	@Test
	public void testNormalizePageKeySpecialChars()
	{
		// Parentheses, colons, hyphens -> underscore, then trailing underscores trimmed
		assertEquals("fortis_colosseum", ClogService.bossToCategory("Fortis Colosseum"));
		assertEquals("tombs_of_amascut", ClogService.bossToCategory("Tombs of Amascut"));
	}

	@Test
	public void testNormalizePageKeySharesBossCategoryCanon()
	{
		assertEquals("callisto_and_artio", ClogService.bossToCategory("Artio"));
		assertEquals("callisto_and_artio", ClogService.bossToCategory("Callisto"));
		assertEquals("vetion_and_calvarion", ClogService.bossToCategory("Cal'varion"));
		assertEquals("vetion_and_calvarion", ClogService.bossToCategory("Vet'ion"));
		assertEquals("venenatis_and_spindel", ClogService.bossToCategory("Venenatis"));
		assertEquals("venenatis_and_spindel", ClogService.bossToCategory("Spindel"));
		assertEquals("chambers_of_xeric", ClogService.bossToCategory("Chambers of Xeric: Challenge Mode"));
		assertEquals("theatre_of_blood", ClogService.bossToCategory("Theatre of Blood: Hard Mode"));
		assertEquals("tombs_of_amascut", ClogService.bossToCategory("Tombs of Amascut: Expert Mode"));
		assertEquals("the_fight_caves", ClogService.bossToCategory("TzTok-Jad"));
		assertEquals("the_inferno", ClogService.bossToCategory("TzKal-Zuk"));
		assertEquals("the_nightmare", ClogService.bossToCategory("Phosani's Nightmare"));
		assertEquals("the_gauntlet", ClogService.bossToCategory("The Corrupted Gauntlet"));
		assertEquals("moons_of_peril", ClogService.bossToCategory("Lunar Chests"));
	}

	/** The old per-map names, now each lane's own maps ("summaryFetchTimes" is the summary lane's fetched). */
	@SuppressWarnings("unchecked")
	private <T> Map<String, T> cache(String fieldName) throws Exception
	{
		Field field = RuneProfileService.class.getDeclaredField(fieldName.startsWith("summary") ? "summaries" : "clogs");
		field.setAccessible(true);
		HttpUtil.Lane<?> lane = (HttpUtil.Lane<?>) field.get(service);
		switch (fieldName.replaceFirst("^(summary|clog)", ""))
		{
			case "Cache":
				return (Map<String, T>) lane.values;
			case "FetchTimes":
				return (Map<String, T>) (Map<?, ?>) lane.fetched;
			case "NotFoundTimes":
				return (Map<String, T>) (Map<?, ?>) lane.notFound;
			case "Failures":
				return (Map<String, T>) (Map<?, ?>) lane.failed;
			default:
				throw new AssertionError(fieldName);
		}
	}

	private Map<String, RuneProfileService.RuneProfileSummary> summaryCache() throws Exception
	{
		return cache("summaryCache");
	}

	private Map<String, ClogResult> clogCache() throws Exception
	{
		return cache("clogCache");
	}

	private Map<String, Long> longCache(String fieldName) throws Exception
	{
		return cache(fieldName);
	}

	private CircuitBreaker breaker() throws Exception
	{
		Field field = RuneProfileService.class.getDeclaredField("breaker");
		field.setAccessible(true);
		return (CircuitBreaker) field.get(service);
	}

	private long[] recentFailures() throws Exception
	{
		Field field = CircuitBreaker.class.getDeclaredField("recentFailures");
		field.setAccessible(true);
		return (long[]) field.get(breaker());
	}

	private boolean hasRecentFailure() throws Exception
	{
		for (long failure : recentFailures())
		{
			if (failure != 0L)
			{
				return true;
			}
		}
		return false;
	}

	private void recordBreakerFailure() throws Exception
	{
		breaker().failure();
	}
}
