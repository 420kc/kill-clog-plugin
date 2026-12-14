package com.killclog;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import javax.swing.SwingUtilities;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

public class LookupFanoutTest
{
	@Test
	public void testGenerationStateMachine()
	{
		LookupFanout fanout = new LookupFanout(null, null, null, null, new ClogIndex());
		assertFalse(fanout.isInFlight());

		int first = fanout.begin();
		assertTrue(fanout.isInFlight());
		assertTrue(fanout.current(first));

		fanout.settle();
		assertFalse(fanout.isInFlight());
		// Settling resolves the generation without staling its callbacks:
		// clog and CA lanes may still deliver after the hiscore resolves.
		assertTrue(fanout.current(first));

		int second = fanout.begin();
		assertFalse(fanout.current(first));
		assertTrue(fanout.current(second));

		// Cancel abandons an in-flight generation and stales its callbacks.
		fanout.invalidate();
		assertFalse(fanout.isInFlight());
		assertFalse(fanout.current(second));

		// Optional legs can outlive settlement and must also be invalidated.
		int third = fanout.begin();
		fanout.settle();
		fanout.invalidate();
		assertFalse(fanout.current(third));
	}

	@Test
	public void aLeagueReadsLeagueHiscoresYourOwnLogAndKillClogOnly() throws Exception
	{
		HiscoreService hiscores = mock(HiscoreService.class);
		ClogService clogs = mock(ClogService.class);
		RuneProfileService runeProfile = mock(RuneProfileService.class);
		KillclogService killclog = mock(KillclogService.class);
		LocalClogCache own = mock(LocalClogCache.class);
		HiscoreResult row = mock(HiscoreResult.class);
		ClogResult theirs = mock(ClogResult.class);
		ClogResult mine = mock(ClogResult.class);
		when(hiscores.lookupLeague("Friend")).thenReturn(CompletableFuture.completedFuture(row));
		when(killclog.lookupClog("Friend", "demonic-pacts")).thenReturn(CompletableFuture.completedFuture(theirs));
		when(clogs.lookupLocal(own, "Me")).thenReturn(CompletableFuture.completedFuture(mine));
		LookupFanout fanout = new LookupFanout(hiscores, clogs, runeProfile, killclog, new ClogIndex());
		fanout.readLeague("demonic-pacts", own);
		int stamp = fanout.begin();
		List<Object> shown = new ArrayList<>();
		fanout.fetchHiscore("Friend", null, stamp, shown::add, error -> fail(error.toString()));
		fanout.fetchClog("Friend", false, stamp, shown::add, null);
		fanout.fetchClog("Me", true, stamp, shown::add, null);
		fanout.fetchCa("Friend", stamp, shown::add);
		SwingUtilities.invokeAndWait(() ->
		{
		});
		assertEquals(List.of(row, theirs, mine), shown);
		verify(hiscores, never()).lookup(any(), any());
		verify(clogs, never()).lookup(any());
		verify(killclog, never()).lookupClog("Friend");
		verify(killclog, never()).cachedClog(any());
		verifyNoInteractions(runeProfile);

		when(hiscores.lookup("Friend", null)).thenReturn(new CompletableFuture<>());
		fanout.readLeague(null, null);
		fanout.fetchHiscore("Friend", null, stamp, shown::add, error -> fail(error.toString()));
		verify(hiscores).lookup("Friend", null);
		// The main-game read never answers here: it ends with the test, so its timeout can't fail a later one.
		fanout.invalidate();
	}

	@Test
	public void aLeagueLogThatNeverAnswersEndsInsideTheProvidersBound() throws Exception
	{
		long kept = ClogProviderFanout.providerTimeoutSeconds;
		ClogProviderFanout.providerTimeoutSeconds = 1;
		try
		{
			KillclogService killclog = mock(KillclogService.class);
			when(killclog.lookupClog("Friend", "demonic-pacts")).thenReturn(new CompletableFuture<>());
			LookupFanout fanout = new LookupFanout(null, null, null, killclog, new ClogIndex());
			fanout.readLeague("demonic-pacts", null);
			CompletableFuture<ClogResult> shown = new CompletableFuture<>();
			fanout.fetchClog("Friend", false, fanout.begin(), shown::complete, () -> shown.complete(null));
			// No log, like any provider past its time, so the hiscore a lookup holds for it shows.
			assertNull(shown.get(5, java.util.concurrent.TimeUnit.SECONDS));
		}
		finally
		{
			ClogProviderFanout.providerTimeoutSeconds = kept;
		}
	}

