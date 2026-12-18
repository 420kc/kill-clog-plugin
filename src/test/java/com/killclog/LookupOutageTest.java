package com.killclog;

import com.google.gson.Gson;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import okhttp3.*;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

/**
 * What a lookup does when a source is down, slow, or says there is nothing, and how long it rests one. No request
 * leaves the JVM: the interceptor answers every call.
 */
public class LookupOutageTest
{
	private static final String NO_LOG = "{\"error\":{\"Code\":402,\"Message\":\"Player has not synced\"}}";
	private static final String RUNEPROFILE_LOG = "{\"obtained\":1,\"total\":1700,\"tabs\":[{\"name\":\"Bosses\","
		+ "\"pages\":[{\"name\":\"Zulrah\",\"items\":[{\"id\":1,\"name\":\"x\",\"quantity\":1}]}]}]}";

	private static final String GROUP_PROFILE = "{\"accountType\":{\"key\":\"GROUP_IRONMAN\"}}";

	@Rule
	public TemporaryFolder temporaryFolder = new TemporaryFolder();

	private final Map<String, AtomicInteger> hits = new ConcurrentHashMap<>();

	private int hits(String part)
	{
		return hits.entrySet().stream().filter(e -> e.getKey().contains(part)).mapToInt(e -> e.getValue().get()).sum();
	}

	/** A client answered here: route gives {code, body} for a URL, or null for a 404. */
	private OkHttpClient client(Function<String, Object[]> route)
	{
		return new OkHttpClient.Builder().addInterceptor(chain ->
		{
			String url = chain.request().url().toString();
			hits.computeIfAbsent(url, k -> new AtomicInteger()).incrementAndGet();
			Object[] answer = route.apply(url);
			int code = answer != null ? (int) answer[0] : 404;
			String body = answer != null ? (String) answer[1] : "";
			return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x")
				.body(ResponseBody.create(MediaType.parse("application/json"), body)).build();
		}).build();
	}

	private static <T> T get(CompletableFuture<T> future) throws Exception
	{
		return future.get(5, TimeUnit.SECONDS);
	}

	private static String templeLog(String name, String items)
	{
		return "{\"data\":{\"player_name_with_capitalization\":\"" + name + "\",\"game_mode\":0,"
			+ "\"last_changed\":\"2026-09-06 12:00:00\",\"items\":{" + items + "}}}";
	}

	private static void pause(int ms)
	{
		try
		{
			Thread.sleep(ms);
		}
		catch (InterruptedException e)
		{
			Thread.currentThread().interrupt();
		}
	}

	@Test
	public void killclogIsAskedOnceTheGamesOwnPagesAreReadWhateverTempleSays() throws Exception
	{
		OkHttpClient client = client(url ->
		{
			if (url.contains("templeosrs.com"))
			{
				return new Object[]{503, ""};
			}
			if (url.contains("/player/sync-index"))
			{
				return new Object[]{200, "{\"names\":[\"marni\"]}"};
			}
			return url.contains("/proof-view") ? new Object[]{200, "{\"rsn\":\"Marni\",\"unique_obtained\":2,"
				+ "\"unique_total\":1700,\"pbs\":{\"Zulrah\":61.2},\"clog\":{\"items_by_category\":{\"zulrah\":["
				+ "{\"item_id\":1,\"quantity\":1},{\"item_id\":2,\"quantity\":1}]}}}"} : null;
		});
		ClogService temple = new ClogService(client, new Gson(), LocalClogCacheTest.ready());
		KillclogService killclog = new KillclogService(client, new Gson(), temple);
		get(temple.warmCatalog());
		// No page list at all, a moment at startup: killclog.com isn't asked yet.
		assertNull(get(killclog.lookupClog("Marni")));
		assertEquals(0, hits("/player/"));
		// The client has read the log: the pages are the game's, and TempleOSRS's list is not waited for.
		ClogIndex index = new ClogIndex();
		TestViews.publish(index, Collections.singletonMap("zulrah", Arrays.asList(1, 2, 3)), new HashMap<>());
		TestViews.set(killclog, "clogIndex", index);
		ClogResult log = get(killclog.lookupClog("Marni"));
		assertNotNull("a synced player's log, with TempleOSRS still down", log);
		assertEquals(2, ClogResult.coverageCount(log));
		assertEquals("1:01.20", killclog.pbText("Marni", "Zulrah"));
		// TempleOSRS's list alone is a page list too, before the client has read the log.
		TestViews.set(temple, "cachedCategories", Collections.singletonMap("zulrah", Arrays.asList(1, 2, 3)));
		assertNotNull(get(new KillclogService(client, new Gson(), temple).lookupClog("Marni")));
	}

