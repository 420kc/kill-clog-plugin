package com.killclog;

import java.awt.image.BufferedImage;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.SkillIconManager;
import net.runelite.client.game.SpriteManager;
import net.runelite.client.ui.components.IconTextField;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentMatchers;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The real panel following the world's game; no network or game client is started. */
public class LeagueViewPanelTest
{
	private boolean selectorOn = true;
	private final KillClogConfig config = new KillClogConfig()
	{
		@Override
		public boolean showLeaderboardSelector()
		{
			return selectorOn;
		}
	};
	private final HiscoreService hiscores = mock(HiscoreService.class);
	private final ClogService clogs = mock(ClogService.class);
	private final RuneProfileService runeProfile = mock(RuneProfileService.class);
	private final KillclogService killclog = mock(KillclogService.class);
	private KillClogPanel panel;
	private LookupSession session;

	@Before
	public void createPanel() throws Exception
	{
		when(clogs.warmCatalog()).thenReturn(new CompletableFuture<>());
		// The main store serves the logged-in player, as on a main-game world.
		when(clogs.keepsOwnLog(any())).thenReturn(true);
		// Every remote read stays pending: the tests watch which ones start.
		when(hiscores.lookup(any(), any())).thenReturn(new CompletableFuture<>());
		when(hiscores.lookupTable(any(), any())).thenReturn(new CompletableFuture<>());
		when(hiscores.lookupLeague(any())).thenReturn(new CompletableFuture<>());
		when(clogs.lookup(any())).thenReturn(new CompletableFuture<>());
		when(runeProfile.lookup(any())).thenReturn(new CompletableFuture<>());
		when(runeProfile.lookupClog(any())).thenReturn(new CompletableFuture<>());
		when(killclog.lookupClog(any())).thenReturn(new CompletableFuture<>());
		when(killclog.lookupClog(any(), any())).thenReturn(new CompletableFuture<>());
		SpriteManager sprites = mock(SpriteManager.class);
		doAnswer(invocation ->
		{
			Consumer<BufferedImage> callback = invocation.getArgument(2);
			callback.accept(new BufferedImage(25, 25, BufferedImage.TYPE_INT_ARGB));
			return null;
		}).when(sprites).getSpriteAsync(anyInt(), anyInt(), ArgumentMatchers.<Consumer<BufferedImage>>any());
		GimBadgeLoader.setGimBadges(sprite(0xFF00FF00), sprite(0xFFFF0000), sprite(0xFF0000FF));
		SwingUtilities.invokeAndWait(() ->
		{
			panel = new KillClogPanel(hiscores, clogs, runeProfile, killclog, config, mock(ConfigManager.class), sprites,
				mock(ItemManager.class), mock(ClientThread.class), new SkillIconManager(), mock(PlayerPortraits.class));
			session = field(panel, "lookupSession", LookupSession.class);
		});
	}

	@After
	public void stopPanel() throws Exception
	{
		GimBadgeLoader.setGimBadges(null, null, null);
		if (panel != null)
		{
			SwingUtilities.invokeAndWait(panel::shutdown);
		}
	}

