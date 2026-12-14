package com.killclog;

import java.lang.reflect.Proxy;
import java.util.*;
import okhttp3.OkHttpClient;
import org.junit.Test;
import static org.junit.Assert.*;

/**
 * A kill count the game states in chat raises that boss's count on your own profile at once, so the panel never waits
 * on a relog for the hiscores to catch up. Only your own profile moves. On the main game a re-search keeps the game's
 * count until the hiscores pass it; on a Hardcore world the next fetch reads the hiscores as they are, so a new run
 * never meets an older run's count.
 */
public class LiveKillCountTest
{
	private static HiscoreResult row(Map<String, Integer> kills)
	{
		return TestViews.hiscore(AccountType.REGULAR, HiscoreTable.STANDARD, kills, Map.of("Vorkath", 5_000),
			null, null, null, 1500, 50_000_000L, 110, 100_000);
	}

	private static void noop()
	{
	}

	private static String bossOf(String message)
	{
		return HiscoreService.bossFor(ClogUnlockParser.parseKillCount(message).boss);
	}

	@Test
	public void everyHiscoreBossIsFoundByItsOwnNameAndNoTwoShareOne()
	{
		for (String boss : HiscoreService.bossNames())
		{
			assertEquals(boss, boss, HiscoreService.bossFor(boss));
		}
	}

	@Test
	public void theGamesKillCountLinesFindTheirHiscoreRows()
	{
		assertEquals("Vorkath", bossOf("Your Vorkath kill count is: <col=ff0000>501</col>."));
		assertEquals("Yama", bossOf("Your Yama success count is: <col=ff0000>13</col>."));
		assertEquals("Grotesque Guardians", bossOf("Your Grotesque Guardians kill count is: <col=ff0000>180</col>."));
		assertEquals("Chambers of Xeric", bossOf("Your completed <col=ff0000>Chambers of Xeric</col> count is: <col=ff0000>1,234</col>"));
		assertEquals("Theatre of Blood", bossOf("Your completed Theatre of Blood count is: <col=ff0000>73</col>."));
		assertEquals("Tombs of Amascut: Expert Mode",
			bossOf("Your completed Tombs of Amascut: Expert Mode count is: <col=ff0000>2</col>."));
		assertEquals("Nightmare", bossOf("Your Nightmare kill count is: <col=ff0000>1,131</col>"));
		assertEquals("Barrows Chests", bossOf("Your Barrows chest count is: <col=ff0000>12</col>."));
		assertNull("not a hiscore boss", bossOf("Your Moss Giant kill count is: <col=ff0000>3</col>."));
	}

	@Test
	public void aRowTakesAHigherCountAndKeepsEverythingElse()
	{
		HiscoreResult before = row(Map.of("Vorkath", 500, "Zulrah", 900));
		HiscoreResult after = before.withKill("Vorkath", 501);
		assertEquals(501, after.getKc("Vorkath"));
		assertEquals(900, after.getKc("Zulrah"));
		assertEquals(5_000, after.getRank("Vorkath"));
		assertEquals(500, before.getKc("Vorkath"));
		assertSame("never lower", before, before.withKill("Vorkath", 499));
		assertSame("nothing new", before, before.withKill("Vorkath", 500));
		assertEquals("a boss the hiscores have unranked", 3, before.withKill("Sarachnis", 3).getKc("Sarachnis"));
	}