	@Test
	public void yourOwnLogIsTheViewedGamesAndOnlyYours()
	{
		ClogService clogs = mock(ClogService.class);
		LocalClogCache own = mock(LocalClogCache.class);
		ClogResult main = mock(ClogResult.class);
		ClogResult league = mock(ClogResult.class);
		KillclogService killclog = mock(KillclogService.class);
		ClogResult sync = mock(ClogResult.class);
		ClogResult lent = mock(ClogResult.class);
		when(clogs.getCachedResult("Me")).thenReturn(main);
		when(clogs.localResult(own, "Me")).thenReturn(league);
		when(killclog.cachedClog("Me")).thenReturn(sync);
		when(main.isFromLocal()).thenReturn(true);
		when(main.withKillsFrom(sync)).thenReturn(lent);
		LookupFanout fanout = new LookupFanout(null, clogs, null, killclog, new ClogIndex());
		assertSame("with the kills your sync last lent it, asking nothing", lent, fanout.ownLog("Me"));
		verify(killclog, never()).lookupClog(any());
		fanout.readLeague("demonic-pacts", own);
		assertSame(league, fanout.ownLog("Me"));
		fanout.readLeague("demonic-pacts", null);
		assertNull("a League read from another world has no log of yours here", fanout.ownLog("Me"));

		ClogService real = new ClogService(null, null, null);
		when(own.hasDataFor(any())).thenReturn(true);
		when(own.isActivePlayer("Me")).thenReturn(true);
		ClogResult logged = new ClogResult("Me", java.util.Map.of(), java.util.Map.of(), java.util.Map.of(), null, null);
		when(own.toClogResult(any(), any())).thenReturn(logged);
		assertTrue(real.localResult(own, "Me").isFromLocal());
		assertNull("another player's name never reads your log", real.localResult(own, "Other"));
	}

	@Test
	public void yourOwnLogTakesYourSyncsKillsAndDrawsAgainOnlyWhenTheyChange() throws Exception
	{
		ClogService clogs = mock(ClogService.class);
		KillclogService killclog = mock(KillclogService.class);
		RuneProfileService runeProfile = mock(RuneProfileService.class);
		ClogResult own = oneItem(0, null);
		java.util.concurrent.atomic.AtomicReference<ClogResult> held = new java.util.concurrent.atomic.AtomicReference<>();
		when(clogs.keepsOwnLog("Me")).thenReturn(true);
		when(clogs.lookup("Me")).thenReturn(CompletableFuture.completedFuture(own));
		when(clogs.getCachedResult("Me")).thenReturn(own);
		when(killclog.cachedClog("Me")).thenAnswer(asked -> held.get());
		ClogIndex pages = mock(ClogIndex.class);
		when(pages.laid(any())).thenAnswer(laid -> laid.getArgument(0));
		LookupFanout fanout = new LookupFanout(null, clogs, runeProfile, killclog, pages);
		List<Integer> drawn = new ArrayList<>();
		java.util.function.Consumer<ClogResult> draw = log -> drawn.add(log.allObtained().get(0).getObtainedAtKc());
		long kept = ClogProviderFanout.providerTimeoutSeconds;
		ClogProviderFanout.providerTimeoutSeconds = 1;
		try
		{
			when(killclog.lookupClog("Me")).thenReturn(CompletableFuture.completedFuture(null));
			fanout.fetchClog("Me", true, fanout.begin(), draw, null);
			drain();
			assertEquals("a sync with nothing for you draws nothing more", List.of(0), drawn);

			CompletableFuture<ClogResult> added = new CompletableFuture<>();
			when(killclog.lookupClog("Me")).thenReturn(added);
			fanout.fetchClog("Me", true, fanout.begin(), draw, null);
			drain();
			assertEquals("your log never waits for your sync", List.of(0, 0), drawn);
			held.set(oneItem(3116, "The Corrupted Gauntlet").withSources(false, false, true));
			added.complete(held.get());
			drain();
			assertEquals("its kill draws your log again", List.of(0, 0, 3116), drawn);
			verify(pages).laid(org.mockito.ArgumentMatchers.argThat(
				log -> log != null && log.allObtained().get(0).getObtainedAtKc() == 3116));

			when(killclog.lookupClog("Me")).thenReturn(CompletableFuture.completedFuture(held.get()));
			fanout.fetchClog("Me", true, fanout.begin(), draw, null);
			drain();
			assertEquals("the kill held shows from the first draw, and the same answer draws nothing",
				List.of(0, 0, 3116, 3116), drawn);
			assertEquals("a refresh keeps it", 3116, fanout.ownLog("Me").allObtained().get(0).getObtainedAtKc());

			when(killclog.lookupClog("Me")).thenReturn(new CompletableFuture<>());
			fanout.fetchClog("Me", true, fanout.begin(), draw, null);
			Thread.sleep(1300);
			drain();
			assertEquals("a sync that never answers leaves it on", List.of(0, 0, 3116, 3116, 3116), drawn);

			CompletableFuture<ClogResult> undone = new CompletableFuture<>();
			when(killclog.lookupClog("Me")).thenReturn(undone);
			fanout.fetchClog("Me", true, fanout.begin(), draw, null);
			drain();
			held.set(oneItem(0, null));
			undone.complete(held.get());
			drain();
			assertEquals("a kill taken back off the profile leaves your card when the sync next answers",
				List.of(0, 0, 3116, 3116, 3116, 3116, 0), drawn);

			CompletableFuture<ClogResult> stale = new CompletableFuture<>();
			when(killclog.lookupClog("Me")).thenReturn(stale);
			fanout.fetchClog("Me", true, fanout.begin(), draw, null);
			drain();
			fanout.begin();
			held.set(oneItem(7, "Zulrah"));
			stale.complete(held.get());
			drain();
			assertEquals("an answer for a lookup that's been replaced draws nothing", 8, drawn.size());
			verifyNoInteractions(runeProfile);
		}
		finally
		{
			ClogProviderFanout.providerTimeoutSeconds = kept;
			fanout.invalidate();
		}
	}