	@Test
	public void templesAnswerThatThereIsNoLogLetsTheCopyGo() throws Exception
	{
		File dir = temporaryFolder.newFolder();
		LocalClogCache cache = LocalClogCacheTest.onDisk(dir);
		Object[][] answer = {{200, templeLog("Foo", "\"zulrah\":[{\"id\":1,\"count\":1},{\"id\":2,\"count\":1}]")}};
		OkHttpClient client = client(url -> url.contains("player_collection_log") ? answer[0] : null);
		ClogService service = new ClogService(client, new Gson(), cache);
		assertEquals(2, ClogResult.coverageCount(get(service.lookup("Foo"))));
		ClogServiceProvenanceTest.moment(service, "foo", "fetched", 0L);

		// TempleOSRS not reached: the held answer stands in, and the log reads as one that hasn't loaded.
		answer[0] = new Object[]{503, ""};
		assertEquals(2, ClogResult.coverageCount(get(service.lookup("Foo"))));
		assertEquals("inside the wait too", 2, ClogResult.coverageCount(get(service.lookup("Foo"))));
		assertTrue(service.templeUnanswered("Foo"));

		// The name is now someone TempleOSRS has no log for: its answer stands, and the held one goes.
		answer[0] = new Object[]{200, NO_LOG};
		ClogServiceProvenanceTest.moment(service, "foo", "failed", 0L);
		assertNull("whatever an earlier lookup left", get(service.lookup("Foo")));
		assertNull("and inside the wait that follows", get(service.lookup("Foo")));
		assertFalse(service.templeUnanswered("Foo"));
		assertNull("nothing of the last owner's is left to stand in later", service.getCachedResult("Foo"));
		assertFalse("and nothing of it was ever on disk", new File(dir, "lookups").exists());
	}

	@Test
	public void yourOtherCharactersLogStandsWhenTempleHasNone() throws Exception
	{
		// Read from the game on this PC and never on TempleOSRS: it is no site's copy, so that answer takes nothing.
		LocalClogCache cache = LocalClogCacheTest.ready();
		assertTrue(StoreLogin.activate(cache, "Alt", 78L));
		cache.cacheOwnLog(LocalClogCacheTest.clog("Alt", LocalClogCacheTest.categoryItems("hats", 1, 2),
			LocalClogCacheTest.obtainedItems("hats", 1)));
		StoreLogin.logout(cache);
		assertTrue(StoreLogin.activate(cache, "Main", 79L));
		OkHttpClient client = client(url -> url.contains("player_collection_log") ? new Object[]{200, NO_LOG} : null);
		ClogService service = new ClogService(client, new Gson(), cache);
		assertEquals(1, ClogResult.coverageCount(get(service.lookup("Alt"))));
		assertEquals("inside the wait too", 1, ClogResult.coverageCount(get(service.lookup("Alt"))));
	}

	@Test
	public void aSourceThatFailedReadsAsNotLoadedAndAMissAsNotThere() throws Exception
	{
		int[] code = {503};
		OkHttpClient client = client(url -> url.contains("runeprofile") ? new Object[]{code[0], RUNEPROFILE_LOG} : null);
		RuneProfileService runeProfile = new RuneProfileService(client, new Gson(), null);
		HttpUtil.Lane<ClogResult> lane = TestViews.field(runeProfile, "clogs");
		assertFalse(runeProfile.clogUnanswered("Marni"));
		assertNull(get(runeProfile.lookupClog("Marni")));
		assertTrue("its log call failed: not loaded", runeProfile.clogUnanswered("marni"));
		assertFalse("other players are untouched", runeProfile.clogUnanswered("Zezima"));
		// The mark outlasts the wait: nothing has answered since.
		lane.failed.replaceAll((name, at) -> at - HttpUtil.Lane.FAILURE_TTL_MS - 1000);
		assertTrue(runeProfile.clogUnanswered("Marni"));
		// It answers that it has no such player: a miss, and the mark goes.
		code[0] = 404;
		assertNull(get(runeProfile.lookupClog("Marni")));
		assertFalse("a 404 is an answer", runeProfile.clogUnanswered("Marni"));
		// It fails again, then answers with the log: an answer too.
		lane.notFound.clear();
		code[0] = 503;
		assertNull(get(runeProfile.lookupClog("Marni")));
		assertTrue(runeProfile.clogUnanswered("Marni"));
		lane.failed.replaceAll((name, at) -> at - HttpUtil.Lane.FAILURE_TTL_MS - 1000);
		code[0] = 200;
		assertNotNull(get(runeProfile.lookupClog("Marni")));
		assertFalse("the log came", runeProfile.clogUnanswered("Marni"));
	}