	@Test
	public void theCachedRowFollowsTheGameAndARefetchNeverTakesItBack()
	{
		HiscoreService service = new HiscoreService(new OkHttpClient(), null);
		boolean[] hardcoreWorld = {false};
		service.setOnHardcoreWorld(() -> hardcoreWorld[0]);
		assertNull("nothing cached yet", service.liveKill("Tester", "Vorkath", 501));
		service.cacheResult("Tester", row(Map.of("Vorkath", 500)), false, 1_000L);
		assertEquals(502, service.liveKill("Tester", "Vorkath", 502).getKc("Vorkath"));
		assertEquals(502, service.getCached("tester").getKc("Vorkath"));
		assertNull("an older count changes nothing", service.liveKill("Tester", "Vorkath", 501));

		HiscoreResult refetched = service.cacheResult("Tester", row(Map.of("Vorkath", 500)), false, 2_000L);
		assertEquals("the hiscores still behind", 502, refetched.getKc("Vorkath"));
		assertEquals(502, service.getCached("Tester").getKc("Vorkath"));
		assertEquals("the hiscores caught up and past", 510,
			service.cacheResult("Tester", row(Map.of("Vorkath", 510)), false, 3_000L).getKc("Vorkath"));

		assertEquals("a Hardcore world's row is its own", 500,
			service.cacheResult("Tester", row(Map.of("Vorkath", 500)), true, 4_000L).getKc("Vorkath"));
		assertNull("a main world's kill leaves a Hardcore world's row", service.liveKill("Tester", "Vorkath", 600));
		hardcoreWorld[0] = true;
		assertEquals(500, service.getCached("Tester").getKc("Vorkath"));
		hardcoreWorld[0] = false;
		assertEquals("another player's row is theirs", 500,
			service.cacheResult("Someone", row(Map.of("Vorkath", 500)), false, 5_000L).getKc("Vorkath"));
	}

	@Test
	public void aRaisedRowKeepsWhatTheLookupKnewOfTheAccount()
	{
		HiscoreResult own = row(Map.of("Vorkath", 500));
		own.setIronmanNow(true);
		own.setDiedAsHardcore(true);
		HiscoreResult atDeath = TestViews.hiscore(AccountType.HARDCORE_IRONMAN, HiscoreTable.STANDARD,
			Map.of("Vorkath", 400), null, null, null, null, 1400, 40_000_000L, 100, 200_000);
		HiscoreResult frozen = own.withRow(atDeath).withKill("Vorkath", 401);
		assertTrue(frozen.isFrozen());
		assertEquals(Boolean.TRUE, frozen.getIronmanNow());
		assertEquals(Boolean.TRUE, frozen.getDiedAsHardcore());
		assertFalse("a board without ranks stays one", own.withRanks(null).withKill("Vorkath", 501).isRankDataAvailable());
	}

	@Test
	public void aHopKeepsTheMainGamesCountsAndAHardcoreWorldsRowIsReadAfreshEachFetch()
	{
		HiscoreService service = new HiscoreService(new OkHttpClient(), null);
		boolean[] hardcoreWorld = {false};
		service.setOnHardcoreWorld(() -> hardcoreWorld[0]);
		service.cacheResult("Tester", row(Map.of("Vorkath", 500)), false, 1_000L);
		service.liveKill("Tester", "Vorkath", 502);
		service.markDirty("Tester", 2_000L);
		assertEquals("a hop before Jagex republishes", 502,
			service.cacheResult("Tester", row(Map.of("Vorkath", 500)), false, 3_000L).getKc("Vorkath"));

		hardcoreWorld[0] = true;
		service.cacheResult("Tester", row(Map.of("Obor", 10)), true, 4_000L);
		assertEquals("the kill shows on the row", 12, service.liveKill("Tester", "Obor", 12).getKc("Obor"));
		assertEquals(12, service.getCached("Tester").getKc("Obor"));
		HiscoreResult newRun = TestViews.hiscore(AccountType.REGULAR, HiscoreTable.HARDCORE_MAIN, Map.of(), null,
			null, null, null, 40, 1_154L, 3, -1);
		assertEquals("a new run's row is its own", -1, service.cacheResult("Tester", newRun, true, 5_000L).getKc("Obor"));
		assertEquals("its own kills count from there", 1, service.liveKill("Tester", "Obor", 1).getKc("Obor"));
		assertEquals("and the next run's too", -1, service.cacheResult("Tester", newRun, true, 6_000L).getKc("Obor"));
		hardcoreWorld[0] = false;
		HiscoreResult main = service.cacheResult("Tester", row(Map.of("Vorkath", 500)), false, 7_000L);
		assertEquals("the main game's counts stay", 502, main.getKc("Vorkath"));
		assertEquals("and never take a Hardcore world's", -1, main.getKc("Obor"));
	}

