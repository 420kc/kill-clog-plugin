package com.killclog;

import com.google.gson.Gson;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Every loading screen schedules an automatic push. One that would send exactly what killclog.com last took stays
 * home for a day; anything new in it, a click, or a character publish sends. No network.
 */
public class SyncServiceUnchangedTest
{
	// The login a push is gathered in.
	private static final Session TESTER = new Session(3, "Tester", 42L);

	private final List<Request> sent = new ArrayList<>();
	private int code = 200;
	private String reply = "{}";
	private LocalClogCache cache;
	private SyncService service;
	private ClogResult log;
	private int sending;

	@Before
	@SuppressWarnings("unchecked")
	public void setUp()
	{
		OkHttpClient http = new OkHttpClient.Builder().addInterceptor(chain ->
		{
			sent.add(chain.request());
			return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x")
				.body(ResponseBody.create(MediaType.get("application/json"), reply)).build();
		}).build();
		cache = mock(LocalClogCache.class);
		when(cache.servesAccount(any())).thenReturn(true);
		when(cache.ownLogForSync(anyString())).thenAnswer(call -> log);
		when(cache.commitIfSessionCurrent(any(), any())).thenAnswer(call -> ((Supplier<Object>) call.getArgument(1)).get());
		service = new SyncService(http, new Gson());
		log = clog(1);
	}

	private static ClogResult clog(int quantity)
	{
		return new ClogResult("Tester", Map.of("boss", List.of(new ClogResult.ClogItem(1, quantity, null))),
			Map.of("boss", List.of(1)), Map.of(), null, null);
	}

	private SyncService.SyncResult push(Map<String, Double> pbs, AccountType type, String mode, boolean always)
		throws Exception
	{
		return push(TESTER, pbs, type, mode, always);
	}

	private SyncService.SyncResult push(Session login, Map<String, Double> pbs, AccountType type, String mode,
		boolean always) throws Exception
	{
		KillclogSyncGate<Object> gate = new KillclogSyncGate<>((waiting, later) -> later);
		int generation = gate.begin(null, gate.era(), KillclogSyncGate.DELIBERATE);
		SyncService.SyncResult result = service.syncCollectionLog(login, type, pbs, Map.of(), gate,
			generation, cache, mode, -1, always, () -> sending++).get();
		gate.release(generation);
		return result;
	}

	private SyncService.SyncResult push() throws Exception
	{
		return push(Map.of(), null, "main", false);
	}

	@Test
	public void anUnchangedAutomaticPushStaysHomeWithoutAWord() throws Exception
	{
		SyncService.SyncResult first = push();
		SyncService.SyncResult second = push();

		assertEquals(1, sent.size());
		// Only the push that went said "syncing...", and the one that stayed home has nothing to flash.
		assertEquals(1, sending);
		assertTrue(first.ok);
		assertTrue(second.ok);
		assertSame(SyncService.UNCHANGED, second);
	}

	@Test
	public void anythingNewInThePushSendsIt() throws Exception
	{
		push();
		log = clog(2);
		push();
		push(Map.of("Zulrah", 60.0), null, "main", false);
		push(Map.of("Zulrah", 60.0), AccountType.IRONMAN, "main", false);
		push(Map.of("Zulrah", 60.0), AccountType.IRONMAN, "demonic-pacts", false);

		assertEquals(5, sent.size());
	}

	@Test
	public void aClickOrACharacterPublishAlwaysSends() throws Exception
	{
		push();
		push(Map.of(), null, "main", true);

		assertEquals(2, sent.size());
	}

	@Test
	public void aFailureOrADryRunIsNeverRemembered() throws Exception
	{
		code = 500;
		push();
		code = 200;
		reply = "{\"dry_run\":true}";
		push();
		reply = "{}";
		push();
		push();

		assertEquals(3, sent.size());
	}

	@Test
	public void anUnchangedPushStillGoesOnceADay() throws Exception
	{
		push();
		Field at = SyncService.class.getDeclaredField("acceptedAt");
		at.setAccessible(true);
		at.setLong(service, System.currentTimeMillis() - SyncService.RESEND_UNCHANGED_MS - 1);
		push();

		assertEquals(2, sent.size());
	}

	@Test
	public void aCombatAchievementDoneSinceSendsThePushWithThisLoginsTiers() throws Exception
	{
		LocalCaCache tiers = new LocalCaCache(new Gson(), new InlineScheduledExecutorService());
		tiers.open(null);
		tiers.serve(TESTER);
		tiers.cacheResult("Tester", 42L, Map.of(CombatAchievementTier.EASY, 1), null, 0);
		Field held = SyncService.class.getDeclaredField("localCaCache");
		held.setAccessible(true);
		held.set(service, tiers);
		push();
		push();
		tiers.cacheResult("Tester", 42L, Map.of(CombatAchievementTier.EASY, 2), null, 0);
		push();

		assertEquals("an unchanged reading stays home, a new one goes", 2, sent.size());
		assertTrue(body(1).contains("{\"name\":\"easy\",\"completed\":2,\"total\":41}"));

		// The next login sends none until it has read the game itself: never the last login's.
		Session later = new Session(4, "Tester", 42L);
		tiers.serve(later);
		push(later, Map.of(), null, "main", true);
		assertFalse(body(2).contains("combat_achievements"));
	}

