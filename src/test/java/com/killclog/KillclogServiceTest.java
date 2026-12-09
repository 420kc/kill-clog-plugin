package com.killclog;

import com.google.gson.Gson;
import java.lang.reflect.Field;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;

/**
 * Parsing tests for the killclog.com read leg: sync-index
 * membership, proof-view responses, pb caching, and timestamp conversion.
 * Network behaviour is not exercised.
 */
public class KillclogServiceTest
{
	private KillclogService service;

	@Before
	public void setUp()
	{
		service = new KillclogService(null, new Gson(), null);
	}

	@Test
	public void testParseSyncIndexLowercasesNames()
	{
		Set<String> names = service.parseSyncIndex(
			"{\"schema\":1,\"count\":2,\"names\":[\"420 kc\",\"Fast 07\"]}");
		assertNotNull(names);
		assertEquals(2, names.size());
		assertTrue(names.contains("420 kc"));
		assertTrue(names.contains("fast 07"));
	}

	@Test
	public void aPlayerSyncsToKillClogWhenTheSyncListNamesThem() throws Exception
	{
		assertFalse("no list yet, no answer", service.isSynced("420 kc"));
		Field index = KillclogService.class.getDeclaredField("syncIndex");
		index.setAccessible(true);
		index.set(service, service.parseSyncIndex("{\"names\":[\"420 kc\"]}"));
		assertTrue("as the Kill Clog lookup keys it, whatever capitals", service.isSynced("420 KC"));
		// Whatever spelling Jagex accepts, on either side: the list's "am_trick" is the lookup's "am trick".
		assertTrue(service.isSynced("420_kc"));
		assertTrue(service.isSynced("420-KC"));
		index.set(service, service.parseSyncIndex("{\"names\":[\"am_trick\"]}"));
		assertTrue(service.isSynced("Am Trick"));
		assertFalse(service.isSynced("Marni"));
		assertFalse(service.isSynced(null));
	}

	@Test
	public void aLeagueMissRestsAMinuteAndAMainMissAnHour() throws Exception
	{
		Field lane = KillclogService.class.getDeclaredField("clogs");
		lane.setAccessible(true);
		@SuppressWarnings("unchecked")
		HttpUtil.Lane<ClogResult> clogs = (HttpUtil.Lane<ClogResult>) lane.get(service);
		String league = KillclogService.modeKey("demonic-pacts", "420 kc");
		String main = KillclogService.modeKey(GameMode.MAIN, "420 kc");
		assertNull(service.onProofViewResponse(404, null, "420 kc", league));
		assertNull(service.onProofViewResponse(404, null, "420 kc", main));
		assertTrue(clogs.resting(league));
		assertTrue(clogs.resting(main));
		// A minute and a moment on: the League is asked again, since nothing else notices its first sync.
		long later = 61_000;
		clogs.notFound.replaceAll((key, at) -> at - later);
		assertFalse(clogs.resting(league));
		assertTrue(clogs.resting(main));
	}

	@Test
	public void theActiveLeagueIsOnlyEverAPlainSlug()
	{
		service.parseSyncIndex("{\"names\":[],\"active_league\":\"demonic-pacts\"}");
		assertEquals("demonic-pacts", service.activeLeague());
		for (String unsafe : new String[]{"main", "../etc", "Demonic-Pacts", "a/b", "", "x".repeat(41)})
		{
			service.parseSyncIndex("{\"names\":[],\"active_league\":\"" + unsafe + "\"}");
			assertNull(unsafe, service.activeLeague());
		}
		service.parseSyncIndex("{\"names\":[],\"active_league\":null}");
		assertNull(service.activeLeague());
		service.parseSyncIndex("{\"names\":[]}");
		assertNull(service.activeLeague());
	}

