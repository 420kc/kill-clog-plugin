package com.killclog;

import com.google.gson.Gson;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.Test;
import static org.junit.Assert.*;

public class ClogServiceProvenanceTest
{
	@Test
	public void templesAnswerServesFromMemoryAsTemplesWithItsFigures() throws Exception
	{
		// TempleOSRS's answer lives in memory, as RuneProfile's and killclog.com's do; nothing is on disk.
		String player = "Provider Probe";
		LocalClogCache cache = LocalClogCacheTest.ready();
		ClogResult answer = new ClogResult(player, Collections.emptyMap(), Collections.emptyMap(), new HashMap<>(), null, null);
		answer.setTempleEhp(812.5);
		answer.setTempleEhc(1204.0);

		ClogService freshService = serviceWithWarmCatalog(cache);
		moment(freshService, player.toLowerCase(), "answer", answer);
		moment(freshService, player.toLowerCase(), "fetched", System.currentTimeMillis());
		ClogResult fresh = freshService.lookup(player).join();
		assertTrue("inside its 5 minutes, no request and still Temple's", fresh.isFromTemple());
		assertEquals(812.5, fresh.getTempleEhp(), 1e-9);
		assertEquals(1204.0, fresh.getTempleEhc(), 1e-9);
		assertEquals("and a repaint without a lookup", 812.5, freshService.getCachedResult(player).getTempleEhp(), 1e-9);
		fresh.setTempleEhp(1);
		assertEquals("each caller gets its own copy", 812.5, freshService.getCachedResult(player).getTempleEhp(), 1e-9);

		ClogService failing = serviceWithWarmCatalog(cache);
		moment(failing, player.toLowerCase(), "failed", System.currentTimeMillis());
		assertNull("a failure with nothing this session has no log", failing.lookup(player).join());
		moment(failing, player.toLowerCase(), "answer", answer);
		ClogResult stoodIn = failing.lookup(player).join();
		assertNotNull("one with an answer serves it", stoodIn);
		assertFalse("as a stand-in, not TempleOSRS's answer now", stoodIn.isFromTemple());
		assertEquals("and without figures that may have moved since", -1, stoodIn.getTempleEhp(), 1e-9);
		assertEquals(-1, stoodIn.getTempleEhc(), 1e-9);
		assertFalse("and nothing was ever stored", cache.hasDataFor(player));
	}

	@Test
	public void testActivePlayerTempleOverlayRetainsSourceDuringTtl() throws Exception
	{
		String player = "Overlay Probe";
		AtomicInteger requests = new AtomicInteger();
		String templeJson = "{\"data\":{\"player_name_with_capitalization\":\"Overlay Probe\","
			+ "\"last_changed\":\"2026-09-06 12:00:00\",\"items\":{\"zulrah\":["
			+ "{\"id\":1,\"count\":99,\"date\":\"2026-09-06 12:00:00\"},"
			+ "{\"id\":2,\"count\":1,\"date\":\"2026-09-06 12:00:00\"}]}}}";
		ClogService service = activeService(player, null, templeJson, requests);
		assertFalse(service.onTemple(player));
		ClogResult localOnly = service.getCachedResult(player);
		assertTrue(localOnly.isFromLocal());
		assertFalse(localOnly.isFromTemple());
		assertEquals(0, requests.get());

		ClogResult first = service.lookup(player).join();
		assertTrue(first.isFromTemple());
		// Temple answered with the log, so the Collection Log card credits it for a day, whatever capitals are asked.
		assertTrue(service.onTemple("OVERLAY PROBE"));
		assertFalse(service.onTemple(null));
		assertEquals("2026-09-06 12:00:00",
			first.getObtainedItems().get("zulrah").get(0).getDate());

		// The second lookup is TTL-served, but the displayed date still came
		// from the successful Temple overlay and must retain its provenance.
		ClogResult cached = service.lookup(player).join();
		assertTrue(cached.isFromTemple());
		assertEquals(1, requests.get());
		ClogResult quiet = service.getCachedResult(player);
		assertEquals("quiet refresh makes no request", 1, requests.get());
		for (ClogResult result : Arrays.asList(first, cached, quiet))
		{
			assertTrue(result.isFromLocal());
			assertFalse("local capture does not claim a web sync", result.isFromKillclog());
			List<ClogResult.ClogItem> items = result.getObtainedItems().get("zulrah");
			assertEquals("provider-only item is not imported", 1, items.size());
			assertEquals(1, items.get(0).getId());
			assertEquals("local quantity remains authoritative", 1, items.get(0).getCount());
			assertSelfSources(result, Arrays.asList("Local Collection Log", "TempleOSRS"));
		}
	}

	@Test
	public void testActivePlayerUsableTempleResponseIsMarkedWhenDateAlreadyPresent()
		throws Exception
	{
		String player = "Dated Probe";
		String date = "2026-09-06 12:00:00";
		String templeJson = "{\"data\":{\"last_changed\":\"" + date
			+ "\",\"items\":{\"zulrah\":[{\"id\":1,\"count\":1,\"date\":\""
			+ date + "\"}]}}}";

		ClogResult result = activeService(player, date, templeJson, new AtomicInteger())
			.lookup(player).join();

		assertTrue(result.isFromTemple());
	}