	@Test
	public void aSyncsAnswerDrawsNothingUnlessYourOwnLogIsStillTheOneServed() throws Exception
	{
		ClogResult anotherStores = new ClogResult("Me", java.util.Map.of("page", List.of(new ClogResult.ClogItem(1, 1, null))),
			java.util.Map.of(), java.util.Map.of(), null, null);
		java.util.concurrent.atomic.AtomicReference<Throwable> thrown = new java.util.concurrent.atomic.AtomicReference<>();
		SwingUtilities.invokeAndWait(() -> Thread.currentThread().setUncaughtExceptionHandler((thread, error) -> thrown.set(error)));
		// No log set up yet, and a store that stopped serving you (a logout) before your sync answered.
		for (ClogResult stored : new ClogResult[]{null, anotherStores})
		{
			ClogService clogs = mock(ClogService.class);
			KillclogService killclog = mock(KillclogService.class);
			java.util.concurrent.atomic.AtomicReference<ClogResult> held = new java.util.concurrent.atomic.AtomicReference<>();
			CompletableFuture<ClogResult> answer = new CompletableFuture<>();
			when(clogs.keepsOwnLog("Me")).thenReturn(true);
			when(clogs.lookup("Me")).thenReturn(CompletableFuture.completedFuture(oneItem(0, null)));
			when(clogs.getCachedResult("Me")).thenReturn(stored);
			when(killclog.cachedClog("Me")).thenAnswer(asked -> held.get());
			when(killclog.lookupClog("Me")).thenReturn(answer);
			LookupFanout fanout = new LookupFanout(null, clogs, mock(RuneProfileService.class), killclog, new ClogIndex());
			List<ClogResult> drawn = new ArrayList<>();
			fanout.fetchClog("Me", true, fanout.begin(), drawn::add, null);
			drain();
			held.set(oneItem(3116, "The Corrupted Gauntlet"));
			answer.complete(held.get());
			drain();
			assertEquals(1, drawn.size());
			assertEquals("nor is a site's copy of your name lent a kill", stored == null ? null : 0,
				stored == null ? null : (Integer) fanout.ownLog("Me").allObtained().get(0).getObtainedAtKc());
		}
		SwingUtilities.invokeAndWait(() -> Thread.currentThread().setUncaughtExceptionHandler(null));
		assertNull("and nothing throws on the Swing thread", thrown.get());
	}