	@Test
	public void aBoardsNoticeAndItsRowFollowOnlyTheRowTheSelectorShows() throws Exception
	{
		HiscoreResult own = row(Map.of("Vorkath", 500));
		HiscoreResult raised = own.withKill("Vorkath", 501);
		RankSelector[] selector = new RankSelector[1];
		String[] notice = new String[1];
		javax.swing.SwingUtilities.invokeAndWait(() ->
		{
			selector[0] = new RankSelector((name, table) -> java.util.concurrent.CompletableFuture.completedFuture(null),
				(name, table) -> true, LiveKillCountTest::noop);
			selector[0].update(true, "Tester", own);
			selector[0].raised(row(Map.of()), raised);
			selector[0].select(RankLeaderboard.NORMAL);
			notice[0] = String.valueOf(selector[0].view(own).getRank("Vorkath"));
			selector[0].select(RankLeaderboard.HARDCORE_MAIN);
			selector[0].raised(own, raised);
			notice[0] += " " + selector[0].blankNotice(selector[0].view(raised));
		});
		assertEquals("another row never moves the selector; a board's notice stays through a kill",
			"5000 Not on this leaderboard", notice[0]);
	}

	@Test
	public void aBoardStillLoadingAtTheKillSaysSoOnTheRaisedRow() throws Exception
	{
		HiscoreResult own = row(Map.of("Vorkath", 500));
		java.util.concurrent.CompletableFuture<HiscoreResult> pending = new java.util.concurrent.CompletableFuture<>();
		RankSelector[] selector = new RankSelector[1];
		HiscoreResult raised = own.withKill("Vorkath", 501);
		javax.swing.SwingUtilities.invokeAndWait(() ->
		{
			selector[0] = new RankSelector((name, table) -> pending, (name, table) -> true, LiveKillCountTest::noop);
			selector[0].update(true, "Tester", own);
			selector[0].select(RankLeaderboard.HARDCORE_MAIN);
			selector[0].raised(own, raised);
		});
		pending.complete(null);
		javax.swing.SwingUtilities.invokeAndWait(LiveKillCountTest::noop);
		assertEquals("Not on this leaderboard", selector[0].blankNotice(selector[0].view(raised)));
	}

	@Test
	public void theLeaderboardSelectorKeepsItsBoardThroughAKill() throws Exception
	{
		HiscoreResult own = row(Map.of("Vorkath", 500));
		HiscoreResult normal = TestViews.hiscore(AccountType.REGULAR, HiscoreTable.STANDARD, Map.of("Vorkath", 400),
			Map.of("Vorkath", 9_000), null, null, null, 1500, 50_000_000L, 110, 300_000);
		RankSelector[] selector = new RankSelector[1];
		javax.swing.SwingUtilities.invokeAndWait(() ->
		{
			selector[0] = new RankSelector((name, table) -> java.util.concurrent.CompletableFuture.completedFuture(normal),
				(name, table) -> false, LiveKillCountTest::noop);
			selector[0].update(true, "Tester", own);
		});
		HiscoreResult raised = own.withKill("Vorkath", 501);
		javax.swing.SwingUtilities.invokeAndWait(() -> selector[0].raised(own, raised));
		assertEquals(501, selector[0].view(raised).getKc("Vorkath"));
		assertEquals("its own board's ranks stay", 5_000, selector[0].view(raised).getRank("Vorkath"));
		HiscoreResult[] other = new HiscoreResult[1];
		javax.swing.SwingUtilities.invokeAndWait(() ->
		{
			selector[0].select(RankLeaderboard.values()[RankLeaderboard.values().length - 1]);
			other[0] = selector[0].view(raised);
		});
		HiscoreResult raisedAgain = raised.withKill("Vorkath", 502);
		javax.swing.SwingUtilities.invokeAndWait(() -> selector[0].raised(raised, raisedAgain));
		assertSame("another board's view stays that board's", other[0], selector[0].view(raisedAgain));
		assertEquals(9_000, selector[0].view(raisedAgain).getRank("Vorkath"));
	}