	@Test
	public void aLeaguesPbProfileIsOnlyEverItsOwn()
	{
		service.parseSyncIndex("{\"names\":[],\"active_league\":\"demonic-pacts\",\"active_league_profile\":\"DEMONIC_PACTS_LEAGUE\"}");
		assertEquals("DEMONIC_PACTS_LEAGUE", service.leagueProfileType("demonic-pacts"));
		assertNull("another League never borrows it", service.leagueProfileType("raging-echoes"));
		service.parseSyncIndex("{\"names\":[],\"active_league\":\"demonic-pacts\"}");
		assertNull("RuneLite does not know the League yet", service.leagueProfileType("demonic-pacts"));
		service.parseSyncIndex("{\"names\":[],\"active_league\":\"../x\",\"active_league_profile\":\"DEMONIC_PACTS_LEAGUE\"}");
		assertNull(service.leagueProfileType("demonic-pacts"));
	}

	@Test
	public void aLeaguesLogAndPbsComeFromItsOwnViewAndStayApart() throws Exception
	{
		List<String> paths = new java.util.ArrayList<>();
		okhttp3.OkHttpClient http = new okhttp3.OkHttpClient.Builder().addInterceptor(chain ->
		{
			String path = chain.request().url().encodedPath();
			paths.add(path);
			boolean league = path.endsWith("/proof-view/demonic-pacts");
			String body = "{\"rsn\":\"420 kc\",\"pbs\":{\"Zulrah\":" + (league ? "61.2" : "58.2") + "},"
				+ "\"clog\":{\"items_by_category\":{\"zulrah\":[{\"item_id\":" + (league ? 2 : 1) + ",\"quantity\":1}]}}}";
			return new okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(200)
				.message("OK").body(okhttp3.ResponseBody.create(okhttp3.MediaType.get("application/json"), body)).build();
		}).build();
		service = new KillclogService(http, new Gson(), null);
		Set<String> index = java.util.concurrent.ConcurrentHashMap.newKeySet();
		index.add("420 kc");
		setField("syncIndex", index);
		setField("indexFetchedAt", System.currentTimeMillis());

		ClogResult league = service.lookupClog("420 Kc", "demonic-pacts").join();
		ClogResult main = service.lookupClog("420 Kc").join();

		assertEquals(2, paths.size());
		assertTrue(paths.get(0), paths.get(0).endsWith("/player/420%20Kc/proof-view/demonic-pacts"));
		assertTrue(paths.get(1), paths.get(1).endsWith("/player/420%20Kc/proof-view"));
		assertEquals(2, league.getObtainedItems().get("zulrah").get(0).getId());
		assertEquals(1, main.getObtainedItems().get("zulrah").get(0).getId());
		assertEquals(PersonalBests.formatSeconds(61.2), service.pbText(KillclogService.modeKey("demonic-pacts", "420 KC"), "Zulrah"));
		assertEquals(PersonalBests.formatSeconds(58.2), service.pbText("420 kc", "Zulrah"));
	}

	@Test
	public void testParseSyncIndexRejectsGarbage()
	{
		assertNull(service.parseSyncIndex("{\"schema\":1}"));
		assertNull(service.parseSyncIndex("not json"));
	}

	@Test
	public void indexMembershipUsesTheSameLocaleIndependentKeyAsLookup()
	{
		Locale previous = Locale.getDefault();
		try
		{
			Locale.setDefault(Locale.forLanguageTag("tr-TR"));
			assertEquals(Set.of("iron"), service.parseSyncIndex("{\"names\":[\"IRON\"]}"));
		}
		finally
		{
			Locale.setDefault(previous);
		}
	}