	@Test
	public void killclogNotAnsweringReadsAsNotLoaded() throws Exception
	{
		int[] index = {503};
		int[] proof = {503};
		String[] names = {"marni"};
		OkHttpClient client = client(url -> url.contains("/player/sync-index")
			? new Object[]{index[0], "{\"names\":[\"" + names[0] + "\"]}"}
			: url.contains("/proof-view") ? new Object[]{proof[0], ""} : null);
		ClogService temple = new ClogService(client, new Gson(), LocalClogCacheTest.ready());
		KillclogService killclog = new KillclogService(client, new Gson(), temple);
		ClogIndex pages = new ClogIndex();
		TestViews.publish(pages, Collections.singletonMap("zulrah", Arrays.asList(1, 2, 3)), new HashMap<>());
		TestViews.set(killclog, "clogIndex", pages);
		assertFalse(killclog.unanswered("Marni", null));
		// The list of synced players can't be fetched: nobody is known to have synced or not.
		assertNull(get(killclog.lookupClog("Marni")));
		assertTrue(killclog.unanswered("Marni", null));
		assertTrue(killclog.unanswered("Zezima", null));
		// The list answers, and a name it lacks never synced: that is an answer.
		index[0] = 200;
		TestViews.set(killclog, "indexFailedAt", System.currentTimeMillis() - HttpUtil.Lane.FAILURE_TTL_MS - 1000);
		assertNull(get(killclog.lookupClog("Zezima")));
		assertFalse(killclog.unanswered("Zezima", null));
		// A synced player's own log failing is theirs alone, and a League's is asked about apart.
		assertNull(get(killclog.lookupClog("Marni")));
		assertTrue(killclog.unanswered("Marni", null));
		assertFalse(killclog.unanswered("Zezima", null));
		assertFalse(killclog.unanswered("Marni", "some-league"));
		// With a list held, one failed check of it leaves its answers standing: the lookup itself reads that list.
		index[0] = 503;
		TestViews.set(killclog, "indexFetchedAt", 0L);
		assertNull(get(killclog.lookupClog("Zezima")));
		assertEquals("the check was made", 3, hits("/player/sync-index"));
		assertFalse(killclog.unanswered("Zezima", null));
		// A League's log failing is the League's alone, and its answer that there is none takes the mark away.
		assertNull(get(killclog.lookupClog("Marni", "some-league")));
		assertTrue(killclog.unanswered("Marni", "some-league"));
		HttpUtil.Lane<ClogResult> lane = TestViews.field(killclog, "clogs");
		lane.failed.replaceAll((name, at) -> at - HttpUtil.Lane.FAILURE_TTL_MS - 1000);
		proof[0] = 404;
		assertNull(get(killclog.lookupClog("Marni", "some-league")));
		assertFalse(killclog.unanswered("Marni", "some-league"));
		// A player whose log failed and who then left the list (an opt-out, a rename) has been answered about too.
		proof[0] = 503;
		assertTrue(killclog.unanswered("Marni", null));
		names[0] = "zezima";
		index[0] = 200;
		TestViews.set(killclog, "indexFailedAt", 0L);
		assertNull(get(killclog.lookupClog("Marni")));
		assertFalse(killclog.unanswered("Marni", null));
	}

	@Test
	public void theCardAsksEverySourceWhetherTheLogHasLoaded()
	{
		ClogService temple = mock(ClogService.class);
		RuneProfileService runeProfile = mock(RuneProfileService.class);
		KillclogService killclog = mock(KillclogService.class);
		LookupFanout fanout = new LookupFanout(null, temple, runeProfile, killclog, new ClogIndex());
		assertFalse(fanout.logUnanswered("Marni"));
		assertFalse(fanout.logUnanswered(null));
		when(runeProfile.clogUnanswered("Marni")).thenReturn(true);
		assertTrue("RuneProfile's failure alone", fanout.logUnanswered("Marni"));
		when(runeProfile.clogUnanswered("Marni")).thenReturn(false);
		when(killclog.unanswered("Marni", null)).thenReturn(true);
		assertTrue("killclog.com's alone", fanout.logUnanswered("Marni"));
		when(killclog.unanswered("Marni", null)).thenReturn(false);
		when(temple.templeUnanswered("Marni")).thenReturn(true);
		assertTrue("TempleOSRS's alone, as before", fanout.logUnanswered("Marni"));
		// A League is read from killclog.com alone: what the other sites said of the main game says nothing of it.
		fanout.readLeague("some-league", null);
		assertFalse(fanout.logUnanswered("Marni"));
		when(killclog.unanswered("Marni", "some-league")).thenReturn(true);
		assertTrue(fanout.logUnanswered("Marni"));
		// The card asks through its lookup: every source there too.
		LookupSession session = new LookupSession(mock(HiscoreService.class), temple, runeProfile, killclog,
			mock(KillClogConfig.class), mock(LookupSession.Listener.class), new ClogIndex());
		assertFalse(session.logUnanswered("Zezima"));
		when(runeProfile.clogUnanswered("Zezima")).thenReturn(true);
		assertTrue(session.logUnanswered("Zezima"));
	}