	@Test
	public void someoneElsesSyncIsAskedOnceAsOneOfTheirSources() throws Exception
	{
		ClogService clogs = mock(ClogService.class);
		RuneProfileService runeProfile = mock(RuneProfileService.class);
		KillclogService killclog = mock(KillclogService.class);
		ClogResult theirs = new ClogResult("Friend", java.util.Map.of("page", List.of(new ClogResult.ClogItem(1, 1, null))),
			java.util.Map.of(), java.util.Map.of(), null, null);
		when(clogs.lookup("Friend")).thenReturn(CompletableFuture.completedFuture(theirs));
		when(runeProfile.lookupClog("Friend")).thenReturn(CompletableFuture.completedFuture(null));
		when(killclog.lookupClog("Friend")).thenReturn(CompletableFuture.completedFuture(null));
		LookupFanout fanout = new LookupFanout(null, clogs, runeProfile, killclog, new ClogIndex());
		List<ClogResult> drawn = new ArrayList<>();
		fanout.fetchClog("Friend", false, fanout.begin(), drawn::add, null);
		drain();
		assertEquals(1, drawn.size());
		// Only your own lookup asks again once the log has shown.
		verify(killclog).lookupClog("Friend");
		fanout.invalidate();
	}

	@Test
	public void yourOwnLogLandingLateTakesTheKillsHeldThen() throws Exception
	{
		ClogService clogs = mock(ClogService.class);
		KillclogService killclog = mock(KillclogService.class);
		CompletableFuture<ClogResult> slow = new CompletableFuture<>();
		java.util.concurrent.atomic.AtomicReference<ClogResult> held = new java.util.concurrent.atomic.AtomicReference<>();
		when(clogs.keepsOwnLog("Me")).thenReturn(true);
		when(clogs.lookup("Me")).thenReturn(slow);
		when(killclog.cachedClog("Me")).thenAnswer(asked -> held.get());
		when(killclog.lookupClog("Me")).thenReturn(new CompletableFuture<>());
		LookupFanout fanout = new LookupFanout(null, clogs, mock(RuneProfileService.class), killclog, new ClogIndex());
		List<Integer> drawn = new ArrayList<>();
		long kept = ClogProviderFanout.providerTimeoutSeconds;
		ClogProviderFanout.providerTimeoutSeconds = 1;
		try
		{
			fanout.fetchClog("Me", true, fanout.begin(),
				log -> drawn.add(log == null ? -1 : log.allObtained().get(0).getObtainedAtKc()), null);
			verify(killclog, never()).lookupClog("Me");
			Thread.sleep(1300);
			drain();
			assertEquals("past its wait, no log yet", List.of(-1), drawn);
			verify(killclog).lookupClog("Me");
			held.set(oneItem(3116, "The Corrupted Gauntlet"));
			slow.complete(oneItem(0, null));
			drain();
			assertEquals("the kill your sync brought meanwhile is on it", List.of(-1, 3116), drawn);
		}
		finally
		{
			ClogProviderFanout.providerTimeoutSeconds = kept;
			fanout.invalidate();
		}
	}

	private static ClogResult oneItem(int kill, String boss)
	{
		return new ClogResult("Me", java.util.Map.of("page", List.of(new ClogResult.ClogItem(1, 1, null, kill, boss))),
			java.util.Map.of(), java.util.Map.of(), null, null).withLocalSource(true);
	}

	private static void drain() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
		});
	}

	@Test
	public void testTransportPolicyPins()
	{
		// The compare side once lost these by re-implementing transport;
		// timeout policy now has exactly one home.
		assertEquals(10, LookupFanout.CA_TIMEOUT_SECONDS);
		assertEquals(15, LookupFanout.hiscoreTimeoutSeconds);
	}

	@Test
	public void aLookupJagexNeverAnswersReadsAsTheHiscoresBeingDown() throws Exception
	{
		// Jagex holds the request open past the lookup's own deadline (shortened here, so the test needn't wait it out).
		HiscoreService silent = org.mockito.Mockito.mock(HiscoreService.class);
		org.mockito.Mockito.when(silent.lookup("Quiet", null)).thenReturn(new CompletableFuture<>());
		LookupFanout fanout = new LookupFanout(silent, null, null, null, new ClogIndex());
		java.util.concurrent.CountDownLatch delivered = new java.util.concurrent.CountDownLatch(1);
		java.util.concurrent.atomic.AtomicReference<String> shown = new java.util.concurrent.atomic.AtomicReference<>();
		LookupFanout.hiscoreTimeoutSeconds = 1;
		try
		{
			javax.swing.SwingUtilities.invokeAndWait(() -> fanout.fetchHiscore("Quiet", null, fanout.begin(),
				result -> delivered.countDown(), error ->
				{
					shown.set(HiscoreService.failureText(error));
					delivered.countDown();
				}));
			org.junit.Assert.assertTrue(delivered.await(4, java.util.concurrent.TimeUnit.SECONDS));
		}
		finally
		{
			LookupFanout.hiscoreTimeoutSeconds = 15;
		}
		assertEquals(HiscoreService.DOWN_MESSAGE, shown.get());
	}
}