	@Test
	public void testParseProofViewBuildsResultAndCachesPbs()
	{
		String json = "{\"exists\":true,\"rsn\":\"420 kc\","
			+ "\"account_type\":\"hardcore_group_ironman\","
			+ "\"last_changed\":\"2026-08-03T22:15:31.123Z\","
			+ "\"unique_obtained\":1189,\"unique_total\":1561,"
			+ "\"pbs\":{\"Zulrah\":58.2,\"Vorkath\":101.0},"
			+ "\"pbs_detailed\":{\"zulrah\":{\"seconds\":58.2},\"chambers of xeric 5 players\":{\"seconds\":1333.8},"
			+ "\"chambers of xeric solo\":{\"seconds\":2942.4},\"nightmare 6+ players\":{\"seconds\":215.4}},"
			+ "\"clog\":{\"total_obtained\":3,\"items_by_category\":{"
			+ "\"zulrah\":[{\"item_id\":12921,\"quantity\":2,\"last_seen_at\":\"2026-08-03T22:15:31.123Z\"}],"
			+ "\"vorkath\":[{\"item_id\":21907,\"quantity\":1},{\"item_id\":22006,\"quantity\":1}]}}}";

		ClogResult result = service.parseProofView("420 kc", json, "420 kc");

		assertNotNull(result);
		assertTrue(result.isFromKillclog());
		assertFalse(result.isFromTemple());
		assertFalse(result.isFromRuneProfile());
		assertEquals("420 kc", result.getPlayerName());
		assertEquals(AccountType.HARDCORE_GROUP_IRONMAN, result.getProviderAccountType());
		assertEquals(1189, result.getUniqueObtained());
		assertEquals(1561, result.getUniqueTotal());
		assertEquals("2026-08-03 22:15:31", result.getLastChanged());
		List<ClogResult.ClogItem> zulrah = result.getObtainedItems().get("zulrah");
		assertEquals(1, zulrah.size());
		assertEquals(12921, zulrah.get(0).getId());
		assertEquals(2, zulrah.get(0).getCount());
		// Server item dates are sync-observation times, not unlock dates: dropped.
		assertNull(zulrah.get(0).getDate());
		assertEquals(2, result.getObtainedItems().get("vorkath").size());

		// The same fetch cached the pbs, keyed by panel boss name.
		assertEquals("0:58.20", service.pbText("420 KC", "Zulrah"));
		assertEquals("1:41", service.pbText("420 kc", "Vorkath"));
		assertNull(service.pbText("420 kc", "Kraken"));
		// A raid's time comes only by team size, and says which, as killclog.com does.
		assertEquals("(5 players) 22:13.80", service.pbText("420 kc", "Chambers of Xeric"));
		assertEquals("(6+ players) 3:35.40", service.pbText("420 kc", "Nightmare"));
		assertNull(service.pbText("Zezima", "Zulrah"));
		assertNull(service.pbText(null, "Zulrah"));
	}

	@Test
	public void aBadTeamSizeTimeNeverReplacesAGoodOneAndNeedsThePlainTimes()
	{
		String clog = "\"clog\":{\"items_by_category\":{}}";
		assertNotNull(service.parseProofView("a", "{\"pbs\":{\"Zulrah\":58.2,\"Vorkath\":\"slow\"},"
			+ "\"pbs_detailed\":{\"Zulrah\":{\"seconds\":\"x\"},\"Vorkath\":[1],\"Kraken\":{\"seconds\":-3}}," + clog + "}", "a"));
		assertEquals("0:58.20", service.pbText("a", "Zulrah"));
		assertNull(service.pbText("a", "Vorkath"));
		assertNull(service.pbText("a", "Kraken"));
		// Without the plain times, the team-size ones aren't read at all.
		assertNotNull(service.parseProofView("b", "{\"pbs_detailed\":{\"Zulrah\":{\"seconds\":58.2}}," + clog + "}", "b"));
		assertNull(service.pbText("b", "Zulrah"));
	}

	@Test
	public void theDayASyncWasLastKnownWholeIsReadAndAnythingElseIsNoDay()
	{
		String clog = "\"clog\":{\"items_by_category\":{\"zulrah\":[{\"item_id\":12921,\"quantity\":1}]}}";
		assertEquals("2026-11-24T00:00:00Z",
			service.parseProofView("a", "{\"whole_on\":\"2026-11-24\"," + clog + "}", "a").wholeOn);
		for (String day : new String[]{"null", "\"\"", "\"soon\"", "\"2026-13-40\"", "\"2999-01-01\"", "20261124", "[1]"})
		{
			assertNull(day, service.parseProofView("a", "{\"whole_on\":" + day + "," + clog + "}", "a").wholeOn);
		}
		assertNull(service.parseProofView("a", "{" + clog + "}", "a").wholeOn);
	}