	@Test
	public void aBoardStillLoadingAtTheKillLandsOnTheRaisedRow() throws Exception
	{
		HiscoreResult own = row(Map.of("Vorkath", 500));
		java.util.concurrent.CompletableFuture<HiscoreResult> pending = new java.util.concurrent.CompletableFuture<>();
		RankSelector[] selector = new RankSelector[1];
		HiscoreResult raised = own.withKill("Vorkath", 501);
		javax.swing.SwingUtilities.invokeAndWait(() ->
		{
			selector[0] = new RankSelector((name, table) -> pending, (name, table) -> false, LiveKillCountTest::noop);
			selector[0].update(true, "Tester", own);
			selector[0].select(RankLeaderboard.HARDCORE_MAIN);
			selector[0].raised(own, raised);
		});
		pending.complete(TestViews.hiscore(AccountType.REGULAR, HiscoreTable.STANDARD, Map.of("Vorkath", 400),
			Map.of("Vorkath", 9_000), null, null, null, 1500, 50_000_000L, 110, 300_000));
		javax.swing.SwingUtilities.invokeAndWait(LiveKillCountTest::noop);
		assertEquals(9_000, selector[0].view(raised).getRank("Vorkath"));
	}

	@Test
	public void aLookupComesBackWithTheGamesCount() throws Exception
	{
		HiscoreService service = new HiscoreService(new OkHttpClient.Builder().addInterceptor(chain ->
			HiscoreFailureTest.response(chain, chain.request().url().encodedPath().startsWith("/m=hiscore_oldschool/")
				? 200 : 404, HiscoreFailureTest.body(50_000_000L))).build(), new com.google.gson.Gson());
		service.setOnHardcoreWorld(() -> false);
		service.liveKill("Tester", "Vorkath", 501);
		assertEquals(501, service.lookup("Tester", AccountType.REGULAR).get().getKc("Vorkath"));
	}

	@Test
	public void onlyYourOwnShownMainProfileMoves()
	{
		LookupSession session = new LookupSession(new HiscoreService(null, null), new ClogService(null, null, null),
			new RuneProfileService(null, null, null), org.mockito.Mockito.mock(KillclogService.class),
			new KillClogConfig()
			{
			}, (LookupSession.Listener) Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class<?>[]{LookupSession.Listener.class}, (proxy, method, args) -> null), new ClogIndex());
		assertFalse("nothing shown", session.liveKill("Tester", "Tester", "Vorkath", 501));
		session.adoptState(row(Map.of("Vorkath", 500)), null, null, "Tester");
		assertFalse("someone else's client", session.liveKill("Tester", "Other", "Vorkath", 501));
		assertTrue(session.liveKill("Tester", "tester", "Vorkath", 501));
		assertEquals(501, session.getHiscoreResult().getKc("Vorkath"));
		assertFalse("never lower", session.liveKill("Tester", "Tester", "Vorkath", 400));

		session.adoptState(row(Map.of("Vorkath", 500)), null, null, "Someone");
		assertFalse("looking at another player", session.liveKill("Tester", "Tester", "Vorkath", 600));
		assertEquals(500, session.getHiscoreResult().getKc("Vorkath"));

		session.adoptState(row(Map.of("Vorkath", 500)), null, null, "Tester");
		session.readLeague("Raging Echoes", null);
		assertFalse("a League's board", session.liveKill("Tester", "Tester", "Vorkath", 600));
	}
}