	@Test
	public void testActivePlayerUnsyncedTempleShapeStaysUnmarked() throws Exception
	{
		String player = "Unsynced Probe";
		ClogResult result = activeService(player, null,
			"{\"data\":{\"items\":{}}}", new AtomicInteger()).lookup(player).join();

		assertFalse(result.isFromTemple());
		assertFalse(result.isFromRuneProfile());
		assertFalse(result.isFromKillclog());
		assertTrue(result.isFromLocal());
		assertSelfSources(result, Collections.singletonList("Local Collection Log"));
	}

	@Test
	public void yourOwnCardGetsTemplesFiguresWithItsDatesUnderTheSameLimit() throws Exception
	{
		// 2.6.3: your own lookup reads your log from the game and asks Temple only for dates; your stats now ride
		// with them, so the Experience & Efficiency card shows your EHP and EHC as it does anyone else's.
		String player = "Self Probe";
		AtomicInteger clogRequests = new AtomicInteger();
		AtomicInteger statsRequests = new AtomicInteger();
		String templeJson = "{\"data\":{\"game_mode\":1,\"last_changed\":\"2026-09-06 12:00:00\",\"ehc\":3377.9,"
			+ "\"ehc_im\":3417.4,\"items\":{\"zulrah\":[{\"id\":1,\"count\":1,\"date\":\"2026-09-06 12:00:00\"}]}}}";
		ClogService service = activeService(player, null, templeJson,
			"{\"data\":{\"info\":{\"Game mode\":1},\"Overall_ehp\":3043.1}}", clogRequests, statsRequests);

		ClogResult first = service.lookup(player).join();
		assertEquals(3043.1, first.getTempleEhp(), 1e-9);
		assertEquals("an ironman's own rates", 3417.4, first.getTempleEhc(), 1e-9);
		ClogResult again = service.lookup(player).join();
		assertEquals(3043.1, again.getTempleEhp(), 1e-9);
		// A log rebuilt without a lookup (a local capture, the log opened) keeps them too.
		ClogResult refreshed = service.getCachedResult(player);
		assertEquals(3043.1, refreshed.getTempleEhp(), 1e-9);
		assertEquals(3417.4, refreshed.getTempleEhc(), 1e-9);
		assertEquals("one of each per limit", 1, clogRequests.get());
		assertEquals(1, statsRequests.get());

		ClogResult notOnTemple = activeService("Unsynced Self", null, "{\"data\":{\"items\":{}}}",
			"{\"data\":{\"Overall_ehp\":12.0}}", new AtomicInteger(), new AtomicInteger()).lookup("Unsynced Self").join();
		assertEquals("no Temple log, no Temple section", -1, notOnTemple.getTempleEhp(), 0);
		assertFalse(SkillsTooltip.onTemple(notOnTemple));
	}

	@Test
	public void yourOwnCardShowsNoEhcFromAnotherAccountsLog() throws Exception
	{
		// A name that changed hands: TempleOSRS still holds its last owner's log, and its EHC is that log's. Its EHP
		// comes from its stats for the name, yours.
		String stats = "{\"data\":{\"info\":{},\"Overall_ehp\":27.4}}";
		ClogService service = activeService("New Owner", null, lastOwnersLog(26), stats, new AtomicInteger(),
			new AtomicInteger());
		ClogResult first = service.lookup("New Owner").join();
		assertEquals(27.4, first.getTempleEhp(), 1e-9);
		assertEquals(-1, first.getTempleEhc(), 0);
		assertNull("and none of its dates", first.getObtainedItems().get("zulrah").get(0).getDate());
		// A log rebuilt without a lookup (a local capture, the log opened) is the same.
		assertEquals(27.4, service.getCachedResult("New Owner").getTempleEhp(), 1e-9);
		assertEquals(-1, service.getCachedResult("New Owner").getTempleEhc(), 0);

		// As many items as the game files under second ids is still your own account's answer, EHC and all.
		ClogResult own = activeService("Same Owner", null, lastOwnersLog(25), stats, new AtomicInteger(),
			new AtomicInteger()).lookup("Same Owner").join();
		assertEquals(27.4, own.getTempleEhp(), 1e-9);
		assertEquals(781.2, own.getTempleEhc(), 1e-9);
	}

	/** A TempleOSRS answer listing your one item and {@code others} your log lacks, with an EHC of 781.2. */
	private static String lastOwnersLog(int others)
	{
		StringBuilder items = new StringBuilder("{\"id\":1,\"count\":1,\"date\":\"2018-01-05 09:00:00\"}");
		for (int id = 100; id < 100 + others; id++)
		{
			items.append(",{\"id\":").append(id).append(",\"count\":1,\"date\":\"2017-06-01 08:00:00\"}");
		}
		return "{\"data\":{\"last_changed\":\"2018-01-05 09:00:00\",\"ehc\":781.2,\"ehc_im\":800.0,\"items\":{\"zulrah\":["
			+ items + "]}}}";
	}