	@Test
	public void testParseProofViewRejectsMalformed()
	{
		assertNull(service.parseProofView("x", "{\"exists\":false}", "x"));
		assertNull(service.parseProofView("x", "not json", "x"));
		assertNull(service.parseProofView("x", "{\"clog\":null}", "x"));
	}

	@Test
	public void testParseProofViewAcceptsValidEmptyLog() throws Exception
	{
		// pbs-only players exist: the server serves a valid EMPTY clog shape
		// for them. Empty is data, not damage - the parse must succeed (no
		// breaker charge), seed catalog denominators, and still cache the pbs.
		ClogService clogService = new ClogService(null, new Gson(), null);
		Field catalog = ClogService.class.getDeclaredField("cachedCategories");
		catalog.setAccessible(true);
		java.util.Map<String, List<Integer>> cats = new java.util.HashMap<>();
		cats.put("zulrah", java.util.Arrays.asList(101, 102, 103));
		catalog.set(clogService, cats);
		KillclogService withCatalog = new KillclogService(null, new Gson(), clogService);

		String json = "{\"rsn\":\"Pbs Only\",\"clog\":{\"items_by_category\":{}},"
			+ "\"pbs\":{\"Zulrah\":58.2}}";
		ClogResult result = withCatalog.parseProofView("Pbs Only", json, "pbs only");

		assertNotNull(result);
		assertFalse(result.isFromKillclog());
		assertFalse(result.isFromTemple());
		assertFalse(result.isFromRuneProfile());
		assertTrue(result.getObtainedItems().isEmpty());
		assertEquals(3, result.getCategoryItems().get("zulrah").size());
		assertEquals("0:58.20", withCatalog.pbText("Pbs Only", "Zulrah"));

		ClogResult temple = new ClogResult("Temple", Collections.singletonMap("zulrah",
			Collections.singletonList(new ClogResult.ClogItem(101, 1, null))), cats,
			Collections.emptyMap(), null, null).withSources(true, false, false);
		ClogResult combined = ClogResult.pickFullest(temple, result);
		assertTrue(combined.isFromTemple());
		assertFalse("PB-only participation must not become clog provenance",
			combined.isFromKillclog());
	}

	@Test
	public void testCatalogSeedsDenominatorsAndEmptyCategories() throws Exception
	{
		ClogService clogService = new ClogService(null, new Gson(), null);
		Field catalog = ClogService.class.getDeclaredField("cachedCategories");
		catalog.setAccessible(true);
		java.util.Map<String, List<Integer>> cats = new java.util.HashMap<>();
		cats.put("zulrah", java.util.Arrays.asList(101, 102, 103));
		cats.put("vorkath", java.util.Arrays.asList(201, 202));
		catalog.set(clogService, cats);
		KillclogService withCatalog = new KillclogService(null, new Gson(), clogService);

		String json = "{\"rsn\":\"420 kc\",\"clog\":{\"items_by_category\":{"
			+ "\"zulrah\":[{\"item_id\":101,\"quantity\":1}]}}}";
		ClogResult result = withCatalog.parseProofView("420 kc", json, "420 kc");

		assertNotNull(result);
		// The logged category gets the full catalog denominator, not its own
		// obtained list...
		assertEquals(3, result.getCategoryItems().get("zulrah").size());
		// ...and the never-logged category is seeded as an honest empty with
		// a full dimmed grid, instead of rendering as generic unsynced.
		assertEquals(2, result.getCategoryItems().get("vorkath").size());
		assertNull(result.getObtainedItems().get("vorkath"));
	}

