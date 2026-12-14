package com.killclog;

import java.awt.event.ActionListener;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import org.junit.Test;
import static org.junit.Assert.*;
import static com.killclog.LookupTestFixture.*;

public class LookupSessionTest
{
	@Test
	public void everySpellingJagexAcceptsOfYourNameIsYou() throws Exception
	{
		// The client names you with a non-breaking space; you type an underscore or a hyphen.
		for (String typed : new String[]{"My_Name", "My-Name", "my name"})
		{
			HiscoreService hiscores = org.mockito.Mockito.mock(HiscoreService.class);
			org.mockito.Mockito.when(hiscores.lookup(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
				.thenReturn(new CompletableFuture<>());
			LookupSession.Listener listener = org.mockito.Mockito.mock(LookupSession.Listener.class);
			LookupSession session = new LookupSession(hiscores, org.mockito.Mockito.mock(ClogService.class),
				org.mockito.Mockito.mock(RuneProfileService.class), org.mockito.Mockito.mock(KillclogService.class),
				new KillClogConfig()
				{
				}, listener, new ClogIndex());
			SwingUtilities.invokeAndWait(() -> session.start(typed, "My\u00A0Name", AccountType.REGULAR));
			org.mockito.Mockito.verify(listener).onLookupStart(org.mockito.ArgumentMatchers.eq(typed),
				org.mockito.ArgumentMatchers.eq(true), org.mockito.ArgumentMatchers.anyBoolean());
		}
	}

	@Test
	public void aLeagueLookupNeverShowsTheMainGamesCachedRow() throws Exception
	{
		HiscoreService hiscores = org.mockito.Mockito.mock(HiscoreService.class);
		org.mockito.Mockito.when(hiscores.getCached("Friend")).thenReturn(org.mockito.Mockito.mock(HiscoreResult.class));
		org.mockito.Mockito.when(hiscores.lookupLeague("Friend")).thenReturn(new CompletableFuture<>());
		KillclogService killclog = org.mockito.Mockito.mock(KillclogService.class);
		org.mockito.Mockito.when(killclog.lookupClog("Friend", "demonic-pacts")).thenReturn(new CompletableFuture<>());
		LookupSession session = new LookupSession(hiscores, org.mockito.Mockito.mock(ClogService.class),
			org.mockito.Mockito.mock(RuneProfileService.class), killclog, new KillClogConfig()
			{
			}, org.mockito.Mockito.mock(LookupSession.Listener.class), new ClogIndex());
		session.readLeague("demonic-pacts", null);
		SwingUtilities.invokeAndWait(() -> session.start("Friend", "Me", AccountType.REGULAR));
		org.mockito.Mockito.verify(hiscores).lookupLeague("Friend");
		assertEquals("demonic-pacts", session.league());
	}

	@Test
	public void yourCachedLogShowsWithTheKillsYourSyncHolds() throws Exception
	{
		HiscoreService hiscores = org.mockito.Mockito.mock(HiscoreService.class);
		HiscoreResult row = org.mockito.Mockito.mock(HiscoreResult.class);
		org.mockito.Mockito.when(hiscores.getCached("Me")).thenReturn(row);
		ClogService clogs = org.mockito.Mockito.mock(ClogService.class);
		org.mockito.Mockito.when(clogs.keepsOwnLog("Me")).thenReturn(true);
		// The log's own lookup never answers here, so what shows is the log held as the lookup began.
		org.mockito.Mockito.when(clogs.lookup("Me")).thenReturn(new CompletableFuture<>());
		org.mockito.Mockito.when(clogs.getCachedResult("Me")).thenReturn(new ClogResult("Me",
			java.util.Map.of("page", java.util.List.of(new ClogResult.ClogItem(1, 1, null))), Collections.emptyMap(),
			Collections.emptyMap(), null, null).withLocalSource(true));
		KillclogService killclog = org.mockito.Mockito.mock(KillclogService.class);
		org.mockito.Mockito.when(killclog.lookupClog("Me")).thenReturn(new CompletableFuture<>());
		org.mockito.Mockito.when(killclog.cachedClog("Me")).thenReturn(new ClogResult("Me",
			java.util.Map.of("page", java.util.List.of(new ClogResult.ClogItem(1, 1, null, 3116, "The Corrupted Gauntlet"))),
			Collections.emptyMap(), Collections.emptyMap(), null, null));
		LookupSession.Listener listener = org.mockito.Mockito.mock(LookupSession.Listener.class);
		LookupSession session = new LookupSession(hiscores, clogs, org.mockito.Mockito.mock(RuneProfileService.class),
			killclog, new KillClogConfig()
			{
			}, listener, new ClogIndex());
		SwingUtilities.invokeAndWait(() -> session.start("Me", "Me", AccountType.REGULAR));
		Thread.sleep(900);
		org.mockito.ArgumentCaptor<ClogResult> shown = org.mockito.ArgumentCaptor.forClass(ClogResult.class);
		SwingUtilities.invokeAndWait(() -> org.mockito.Mockito.verify(listener).onCachedResult(
			org.mockito.ArgumentMatchers.eq("Me"), org.mockito.ArgumentMatchers.same(row), shown.capture(),
			org.mockito.ArgumentMatchers.eq(AccountType.REGULAR)));
		assertEquals(3116, shown.getValue().allObtained().get(0).getObtainedAtKc());
		SwingUtilities.invokeAndWait(session::cancelInFlight);
	}

	@Test
	public void aLeagueCaptureRefreshesYourLeagueLogNotYourMainOne() throws Exception
	{
		HiscoreService hiscores = org.mockito.Mockito.mock(HiscoreService.class);
		org.mockito.Mockito.when(hiscores.lookupLeague("Me")).thenReturn(new CompletableFuture<>());
		ClogService clogs = org.mockito.Mockito.mock(ClogService.class);
		LocalClogCache own = org.mockito.Mockito.mock(LocalClogCache.class);
		CompletableFuture<ClogResult> loading = new CompletableFuture<>();
		org.mockito.Mockito.when(clogs.lookupLocal(own, "Me")).thenReturn(loading);
		ClogResult main = new ClogResult("Me", Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(), null, null)
			.withLocalSource(true);
		ClogResult league = new ClogResult("Me", Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(), null, null)
			.withLocalSource(true);
		org.mockito.Mockito.when(clogs.getCachedResult("Me")).thenReturn(main);
		org.mockito.Mockito.when(clogs.localResult(own, "Me")).thenReturn(league);
		LookupSession.Listener listener = org.mockito.Mockito.mock(LookupSession.Listener.class);
		LookupSession session = new LookupSession(hiscores, clogs, org.mockito.Mockito.mock(RuneProfileService.class),
			org.mockito.Mockito.mock(KillclogService.class), new KillClogConfig()
			{
			}, listener, new ClogIndex());
		session.readLeague("demonic-pacts", own);
		SwingUtilities.invokeAndWait(() ->
		{
			session.start("Me", "Me", AccountType.REGULAR);
			session.refreshLocalClog("Me", "Me");
		});
		// The lookup that was already loading lands after the capture and reads the log again.
		loading.complete(null);
		SwingUtilities.invokeAndWait(() ->
		{
		});
		org.mockito.Mockito.verify(listener, org.mockito.Mockito.times(2)).onClogResult(org.mockito.ArgumentMatchers.eq("Me"),
			org.mockito.ArgumentMatchers.same(league), org.mockito.ArgumentMatchers.eq(true), org.mockito.ArgumentMatchers.anyInt());
		org.mockito.Mockito.verify(listener, org.mockito.Mockito.never()).onClogResult(org.mockito.ArgumentMatchers.any(),
			org.mockito.ArgumentMatchers.same(main), org.mockito.ArgumentMatchers.anyBoolean(), org.mockito.ArgumentMatchers.anyInt());
	}

	@Test
	public void yourGameReadCombatAchievementsReachYourLookupButNeverALeagueOne() throws Exception
	{
		// The tiers this client reads from the game are the main game's: a League view of you has none to take.
		for (boolean inLeague : new boolean[]{false, true})
		{
			HiscoreService hiscores = org.mockito.Mockito.mock(HiscoreService.class);
			org.mockito.Mockito.when(hiscores.lookup(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
				.thenReturn(new CompletableFuture<>());
			org.mockito.Mockito.when(hiscores.lookupLeague("Me")).thenReturn(new CompletableFuture<>());
			ClogService clogs = org.mockito.Mockito.mock(ClogService.class);
			LocalClogCache leagueLog = org.mockito.Mockito.mock(LocalClogCache.class);
			org.mockito.Mockito.when(clogs.lookupLocal(leagueLog, "Me")).thenReturn(new CompletableFuture<>());
			RuneProfileService runeProfile = org.mockito.Mockito.mock(RuneProfileService.class);
			CombatAchievementResult game = ca(3);
			org.mockito.Mockito.when(runeProfile.own("Me")).thenReturn(game);
			// RuneProfile hasn't answered: an unstubbed mock answers at once with nothing, and that answer raced the
			// asserts below from the Swing thread.
			org.mockito.Mockito.when(runeProfile.lookup("Me")).thenReturn(new CompletableFuture<>());
			LookupSession.Listener listener = org.mockito.Mockito.mock(LookupSession.Listener.class);
			LookupSession session = new LookupSession(hiscores, clogs, runeProfile,
				org.mockito.Mockito.mock(KillclogService.class), new KillClogConfig()
				{
				}, listener, new ClogIndex());
			if (inLeague)
			{
				session.readLeague("demonic-pacts", leagueLog);
			}
			SwingUtilities.invokeAndWait(() ->
			{
				session.start("Me", "Me", AccountType.REGULAR);
				session.refreshLocalCa("Me", "Me");
			});
			// Anything the lookup queued for the Swing thread has run before the card is read.
			SwingUtilities.invokeAndWait(() ->
			{
			});
			if (inLeague)
			{
				assertNull(session.getCaResult());
				org.mockito.Mockito.verify(listener, org.mockito.Mockito.never()).onCaResult(org.mockito.ArgumentMatchers.any(),
					org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyBoolean(), org.mockito.ArgumentMatchers.anyInt());
			}
			else
			{
				assertSame(game, session.getCaResult());
				org.mockito.Mockito.verify(listener).onCaResult(org.mockito.ArgumentMatchers.eq("Me"),
					org.mockito.ArgumentMatchers.same(game), org.mockito.ArgumentMatchers.eq(true), org.mockito.ArgumentMatchers.anyInt());
			}
		}
	}

	@Test
	public void localRefreshPreservesStatsCaAndComparisonWithoutStartingLookups() throws Exception
	{
		LookupTestFixture fixture = new LookupTestFixture();
		HiscoreResult stats = fixture.primary.getHiscoreResult();
		CombatAchievementResult ca = fixture.primary.getCaResult();
		ClogResult updated = clog("Blue").withLocalSource(true);
		fixture.cachedClogs.put("Blue", updated);
		edt(() -> fixture.comparison.doCompareLookup("Red", "Blue", null));
		fixture.hiscores.get("Red").complete(hiscore(2));
		edt(() -> assertNotNull(fixture.clogs.get("Red")));
		fixture.clogs.get("Red").complete(clog("Red"));
		fixture.cas.get("Red").complete(ca(2));
		edt(() ->
		{
			assertTrue(fixture.comparison.isComparisonMode());
			fixture.primary.refreshLocalClog("Blue", "Blue");
			assertSame(updated, fixture.primary.getClogResult());
			assertSame(stats, fixture.primary.getHiscoreResult());
			assertSame(ca, fixture.primary.getCaResult());
			assertTrue(fixture.comparison.isComparisonMode());
			assertEquals("Red", fixture.comparison.getCompareClogResult().getPlayerName());
		});
		assertEquals(0, fixture.events("onLookupStart"));
		assertEquals(1, fixture.events("onClogResult"));
		assertFalse(fixture.clogs.containsKey("Blue"));
		assertFalse(fixture.hiscores.containsKey("Blue"));
	}

	@Test
	public void localRefreshDoesNotReplaceAnotherPlayerOrAnUnsettledCache() throws Exception
	{
		LookupTestFixture fixture = new LookupTestFixture();
		ClogResult original = fixture.primary.getClogResult();
		fixture.cachedClogs.put("Red", clog("Red").withLocalSource(true));
		fixture.cachedClogs.put("Blue", clog("Blue"));
		edt(() ->
		{
			fixture.primary.refreshLocalClog("Red", "Red");
			fixture.primary.refreshLocalClog("Blue", "Red");
			fixture.primary.refreshLocalClog("Blue", "Blue");
			assertSame(original, fixture.primary.getClogResult());
			assertEquals("Blue", fixture.primary.getCurrentLookupRsn());
		});
		assertEquals(0, fixture.events("onClogResult"));
	}

	@Test
	public void localCaptureBeatsLateClogWithoutCancellingStatsOrCa() throws Exception
	{
		LookupTestFixture fixture = new LookupTestFixture();
		edt(() -> fixture.primary.start("Blue", "Blue", AccountType.REGULAR));
		ClogResult updated = clog("Blue").withLocalSource(true);
		fixture.cachedClogs.put("Blue", updated);
		edt(() -> fixture.primary.refreshLocalClog("Blue", "Blue"));
		fixture.clogs.get("Blue").complete(clog("Blue"));
		fixture.hiscores.get("Blue").complete(hiscore(7));
		fixture.cas.get("Blue").complete(ca(3));
		edt(() ->
		{
			assertSame(updated, fixture.primary.getClogResult());
			assertEquals(7, fixture.primary.getHiscoreResult().getTotalLevel());
			assertNotNull(fixture.primary.getCaResult());
		});
		assertEquals(1, fixture.events("onLookupStart"));
		assertEquals(1, fixture.events("onHiscoreResult"));
		assertEquals(1, fixture.events("onCaResult"));
	}

	@Test
	public void finishedHiscoreWaitsForItsClogAndIsShownFirst() throws Exception
	{
		LookupTestFixture fixture = new LookupTestFixture();
		edt(() -> fixture.primary.start("Red", "Blue", AccountType.REGULAR));
		fixture.hiscores.get("Red").complete(hiscore(7));
		edt(() ->
		{
			// Held, not shown: but a new search is never blocked by the hold.
			assertNull(fixture.primary.getHiscoreResult());
			assertFalse(TestViews.inFlight(fixture.primary));
		});
		assertEquals(0, fixture.events("onHiscoreResult"));

		fixture.clogs.get("Red").complete(clog("Red"));
		edt(() ->
		{
			assertEquals(7, fixture.primary.getHiscoreResult().getTotalLevel());
			assertEquals("Red", fixture.primary.getClogResult().getPlayerName());
		});
		assertEquals(Arrays.asList("onLookupStart", "onHiscoreResult", "onClogResult"), fixture.order);
	}

	@Test
	public void aNewLookupTakesThePlaceOfOneStillLoading() throws Exception
	{
		LookupTestFixture fixture = new LookupTestFixture();
		edt(() -> fixture.primary.start("Red", "Blue", AccountType.REGULAR));
		// A right-click lookup on someone else while Red's hiscores are still on their way.
		edt(() -> fixture.primary.start("Green", "Blue", AccountType.REGULAR));
		assertTrue(fixture.hiscores.containsKey("Green"));
		// Red's answers arrive late and paint nothing.
		fixture.hiscores.get("Red").complete(hiscore(7));
		fixture.clogs.get("Red").complete(clog("Red"));
		fixture.hiscores.get("Green").complete(hiscore(9));
		fixture.clogs.get("Green").complete(clog("Green"));
		edt(() ->
		{
			assertEquals("Green", fixture.primary.getCurrentLookupRsn());
			assertEquals(9, fixture.primary.getHiscoreResult().getTotalLevel());
			assertEquals("Green", fixture.primary.getClogResult().getPlayerName());
		});
		assertEquals(1, fixture.events("onHiscoreResult"));
		assertEquals(1, fixture.events("onClogResult"));
	}

	@Test
	public void playerWithoutAClogIsShownAsSoonAsThatIsKnown() throws Exception
	{
		LookupTestFixture fixture = new LookupTestFixture();
		edt(() -> fixture.primary.start("Red", "Blue", AccountType.REGULAR));
		fixture.hiscores.get("Red").complete(hiscore(7));
		fixture.clogs.get("Red").completeExceptionally(new IllegalStateException("provider down"));
		edt(() ->
		{
			assertEquals(7, fixture.primary.getHiscoreResult().getTotalLevel());
			assertNull(fixture.primary.getClogResult());
		});
		assertEquals(Arrays.asList("onLookupStart", "onHiscoreResult", "onClogResult"), fixture.order);
	}

	@Test
	public void slowClogOnlyDelaysTheHiscoreUntilTheHoldExpires() throws Exception
	{
		LookupTestFixture fixture = new LookupTestFixture();
		edt(() -> fixture.primary.start("Red", "Blue", AccountType.REGULAR));
		fixture.hiscores.get("Red").complete(hiscore(7));
		edt(() -> fireHoldTimer(fixture.primary));
		edt(() -> assertEquals(7, fixture.primary.getHiscoreResult().getTotalLevel()));
		assertEquals(1, fixture.events("onHiscoreResult"));
		assertEquals(0, fixture.events("onClogResult"));

		// The late clog colours the shown hiscore, exactly as before the hold existed.
		fixture.clogs.get("Red").complete(clog("Red"));
		edt(() -> assertEquals("Red", fixture.primary.getClogResult().getPlayerName()));
		assertEquals(1, fixture.events("onHiscoreResult"));
		assertEquals(1, fixture.events("onClogResult"));
	}

	@Test
	public void newSearchDuringTheHoldDiscardsTheHeldPlayer() throws Exception
	{
		LookupTestFixture fixture = new LookupTestFixture();
		edt(() -> fixture.primary.start("Red", "Blue", AccountType.REGULAR));
		fixture.hiscores.get("Red").complete(hiscore(7));
		edt(() -> fixture.primary.start("Green", "Blue", AccountType.REGULAR));
		fixture.clogs.get("Red").complete(clog("Red"));
		edt(() ->
		{
			assertEquals("Green", fixture.primary.getCurrentLookupRsn());
			assertNull(fixture.primary.getHiscoreResult());
			assertNull(fixture.primary.getClogResult());
		});
		assertEquals(0, fixture.events("onHiscoreResult"));

		fixture.clogs.get("Green").complete(clog("Green"));
		fixture.hiscores.get("Green").complete(hiscore(9));
		edt(() -> assertEquals(9, fixture.primary.getHiscoreResult().getTotalLevel()));
		assertEquals(1, fixture.events("onHiscoreResult"));
	}

	private static void fireHoldTimer(LookupSession session)
	{
		try
		{
			Field field = LookupSession.class.getDeclaredField("holdTimer");
			field.setAccessible(true);
			Timer timer = (Timer) field.get(session);
			assertNotNull("a hold should be running", timer);
			for (ActionListener listener : timer.getActionListeners())
			{
				listener.actionPerformed(null);
			}
		}
		catch (ReflectiveOperationException ex)
		{
			throw new AssertionError(ex);
		}
	}

	@Test
	public void notFoundClearsEarlierClogAndRestoresDormantState() throws Exception
	{
		assertFailedLookup(true, false);
	}

	@Test
	public void notFoundRejectsLateClogAndCa() throws Exception
	{
		assertFailedLookup(false, false);
	}

	@Test
	public void failedLookupAlsoClearsEarlierClog() throws Exception
	{
		assertFailedLookup(true, true);
	}

	private void assertFailedLookup(boolean clogFirst, boolean error) throws Exception
	{
		CompletableFuture<HiscoreResult> hiscore = new CompletableFuture<>();
		CompletableFuture<ClogResult> clog = new CompletableFuture<>();
		CompletableFuture<CombatAchievementResult> ca = new CompletableFuture<>();
		HiscoreService hiscores = new HiscoreService(null, null)
		{
			@Override
			public CompletableFuture<HiscoreResult> lookup(String name, AccountType type)
			{
				return hiscore;
			}
		};
		ClogService clogs = new ClogService(null, null, null)
		{
			@Override
			boolean keepsOwnLog(String player)
			{
				return true;
			}

			@Override
			public ClogResult getCachedResult(String name)
			{
				return null;
			}

			@Override
			public CompletableFuture<ClogResult> lookup(String name)
			{
				return clog;
			}
		};
		RuneProfileService runeProfile = new RuneProfileService(null, null, null)
		{
			@Override
			public CompletableFuture<CombatAchievementResult> lookup(String name)
			{
				return ca;
			}
		};
		AtomicInteger failures = new AtomicInteger();
		AtomicInteger clogCallbacks = new AtomicInteger();
		AtomicInteger caCallbacks = new AtomicInteger();
		LookupSession[] holder = new LookupSession[1];
		LookupSession.Listener listener = (LookupSession.Listener) Proxy.newProxyInstance(
			getClass().getClassLoader(), new Class<?>[]{LookupSession.Listener.class},
			(proxy, method, args) ->
			{
				if (method.getName().equals(error ? "onError" : "onNotFound"))
				{
					assertDormant(holder[0]);
					failures.incrementAndGet();
				}
				if (method.getName().equals("onClogResult")) clogCallbacks.incrementAndGet();
				if (method.getName().equals("onCaResult")) caCallbacks.incrementAndGet();
				return null;
			});
		KillClogConfig config = new KillClogConfig()
		{
		};
		LookupSession session = new LookupSession(hiscores, clogs, runeProfile, org.mockito.Mockito.mock(KillclogService.class),
			config, listener, new ClogIndex());
		holder[0] = session;
		ClogResult partial = new ClogResult("Missing", Collections.emptyMap(),
			Collections.emptyMap(), Collections.emptyMap(), "2026-09-10", null);
		SwingUtilities.invokeAndWait(() -> session.start("Missing", "Missing", AccountType.REGULAR));
		if (clogFirst)
		{
			clog.complete(partial);
			SwingUtilities.invokeAndWait(() -> assertEquals(partial.getPlayerName(), session.getClogResult().getPlayerName()));
		}
		if (error) hiscore.completeExceptionally(new IllegalStateException("test failure"));
		else hiscore.complete(null);
		SwingUtilities.invokeAndWait(() -> assertDormant(session));
		clog.complete(partial);
		ca.complete(null);
		SwingUtilities.invokeAndWait(() -> assertDormant(session));
		assertEquals(1, failures.get());
		assertEquals(clogFirst ? 1 : 0, clogCallbacks.get());
		assertEquals(0, caCallbacks.get());
	}

	private static void assertDormant(LookupSession session)
	{
		assertFalse(TestViews.inFlight(session));
		assertNull(session.getCurrentLookupRsn());
		assertNull(session.getHiscoreResult());
		assertNull(session.getClogResult());
		assertNull(session.getClogLastChanged());
		assertNull(session.getCaResult());
	}

	@Test
	public void theShownLogsDateIsTheLogsOwn()
	{
		LookupSession session = new LookupSession(org.mockito.Mockito.mock(HiscoreService.class),
			org.mockito.Mockito.mock(ClogService.class), org.mockito.Mockito.mock(RuneProfileService.class), null,
			new KillClogConfig()
			{
			}, org.mockito.Mockito.mock(LookupSession.Listener.class), new ClogIndex());
		ClogResult log = new ClogResult("Friend", java.util.Collections.emptyMap(), java.util.Collections.emptyMap(),
			java.util.Collections.emptyMap(), "2026-10-20T12:00:00Z", null);
		session.adoptState(null, log, null, "Friend");
		assertEquals("2026-10-20T12:00:00Z", session.getClogLastChanged());
	}
}