	@Test
	public void aLookupNoProviderNamedStillCountsAsTheShownPlayer() throws Exception
	{
		// The hiscores answer; every log source and the name lookup find nothing, so no provider names the player.
		HiscoreResult row = TestViews.hiscore(AccountType.REGULAR, new java.util.HashMap<>(), new java.util.HashMap<>(),
			new java.util.HashMap<>(), new java.util.HashMap<>(), new java.util.HashMap<>(), 100, 1000L, 30, 1);
		when(hiscores.lookup(eq("Friend"), any())).thenReturn(CompletableFuture.completedFuture(row));
		when(clogs.lookup(any())).thenReturn(CompletableFuture.completedFuture(null));
		when(runeProfile.lookupClog(any())).thenReturn(CompletableFuture.completedFuture(null));
		when(killclog.lookupClog(any())).thenReturn(CompletableFuture.completedFuture(null));
		when(killclog.lookupClog(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
		when(clogs.lookupRsn(any())).thenReturn(CompletableFuture.completedFuture(null));
		SwingUtilities.invokeAndWait(() ->
		{
			field(panel, "searchBar", IconTextField.class).setText("Friend");
			panel.doLookup();
		});
		verify(clogs, org.mockito.Mockito.timeout(3000)).lookupRsn("Friend");
		SwingUtilities.invokeAndWait(() ->
		{
			assertSame(row, session.getHiscoreResult());
			assertNull("no provider named the player", field(panel, "rsn", String.class));
			assertEquals("Friend", panel.getDisplayedRsn());
			// Their Collection Log card names them as every other card does, by the name looked up.
			assertEquals("Friend hasn't synced a Collection Log",
				field(panel.clogInfoLabel().createToolTip(), "notice", String.class));
			// While TempleOSRS has not answered for them, the log is not missing, only not here yet.
			when(clogs.templeUnanswered("Friend")).thenReturn(true);
			assertEquals("Friend's Collection Log hasn't loaded",
				field(panel.clogInfoLabel().createToolTip(), "notice", String.class));
			when(clogs.templeUnanswered("Friend")).thenReturn(false);
			// Were that name your own, the same card would offer setup, by the name looked up.
			panel.setLoggedInPlayer("Friend", AccountType.REGULAR);
			assertTrue(field(panel.clogInfoLabel().createToolTip(), "firstTimeSetup", Boolean.class));
		});
	}

	@Test
	public void aWorldChangeReadsTheShownPlayerAgainInTheNewGame() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			field(panel, "searchBar", IconTextField.class).setText("Friend");
			panel.doLookup();
			// Still loading when the world changes, and mid-way into a comparison entry.
			setField(field(panel, "searchRowController", SearchRowController.class), "compareEntryMode", true);
			panel.followWorld("demonic-pacts", null, "demonic-pacts");
		});
		verify(hiscores).lookup("Friend", null);
		verify(hiscores).lookupLeague("Friend");
		verify(killclog).lookupClog("Friend", "demonic-pacts");
		assertEquals("demonic-pacts", session.league());
		LookupFanout comparison = field(field(panel, "comparison", ComparisonController.class), "fanout", LookupFanout.class);
		assertEquals("the comparison reads the same game", "demonic-pacts", comparison.getLeague());
		assertFalse("a comparison entry ends",
			field(field(panel, "searchRowController", SearchRowController.class), "compareEntryMode", Boolean.class));
	}

	@Test
	public void aWorldChangeEndsAComparison() throws Exception
	{
		ComparisonController comparison = field(panel, "comparison", ComparisonController.class);
		SwingUtilities.invokeAndWait(() ->
		{
			field(panel, "searchBar", IconTextField.class).setText("Friend");
			panel.doLookup();
			setField(comparison, "comparisonMode", true);
			panel.followWorld("demonic-pacts", null, "demonic-pacts");
			assertFalse("the other side would still be the last game's", comparison.isComparisonMode());
		});
		verify(hiscores).lookupLeague("Friend");
	}

	@Test
	public void theLeaguesSwitchShowsWhileALeagueRunsAndFlipsUntilTheWorldChanges() throws Exception
	{
		javax.swing.JLabel toggle = field(panel, "leagueSwitch", javax.swing.JLabel.class);
		javax.swing.ImageIcon lit = field(panel, "leagueBadge", javax.swing.ImageIcon.class);
		java.awt.event.MouseEvent press = new java.awt.event.MouseEvent(toggle, java.awt.event.MouseEvent.MOUSE_PRESSED, 0, 0, 5, 5, 1, false);
		SwingUtilities.invokeAndWait(() ->
		{
			panel.followWorld(null, null, null);
			assertFalse("no League running, no switch", toggle.isVisible());

			field(panel, "searchBar", IconTextField.class).setText("Friend");
			panel.doLookup();
			panel.followWorld(null, null, "demonic-pacts");
			assertTrue(toggle.isVisible());
			assertNull("a main world reads the main game", session.league());
			assertFalse(lit == toggle.getIcon());
			assertEquals("Main game stats", toggle.getToolTipText());

			for (java.awt.event.MouseListener listener : toggle.getMouseListeners())
			{
				listener.mousePressed(press);
			}
			assertEquals("demonic-pacts", session.league());
			LookupFanout comparison = field(field(panel, "comparison", ComparisonController.class), "fanout", LookupFanout.class);
			assertEquals("the comparison follows a flip too", "demonic-pacts", comparison.getLeague());
			assertTrue(lit == toggle.getIcon());
			assertEquals("League stats", toggle.getToolTipText());

			LocalClogCache own = mock(LocalClogCache.class);
			panel.followWorld("demonic-pacts", own, "demonic-pacts");
			assertEquals("a League world reads its League", "demonic-pacts", session.league());
			for (java.awt.event.MouseListener listener : toggle.getMouseListeners())
			{
				listener.mousePressed(press);
			}
			assertNull("flipped back to the main game", session.league());
			panel.followWorld("demonic-pacts", own, "demonic-pacts");
			assertEquals("a world change ends the flip", "demonic-pacts", session.league());
		});
		// Read again on each switch into the League, and on the flip back to main.
		verify(hiscores, org.mockito.Mockito.times(2)).lookupLeague("Friend");
		verify(hiscores, org.mockito.Mockito.times(2)).lookup("Friend", null);
	}

	@Test
	public void withNoLeagueRunningTheSearchRowKeepsItsLayout() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			javax.swing.JPanel row = field(panel, "searchRow", javax.swing.JPanel.class);
			IconTextField searchBar = field(panel, "searchBar", IconTextField.class);
			row.setSize(200, 30);
			panel.followWorld(null, null, null);
			row.doLayout();
			assertEquals("the search bar keeps the whole row", 200, searchBar.getWidth());
			panel.followWorld(null, null, "demonic-pacts");
			row.doLayout();
			assertEquals(178, searchBar.getWidth());
		});
	}

	@Test
	public void yourMainLogLookedUpFromALeagueLoginReadsEverySiteAndOffersNoSetup() throws Exception
	{
		// Logged straight onto a League world: the main store serves no one until a hop reaches the main game.
		when(clogs.keepsOwnLog(any())).thenReturn(false);
		when(clogs.lookupRsn(any())).thenReturn(new CompletableFuture<>());
		javax.swing.JComponent notice = field(panel, "clogNotice", javax.swing.JComponent.class);
		javax.swing.JLabel toggle = field(panel, "leagueSwitch", javax.swing.JLabel.class);
		java.awt.event.MouseEvent press = new java.awt.event.MouseEvent(toggle, java.awt.event.MouseEvent.MOUSE_PRESSED, 0, 0, 5, 5, 1, false);
		SwingUtilities.invokeAndWait(() ->
		{
			panel.setLoggedInPlayer("Me", AccountType.REGULAR);
			panel.followWorld("demonic-pacts", mock(LocalClogCache.class), "demonic-pacts");
			// Main game stats, then your own name.
			for (java.awt.event.MouseListener listener : toggle.getMouseListeners())
			{
				listener.mousePressed(press);
			}
			field(panel, "searchBar", IconTextField.class).setText("Me");
			panel.doLookup();
		});
		SwingUtilities.invokeAndWait(() ->
		{
		});
		assertNull(session.league());
		verify(runeProfile).lookupClog("Me");
		verify(killclog).lookupClog("Me");
		SwingUtilities.invokeAndWait(() ->
		{
			panel.onClogResult("Me", null, true, session.getLookupVersion());
			assertFalse("your main log isn't kept here yet, so there is nothing to set up", notice.isVisible());
			assertFalse(session.offersSetup("Me", "Me"));
		});
	}

	@Test
	public void setupShowsOnlyForALogThisClientKeeps() throws Exception
	{
		when(clogs.lookupRsn(any())).thenReturn(new CompletableFuture<>());
		javax.swing.JComponent notice = field(panel, "clogNotice", javax.swing.JComponent.class);
		javax.swing.JLabel toggle = field(panel, "leagueSwitch", javax.swing.JLabel.class);
		java.awt.event.MouseEvent press = new java.awt.event.MouseEvent(toggle, java.awt.event.MouseEvent.MOUSE_PRESSED, 0, 0, 5, 5, 1, false);
		SwingUtilities.invokeAndWait(() ->
		{
			panel.setLoggedInPlayer("Me", AccountType.REGULAR);
			panel.followWorld(null, null, "demonic-pacts");
			panel.onClogResult("Me", null, true, session.getLookupVersion());
			assertTrue("your main log is set up here", notice.isVisible());

			for (java.awt.event.MouseListener listener : toggle.getMouseListeners())
			{
				listener.mousePressed(press);
			}
			panel.onClogResult("Me", null, true, session.getLookupVersion());
			assertFalse("a League read from a main world has nothing to set up here", notice.isVisible());

			panel.followWorld("demonic-pacts", mock(LocalClogCache.class), "demonic-pacts");
			panel.onClogResult("Me", null, true, session.getLookupVersion());
			assertTrue("on the League's own world, its log is set up here", notice.isVisible());
		});
	}

	@Test
	public void yourTooltipsInALeagueFromAnotherWorldShowItsEmptyLog() throws Exception
	{
		ClogIndex index = new ClogIndex();
		TestViews.publish(index, Map.of("zulrah", java.util.List.of(1, 2, 3)), Map.of());
		Cells cells = field(panel, "cells", Cells.class);
		Map<?, ?> tooltips = field(cells, "tooltipDataMap", Map.class);
		java.util.Map<String, Integer> kills = new java.util.HashMap<>();
		kills.put("Zulrah", 57);
		HiscoreResult row = TestViews.hiscore(AccountType.REGULAR, kills, new java.util.HashMap<>(), new java.util.HashMap<>(),
			new java.util.HashMap<>(), new java.util.HashMap<>(), 100, 1000L, 30, 1);
		SwingUtilities.invokeAndWait(() ->
		{
			panel.setClogIndex(index);
			panel.setLoggedInPlayer("Me", AccountType.REGULAR);
			session.adoptState(row, null, null, "Me");
			cells.rebuildPrimaryTooltips();
			assertTrue("your main log is waiting for setup", tooltips.isEmpty());
			session.readLeague("demonic-pacts", null);
			cells.rebuildPrimaryTooltips();
			assertFalse("a League read from another world shows its empty log, like anyone's", tooltips.isEmpty());
		});
	}

	@Test
	public void oneGridRebuildAsksForYourPbsOnce() throws Exception
	{
		// RuneLite lists every saved profile each time your PBs are asked for, so the grid asks once for all bosses.
		ClogIndex index = new ClogIndex();
		TestViews.publish(index, Map.of("zulrah", java.util.List.of(1, 2, 3), "vorkath", java.util.List.of(4)), Map.of());
		Cells cells = field(panel, "cells", Cells.class);
		Map<?, ?> bossCells = field(cells, "bossLabels", Map.class);
		java.util.concurrent.atomic.AtomicInteger asks = new java.util.concurrent.atomic.AtomicInteger();
		java.util.List<String> read = new java.util.ArrayList<>();
		SwingUtilities.invokeAndWait(() ->
		{
			panel.setClogIndex(index);
			panel.setSelfPbs(league ->
			{
				asks.incrementAndGet();
				return boss ->
				{
					read.add(boss);
					return league + " " + boss;
				};
			});
			panel.setLoggedInPlayer("Me", AccountType.REGULAR);
			session.adoptState(null, null, null, "Me");
			session.readLeague("demonic-pacts", null);
			cells.rebuildPrimaryTooltips();
			assertEquals(1, asks.get());
			assertTrue("every boss cell read its PB from the one reader", read.size() >= bossCells.size());
			assertTrue(read.contains("Zulrah"));
		});
	}

	@Test
	public void afterLogoutYourNameIsAnyonesButTheSearchIconStillKnowsIt() throws Exception
	{
		// Logged out, a lookup of your name reads every site like anyone's, so it can show your character and clan;
		// the search icon's double-click still looks you up.
		Method summary = SummaryCards.class.getDeclaredMethod("clogCard",
			javax.swing.JComponent.class, HiscoreResult.class, ClogResult.class, String.class, String.class);
		summary.setAccessible(true);
		HiscoreResult row = TestViews.hiscore(AccountType.REGULAR, new java.util.HashMap<>(), new java.util.HashMap<>(),
			new java.util.HashMap<>(), new java.util.HashMap<>(), new java.util.HashMap<>(), 100, 1000L, 30, 1);
		javax.swing.JLabel owner = new javax.swing.JLabel();
		new javax.swing.JPanel().add(owner);
		SwingUtilities.invokeAndWait(() ->
		{
			try
			{
				panel.setLoggedInPlayer("Me", AccountType.REGULAR);
				panel.setLoggedInPlayer(null, null);
				assertFalse("your log offers setup only while you're logged in",
					field(summary.invoke(field(panel, "summaryCards", SummaryCards.class), owner, row, null, "Me", null), "firstTimeSetup", Boolean.class));
				assertEquals(null, field(panel, "localRsn", String.class));
				assertEquals("Me", field(panel, "lastLocalRsn", String.class));
			}
			catch (ReflectiveOperationException e)
			{
				throw new AssertionError(e);
			}
		});
	}

	@Test
	public void yourHoverCardsOfferSetupOnlyForALogThisClientKeeps() throws Exception
	{
		Method summary = SummaryCards.class.getDeclaredMethod("clogCard",
			javax.swing.JComponent.class, HiscoreResult.class, ClogResult.class, String.class, String.class);
		summary.setAccessible(true);
		Cells cell = field(panel, "cells", Cells.class);
		HiscoreResult row = TestViews.hiscore(AccountType.REGULAR, new java.util.HashMap<>(), new java.util.HashMap<>(),
			new java.util.HashMap<>(), new java.util.HashMap<>(), new java.util.HashMap<>(), 100, 1000L, 30, 1);
		javax.swing.JLabel owner = new javax.swing.JLabel();
		new javax.swing.JPanel().add(owner);
		SwingUtilities.invokeAndWait(() ->
		{
			try
			{
				panel.setLoggedInPlayer("Me", AccountType.REGULAR);
				assertTrue("your main log offers setup",
					field(summary.invoke(field(panel, "summaryCards", SummaryCards.class), owner, row, null, "Me", null), "firstTimeSetup", Boolean.class));
				String mainNotice = field(cell.cellCard(owner, null, "Zulrah", row, "Me", null), "notice", String.class);
				// The panel writes Setup on the cell as soon as your own log comes back empty, before the hiscores answer,
				// so the card behind that cell offers setup then too.
				assertTrue("already while the hiscores are on their way",
					field(summary.invoke(field(panel, "summaryCards", SummaryCards.class), owner, null, null, "Me", null), "firstTimeSetup", Boolean.class));
				session.readLeague("demonic-pacts", null);
				assertFalse("a League read from another world never does",
					field(summary.invoke(field(panel, "summaryCards", SummaryCards.class), owner, row, null, "Me", null), "firstTimeSetup", Boolean.class));
				String leagueNotice = field(cell.cellCard(owner, null, "Zulrah", row, "Me", null), "notice", String.class);
				assertTrue(mainNotice, mainNotice.contains("setup"));
				assertFalse(leagueNotice, leagueNotice.contains("setup"));
			}
			catch (ReflectiveOperationException e)
			{
				throw new AssertionError(e);
			}
		});
	}

	@Test
	public void yourNameTypedAnotherWayStillOffersSetup() throws Exception
	{
		Method summary = SummaryCards.class.getDeclaredMethod("clogCard",
			javax.swing.JComponent.class, HiscoreResult.class, ClogResult.class, String.class, String.class);
		summary.setAccessible(true);
		Cells cell = field(panel, "cells", Cells.class);
		HiscoreResult row = TestViews.hiscore(AccountType.REGULAR, new java.util.HashMap<>(), new java.util.HashMap<>(),
			new java.util.HashMap<>(), new java.util.HashMap<>(), new java.util.HashMap<>(), 100, 1000L, 30, 1);
		javax.swing.JLabel owner = new javax.swing.JLabel();
		new javax.swing.JPanel().add(owner);
		SwingUtilities.invokeAndWait(() ->
		{
			try
			{
				// The game spells the name with a non-breaking space; the lookup box with an underscore.
				panel.setLoggedInPlayer("My\u00A0Name", AccountType.REGULAR);
				assertTrue(field(summary.invoke(field(panel, "summaryCards", SummaryCards.class), owner, row, null, "my_name", null), "firstTimeSetup", Boolean.class));
				String notice = field(cell.cellCard(owner, null, "Zulrah", row, "My-Name", null), "notice", String.class);
				assertTrue(notice, notice.contains("setup"));
			}
			catch (ReflectiveOperationException e)
			{
				throw new AssertionError(e);
			}
		});
	}

	@Test
	public void yourCombatAchievementsReadAfterYourLookupBeganReachIt() throws Exception
	{
		// A login looks you up at once; the game's tiers are read only once the world has settled, some ticks on.
		CombatAchievementResult game = CombatAchievementResult.fromGame(
			java.util.Map.of(CombatAchievementTier.EASY, 5), java.util.Map.of(CombatAchievementTier.EASY, 33), null);
		when(runeProfile.lookup("My Name")).thenReturn(CompletableFuture.completedFuture(null));
		SwingUtilities.invokeAndWait(() ->
		{
			panel.setLoggedInPlayer("My Name", AccountType.REGULAR);
			panel.setPlayerName("My Name");
			panel.doLookup();
		});
		SwingUtilities.invokeAndWait(() ->
		{
		});
		assertNull("nothing read from the game yet", session.getCaResult());

		when(runeProfile.own("My Name")).thenReturn(game);
		SwingUtilities.invokeAndWait(() -> panel.onOwnCaRead("My Name"));
		SwingUtilities.invokeAndWait(() ->
		{
		});
		assertSame("the Combat Summary reads the lookup's", game, session.getCaResult());
		// The reading is this client's own: RuneProfile was asked once, by the lookup, and not again for this.
		verify(runeProfile).lookup("My Name");

		// Looking at someone else, your own reading is not theirs.
		when(runeProfile.lookup("Friend")).thenReturn(new CompletableFuture<>());
		SwingUtilities.invokeAndWait(() ->
		{
			panel.setPlayerName("Friend");
			panel.doLookup();
			panel.onOwnCaRead("My Name");
		});
		SwingUtilities.invokeAndWait(() ->
		{
		});
		assertNull(session.getCaResult());
	}

	@Test
	public void aFirstCaptureUnderAnotherSpellingOfYourNameStillShowsYou() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			panel.setLoggedInPlayer("My\u00A0Name", AccountType.REGULAR);
			panel.onWalkComplete("My Name");
		});
		verify(hiscores).lookup(eq("My Name"), any());
	}

	@Test
	public void aDropWithNothingShownLeavesTheSearchAndTheSitesAlone() throws Exception
	{
		// After a search that found no one, nothing shows: a drop's redraw never starts a lookup of you, as a log
		// read's first setup does.
		SwingUtilities.invokeAndWait(() ->
		{
			panel.setLoggedInPlayer("My Name", AccountType.REGULAR);
			panel.setPlayerName("Nobod");
			panel.refreshLocalClog("My Name");
		});
		verify(hiscores, org.mockito.Mockito.never()).lookup(eq("My Name"), any());
		verify(clogs, org.mockito.Mockito.never()).lookup(any());
		assertEquals("Nobod", field(panel, "searchBar", net.runelite.client.ui.components.IconTextField.class).getText());
	}

	@Test
	public void everyNameInALeagueViewWearsTheLeaguesBadge() throws Exception
	{
		javax.swing.ImageIcon badge = field(panel, "leagueBadge", javax.swing.ImageIcon.class);
		javax.swing.JLabel name = new javax.swing.JLabel();
		SwingUtilities.invokeAndWait(() ->
		{
			panel.applyBadge(name, null);
			assertNull(name.getIcon());
			panel.followWorld("demonic-pacts", null, "demonic-pacts");
			panel.applyBadge(name, null);
			assertTrue(badge == name.getIcon());
		});
	}

	@Test
	public void aDeadHardcoresBoardHidesTodaysLogAndSaysSo() throws Exception
	{
		PanelStatusRow status = field(panel, "statusRow", PanelStatusRow.class);
		RankSelector ranks = field(panel, "rankSelector", RankSelector.class);
		Method update = KillClogPanel.class.getDeclaredMethod("updateRankPlayers");
		update.setAccessible(true);
		HiscoreResult now = RankSelectorTest.result(AccountType.IRONMAN, HiscoreTable.STANDARD, 10, 10000);
		HiscoreResult atDeath = RankSelectorTest.result(AccountType.REGULAR, HiscoreTable.STANDARD, 50, 5000);
		ClogResult log = new ClogResult("Friend", Map.of(), Map.of(), Map.of(), null, null);
		when(hiscores.lookupRanks(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
		when(hiscores.lookupRanks("Friend", RankLeaderboard.HARDCORE))
			.thenReturn(CompletableFuture.completedFuture(atDeath));
		when(hiscores.notOnBoard("Friend", RankLeaderboard.ULTIMATE)).thenReturn(true);
		JLabel totalLevel = field(panel, "totalLvlCell", JLabel.class);
		SwingUtilities.invokeAndWait(() ->
		{
			session.adoptState(now, log, null, "Friend");
			invoke(update);
			ranks.select(RankLeaderboard.HARDCORE);
		});
		SwingUtilities.invokeAndWait(() ->
		{
			assertEquals(5000, session.getHiscoreResult().getTotalXp());
			assertNull(session.getClogResult());
			assertEquals("Hardcore Collection Log not recorded", TestViews.statusText(status));
			ranks.select(RankLeaderboard.ULTIMATE);
			assertEquals(-1, session.getHiscoreResult().getKc("Zulrah"));
			assertNull(session.getClogResult());
			assertEquals("Not on this leaderboard", TestViews.statusText(status));
			assertEquals("--", totalLevel.getText().trim());
			ranks.select(RankLeaderboard.IRONMAN);
			assertSame(log, session.getClogResult());
			assertEquals(" ", TestViews.statusText(status));
			assertEquals("2277", totalLevel.getText().trim());
		});
	}

	@Test
	public void aComparisonReadsEachPlayersOwnBoard() throws Exception
	{
		PanelStatusRow status = field(panel, "statusRow", PanelStatusRow.class);
		RankSelector ranks = field(panel, "rankSelector", RankSelector.class);
		ComparisonController comparison = field(panel, "comparison", ComparisonController.class);
		Method update = KillClogPanel.class.getDeclaredMethod("updateRankPlayers");
		update.setAccessible(true);
		Constructor<?> compared = Class.forName("com.killclog.ComparisonController$ComparedPlayer").getDeclaredConstructors()[0];
		compared.setAccessible(true);
		HiscoreResult buck = RankSelectorTest.result(AccountType.IRONMAN, HiscoreTable.STANDARD, 10, 10000);
		HiscoreResult exo = RankSelectorTest.result(AccountType.REGULAR, HiscoreTable.STANDARD, 20, 20000);
		when(hiscores.lookupRanks(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
		when(hiscores.lookupRanks("Ye Ol Buck", RankLeaderboard.HARDCORE)).thenReturn(CompletableFuture.completedFuture(
			RankSelectorTest.result(AccountType.REGULAR, HiscoreTable.STANDARD, 50, 5000)));
		when(hiscores.notOnBoard("Exo", RankLeaderboard.IRONMAN)).thenReturn(true);
		SwingUtilities.invokeAndWait(() ->
		{
			session.adoptState(buck, null, null, "Ye Ol Buck");
			invoke(update);
			ranks.select(RankLeaderboard.HARDCORE);
			assertTrue(session.getHiscoreResult().isFrozen());
			setField(comparison, "compared", newInstance(compared, exo));
			setField(comparison, "comparisonMode", true);
			panel.onComparisonEnter("Exo");
			// An Ironman meets a main on their own boards; the selector steps aside.
			assertFalse(ranks.isVisible());
			assertSame(buck, session.getHiscoreResult());
			assertSame(exo, comparison.getCompareHiscoreResult());
			assertEquals(" ", TestViews.statusText(status));
			setField(comparison, "comparisonMode", false);
			panel.onComparisonExit();
			assertTrue(ranks.isVisible());
			assertEquals(RankLeaderboard.IRONMAN, ranks.active());
		});
	}

	@Test
	public void aProvenFrozenBoardMarksTheNameAndItsCardRepeatsIt() throws Exception
	{
		RankSelector ranks = field(panel, "rankSelector", RankSelector.class);
		JLabel name = field(panel, "playerName", JLabel.class);
		HiscoreResult proven = RankSelectorTest.result(AccountType.IRONMAN, HiscoreTable.STANDARD, 10, 10000);
		proven.setIronmanNow(true);
		HiscoreResult unproven = RankSelectorTest.result(AccountType.IRONMAN, HiscoreTable.STANDARD, 10, 10000);
		when(hiscores.lookupRanks(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
		when(hiscores.lookupRanks(any(), eq(RankLeaderboard.HARDCORE))).thenReturn(CompletableFuture.completedFuture(
			RankSelectorTest.result(AccountType.REGULAR, HiscoreTable.STANDARD, 50, 5000)));
		SwingUtilities.invokeAndWait(() ->
		{
			show(proven, "Friend", null);
			assertEquals("Ironman", shownLabel());
			ranks.select(RankLeaderboard.HARDCORE);
			assertEquals("Dead Hardcore", shownLabel());
			assertNotNull(name.getIcon());
			assertBadge("rowIdentity", name);
			assertEquals("Dead Hardcore", cardLabel(name.createToolTip()));
			ranks.select(RankLeaderboard.IRONMAN);
			assertEquals("Ironman", shownLabel());
			assertBadge("rowIdentity", name);
			assertEquals("Ironman", cardLabel(name.createToolTip()));

			// A lookup without its own Ironman answer never marks the frozen board.
			show(unproven, "Friend", null);
			ranks.select(RankLeaderboard.HARDCORE);
			assertTrue(session.getHiscoreResult().isFrozen());
			assertEquals("Ironman", shownLabel());
			assertEquals("Ironman", cardLabel(name.createToolTip()));
		});
	}

	@Test
	public void yourGroupIronmanBadgeSurvivesBoardsAndComparisons() throws Exception
	{
		RankSelector ranks = field(panel, "rankSelector", RankSelector.class);
		ComparisonController comparison = field(panel, "comparison", ComparisonController.class);
		JLabel name = field(panel, "playerName", JLabel.class);
		Constructor<?> compared = Class.forName("com.killclog.ComparisonController$ComparedPlayer").getDeclaredConstructors()[0];
		compared.setAccessible(true);
		// The hiscores read a group ironman as a main; RuneLite knows better.
		HiscoreResult me = RankSelectorTest.result(AccountType.REGULAR, HiscoreTable.STANDARD, 10, 10000);
		me.setIronmanNow(false);
		HiscoreResult exo = RankSelectorTest.result(AccountType.IRONMAN, HiscoreTable.STANDARD, 20, 20000);
		HiscoreResult friend = RankSelectorTest.result(AccountType.REGULAR, HiscoreTable.STANDARD, 30, 30000);
		when(hiscores.lookupRanks(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
		for (boolean selector : new boolean[]{true, false})
		{
			selectorOn = selector;
			SwingUtilities.invokeAndWait(() ->
			{
				show(me, "Me", AccountType.GROUP_IRONMAN);
				assertEquals("Group Ironman", shownLabel());
				ranks.select(RankLeaderboard.NORMAL);
				assertEquals("Group Ironman", shownLabel());
				// Later redraws, like Combat Achievements arriving, keep RuneLite's type too.
				panel.onCaResult("Me", null, true, session.getLookupVersion());
				assertEquals("Group Ironman", shownLabel());

				setField(comparison, "compared", newInstance(compared, exo));
				setField(comparison, "comparisonMode", true);
				panel.onComparisonEnter("Exo");
				assertEquals("Group Ironman", shownLabel());
				javax.swing.JToolTip pair = name.createToolTip();
				assertEquals("Group Ironman", cardLabel(field(pair, "blueTip", javax.swing.JToolTip.class)));
				assertEquals("Ironman", cardLabel(field(pair, "redTip", javax.swing.JToolTip.class)));

				setField(comparison, "comparisonMode", false);
				panel.onComparisonExit();
				assertEquals("Group Ironman", shownLabel());
				assertEquals("Group Ironman", cardLabel(name.createToolTip()));

				// Comparing yourself with yourself: both sides wear RuneLite's type.
				comparison.doCompareLookup("Me", "Me", AccountType.GROUP_IRONMAN);
				assertTrue(comparison.isComparisonMode());
				assertEquals("Group Ironman", shownLabel());
				assertEquals("Group Ironman", rivalLabel());
				assertNotNull(name.getIcon());
				assertBadge("rowIdentity", name);
				assertBadge("rivalIdentity", field(panel, "clogInfoLabel", JLabel.class));
				javax.swing.JToolTip mirror = name.createToolTip();
				assertEquals("Group Ironman", cardLabel(field(mirror, "blueTip", javax.swing.JToolTip.class)));
				assertEquals("Group Ironman", cardLabel(field(mirror, "redTip", javax.swing.JToolTip.class)));
				// Another comparison loading meanwhile can't lend its type to the player still shown.
				comparison.doCompareLookup("Exo", "Exo", AccountType.IRONMAN);
				comparison.updateInfoBar();
				assertEquals("Group Ironman", rivalLabel());
				comparison.exit();
				assertEquals("Group Ironman", shownLabel());

				// The next player looked up never inherits your type.
				show(friend, "Friend", null);
				assertNull(shownLabel());
				assertNull(cardLabel(name.createToolTip()));
			});
		}
	}

	@Test
	public void lateAnswersInAComparisonKeepEachNameAndItsCardInStep() throws Exception
	{
		ComparisonController comparison = field(panel, "comparison", ComparisonController.class);
		JLabel name = field(panel, "playerName", JLabel.class);
		JLabel rival = field(panel, "clogInfoLabel", JLabel.class);
		Constructor<?> compared = Class.forName("com.killclog.ComparisonController$ComparedPlayer").getDeclaredConstructors()[0];
		compared.setAccessible(true);
		// Friend's hiscores carry a Collections Logged total, the count a late empty log would show.
		HiscoreResult friend = TestViews.hiscore(AccountType.REGULAR, HiscoreTable.STANDARD, Map.of(), Map.of(),
			Map.of("Collections Logged", 900), Map.of("Collections Logged", 5), Map.of("attack", 99),
			Map.of("attack", 5), Map.of("attack", 1000L), 2277, 1000, 126, 5);
		HiscoreResult exo = RankSelectorTest.result(AccountType.IRONMAN, HiscoreTable.STANDARD, 20, 20000);
		when(hiscores.lookupRanks(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
		SwingUtilities.invokeAndWait(() ->
		{
			show(friend, "Friend", null);
			setField(comparison, "compared", newInstance(compared, exo));
			setField(comparison, "comparisonMode", true);
			panel.onComparisonEnter("Exo");
			assertEquals("Exo", rival.getText().trim());
			assertEquals("Ironman", rivalLabel());
			assertBadge("rivalIdentity", rival);

			// Friend's log answers late, and empty: the red name keeps its label.
			panel.onClogResult("Friend", null, false, session.getLookupVersion());
			assertEquals("Exo", rival.getText().trim());
			assertBadge("rivalIdentity", rival);

			// A card pinned from the name stays open while its identity holds.
			TooltipController tooltips = field(panel, "tooltipController", TooltipController.class);
			setField(tooltips, "activePinnedComponent", name);
			panel.onCaResult("Friend", null, false, session.getLookupVersion());
			assertSame(name, field(tooltips, "activePinnedComponent", javax.swing.JComponent.class));

			// RuneProfile learns mid-comparison that Friend is a group ironman: the name and card follow,
			// and the card already open, built for the old identity, closes.
			assertNull(shownLabel());
			when(runeProfile.getCachedAccountType("Friend")).thenReturn(AccountType.GROUP_IRONMAN);
			panel.onCaResult("Friend", null, false, session.getLookupVersion());
			assertEquals("Group Ironman", shownLabel());
			assertNotNull(name.getIcon());
			assertBadge("rowIdentity", name);
			assertNull(field(tooltips, "activePinnedComponent", javax.swing.JComponent.class));
			assertEquals("Group Ironman", cardLabel(field(name.createToolTip(), "blueTip", javax.swing.JToolTip.class)));
		});
	}

	@Test
	public void youAsTheRedPlayerWearRuneLitesTypeOnceYourLookupLands() throws Exception
	{
		ComparisonController comparison = field(panel, "comparison", ComparisonController.class);
		JLabel rival = field(panel, "clogInfoLabel", JLabel.class);
		HiscoreResult friend = RankSelectorTest.result(AccountType.IRONMAN, HiscoreTable.STANDARD, 30, 30000);
		HiscoreResult me = RankSelectorTest.result(AccountType.REGULAR, HiscoreTable.STANDARD, 10, 10000);
		when(hiscores.lookupRanks(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
		when(hiscores.lookup(eq("Me"), any())).thenReturn(CompletableFuture.completedFuture(me));
		when(clogs.lookup("Me")).thenReturn(CompletableFuture.completedFuture(null));
		when(runeProfile.lookupClog("Me")).thenReturn(CompletableFuture.completedFuture(null));
		when(killclog.lookupClog("Me")).thenReturn(CompletableFuture.completedFuture(null));
		SwingUtilities.invokeAndWait(() ->
		{
			show(friend, "Friend", null);
			comparison.doCompareLookup("Me", "Me", AccountType.GROUP_IRONMAN);
		});
		// The red hiscore and log answers land on the EDT in turn.
		for (int hop = 0; hop < 4 && !comparison.isComparisonMode(); hop++)
		{
			// One empty EDT turn lets the next queued answer run.
			SwingUtilities.invokeAndWait(Thread::yield);
		}
		SwingUtilities.invokeAndWait(() ->
		{
			assertTrue(comparison.isComparisonMode());
			assertEquals("Ironman", shownLabel());
			assertEquals("Group Ironman", rivalLabel());
			assertNotNull(rival.getIcon());
			assertBadge("rivalIdentity", rival);
		});
	}

	private static BufferedImage sprite(int argb)
	{
		BufferedImage sprite = new BufferedImage(13, 13, BufferedImage.TYPE_INT_ARGB);
		for (int y = 0; y < 13; y++)
		{
			for (int x = 0; x < 13; x++)
			{
				sprite.setRGB(x, y, argb);
			}
		}
		return sprite;
	}

	/** The label shows exactly the badge of the identity its card repeats. */
	private void assertBadge(String identityField, JLabel label)
	{
		javax.swing.ImageIcon expected = AccountBadgeResolver.labelIcon(field(panel, identityField, AccountDisplay.class));
		if (expected == null)
		{
			assertNull(label.getIcon());
			return;
		}
		BufferedImage want = (BufferedImage) expected.getImage();
		BufferedImage got = (BufferedImage) ((javax.swing.ImageIcon) label.getIcon()).getImage();
		assertEquals(want.getWidth(), got.getWidth());
		assertEquals(want.getHeight(), got.getHeight());
		for (int y = 0; y < want.getHeight(); y++)
		{
			for (int x = 0; x < want.getWidth(); x++)
			{
				assertEquals(want.getRGB(x, y), got.getRGB(x, y));
			}
		}
	}

	private String rivalLabel()
	{
		return AccountBadgeResolver.label(field(panel, "rivalIdentity", AccountDisplay.class));
	}

	// TempleOSRS's late answer for the same search mustn't withhold the character its first answer
	// confirmed (asked again, the card drew the cape until the server answered); a new search asks again.
	@Test
	public void aSecondAnswerForOneSearchKeepsTheCharacterTheFirstConfirmed() throws Exception
	{
		PlayerPortraits portraits = field(panel, "portraits", PlayerPortraits.class);
		HiscoreResult row = RankSelectorTest.result(AccountType.REGULAR, HiscoreTable.STANDARD, 10, 10000);
		ClogResult first = new ClogResult("Friend", Map.of(), Map.of(), Map.of(), null, null);
		ClogResult late = new ClogResult("Friend", Map.of(), Map.of(), Map.of(), null, null);
		SwingUtilities.invokeAndWait(() ->
		{
			show(row, "Friend", null);
			session.adoptState(row, first, null, "Friend");
			panel.onClogResult("Friend", first, false, session.getLookupVersion());
			panel.onClogResult("Friend", late, false, session.getLookupVersion());
		});
		verify(portraits, org.mockito.Mockito.times(1)).lookedUp(any());
		SwingUtilities.invokeAndWait(() ->
		{
			// A new search of the same name (its sources stay pending; the log is handed in as they'd deliver it).
			session.start("Friend", null, null);
			session.adoptState(row, late, null, "Friend");
			panel.onClogResult("Friend", late, false, session.getLookupVersion());
		});
		verify(portraits, org.mockito.Mockito.times(2)).lookedUp(any());
	}

	// RuneProfile's answer carries the name as typed and TempleOSRS's late one its own spelling: still one player, so
	// still one check (the review of 11/10 caught "zezima" then "Zezima" re-checking and showing the cape).
	@Test
	public void aLateAnswerSpellingTheNameItsOwnWayIsStillOneCheck() throws Exception
	{
		PlayerPortraits portraits = field(panel, "portraits", PlayerPortraits.class);
		HiscoreResult row = RankSelectorTest.result(AccountType.REGULAR, HiscoreTable.STANDARD, 10, 10000);
		ClogResult typed = new ClogResult("friend_one", Map.of(), Map.of(), Map.of(), null, null)
			.withSources(false, true, false);
		ClogResult temple = new ClogResult("Friend One", Map.of(), Map.of(), Map.of(), null, null)
			.withSources(true, true, false);
		SwingUtilities.invokeAndWait(() ->
		{
			show(row, "friend_one", null);
			session.adoptState(row, typed, null, "friend_one");
			panel.onClogResult("friend_one", typed, false, session.getLookupVersion());
			panel.onClogResult("friend_one", temple, false, session.getLookupVersion());
		});
		verify(portraits, org.mockito.Mockito.times(1)).lookedUp(any());
	}

	// The same for a comparison's rival: TempleOSRS's late answer keeps the rival's character; a new comparison asks again.
	@Test
	public void aSecondAnswerForOneComparisonKeepsTheRivalsCharacter() throws Exception
	{
		PlayerPortraits portraits = field(panel, "portraits", PlayerPortraits.class);
		ComparisonController comparison = field(panel, "comparison", ComparisonController.class);
		Constructor<?> compared = Class.forName("com.killclog.ComparisonController$ComparedPlayer").getDeclaredConstructors()[0];
		compared.setAccessible(true);
		ClogResult rival = new ClogResult("Rival", Map.of(), Map.of(), Map.of(), null, null);
		setField(comparison, "compared", compared.newInstance(1, null, rival, null, "Rival", null));
		SwingUtilities.invokeAndWait(() ->
		{
			panel.preloadClogItemNames(rival);
			panel.preloadClogItemNames(new ClogResult("Rival", Map.of(), Map.of(), Map.of(), null, null));
		});
		verify(portraits, org.mockito.Mockito.times(1)).lookedUp(any());
		setField(comparison, "compared", compared.newInstance(2, null, rival, null, "Rival", null));
		SwingUtilities.invokeAndWait(() -> panel.preloadClogItemNames(rival));
		verify(portraits, org.mockito.Mockito.times(2)).lookedUp(any());
	}

	@Test
	public void yourHardcoreGroupBadgeOutlivesALogThatSaysGroupIronman() throws Exception
	{
		HiscoreResult regular = RankSelectorTest.result(AccountType.REGULAR, HiscoreTable.STANDARD, 10, 10000);
		ClogResult log = new ClogResult("Me", Map.of(), Map.of(), Map.of(), null, AccountType.GROUP_IRONMAN);
		SwingUtilities.invokeAndWait(() ->
		{
			panel.setLoggedInPlayer("Me", AccountType.HARDCORE_GROUP_IRONMAN);
			show(regular, "Me", AccountType.HARDCORE_GROUP_IRONMAN);
			assertEquals("Hardcore Group Ironman", shownLabel());
			session.adoptState(regular, log, null, "Me");
			panel.onClogResult("Me", log, true, session.getLookupVersion());
			assertEquals("Hardcore Group Ironman", shownLabel());
		});
	}

	@Test
	public void yourOwnBadgeIsRuneLitesOnBothSidesWhenAStaleLogSaysAGroup() throws Exception
	{
		ComparisonController comparison = field(panel, "comparison", ComparisonController.class);
		JLabel name = field(panel, "playerName", JLabel.class);
		Constructor<?> compared = Class.forName("com.killclog.ComparisonController$ComparedPlayer").getDeclaredConstructors()[0];
		compared.setAccessible(true);
		// RuneLite reads an ironman who has left their group; the synced log still says group ironman.
		HiscoreResult me = RankSelectorTest.result(AccountType.IRONMAN, HiscoreTable.STANDARD, 10, 10000);
		ClogResult stale = new ClogResult("Me", Map.of(), Map.of(), Map.of(), null, AccountType.GROUP_IRONMAN);
		when(hiscores.lookupRanks(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
		SwingUtilities.invokeAndWait(() ->
		{
			try
			{
				panel.setLoggedInPlayer("Me", AccountType.IRONMAN);
				show(me, "Me", AccountType.IRONMAN);
				session.adoptState(me, stale, null, "Me");
				panel.onClogResult("Me", stale, true, session.getLookupVersion());
				assertEquals("Ironman", shownLabel());

				setField(comparison, "compared", compared.newInstance(1, me, stale, null, "Me", AccountType.IRONMAN));
				setField(comparison, "comparisonMode", true);
				panel.onComparisonEnter("Me");
				comparison.updateInfoBar();
				assertEquals("Ironman", shownLabel());
				assertEquals("Ironman", rivalLabel());
				javax.swing.JToolTip mirror = name.createToolTip();
				assertEquals("Ironman", cardLabel(field(mirror, "blueTip", javax.swing.JToolTip.class)));
				assertEquals("Ironman", cardLabel(field(mirror, "redTip", javax.swing.JToolTip.class)));
			}
			catch (ReflectiveOperationException e)
			{
				throw new AssertionError(e);
			}
		});
	}

	/** A finished lookup, the way the session reports one. */
	private void show(HiscoreResult result, String rsn, AccountType selfType)
	{
		panel.onLookupStart(rsn, selfType != null, false);
		session.adoptState(result, null, null, rsn);
		panel.onHiscoreResult(rsn, result, selfType);
	}

	private String shownLabel()
	{
		return AccountBadgeResolver.label(field(panel, "rowIdentity", AccountDisplay.class));
	}

	private static String cardLabel(javax.swing.JToolTip card)
	{
		return field(card, "accountLabel", String.class);
	}

	@Test
	public void aSelfLookupsSetupNeverWritesOverTheRivalsName() throws Exception
	{
		when(clogs.lookupRsn(any())).thenReturn(new CompletableFuture<>());
		ComparisonController comparison = field(panel, "comparison", ComparisonController.class);
		JLabel rival = field(panel, "clogInfoLabel", JLabel.class);
		javax.swing.JComponent notice = field(panel, "clogNotice", javax.swing.JComponent.class);
		Constructor<?> compared = Class.forName("com.killclog.ComparisonController$ComparedPlayer").getDeclaredConstructors()[0];
		compared.setAccessible(true);
		HiscoreResult exo = RankSelectorTest.result(AccountType.IRONMAN, HiscoreTable.STANDARD, 20, 20000);
		SwingUtilities.invokeAndWait(() ->
		{
			panel.setLoggedInPlayer("Me", AccountType.REGULAR);
			panel.followWorld(null, null, null);
			setField(comparison, "compared", newInstance(compared, exo));
			setField(comparison, "comparisonMode", true);
			panel.onComparisonEnter("Exo");
			panel.onClogResult("Me", null, true, session.getLookupVersion());
			assertTrue("the log still offers setup", notice.isVisible());
			assertEquals("the red name keeps its place", "Exo", rival.getText().trim());
		});
	}

	private static Object newInstance(Constructor<?> compared, HiscoreResult hiscore)
	{
		try
		{
			return compared.newInstance(1, hiscore, null, null, "Exo", null);
		}
		catch (ReflectiveOperationException e)
		{
			throw new AssertionError(e);
		}
	}

	@Test
	public void virtualLevelsKeepBothPlayersLevelsInAComparison() throws Exception
	{
		ComparisonController comparison = field(panel, "comparison", ComparisonController.class);
		JLabel combat = field(panel, "combatCell", JLabel.class);
		JLabel total = field(panel, "totalLvlCell", JLabel.class);
		Constructor<?> compared = Class.forName("com.killclog.ComparisonController$ComparedPlayer").getDeclaredConstructors()[0];
		compared.setAccessible(true);
		Object rival = compared.newInstance(1, TestViews.hiscore(AccountType.REGULAR, Map.of(), Map.of(), Map.of(), Map.of(),
			Map.of(), 1500, 50000, 100, 30), null, null, "Rival", null);
		SwingUtilities.invokeAndWait(() ->
		{
			session.adoptState(RankSelectorTest.result(AccountType.IRONMAN, HiscoreTable.STANDARD, 10, 10000), null, null, "Friend");
			setField(comparison, "compared", rival);
			setField(comparison, "comparisonMode", true);
			panel.onComparisonEnter("Rival");
			panel.onConfigChanged("virtualLevels");
			assertTrue(combat.getText(), combat.getText().contains("126") && combat.getText().contains("100"));
			assertTrue(total.getText(), total.getText().contains("2277") && total.getText().contains("1500"));
		});
	}

	@Test
	public void leaderboardsHideInALeagueView() throws Exception
	{
		RankSelector ranks = field(panel, "rankSelector", RankSelector.class);
		Method update = KillClogPanel.class.getDeclaredMethod("updateRankPlayers");
		update.setAccessible(true);
		SwingUtilities.invokeAndWait(() ->
		{
			invoke(update);
			assertTrue(ranks.isVisible());
			panel.followWorld("demonic-pacts", null, "demonic-pacts");
			invoke(update);
			assertFalse(ranks.isVisible());
		});
	}

	@Test
	public void bossPbsComeFromTheViewedGame() throws Exception
	{
		Cells cells = field(panel, "cells", Cells.class);
		ClogResult friend = new ClogResult("Friend", Map.of(), Map.of(), Map.of(), null, null);
		when(killclog.pbText("Friend", "Zulrah")).thenReturn("0:58.20");
		when(killclog.pbText(KillclogService.modeKey("demonic-pacts", "Friend"), "Zulrah")).thenReturn("1:01.20");
		SwingUtilities.invokeAndWait(() ->
		{
			panel.setSelfPbs(league -> boss -> league + " " + boss);
			session.adoptState(null, friend, null, "Friend");
			assertEquals("0:58.20", cells.pbs(false).apply("Zulrah"));
			assertEquals("null Zulrah", cells.pbs(true).apply("Zulrah"));
			session.readLeague("demonic-pacts", null);
			assertEquals("1:01.20", cells.pbs(false).apply("Zulrah"));
			assertEquals("demonic-pacts Zulrah", cells.pbs(true).apply("Zulrah"));
			session.adoptState(null, null, null, "Friend");
			assertNull(cells.pbs(false).apply("Zulrah"));
		});
	}

	private void invoke(Method method)
	{
		try
		{
			method.invoke(panel);
		}
		catch (ReflectiveOperationException e)
		{
			throw new AssertionError(e);
		}
	}

	private static <T> T field(Object target, String name, Class<T> type)
	{
		try
		{
			Field field = target.getClass().getDeclaredField(name);
			field.setAccessible(true);
			return type.cast(field.get(target));
		}
		catch (ReflectiveOperationException e)
		{
			throw new AssertionError(e);
		}
	}

	private static void setField(Object target, String name, Object value)
	{
		try
		{
			Field field = target.getClass().getDeclaredField(name);
			field.setAccessible(true);
			field.set(target, value);
		}
		catch (ReflectiveOperationException e)
		{
			throw new AssertionError(e);
		}
	}

	@Test
	public void aRaidCellsCardShowsTheEntryCountTheLogCarries() throws Exception
	{
		// The panel's own boss cells build their card with the looked-up player's log.
		ClogIndex index = new ClogIndex();
		TestViews.publish(index, Map.of("tombs_of_amascut", java.util.List.of(1, 2, 3)), Map.of());
		Cells cells = field(panel, "cells", Cells.class);
		Map<?, ?> tooltips = field(cells, "tooltipDataMap", Map.class);
		java.util.Map<String, Integer> kills = new java.util.HashMap<>();
		kills.put("Tombs of Amascut", 34);
		HiscoreResult row = TestViews.hiscore(AccountType.REGULAR, kills, new java.util.HashMap<>(), new java.util.HashMap<>(),
			new java.util.HashMap<>(), new java.util.HashMap<>(), 100, 1000L, 30, 1);
		ClogResult log = new ClogResult("Someone", Map.of("tombs_of_amascut",
			java.util.List.of(new ClogResult.ClogItem(1, 1, null))), Map.of("tombs_of_amascut", java.util.List.of(1, 2, 3)),
			Map.of(), null, null);
		log.getPageCounts().put("Tombs of Amascut (Entry) completions", 19);
		SwingUtilities.invokeAndWait(() ->
		{
			panel.setClogIndex(index);
			panel.setLoggedInPlayer("Me", AccountType.REGULAR);
			session.adoptState(row, log, null, "Someone");
			cells.rebuildPrimaryTooltips();
			TooltipData toa = (TooltipData) tooltips.get(net.runelite.client.hiscore.HiscoreSkill.TOMBS_OF_AMASCUT);
			assertNotNull(toa);
			assertEquals("Entry", toa.entryLabel);
			assertEquals(19, toa.entryKc);
		});
	}
}