	@Test
	public void testLastChangedReadsAsUtcInTheSyncLineForm()
	{
		// The sync line speaks Temple's yyyy-MM-dd HH:mm:ss in UTC, whatever offset the server sends.
		assertEquals("2026-08-03 22:15:31", ClogDates.local("2026-08-03T22:15:31.123Z"));
		assertEquals("2026-08-03 22:15:31", ClogDates.local("2026-08-03T17:15:31-05:00"));
		assertEquals("2026-08-03 22:15:31", ClogDates.local("2026-08-03 22:15:31"));
		assertNull(ClogDates.local(null));
	}

	@Test
	public void testParseSkipsInvalidItems()
	{
		// Missing id, zero id, missing quantity, zero quantity: none may
		// fabricate an obtained item into the coverage race.
		String json = "{\"rsn\":\"x\",\"clog\":{\"items_by_category\":{"
			+ "\"zulrah\":[{\"quantity\":2},{\"item_id\":0,\"quantity\":1},{\"item_id\":5},"
			+ "{\"item_id\":6,\"quantity\":0},{\"item_id\":12921,\"quantity\":1}]}}}";
		ClogResult result = service.parseProofView("x", json, "x");
		assertNotNull(result);
		assertEquals("only the fully valid item survives", 1, result.getObtainedItems().get("zulrah").size());
		assertEquals(12921, result.getObtainedItems().get("zulrah").get(0).getId());
	}

	@Test
	public void testImplausibleCountersAreDropped()
	{
		String base = "\"clog\":{\"items_by_category\":{\"zulrah\":[{\"item_id\":1,\"quantity\":1}]}}";
		// Obtained over the ceiling: dropped, plausible total survives.
		ClogResult capped = service.parseProofView("x",
			"{\"unique_obtained\":2000000000,\"unique_total\":1561," + base + "}", "x");
		assertEquals(-1, capped.getUniqueObtained());
		assertEquals(1561, capped.getUniqueTotal());
		// Obtained greater than total: obtained distrusted, total kept.
		ClogResult inverted = service.parseProofView("x",
			"{\"unique_obtained\":1600,\"unique_total\":1561," + base + "}", "x");
		assertEquals(-1, inverted.getUniqueObtained());
		assertEquals(1561, inverted.getUniqueTotal());
		// Obtained WITHOUT a credible total never decides a coverage race.
		ClogResult lone = service.parseProofView("x",
			"{\"unique_obtained\":1189," + base + "}", "x");
		assertEquals(-1, lone.getUniqueObtained());
		assertEquals(-1, lone.getUniqueTotal());
	}

	@Test
	public void testNotFoundAndOptOutEvictEverySyncedTrace()
	{
		String json = "{\"rsn\":\"420 kc\",\"pbs\":{\"Zulrah\":58.2},"
			+ "\"clog\":{\"items_by_category\":{\"zulrah\":[{\"item_id\":1,\"quantity\":1}]}}}";
		assertNotNull(service.onProofViewResponse(200, json, "420 kc", "420 kc"));
		assertNotNull(service.pbText("420 kc", "Zulrah"));

		// 404: purged or never synced. Cached clog AND pbs must vanish.
		assertNull(service.onProofViewResponse(404, null, "420 kc", "420 kc"));
		assertNull(service.pbText("420 kc", "Zulrah"));

		// Re-seed, then 451: opt-out is honored the same way.
		assertNotNull(service.onProofViewResponse(200, json, "420 kc", "420 kc"));
		assertNull(service.onProofViewResponse(451, null, "420 kc", "420 kc"));
		assertNull(service.pbText("420 kc", "Zulrah"));

		// A transient failure, by contrast, keeps serving the stale result.
		assertNotNull(service.onProofViewResponse(200, json, "420 kc", "420 kc"));
		assertNotNull(service.onProofViewResponse(500, null, "420 kc", "420 kc"));
		assertNotNull(service.pbText("420 kc", "Zulrah"));
	}