	@Test
	public void aRuneProfileLogTakesItsAccountTypeFromTheProfileWhicheverLandsFirst() throws Exception
	{
		for (int profileDelay : new int[]{0, 400})
		{
			OkHttpClient client = client(url ->
			{
				boolean log = url.endsWith("/collection-log");
				pause(log ? 150 : profileDelay);
				return new Object[]{200, log ? RUNEPROFILE_LOG : GROUP_PROFILE};
			});
			ClogResult log = get(new RuneProfileService(client, new Gson(), null).lookupClog("Foo"));
			assertEquals("profile after " + profileDelay + " ms", AccountType.GROUP_IRONMAN, log.getProviderAccountType());
		}
		// A profile that fails or has no such player never holds the log back.
		for (int code : new int[]{503, 404})
		{
			OkHttpClient client = client(url -> url.endsWith("/collection-log") ? new Object[]{200, RUNEPROFILE_LOG}
				: new Object[]{code, ""});
			ClogResult log = get(new RuneProfileService(client, new Gson(), null).lookupClog("Foo"));
			assertNotNull("profile " + code, log);
			assertNull(log.getProviderAccountType());
		}
	}

	@Test
	public void aSlowOrFailedProfileNeverCostsTheLogAndLendsItsTypeOnceHeld() throws Exception
	{
		long wait = RuneProfileService.profileWaitMs;
		assertTrue("under the panel's hold, so the card draws once", wait < LookupSession.CLOG_HOLD_MS);
		RuneProfileService.profileWaitMs = 200;
		try
		{
			int[] profile = {200};
			int[] delay = {900};
			int[] logDelay = {0};
			OkHttpClient client = client(url ->
			{
				if (url.endsWith("/collection-log"))
				{
					pause(logDelay[0]);
					return new Object[]{200, RUNEPROFILE_LOG};
				}
				pause(delay[0]);
				return new Object[]{profile[0], GROUP_PROFILE};
			});
			RuneProfileService runeProfile = new RuneProfileService(client, new Gson(), null);
			// The profile is slower than a log waits for it: the log comes without a type, not later and not lost.
			long asked = System.currentTimeMillis();
			ClogResult first = get(runeProfile.lookupClog("Foo"));
			assertNotNull(first);
			assertNull(first.getProviderAccountType());
			assertTrue("not held for the profile", System.currentTimeMillis() - asked < 800);
			// Once the profile is held, the same kept log reads with its type: the log is not asked for again.
			pause(1100);
			assertEquals(AccountType.GROUP_IRONMAN, get(runeProfile.lookupClog("Foo")).getProviderAccountType());
			assertEquals(1, hits("/collection-log"));

			// A profile call that fails leaves the log without a type only until the profile loads.
			delay[0] = 0;
			profile[0] = 503;
			RuneProfileService other = new RuneProfileService(client, new Gson(), null);
			assertNull(get(other.lookupClog("Bar")).getProviderAccountType());
			HttpUtil.Lane<?> profiles = TestViews.field(other, "summaries");
			profiles.failed.replaceAll((name, at) -> at - 31_000);
			// (A held log whose own site is resting after a failure still needs its profile.)
			HttpUtil.Lane<?> logs = TestViews.field(other, "clogs");
			logs.failed.put("bar", System.currentTimeMillis());
			profile[0] = 200;
			assertEquals(AccountType.GROUP_IRONMAN, get(other.lookupClog("Bar")).getProviderAccountType());
			// And a profile held from before still lends its type, however old: a log read asks for one only when none
			// is held (the lookup itself keeps it fresh).
			int profileAsks = hits("/accounts/Bar") - hits("/collection-log");
			profiles.fetched.replaceAll((name, at) -> at - 86_400_000L);
			profile[0] = 503;
			assertEquals(AccountType.GROUP_IRONMAN, get(other.lookupClog("Bar")).getProviderAccountType());
			assertEquals(profileAsks, hits("/accounts/Bar") - hits("/collection-log"));

			// The wait counts from when the lookup began, not from when the log came: a log slower than the wait is
			// handed over as it lands.
			RuneProfileService.profileWaitMs = 600;
			logDelay[0] = 700;
			delay[0] = 2500;
			asked = System.currentTimeMillis();
			assertNotNull(get(new RuneProfileService(client, new Gson(), null).lookupClog("Late")));
			assertTrue("handed over as it lands", System.currentTimeMillis() - asked < 1100);
		}
		finally
		{
			RuneProfileService.profileWaitMs = wait;
		}
	}

