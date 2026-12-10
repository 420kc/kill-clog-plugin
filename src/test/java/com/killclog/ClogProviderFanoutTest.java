package com.killclog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public class ClogProviderFanoutTest
{
	@Test
	public void selfLookupNeverStartsRemoteSelfLegsEvenWithoutLocalData()
	{
		AtomicInteger remoteCalls = new AtomicInteger();
		ClogResult local = result("Local", 0);
		for (ClogResult own : new ClogResult[]{local, null})
		{
			ClogResult selected = ClogProviderFanout.lookup(true,
				() -> CompletableFuture.completedFuture(own),
				() ->
				{
					remoteCalls.incrementAndGet();
					return CompletableFuture.completedFuture(result("RP", 0));
				},
				() ->
				{
					remoteCalls.incrementAndGet();
					return CompletableFuture.completedFuture(result("KC", 0));
				}).join();
			assertEquals(own == null ? null : "Local", selected == null ? null : selected.getPlayerName());
		}
		assertEquals(0, remoteCalls.get());
	}

	@Test
	public void publicLookupUsesAllThreeSourcesAndSurvivesSynchronousFailure()
	{
		AtomicInteger remoteCalls = new AtomicInteger();
		ClogResult selected = ClogProviderFanout.lookup(false,
			() ->
			{
				throw new IllegalStateException("Temple unavailable");
			},
			() ->
			{
				remoteCalls.incrementAndGet();
				return CompletableFuture.completedFuture(null);
			},
			() ->
			{
				remoteCalls.incrementAndGet();
				return CompletableFuture.completedFuture(result("KC", 0));
			}).join();
		assertEquals("KC", selected.getPlayerName());
		assertEquals(2, remoteCalls.get());
	}

	@Test
	public void publicLookupCanUseRuneProfileWithoutTempleOrTheSync()
	{
		ClogResult selected = ClogProviderFanout.lookup(false,
			() -> CompletableFuture.completedFuture(null),
			() -> CompletableFuture.completedFuture(result("RP", 0)),
			() -> CompletableFuture.completedFuture(null)).join();
		assertEquals("RP", selected.getPlayerName());
	}
	@Test
	public void testTempleResultSurvivesRuneProfileTimeout() throws Exception
	{
		ClogResult temple = result("Temple", 4);
		CompletableFuture<ClogResult> hangingRp = new CompletableFuture<>();

		ClogResult picked = fullest(CompletableFuture.completedFuture(temple), hangingRp);

		assertEquals("Temple", picked.getPlayerName());
		assertFalse(hangingRp.isDone());
		ClogResult late = result("Late RP", 10);
		hangingRp.complete(late);
		assertSame(late, hangingRp.join());
	}

	@Test
	public void testRuneProfileResultSurvivesTempleTimeout() throws Exception
	{
		ClogResult runeProfile = result("RuneProfile", 10);
		CompletableFuture<ClogResult> hangingTemple = new CompletableFuture<>();

		ClogResult picked = fullest(hangingTemple, CompletableFuture.completedFuture(runeProfile));

		assertEquals("RuneProfile", picked.getPlayerName());
		assertFalse(hangingTemple.isDone());
	}

	@Test
	public void testProviderExceptionDegradesToOtherResult() throws Exception
	{
		ClogResult runeProfile = result("RuneProfile", 10);
		CompletableFuture<ClogResult> failedTemple = new CompletableFuture<>();
		failedTemple.completeExceptionally(new IllegalStateException("provider failed"));

		ClogResult picked = fullest(failedTemple, CompletableFuture.completedFuture(runeProfile));

		assertEquals("RuneProfile", picked.getPlayerName());
	}

	@Test
	public void aLookupLeavesOutAnotherAccountsTempleLogInTimeOrLate() throws Exception
	{
		ClogResult inTime = ClogProviderFanout.answers(false, () -> CompletableFuture.completedFuture(lastOwners()),
			() -> CompletableFuture.completedFuture(null), () -> CompletableFuture.completedFuture(wholeSync())).first
			.get(3, TimeUnit.SECONDS);
		assertEquals("Sync", inTime.getPlayerName());
		assertEquals(-1, inTime.getTempleEhc(), 0);

		// TempleOSRS's answer landing after the wait is judged as one in time.
		CompletableFuture<ClogResult> slow = new CompletableFuture<>();
		ClogProviderFanout.Answers answers = ClogProviderFanout.answers(false, () -> slow,
			() -> CompletableFuture.completedFuture(null), () -> CompletableFuture.completedFuture(wholeSync()));
		assertEquals("Sync", answers.first.get(3, TimeUnit.SECONDS).getPlayerName());
		slow.complete(lastOwners());
		ClogResult late = answers.late.get(3, TimeUnit.SECONDS);
		assertEquals("Sync", late.getPlayerName());
		assertEquals(-1, late.getTempleEhc(), 0);
	}

	/** A name's last owner's TempleOSRS log: 30 items, none of them the sync's, from before the sync was whole. */
	private static ClogResult lastOwners()
	{
		List<ClogResult.ClogItem> items = new ArrayList<>();
		for (int id = 1001; id <= 1030; id++)
		{
			items.add(new ClogResult.ClogItem(id, 1, null));
		}
		ClogResult temple = new ClogResult("Temple", Collections.singletonMap("page", items), Collections.emptyMap(),
			new HashMap<>(), "2026-11-08 11:00:00", null);
		temple.setUniqueObtained(30);
		temple.setTempleEhc(781.2);
		return temple.withSources(true, false, false);
	}

	/** A sync of two items, known whole on 2026-11-24. */
	private static ClogResult wholeSync()
	{
		List<ClogResult.ClogItem> items = new ArrayList<>();
		items.add(new ClogResult.ClogItem(1, 1, null));
		items.add(new ClogResult.ClogItem(2, 1, null));
		ClogResult sync = new ClogResult("Sync", Collections.singletonMap("page", items), Collections.emptyMap(),
			new HashMap<>(), null, null);
		sync.setUniqueObtained(2);
		sync.wholeOn = "2026-11-24T00:00:00Z";
		return sync.withSources(false, false, true);
	}

	/** TempleOSRS's and RuneProfile's answers with no sync, each given a second as every provider is. */
	private static ClogResult fullest(CompletableFuture<ClogResult> temple, CompletableFuture<ClogResult> runeProfile)
		throws Exception
	{
		long kept = ClogProviderFanout.providerTimeoutSeconds;
		ClogProviderFanout.providerTimeoutSeconds = 1;
		try
		{
			return ClogProviderFanout.chooseFullest(temple, runeProfile, CompletableFuture.completedFuture(null))
				.get(3, TimeUnit.SECONDS);
		}
		finally
		{
			ClogProviderFanout.providerTimeoutSeconds = kept;
		}
	}

	private static ClogResult result(String name, int uniqueObtained)
	{
		ClogResult result = new ClogResult(
			name,
			Collections.emptyMap(),
			Collections.emptyMap(),
			Collections.emptyMap(),
			null,
			null
		);
		result.setUniqueObtained(uniqueObtained);
		return result;
	}
}