	@Test
	public void pastTheCapTheNewestPlayerKeepsTheirPbs() throws Exception
	{
		for (int i = 0; i <= HttpUtil.CACHE_CAP; i++)
		{
			String name = "player " + i;
			String json = "{\"rsn\":\"" + name + "\",\"pbs\":{\"Zulrah\":58.2},"
				+ "\"clog\":{\"items_by_category\":{\"zulrah\":[{\"item_id\":1,\"quantity\":1}]}}}";
			assertNotNull(service.onProofViewResponse(200, json, name, name));
			assertNotNull("player " + i + " keeps their pbs", service.pbText(name, "Zulrah"));
		}
	}

	@Test
	public void testIndexMissEvictsStaleSyncedData() throws Exception
	{
		String json = "{\"rsn\":\"420 kc\",\"pbs\":{\"Zulrah\":58.2},"
			+ "\"clog\":{\"items_by_category\":{\"zulrah\":[{\"item_id\":1,\"quantity\":1}]}}}";
		assertNotNull(service.onProofViewResponse(200, json, "420 kc", "420 kc"));
		assertNull("no list yet, nothing lent", service.cachedClog("420 kc"));
		Set<String> listed = java.util.concurrent.ConcurrentHashMap.newKeySet();
		listed.add("420 kc");
		setField("syncIndex", listed);
		assertNotNull("held, and the list names them", service.cachedClog("420 KC"));

		// Fresh index that no longer lists the player (opt-out purge upstream).
		Set<String> index = java.util.concurrent.ConcurrentHashMap.newKeySet();
		index.add("someone else");
		setField("syncIndex", index);
		assertNull("a withdrawn sync lends nothing, before any lookup has evicted it", service.cachedClog("420 kc"));
		setField("indexFetchedAt", System.currentTimeMillis());
		// Age the cached result past its TTL so the lookup reaches the gate.
		((HttpUtil.Lane<?>) getField("clogs")).fetched.put("420 kc", System.currentTimeMillis() - 6 * 60 * 1000);

		assertNull(service.lookupClog("420 kc").join());
		assertNull("pbs are evicted with the clog", service.pbText("420 kc", "Zulrah"));
	}

	@Test
	public void aLookupThatMissesAMinuteOldListAsksAgainAndFindsAFirstSync() throws Exception
	{
		List<String> paths = new java.util.ArrayList<>();
		okhttp3.OkHttpClient http = new okhttp3.OkHttpClient.Builder().addInterceptor(chain ->
		{
			String path = chain.request().url().encodedPath();
			paths.add(path);
			String body = path.endsWith("/sync-index")
				? "{\"schema\":1,\"names\":[\"someone else\",\"mole druid\"]}"
				: "{\"rsn\":\"mole druid\",\"clog\":{\"items_by_category\":{\"zulrah\":[{\"item_id\":1,\"quantity\":1}]}}}";
			return new okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(200)
				.message("OK").body(okhttp3.ResponseBody.create(okhttp3.MediaType.get("application/json"), body)).build();
		}).build();
		service = new KillclogService(http, new Gson(), null);
		Set<String> index = java.util.concurrent.ConcurrentHashMap.newKeySet();
		index.add("someone else");
		setField("syncIndex", index);
		// Fetched two minutes ago, before the player's first sync.
		setField("indexFetchedAt", System.currentTimeMillis() - 2 * 60 * 1000);

		assertNotNull(service.lookupClog("Mole Druid").join());
		assertEquals(2, paths.size());
		assertTrue(paths.get(0), paths.get(0).endsWith("/player/sync-index"));
		assertTrue(paths.get(1), paths.get(1).endsWith("/player/Mole%20Druid/proof-view"));
		assertTrue(service.isSynced("Mole Druid"));

		// A miss against a list just fetched is the answer: nobody asks again.
		paths.clear();
		assertNull(service.lookupClog("Never Synced").join());
		assertEquals(List.of(), paths);
	}

	private void setField(String name, Object value) throws Exception
	{
		Field field = KillclogService.class.getDeclaredField(name);
		field.setAccessible(true);
		field.set(service, value);
	}

	private Object getField(String name) throws Exception
	{
		Field field = KillclogService.class.getDeclaredField(name);
		field.setAccessible(true);
		return field.get(service);
	}
}