	@Test
	public void aLogKnownToBeMissingAsksForNoProfile() throws Exception
	{
		RuneProfileService runeProfile = new RuneProfileService(client(url -> null), new Gson(), null);
		// A player RuneProfile has nothing for: the first read asks for the log and, beside it, the profile.
		assertNull(get(runeProfile.lookupClog("Foo")));
		assertNull(get(runeProfile.lookup("Foo")));
		assertEquals(2, hits("/accounts/Foo"));
		// While the log's miss stands a read asks for neither, however long ago the profile's own miss was: a chat
		// command reads the log alone, as often as it is typed.
		HttpUtil.Lane<?> profiles = TestViews.field(runeProfile, "summaries");
		profiles.notFound.replaceAll((name, at) -> 0L);
		assertNull(get(runeProfile.lookupClog("Foo")));
		assertEquals(2, hits("/accounts/Foo"));
	}

	@Test
	public void aTempleThatCouldNotBeReachedIsNotAskedForTheNameEither() throws Exception
	{
		OkHttpClient down = client(url -> new Object[]{503, ""});
		ClogService service = new ClogService(down, new Gson(), LocalClogCacheTest.ready());
		assertNull(get(service.lookup("Marni")));
		int asked = hits("player_stats");
		assertNull(get(service.lookupRsn("Marni")));
		assertEquals("inside the wait, no request", asked, hits("player_stats"));
		get(service.lookupRsn("Zezima"));
		assertEquals("another player is still asked about", asked + 1, hits("player_stats"));
		Map<String, Object> seen = TestViews.field(service, "temple");
		long failed = TestViews.field(seen.get("marni"), "failed");
		TestViews.set(seen.get("marni"), "failed", failed - 31_000L);
		get(service.lookupRsn("Marni"));
		assertEquals("half a minute on, the name is asked for again", asked + 2, hits("player_stats"));

		// Its answer that a player has no log is an answer: their name is still asked for.
		hits.clear();
		OkHttpClient noLog = client(url -> url.contains("player_collection_log") ? new Object[]{200, NO_LOG} : null);
		ClogService answered = new ClogService(noLog, new Gson(), LocalClogCacheTest.ready());
		assertNull(get(answered.lookup("Marni")));
		int before = hits("player_stats");
		get(answered.lookupRsn("Marni"));
		assertEquals(before + 1, hits("player_stats"));
	}

	@Test
	public void aFailedSourceRestsThirtySecondsThenIsAskedAgain() throws Exception
	{
		OkHttpClient client = client(url -> new Object[]{503, ""});
		RuneProfileService runeProfile = new RuneProfileService(client, new Gson(), null);
		assertNull(get(runeProfile.lookupClog("Marni")));
		assertEquals(1, hits("/collection-log"));
		assertNull(get(runeProfile.lookupClog("Marni")));
		assertEquals("inside the wait, no request", 1, hits("/collection-log"));
		HttpUtil.Lane<ClogResult> lane = TestViews.field(runeProfile, "clogs");
		lane.failed.replaceAll((name, at) -> at - 31_000);
		assertNull(get(runeProfile.lookupClog("Marni")));
		assertEquals("thirty seconds on, asked again", 2, hits("/collection-log"));
	}

	@Test
	public void templeAndRuneProfileAreAskedDirectly() throws Exception
	{
		OkHttpClient client = client(url -> null);
		get(new ClogService(client, new Gson(), LocalClogCacheTest.ready()).lookup("Marni"));
		get(new RuneProfileService(client, new Gson(), null).lookupClog("Marni"));
		assertTrue(hits("https://templeosrs.com/api/") > 0);
		assertTrue(hits("https://api.runeprofile.com/v1/accounts/") > 0);
		assertEquals("never through killclog.com", 0, hits("killclog.com"));
	}

	@Test
	public void templesLateAnswerStillMeetsThePlayersOwnSync() throws Exception
	{
		CompletableFuture<ClogResult> temple = new CompletableFuture<>();
		ClogResult sync = TestViews.log("Synced", Map.of("zulrah", 5), Map.of("zulrah", 5));
		ClogProviderFanout.Answers answers = ClogProviderFanout.answers(false, () -> temple,
			() -> CompletableFuture.completedFuture(null), () -> CompletableFuture.completedFuture(sync));
		assertEquals(5, ClogResult.coverageCount(get(answers.first)));
		temple.complete(TestViews.log("From Temple", Map.of("zulrah", 5), Map.of("zulrah", 2)));
		assertEquals("the fuller sync still leads", 5, ClogResult.coverageCount(get(answers.late)));
	}