	private String body(int push) throws java.io.IOException
	{
		okio.Buffer body = new okio.Buffer();
		sent.get(push).body().writeTo(body);
		return body.readUtf8();
	}

	@Test
	public void countsTakenOnceNeverMakeTheNextUnchangedPushGo() throws Exception
	{
		log.getPageCounts().put("Revenant kills", 1204);
		push();
		// Taken, the counts no longer wait to go: the next gather leaves them out, and the log is the same.
		log = clog(1);
		push();
		assertEquals(1, sent.size());
		// A count read again since, to another number, goes.
		log.getPageCounts().put("Revenant kills", 1300);
		push();
		assertEquals(2, sent.size());
	}

	@Test
	public void aStructureTakenOnceNeverMakesTheNextUnchangedPushGo() throws Exception
	{
		ClogIndex index = new ClogIndex();
		TestViews.publish(index, Map.of("boss", List.of(1)), Map.of(1, "Item"), Map.of("Bosses", List.of("boss")),
			Map.of(), Map.of("boss", "Boss"));
		TestViews.inject(service, index);
		String ours = ClogStructure.hash(new Gson(), ClogStructure.of(index));
		// killclog.com names another structure, so the next push carries the game's; its reply says it holds it now.
		reply = "{\"clog_structure_hash\":\"0000000000000000\"}";
		push();
		reply = "{\"clog_structure_hash\":\"" + ours + "\"}";
		log = clog(2);
		push();
		okio.Buffer buffer = new okio.Buffer();
		sent.get(1).body().writeTo(buffer);
		assertTrue("the second push carried the structure", buffer.readUtf8().contains("\"clog_structure\""));
		// Taken, the structure no longer waits to go: the log is the same, so the next push stays home.
		push();
		assertEquals(2, sent.size());
	}

	@Test
	public void aStructureStillWaitingToGoNeverMakesTheNextUnchangedPushGo() throws Exception
	{
		ClogIndex index = new ClogIndex();
		TestViews.publish(index, Map.of("boss", List.of(1)), Map.of(1, "Item"), Map.of("Bosses", List.of("boss")),
			Map.of(), Map.of("boss", "Boss"));
		TestViews.inject(service, index);
		// killclog.com keeps naming another structure: each push carries the game's, the same each time.
		reply = "{\"clog_structure_hash\":\"0000000000000000\"}";
		push();
		push();
		push();
		assertEquals(2, sent.size());
		// The second carried it and was taken with it, so the third, unchanged, stayed home.
		okio.Buffer buffer = new okio.Buffer();
		sent.get(1).body().writeTo(buffer);
		assertTrue(buffer.readUtf8().contains("\"clog_structure\""));
	}

	@Test
	public void onlyASyncKillclogTookMarksItsCountsSent() throws Exception
	{
		log.getPageCounts().put("Revenant kills", 1204);
		code = 500;
		push();
		org.mockito.Mockito.verify(cache, org.mockito.Mockito.never()).pageCountsSent(anyString(), any());
		code = 200;
		reply = "{\"dry_run\":true}";
		push();
		org.mockito.Mockito.verify(cache, org.mockito.Mockito.never()).pageCountsSent(anyString(), any());
		reply = "{}";
		push();
		org.mockito.Mockito.verify(cache).pageCountsSent("Tester", Map.of("Revenant kills", 1204));
	}

	@Test
	public void eachItemIsSentOnceWithACountOfAtLeastOneAndItsPagesSorted() throws Exception
	{
		ClogResult.ClogItem none = new ClogResult.ClogItem(1, 0, null);
		ClogResult.ClogItem negative = new ClogResult.ClogItem(1, -3, null);
		Map<String, List<ClogResult.ClogItem>> pages = new java.util.LinkedHashMap<>();
		pages.put("zulrah", List.of(none));
		pages.put("abyssal_sire", List.of(negative, none));
		log = new ClogResult("Tester", pages, Map.of("zulrah", List.of(1), "abyssal_sire", List.of(1)), Map.of(),
			null, null);
		push();

		okio.Buffer body = new okio.Buffer();
		sent.get(0).body().writeTo(body);
		com.google.gson.JsonArray items = new Gson().fromJson(body.readUtf8(), com.google.gson.JsonObject.class)
			.getAsJsonArray("clog");
		assertEquals(1, items.size());
		com.google.gson.JsonObject item = items.get(0).getAsJsonObject();
		assertEquals(1, item.get("quantity").getAsInt());
		assertEquals("[\"abyssal_sire\",\"zulrah\"]", item.get("categories").toString());
	}
}