	@Test
	public void yourOwnLogNeverWaitsLongForItsDates() throws Exception
	{
		// 10/23: at login the date check took longer than every source's 7 s, the own log timed out with it, and the
		// panel asked for setup over a saved log. Past a short wait the log shows without Temple's dates.
		String player = "Own Log";
		AtomicInteger requests = new AtomicInteger();
		String templeJson = "{\"data\":{\"game_mode\":1,\"last_changed\":\"2026-09-06 12:00:00\",\"items\":{\"zulrah\":"
			+ "[{\"id\":1,\"count\":1,\"date\":\"2026-09-06 12:00:00\"}]}}}";
		ClogService service = activeService(player, null, templeJson, "{\"data\":{}}", requests, new AtomicInteger(),
			600);
		long wait = ClogService.ownLogDatesWaitMs;
		ClogService.ownLogDatesWaitMs = 100;
		try
		{
			long start = System.currentTimeMillis();
			ClogResult own = service.lookup(player).get(2, TimeUnit.SECONDS);
			long took = System.currentTimeMillis() - start;
			assertTrue("shown in " + took + " ms", took < 500);
			assertNotNull(own);
			assertTrue(own.isFromLocal());
			assertFalse("shown before Temple's dates came", own.isFromTemple());
			assertNull(own.getObtainedItems().get("zulrah").get(0).getDate());

			// The date check kept running, and its dates are there for the next look, without asking Temple again.
			Thread.sleep(900);
			ClogResult next = service.lookup(player).get(2, TimeUnit.SECONDS);
			assertTrue(next.isFromTemple());
			assertEquals("2026-09-06 12:00:00", next.getObtainedItems().get("zulrah").get(0).getDate());
			assertEquals(1, requests.get());
		}
		finally
		{
			ClogService.ownLogDatesWaitMs = wait;
		}
	}

	private static void assertSelfSources(ClogResult local, List<String> expected)
	{
		ClogResult combined = ClogProviderFanout.lookup(true,
			() -> CompletableFuture.completedFuture(local),
			() ->
			{
				throw new AssertionError("self must not fetch RuneProfile clog");
			},
			() ->
			{
				throw new AssertionError("self must not require a web sync");
			}).join();
		assertTrue(combined.isFromLocal());
		ClogSummaryTooltip tooltip = new ClogSummaryTooltip();
		tooltip.setClogSources(combined, false, false, false);
		assertEquals(expected, TestViews.sourceNames(tooltip));
	}

	private static ClogService serviceWithWarmCatalog(LocalClogCache cache) throws Exception
	{
		ClogService service = new ClogService(null, new Gson(), cache);
		return service;
	}

	private static ClogService activeService(String player, String localDate,
		String templeJson, AtomicInteger requests) throws Exception
	{
		return activeService(player, localDate, templeJson, "{\"data\":{\"info\":{}}}", requests, new AtomicInteger());
	}

	/** {@code requests} counts Collection Log requests, {@code statsRequests} stats ones; each URL gets its answer. */
	private static ClogService activeService(String player, String localDate, String templeJson, String statsJson,
		AtomicInteger requests, AtomicInteger statsRequests) throws Exception
	{
		return activeService(player, localDate, templeJson, statsJson, requests, statsRequests, 0);
	}

	/** As above, each answer {@code delayMs} late. */
	private static ClogService activeService(String player, String localDate, String templeJson, String statsJson,
		AtomicInteger requests, AtomicInteger statsRequests, long delayMs) throws Exception
	{
		Map<String, List<ClogResult.ClogItem>> obtained = new HashMap<>();
		obtained.put("zulrah", Collections.singletonList(
			new ClogResult.ClogItem(1, 1, localDate)));
		Map<String, List<Integer>> categories = new HashMap<>();
		categories.put("zulrah", Arrays.asList(1, 2, 3));

		LocalClogCache cache = LocalClogCacheTest.ready();
		StoreLogin.activate(cache, player, 1L);
		cache.cacheOwnLog(new ClogResult(player, obtained, categories,
			Collections.emptyMap(), localDate, null));

		OkHttpClient client = new OkHttpClient.Builder()
			.addInterceptor(chain ->
			{
				boolean stats = chain.request().url().encodedPath().endsWith("player_stats.php");
				(stats ? statsRequests : requests).incrementAndGet();
				if (delayMs > 0)
				{
					try
					{
						Thread.sleep(delayMs);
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
					.message("OK")
					.body(ResponseBody.create(MediaType.parse("application/json"), stats ? statsJson : templeJson))
					.build();
			})
			.build();
		ClogService service = new ClogService(client, new Gson(), cache);
		return service;
	}

	/** One of a player's TempleOSRS moments, written as the service writes them. */
	static void moment(ClogService service, String key, String name, Object value)
	{
		TestViews.call(service, "note", key, (java.util.function.Consumer<Object>) t -> TestViews.set(t, name, value));
	}
}