	@Test
	public void aHiscoreAnswerIsAskedForAgainAfterTwoMinutes()
	{
		HiscoreService service = new HiscoreService(null, new Gson());
		HiscoreResult result = service.parseHiscoreBody(HiscoreParsingTest.OVERALL_ONLY, AccountType.REGULAR);
		long now = System.currentTimeMillis();
		service.cacheResult("Marni", result, false, now - 119_000);
		assertFalse(service.isStale("Marni"));
		service.cacheResult("Marni", result, false, now - 121_000);
		assertTrue(service.isStale("marni"));
		assertNotNull("still shown while it is asked for again", service.getCached("Marni"));
		assertTrue("a name never looked up", service.isStale("Zezima"));
	}

	@Test
	public void aLookupThatHearsThereIsNoLogDoesNotPutTheKeptCopyBack() throws Exception
	{
		// The answer from an earlier lookup is still held when the panel asks, with hiscores it already holds: that
		// path shows what is kept, 600 ms in, while the sites are asked. TempleOSRS answers that the name has no log,
		// before the copy would show and after it would have.
		for (int templeMs : new int[]{0, 900})
		{
			File dir = temporaryFolder.newFolder();
			LocalClogCache cache = LocalClogCacheTest.onDisk(dir);
			Object[][] answer = {{200, templeLog("Foo", "\"zulrah\":[{\"id\":1,\"count\":1},{\"id\":2,\"count\":1}]")}};
			int[] delay = {0};
			OkHttpClient client = client(url ->
			{
				if (!url.contains("player_collection_log"))
				{
					return null;
				}
				pause(delay[0]);
				return answer[0];
			});
			ClogService temple = new ClogService(client, new Gson(), cache);
			assertNotNull(get(temple.lookup("Foo")));
			ClogServiceProvenanceTest.moment(temple, "foo", "fetched", 0L);
			answer[0] = new Object[]{200, NO_LOG};
			delay[0] = templeMs;
			LookupSession.Listener card = mock(LookupSession.Listener.class);
			LookupSession session = new LookupSession(heldHiscores(), temple, runeProfile(CompletableFuture.completedFuture(null)),
				noSync(), mock(KillClogConfig.class), card, new ClogIndex());
			assertNotNull("held as the lookup begins", temple.getCachedResult("Foo"));
			LookupTestFixture.edt(() -> session.start("Foo", "Blue", AccountType.REGULAR));
			Thread.sleep(1500);
			ClogResult[] shown = new ClogResult[1];
			LookupTestFixture.edt(() -> shown[0] = session.getClogResult());
			assertNull("the last owner's log is not shown", shown[0]);
			assertNull(temple.getCachedResult("Foo"));
			// Drawn once, with no log: the copy is not shown while TempleOSRS is still being asked about the name.
			verify(card).onCachedResult(any(), any(), any(), any());
			verify(card).onCachedResult(eq("Foo"), notNull(), isNull(), isNull());
		}
	}

