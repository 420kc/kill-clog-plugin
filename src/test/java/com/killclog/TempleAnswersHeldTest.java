package com.killclog;

import com.google.gson.Gson;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

/**
 * TempleOSRS's answers held in memory, through real lookups: the cap of 64 keeps the newest by arrival, the clock
 * stepping back can't evict every new answer, lanes landing together never break the cap, a name let go asks again,
 * TempleOSRS saying a name has no log lets its answer go while an outage keeps it, and the old lookups folder goes even
 * past a file that can't be removed.
 */
public class TempleAnswersHeldTest
{
	@Rule
	public TemporaryFolder tmp = new TemporaryFolder();

	private final AtomicInteger logRequests = new AtomicInteger();
	// What TempleOSRS's log file answers: a log, that the player has none, or nothing (down).
	private volatile String templeSays = "log";

	/** TempleOSRS answering every log request as templeSays says, with one dated item; its other files are missing. */
	private OkHttpClient temple()
	{
		return new OkHttpClient.Builder().addInterceptor(chain ->
		{
			boolean log = chain.request().url().encodedPath().endsWith("player_collection_log.php");
			if (log)
			{
				logRequests.incrementAndGet();
			}
			String says = templeSays;
			String body = !log ? "" : "none".equals(says) ? "{\"error\":{\"Code\":402,\"Message\":\"No data\"}}"
				: "{\"data\":{\"player_name_with_capitalization\":\"" + chain.request().url().queryParameter("player")
				+ "\",\"game_mode\":0,\"last_changed\":\"2026-09-06 12:00:00\","
				+ "\"items\":{\"page\":[{\"id\":1,\"count\":1,\"date\":\"2026-09-06 12:00:00\"}]}}}";
			int code = !log ? 404 : "down".equals(says) ? 503 : 200;
			return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code)
				.message("x").body(ResponseBody.create(MediaType.parse("application/json"), body)).build();
		}).build();
	}

	private static long held(ClogService service)
	{
		Map<String, Object> records = TestViews.field(service, "temple");
		return records.values().stream().filter(t -> TestViews.field(t, "answer") != null).count();
	}

	@Test
	public void lookupsHoldTheNewestSixtyFourAndANameLetGoAsksAgain() throws Exception
	{
		ClogService service = new ClogService(temple(), new Gson(), LocalClogCacheTest.ready());
		for (int i = 0; i < ClogService.ANSWERS_KEPT + 2; i++)
		{
			assertNotNull(service.lookup("Player " + i).get(5, TimeUnit.SECONDS));
		}
		assertEquals(ClogService.ANSWERS_KEPT, held(service));
		assertNull("the oldest let go", service.getCachedResult("Player 0"));
		assertNull(service.getCachedResult("Player 1"));
		assertNotNull("the newest stay", service.getCachedResult("Player 2"));
		assertNotNull(service.getCachedResult("Player " + (ClogService.ANSWERS_KEPT + 1)));
		// Inside its five minutes, a name let go asks again rather than reading as no log.
		int asked = logRequests.get();
		assertNotNull(service.lookup("Player 0").get(5, TimeUnit.SECONDS));
		assertEquals(asked + 1, logRequests.get());
	}

	@Test
	public void theClockSteppingBackNeverEvictsANewAnswer() throws Exception
	{
		ClogService service = new ClogService(temple(), new Gson(), LocalClogCacheTest.ready());
		for (int i = 0; i < ClogService.ANSWERS_KEPT; i++)
		{
			assertNotNull(service.lookup("Player " + i).get(5, TimeUnit.SECONDS));
		}
		// The PC's clock goes back an hour: every held answer now reads an hour ahead.
		long ahead = System.currentTimeMillis() + 3_600_000;
		for (int i = 0; i < ClogService.ANSWERS_KEPT; i++)
		{
			ClogServiceProvenanceTest.moment(service, "player " + i, "fetched", ahead);
		}
		int asked = logRequests.get();
		for (int n = 0; n < 5; n++)
		{
			assertNotNull(service.lookup("Newcomer").get(5, TimeUnit.SECONDS));
		}
		assertEquals("five looks inside five minutes ask once", asked + 1, logRequests.get());
		assertNotNull(service.getCachedResult("Newcomer"));
		assertEquals(ClogService.ANSWERS_KEPT, held(service));
	}

	@Test
	public void answersLandingTogetherNeverBreakTheCap() throws Exception
	{
		ClogService service = new ClogService(null, new Gson(), LocalClogCacheTest.ready());
		AtomicLong order = new AtomicLong();
		ExecutorService pool = Executors.newFixedThreadPool(16);
		List<Future<?>> lanes = new ArrayList<>();
		for (int lane = 0; lane < 16; lane++)
		{
			lanes.add(pool.submit(() ->
			{
				ThreadLocalRandom random = ThreadLocalRandom.current();
				for (int i = 0; i < 5_000; i++)
				{
					String key = "p" + random.nextInt(200);
					ClogResult answer = new ClogResult(key, Collections.emptyMap(), Collections.emptyMap(), null, null, null);
					TestViews.call(service, "note", key, (java.util.function.Consumer<Object>) t ->
					{
						TestViews.set(t, "arrived", order.incrementAndGet());
						TestViews.set(t, "answer", answer);
					});
					TestViews.call(service, "keepNewestAnswers");
				}
				return null;
			}));
		}
		try
		{
			for (Future<?> lane : lanes)
			{
				lane.get(120, TimeUnit.SECONDS);
			}
		}
		finally
		{
			pool.shutdownNow();
		}
		TestViews.call(service, "keepNewestAnswers");
		assertEquals(ClogService.ANSWERS_KEPT, held(service));
	}

	@Test
	public void templeSayingNoLogLetsTheAnswerGoAndAnOutageKeepsIt() throws Exception
	{
		ClogService service = new ClogService(temple(), new Gson(), LocalClogCacheTest.ready());
		assertNotNull(service.lookup("Zezima").get(5, TimeUnit.SECONDS));
		assertNotNull(service.lookup("Lynx Titan").get(5, TimeUnit.SECONDS));
		for (String key : new String[]{"zezima", "lynx titan"})
		{
			ClogServiceProvenanceTest.moment(service, key, "fetched", 0L);
		}

		// TempleOSRS down: the answer from earlier stands in, still TempleOSRS's.
		templeSays = "down";
		ClogResult stoodIn = service.lookup("Zezima").get(5, TimeUnit.SECONDS);
		assertNotNull(stoodIn);
		assertFalse("a stand-in, as the copy on disk was", stoodIn.isFromTemple());
		assertTrue("and waits on TempleOSRS's next answer", service.copyAwaitsTemple("Zezima"));

		// TempleOSRS reached and saying the name has no log: the name's next owner never wears the last one's.
		templeSays = "none";
		assertNull(service.lookup("Lynx Titan").get(5, TimeUnit.SECONDS));
		assertNull(service.getCachedResult("Lynx Titan"));
		assertFalse(service.copyAwaitsTemple("Lynx Titan"));
		assertEquals(1, held(service));
	}

	@Test
	public void aLocalAltsOwnLogStandsInWhenTempleHasNothing() throws Exception
	{
		LocalClogCache cache = LocalClogCacheTest.ready();
		assertTrue(StoreLogin.activate(cache, "Alt", 78L));
		cache.cacheOwnLog(LocalClogCacheTest.clog("Alt", LocalClogCacheTest.categoryItems("hats", 1, 2),
			LocalClogCacheTest.obtainedItems("hats", 1)));
		StoreLogin.logout(cache);
		assertTrue(StoreLogin.activate(cache, "Main", 79L));
		ClogService service = new ClogService(temple(), new Gson(), cache);

		templeSays = "down";
		ClogResult alt = service.lookup("Alt").get(5, TimeUnit.SECONDS);
		assertNotNull("your other character's own log, read from the game", alt);
		assertFalse(alt.isFromTemple());
		assertEquals(1, alt.getObtainedItems().get("hats").size());

		// Once TempleOSRS answers, its answer serves, and the alt's own log is untouched underneath.
		templeSays = "log";
		ClogServiceProvenanceTest.moment(service, "alt", "failed", 0L);
		assertTrue(service.lookup("Alt").get(5, TimeUnit.SECONDS).isFromTemple());
		assertEquals(1, cache.toClogResult("Alt", Collections.emptyMap()).getObtainedItems().get("hats").size());
		assertNull("and it never ships from another login", cache.ownLogForSync("Alt"));
	}

	@Test
	public void theLoggedInPlayerIsNeverServedAHeldAnswer() throws Exception
	{
		LocalClogCache cache = LocalClogCacheTest.ready();
		ClogService service = new ClogService(temple(), new Gson(), cache);
		// Your own name looked up at the login screen: TempleOSRS's answer is held, like anyone's.
		ClogResult early = service.lookup("Tester").get(5, TimeUnit.SECONDS);
		assertEquals(List.of(1), ids(early));
		assertTrue(StoreLogin.activate(cache, "Tester", 77L));
		assertNull("logged in with no walk yet: no log, never the held one", service.getCachedResult("Tester"));
		assertFalse(service.copyAwaitsTemple("Tester"));

		// A walk reads two items where TempleOSRS's answer had one: every path serves your own log.
		cache.cacheOwnLog(LocalClogCacheTest.clog("Tester", Map.of("page", List.of(1, 2)),
			Map.of("page", List.of(new ClogResult.ClogItem(1, 1, null), new ClogResult.ClogItem(2, 1, null)))));
		assertEquals(List.of(1, 2), ids(service.getCachedResult("Tester")));
		assertEquals(List.of(1, 2), ids(service.lookup("Tester").get(5, TimeUnit.SECONDS)));
		assertEquals(List.of(1, 2), ids(cache.ownLogForSync("Tester")));
		assertNotNull("while TempleOSRS's answer is still held",
			TestViews.field(TestViews.<Map<String, Object>>field(service, "temple").get("tester"), "answer"));
	}

	@Test
	public void heldAnswersStandInBeforeAnAltsOwnLogAndEachCallerGetsACopy() throws Exception
	{
		LocalClogCache cache = LocalClogCacheTest.ready();
		assertTrue(StoreLogin.activate(cache, "Alt", 78L));
		cache.cacheOwnLog(LocalClogCacheTest.clog("Alt", Map.of("page", List.of(1, 2)),
			Map.of("page", List.of(new ClogResult.ClogItem(2, 1, null)))));
		StoreLogin.logout(cache);
		assertTrue(StoreLogin.activate(cache, "Main", 79L));
		ClogService service = new ClogService(temple(), new Gson(), cache);

		ClogResult answered = service.lookup("Alt").get(5, TimeUnit.SECONDS);
		assertEquals(List.of(1), ids(answered));
		// The lane's caller gets a copy: what it changes never reaches the answer held for the next look.
		answered.setTempleEhp(999);
		ClogResult heldAnswer = TestViews.field(TestViews.<Map<String, Object>>field(service, "temple").get("alt"), "answer");
		assertNotEquals(999, heldAnswer.getTempleEhp(), 1e-9);

		// TempleOSRS down past the answer's five minutes: its answer stands in, ahead of the alt's own log.
		templeSays = "down";
		ClogServiceProvenanceTest.moment(service, "alt", "fetched", 0L);
		assertEquals(List.of(1), ids(service.lookup("Alt").get(5, TimeUnit.SECONDS)));
		assertEquals(List.of(1), ids(service.getCachedResult("Alt")));
	}

	private static List<Integer> ids(ClogResult result)
	{
		List<Integer> ids = new ArrayList<>();
		result.getObtainedItems().values().forEach(items -> items.forEach(item -> ids.add(item.getId())));
		Collections.sort(ids);
		return ids;
	}

	@Test
	public void theOldLookupsGoPastAFileThatCantBeRemoved() throws Exception
	{
		File dir = tmp.newFolder();
		File lookups = new File(dir, "lookups");
		assertTrue(lookups.mkdirs());
		for (String name : new String[]{"a.json", "b.json", "c.json", "d.json"})
		{
			Files.writeString(new File(lookups, name).toPath(), "{}");
		}
		// Windows refuses to delete a read-only file; elsewhere the folder's own rights decide, and it goes too.
		File stuck = new File(lookups, "b.json");
		assertTrue(stuck.setReadOnly());
		try
		{
			LocalClogCache store = LocalClogCacheTest.onDisk(dir);
			assertTrue(store.folder().isDone());
			for (String name : new String[]{"a.json", "c.json", "d.json"})
			{
				assertFalse(name + " goes though another file is stuck", new File(lookups, name).exists());
			}
		}
		finally
		{
			stuck.setWritable(true);
		}
	}
}