	@Test
	public void aKeptLogStillShowsEarlyWhenTempleHasAnsweredOrItWasReadFromTheGame() throws Exception
	{
		int[] delay = {0};
		int[] code = {200};
		OkHttpClient client = client(url ->
		{
			if (!url.contains("player_collection_log"))
			{
				return null;
			}
			pause(delay[0]);
			return new Object[]{code[0], templeLog("Foo", "\"zulrah\":[{\"id\":1,\"count\":1}]")};
		});
		// TempleOSRS has answered with the log and another site is slow: the copy shows 600 ms in.
		ClogService answered = new ClogService(client, new Gson(), LocalClogCacheTest.onDisk(temporaryFolder.newFolder()));
		assertNotNull(get(answered.lookup("Foo")));
		LookupSession.Listener card = mock(LookupSession.Listener.class);
		LookupSession session = new LookupSession(heldHiscores(), answered, runeProfile(new CompletableFuture<>()), noSync(),
			mock(KillClogConfig.class), card, new ClogIndex());
		LookupTestFixture.edt(() -> session.start("Foo", "Blue", AccountType.REGULAR));
		Thread.sleep(1200);
		LookupTestFixture.edt(() -> verify(card).onCachedResult(eq("Foo"), notNull(), notNull(), isNull()));

		// Your own log, read from the game, shows as early while TempleOSRS, which failed before, is asked for its dates
		// again: no answer of TempleOSRS's takes your log away.
		LocalClogCache own = LocalClogCacheTest.ready();
		assertTrue(StoreLogin.activate(own, "Main", 79L));
		own.cacheOwnLog(LocalClogCacheTest.clog("Main", LocalClogCacheTest.categoryItems("hats", 1, 2),
			LocalClogCacheTest.obtainedItems("hats", 1)));
		code[0] = 503;
		ClogService yours = new ClogService(client, new Gson(), own);
		assertNotNull(get(yours.lookup("Main")));
		assertTrue(yours.templeUnanswered("Main"));
		Map<String, Object> seen = TestViews.field(yours, "temple");
		TestViews.set(seen.get("main"), "datesAsked", 0L);
		delay[0] = 1800;
		LookupSession.Listener yourCard = mock(LookupSession.Listener.class);
		LookupSession yourSession = new LookupSession(heldHiscores(), yours, runeProfile(new CompletableFuture<>()),
			noSync(), mock(KillClogConfig.class), yourCard, new ClogIndex());
		LookupTestFixture.edt(() -> yourSession.start("Main", "Main", AccountType.REGULAR));
		Thread.sleep(1200);
		LookupTestFixture.edt(() -> verify(yourCard).onCachedResult(eq("Main"), notNull(), notNull(), any()));

		// Your other character's log, read from the game on this PC, shows as early while TempleOSRS is slow.
		LocalClogCache alts = LocalClogCacheTest.ready();
		assertTrue(StoreLogin.activate(alts, "Alt", 78L));
		alts.cacheOwnLog(LocalClogCacheTest.clog("Alt", LocalClogCacheTest.categoryItems("hats", 1, 2),
			LocalClogCacheTest.obtainedItems("hats", 1)));
		StoreLogin.logout(alts);
		assertTrue(StoreLogin.activate(alts, "Main", 79L));
		LookupSession.Listener altCard = mock(LookupSession.Listener.class);
		LookupSession altSession = new LookupSession(heldHiscores(), new ClogService(client, new Gson(), alts),
			runeProfile(new CompletableFuture<>()), noSync(), mock(KillClogConfig.class), altCard, new ClogIndex());
		LookupTestFixture.edt(() -> altSession.start("Alt", "Main", AccountType.REGULAR));
		Thread.sleep(1200);
		LookupTestFixture.edt(() -> verify(altCard).onCachedResult(eq("Alt"), notNull(), notNull(), isNull()));

		// Your own name with only TempleOSRS's copy kept (this PC never read that log from the game) waits like anyone's:
		// TempleOSRS's answer may let it go.
		code[0] = 200;
		delay[0] = 0;
		LocalClogCache unbound = LocalClogCacheTest.onDisk(temporaryFolder.newFolder());
		boolean[] noneNow = {false};
		OkHttpClient laterNone = client(url ->
		{
			if (!url.contains("player_collection_log"))
			{
				return null;
			}
			if (!noneNow[0])
			{
				return new Object[]{200, templeLog("Foo", "\"zulrah\":[{\"id\":1,\"count\":1}]")};
			}
			pause(900);
			return new Object[]{200, NO_LOG};
		});
		ClogService heldForYou = new ClogService(laterNone, new Gson(), unbound);
		assertNotNull(get(heldForYou.lookup("Foo")));
		ClogServiceProvenanceTest.moment(heldForYou, "foo", "fetched", 0L);
		noneNow[0] = true;
		assertTrue("its answer is held as the lookup begins", heldForYou.getCachedResult("Foo") != null);
		LookupSession.Listener ownCopyCard = mock(LookupSession.Listener.class);
		LookupSession ownCopy = new LookupSession(heldHiscores(), heldForYou,
			runeProfile(CompletableFuture.completedFuture(null)), noSync(), mock(KillClogConfig.class), ownCopyCard, new ClogIndex());
		LookupTestFixture.edt(() -> ownCopy.start("Foo", "Foo", AccountType.REGULAR));
		Thread.sleep(1500);
		LookupTestFixture.edt(() ->
		{
			verify(ownCopyCard).onCachedResult(any(), any(), any(), any());
			verify(ownCopyCard).onCachedResult(eq("Foo"), notNull(), isNull(), any());
		});
		assertNull("and TempleOSRS's answer let it go", heldForYou.getCachedResult("Foo"));
		assertFalse(unbound.hasDataFor("Foo"));
	}

	/** Hiscores the panel already holds for any name, so a lookup takes its fast path. */
	private static HiscoreService heldHiscores()
	{
		return new HiscoreService(null, null)
		{
			@Override
			public HiscoreResult getCached(String name)
			{
				return LookupTestFixture.hiscore(5);
			}

			@Override
			public boolean isStale(String name)
			{
				return false;
			}
		};
	}

	/** A RuneProfile whose Combat Achievements never come and whose log is the one given. */
	private static RuneProfileService runeProfile(CompletableFuture<ClogResult> log)
	{
		return new RuneProfileService(null, null, null)
		{
			@Override
			public CompletableFuture<CombatAchievementResult> lookup(String name)
			{
				return new CompletableFuture<>();
			}

			@Override
			public CompletableFuture<ClogResult> lookupClog(String name)
			{
				return log;
			}
		};
	}

	/** A killclog.com with no sync for anyone. */
	private static KillclogService noSync()
	{
		return new KillclogService(null, null, null)
		{
			@Override
			public CompletableFuture<ClogResult> lookupClog(String player)
			{
				return CompletableFuture.completedFuture(null);
			}
		};
	}

	@Test
	public void onlyTemplesHeldAnswerIsOneTheSiteCanLetGo()
	{
		LocalClogCache cache = LocalClogCacheTest.ready();
		assertTrue(StoreLogin.activate(cache, "Alt", 78L));
		cache.cacheOwnLog(LocalClogCacheTest.clog("Alt", LocalClogCacheTest.categoryItems("hats", 1, 2),
			LocalClogCacheTest.obtainedItems("hats", 1)));
		StoreLogin.logout(cache);
		assertTrue(StoreLogin.activate(cache, "Main", 79L));
		cache.cacheOwnLog(LocalClogCacheTest.clog("Main", LocalClogCacheTest.categoryItems("hats", 1, 2),
			LocalClogCacheTest.obtainedItems("hats", 1)));
		ClogService service = new ClogService(null, new Gson(), cache);
		for (String name : new String[]{"alt", "main", "foo", "nobody"})
		{
			ClogServiceProvenanceTest.moment(service, name, "unreached", true);
		}
		assertFalse("your other character's own log isn't TempleOSRS's", service.copyAwaitsTemple("Alt"));
		assertFalse(service.copyAwaitsTemple("Main"));

		// TempleOSRS's answer held under each name: your other character's is what a look serves for it, so it waits
		// on TempleOSRS; yours is not, since your own log is served; a stranger's is.
		for (String name : new String[]{"alt", "main", "foo"})
		{
			ClogServiceProvenanceTest.moment(service, name, "answer", LocalClogCacheTest.clog(name,
				LocalClogCacheTest.categoryItems("hats", 1, 2), LocalClogCacheTest.obtainedItems("hats", 2)));
		}
		assertTrue(service.copyAwaitsTemple("Alt"));
		assertFalse(service.copyAwaitsTemple("Main"));
		assertTrue(service.copyAwaitsTemple("Foo"));
		assertFalse(service.copyAwaitsTemple("Nobody"));
	}

	@Test
	public void aLogStillOnItsWayOrASiteBeingSkippedReadsAsNotLoaded() throws Exception
	{
		int[] code = {200};
		CompletableFuture<Void> held = new CompletableFuture<>();
		OkHttpClient client = client(url ->
		{
			if (code[0] == 200)
			{
				held.join();
			}
			return new Object[]{code[0], url.endsWith("/collection-log") ? RUNEPROFILE_LOG : "{}"};
		});
		RuneProfileService runeProfile = new RuneProfileService(client, new Gson(), null);
		// Its answer still out when a lookup's wait ends: the log hasn't loaded, which says nothing of the player.
		CompletableFuture<ClogResult> slow = runeProfile.lookupClog("Marni");
		assertTrue(runeProfile.clogUnanswered("Marni"));
		held.complete(null);
		assertNotNull(get(slow));
		assertFalse(runeProfile.clogUnanswered("Marni"));
		// Enough failures in a row and RuneProfile is skipped for a while: a name not asked about meanwhile hasn't
		// loaded either.
		code[0] = 503;
		for (String name : new String[]{"A", "B", "C", "D", "E"})
		{
			assertNull(get(runeProfile.lookupClog(name)));
		}
		assertTrue(runeProfile.clogUnanswered("Zezima"));

		// killclog.com's list of synced players still on its way, with none held yet, reads the same.
		CompletableFuture<Void> list = new CompletableFuture<>();
		OkHttpClient slowList = client(url ->
		{
			list.join();
			return new Object[]{200, "{\"names\":[\"zezima\"]}"};
		});
		KillclogService killclog = new KillclogService(slowList, new Gson(), null);
		assertFalse("before anything is asked", killclog.unanswered("Marni", null));
		CompletableFuture<ClogResult> asked = killclog.lookupClog("Marni");
		assertTrue(killclog.unanswered("Marni", null));
		list.complete(null);
		assertNull(get(asked));
		assertFalse("the list came and does not name them", killclog.unanswered("Marni", null));
	}
}
