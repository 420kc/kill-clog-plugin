package com.killclog;

import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Delayed;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import javax.inject.Provider;
import javax.swing.SwingUtilities;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Player;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.config.RuneScapeProfile;
import net.runelite.client.config.RuneScapeProfileType;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.menus.MenuManager;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Drive the real plugin's publication flow through its events and panel
 * handlers. The executor and client thread are queues the test pumps by hand,
 * HTTP and cache services are mocks whose futures the test completes, and the
 * panel is a mock whose feedback calls are the assertions. No RuneLite client,
 * network or disk is started.
 */
public class PluginPublicationCharacterizationTest
{
	private static final String RSN = "Dylan";
	private static final long HASH = 42L;

	private final Settings config = new Settings();
	private final QueuedScheduler executor = new QueuedScheduler();
	private final Deque<Runnable> clientQueue = new ArrayDeque<>();
	private final KillClogPanel panel = mock(KillClogPanel.class);
	private final PanelStatusRow statusRow = mock(PanelStatusRow.class);
	private final Client client = mock(Client.class);
	private final ClientThread clientThread = mock(ClientThread.class);
	private final LocalClogCache localClogCache = mock(LocalClogCache.class);
	private final SyncService syncService = mock(SyncService.class);
	private final ProfileAppearanceService appearance = mock(ProfileAppearanceService.class);
	private final KillClogChatNotifier chatNotifier = mock(KillClogChatNotifier.class);
	private final ConfigManager configManager = mock(ConfigManager.class);
	private final List<CompletableFuture<SyncService.SyncResult>> syncs = new ArrayList<>();
	private final List<CompletableFuture<ProfileAppearanceService.PublishResult>> publishes = new ArrayList<>();
	// Startup sees no session, as before; the player is then on a main-game members world.
	private GameState gameState;
	private KillClogPlugin plugin;
	private Runnable syncHandler;
	private Runnable publishHandler;
	private Runnable deleteHandler;
	private final List<CompletableFuture<ProfileAppearanceService.PublishResult>> deletes = new ArrayList<>();
	private Runnable captureListener;
	private java.util.function.Function<String, java.util.function.UnaryOperator<String>> selfPbs;
	private java.util.function.BiFunction<String, String, String> selfPb;

	private static final class Settings implements KillClogConfig
	{
		boolean sync = true;
		boolean character = true;
		boolean automatic = true;
		boolean clan = true;

		@Override
		public boolean shareClan()
		{
			return clan;
		}

		@Override
		public boolean killclogSync()
		{
			return sync;
		}

		@Override
		public boolean automaticSync()
		{
			return automatic;
		}

		@Override
		public boolean characterModel()
		{
			return character;
		}
	}

	@Before
	public void startPlugin() throws Exception
	{
		when(panel.getStatusRow()).thenReturn(statusRow);
		Player local = mock(Player.class);
		when(local.getName()).thenReturn(RSN);
		when(client.getLocalPlayer()).thenReturn(local);
		when(client.getAccountHash()).thenReturn(HASH);
		when(client.getGameState()).thenAnswer(invocation -> gameState);
		when(client.getWorldType()).thenReturn(java.util.EnumSet.of(net.runelite.api.WorldType.MEMBERS));
		when(localClogCache.folder()).thenReturn(CompletableFuture.completedFuture(null));
		when(syncService.syncCollectionLog(any(),  any(),  any(),  any(),  any(),  anyInt(),  any(),  any(),  anyLong(),  anyBoolean(),  any()))
			.thenAnswer(invocation ->
			{
				CompletableFuture<SyncService.SyncResult> sync = new CompletableFuture<>();
				syncs.add(sync);
				((Runnable) invocation.getArgument(10)).run();
				return sync;
			});
		when(appearance.publishCurrent(any(), any())).thenAnswer(invocation ->
		{
			CompletableFuture<ProfileAppearanceService.PublishResult> publish = new CompletableFuture<>();
			publishes.add(publish);
			return publish;
		});
		when(appearance.deleteCurrent(any(), any())).thenAnswer(invocation ->
		{
			CompletableFuture<ProfileAppearanceService.PublishResult> delete = new CompletableFuture<>();
			deletes.add(delete);
			return delete;
		});
		doAnswer(invocation ->
		{
			clientQueue.add(invocation.getArgument(0));
			return null;
		}).when(clientThread).invoke(any(Runnable.class));
		doAnswer(invocation ->
		{
			clientQueue.add(invocation.getArgument(0));
			return null;
		}).when(clientThread).invokeLater(any(Runnable.class));

		plugin = new KillClogPlugin();
		for (Field field : KillClogPlugin.class.getDeclaredFields())
		{
			if (!field.isAnnotationPresent(javax.inject.Inject.class))
			{
				continue;
			}
			field.setAccessible(true);
			field.set(plugin, dependency(field));
		}
		plugin.startUp();
		gameState = GameState.LOGGED_IN;
		// The game has named the player and the account: the tracker makes the login.
		((SessionTracker) field("sessions")).update(client);

		ArgumentCaptor<Runnable> handler = ArgumentCaptor.forClass(Runnable.class);
		verify(statusRow).setKillclogSyncHandler(handler.capture());
		syncHandler = handler.getValue();
		handler = ArgumentCaptor.forClass(Runnable.class);
		verify(statusRow).setCharacterPublishHandler(handler.capture());
		publishHandler = handler.getValue();
		handler = ArgumentCaptor.forClass(Runnable.class);
		verify(statusRow).setCharacterDeleteHandler(handler.capture());
		deleteHandler = handler.getValue();
		handler = ArgumentCaptor.forClass(Runnable.class);
		verify(localClogCache).setOwnLogChangedListener(handler.capture());
		captureListener = handler.getValue();
		@SuppressWarnings("unchecked")
		ArgumentCaptor<java.util.function.Function<String, java.util.function.UnaryOperator<String>>> pbReader =
			ArgumentCaptor.forClass(java.util.function.Function.class);
		verify(panel).setSelfPbs(pbReader.capture());
		selfPbs = pbReader.getValue();
		selfPb = (league, boss) -> selfPbs.apply(league).apply(boss);
		clearInvocations(panel, statusRow, chatNotifier, localClogCache);
	}

	@After
	public void stopPlugin() throws Exception
	{
		plugin.shutDown();
		drainEdt();
	}

	@Test
	public void reEnablingAppliesTheSettingsThePanelHoldsAgain() throws Exception
	{
		// A setting changed while Kill Clog was off reaches no panel; the re-enable applies it.
		plugin.shutDown();
		drainEdt();
		clearInvocations(panel, statusRow);
		plugin.startUp();
		drainEdt();
		verify(panel).onConfigChanged("activityTrayToggle");
		verify(panel).onConfigChanged("enableComparison");
	}

	@Test
	public void manualSyncNarratesAndReportsTheResult() throws Exception
	{
		syncHandler.run();
		// The press reads its game on the client thread before any timer exists.
		assertEquals(0, executor.live());
		runClient();
		assertEquals(1, executor.live());
		settle();
		verify(chatNotifier).send(ChatNotice.SYNC_RESULT, "Syncing Collection Log...");
		verify(statusRow).showSyncProgress(true, "syncing...", false);
		assertEquals(1, syncs.size());
		verify(syncService).syncCollectionLog(you(),  any(),  any(),  any(),  any(),  eq(1),
			eq(localClogCache),  eq("main"),  anyLong(),  anyBoolean(),  any());

		syncs.get(0).complete(new SyncService.SyncResult(true, false, "Synced 12 items"));
		settle();
		verify(statusRow).showSyncResult(true, true, "Synced 12 items");
		verify(chatNotifier).send(ChatNotice.SYNC_RESULT, "Synced 12 items");
	}

	@Test
	public void withAutomaticSyncOffOnlyAClickOrACharacterSends() throws Exception
	{
		config.automatic = false;
		when(localClogCache.ownLogReadyForActive()).thenReturn(true);
		captureListener.run();
		assertEquals(0, executor.live());
		settle();
		assertEquals(0, syncs.size());

		syncHandler.run();
		settle();
		assertEquals(1, syncs.size());
		syncs.get(0).complete(new SyncService.SyncResult(true, false, "Synced"));
		settle();

		// A character publish that needs the profile first still gets its own sync, then publishes.
		publishHandler.run();
		settle();
		publishes.get(0).complete(new ProfileAppearanceService.PublishResult(
			ProfileAppearanceService.Outcome.PROFILE_REQUIRED, null));
		settle();
		assertEquals(2, syncs.size());
		syncs.get(1).complete(new SyncService.SyncResult(true, false, "Synced"));
		settle();
		assertEquals(2, publishes.size());
	}

	@Test
	public void anAutomaticSyncKillclogAlreadyHoldsFlashesNothing() throws Exception
	{
		when(localClogCache.ownLogReadyForActive()).thenReturn(true);
		captureListener.run();
		settle();
		syncs.get(0).complete(SyncService.UNCHANGED);
		settle();
		verify(statusRow, never()).showSyncResult(anyBoolean(), anyBoolean(), any());
		verify(chatNotifier, never()).send(eq(ChatNotice.SYNC_RESULT), any());
	}

	@Test
	public void aPressReadsItsGameOnTheClientThreadNotThePanels() throws Exception
	{
		clearInvocations(client);
		syncHandler.run();
		verify(client, never()).getWorldType();
		verify(client, never()).getGameState();
		runClient();
		verify(client).getWorldType();
		assertEquals(1, executor.live());
	}

	@Test
	public void repeatClicksDuringAFlightQueueOneFollowUp() throws Exception
	{
		syncHandler.run();
		settle();
		syncHandler.run();
		settle();
		syncHandler.run();
		settle();
		assertEquals(1, syncs.size());

		syncs.get(0).complete(new SyncService.SyncResult(true, false, "First"));
		settle();
		assertEquals(2, syncs.size());
		syncs.get(1).complete(new SyncService.SyncResult(true, false, "Second"));
		settle();
		assertEquals(2, syncs.size());
		verify(statusRow, times(2)).showSyncProgress(true, "syncing...", false);
		verify(statusRow).showSyncResult(true, true, "First");
		verify(statusRow).showSyncResult(true, true, "Second");
	}

	@Test
	public void captureDebounceCoalescesAndStaysQuiet() throws Exception
	{
		when(localClogCache.ownLogReadyForActive()).thenReturn(true);
		captureListener.run();
		captureListener.run();
		verify(statusRow, times(2)).setControls(PanelStatusRow.Controls.READY);
		assertEquals(1, executor.live());
		assertEquals(10_000L, executor.lastDelayMs());

		settle();
		verify(chatNotifier, never()).send(eq(ChatNotice.SYNC_RESULT), startsWith("Syncing"));
		verify(statusRow).showSyncProgress(false, "syncing...", false);
		assertEquals(1, syncs.size());

		syncs.get(0).complete(new SyncService.SyncResult(true, false, "Synced"));
		settle();
		verify(statusRow).showSyncResult(false, true, "Synced");
		verify(chatNotifier, never()).send(ChatNotice.SYNC_RESULT, "Synced");
	}

	@Test
	public void aLogWalkSendsOnceItsCapturesPauseAndAtMostAMinuteAfterItsFirst() throws Exception
	{
		long[] now = {0};
		((PublicationCoordinator) field("publication")).clock = () -> now[0];
		when(localClogCache.ownLogReadyForActive()).thenReturn(true);
		captureListener.run();
		assertEquals(10_000L, executor.lastDelayMs());
		// The walk goes on: each page starts the quiet time again, and only one push waits.
		now[0] = 8_000;
		captureListener.run();
		assertEquals(10_000L, executor.lastDelayMs());
		assertEquals(1, executor.live());
		// Near the minute, what's left of it.
		now[0] = 55_000;
		captureListener.run();
		assertEquals(5_000L, executor.lastDelayMs());
		// Past it, the waiting push keeps its time.
		now[0] = 61_000;
		captureListener.run();
		assertEquals(5_000L, executor.lastDelayMs());
		assertEquals(1, executor.live());
		settle();
		assertEquals(1, syncs.size());
	}

	@Test
	public void anAccountTheServerTurnsAwayStopsSendingUntilAClick() throws Exception
	{
		String optedOut = "This account has opted out of Kill Clog sync.";
		when(localClogCache.ownLogReadyForActive()).thenReturn(true);
		captureListener.run();
		settle();
		syncs.get(0).complete(SyncService.SyncResult.stopping(optedOut));
		settle();
		verify(chatNotifier, times(1)).send(ChatNotice.SYNC_RESULT, optedOut);
		// The rest of the session's captures send nothing, and say nothing.
		captureListener.run();
		captureListener.run();
		assertEquals(0, executor.live());
		settle();
		assertEquals(1, syncs.size());
		verify(chatNotifier, times(1)).send(ChatNotice.SYNC_RESULT, optedOut);
		// A click asks again.
		syncHandler.run();
		runClient();
		settle();
		assertEquals(2, syncs.size());
	}

	@Test
	public void aPressQueuedBeforeALogoutNeverPushesTheNextAccountsLog() throws Exception
	{
		// The press is still waiting on the client thread when the account logs out and another logs in.
		syncHandler.run();
		gameState = GameState.LOGIN_SCREEN;
		logout();
		gameState = GameState.LOGGED_IN;
		Player next = mock(Player.class);
		when(next.getName()).thenReturn("Next account");
		when(client.getLocalPlayer()).thenReturn(next);
		when(client.getAccountHash()).thenReturn(HASH + 1);
		((SessionTracker) field("sessions")).update(client);
		settle();
		assertTrue(syncs.isEmpty());
	}

	@Test
	public void logoutBeforeTheClientHopSilencesTheAttempt() throws Exception
	{
		syncHandler.run();
		runClient();
		executor.runAll();
		assertEquals(1, clientQueue.size());

		logout();
		settle();
		assertTrue(syncs.isEmpty());
		verify(statusRow, never()).showSyncProgress(anyBoolean(), any(), anyBoolean());
		verify(statusRow).setControls(PanelStatusRow.Controls.HIDDEN);
		verify(statusRow).resetSyncFeedback();
	}

	@Test
	public void lateCompletionAfterLogoutStaysSilentAndTheNextSessionPushesAgain() throws Exception
	{
		syncHandler.run();
		settle();
		assertEquals(1, syncs.size());
		clearInvocations(panel, statusRow, chatNotifier);

		logout();
		settle();
		syncs.get(0).complete(new SyncService.SyncResult(true, false, "Synced"));
		settle();
		verify(statusRow, never()).showSyncResult(anyBoolean(), anyBoolean(), any());
		verify(chatNotifier, never()).send(any(), any());
		login();

		when(localClogCache.ownLogReadyForActive()).thenReturn(true);
		captureListener.run();
		settle();
		assertEquals(2, syncs.size());
		verify(syncService, times(2)).syncCollectionLog(you(),  any(),  any(),  any(),  any(),  anyInt(),  any(),  any(),  anyLong(),  anyBoolean(),  any());
	}

	@Test
	public void sessionChangeBeforeTheTimerFiresDropsThePush() throws Exception
	{
		syncHandler.run();
		runClient();
		logout();
		login();
		settle();
		assertTrue(syncs.isEmpty());
		verify(statusRow, never()).showSyncProgress(anyBoolean(), any(), anyBoolean());

		syncHandler.run();
		settle();
		assertEquals(1, syncs.size());
	}

	// A reset is read from the XP and the game's own count of the log, and a count read before the log's size says
	// nothing: handed over as zero it would read as every item gone.
	@Test
	public void aHardcoreWorldHandsItsXpAndTheGamesCountOfTheLogEachSettledTick() throws Exception
	{
		world(net.runelite.api.WorldType.MEMBERS, net.runelite.api.WorldType.HARDCORE_MAIN);
		when(client.getOverallExperience()).thenReturn(5_000_000L);
		when(client.getVarpValue(VarPlayerID.COLLECTION_COUNT)).thenReturn(5);
		ticks(12);
		verify(localClogCache, atLeastOnce()).startOverOnReset(any(), eq(0L), anyInt());
		verify(localClogCache, atLeastOnce()).startOverOnReset(any(), eq(5_000_000L), eq(-1));
		verify(localClogCache, never()).startOverOnReset(any(), anyLong(), eq(5));

		when(client.getVarpValue(VarPlayerID.COLLECTION_COUNT_MAX)).thenReturn(10);
		ticks(1);
		verify(localClogCache).startOverOnReset(any(), eq(5_000_000L), eq(5));
		verify(chatNotifier, never()).send(eq(ChatNotice.SYNC_RESULT), org.mockito.ArgumentMatchers.contains("started your Collection Log over"));

		when(localClogCache.startOverOnReset(any(), anyLong(), anyInt())).thenReturn(true);
		ticks(1);
		verify(chatNotifier).send(eq(ChatNotice.SYNC_RESULT), org.mockito.ArgumentMatchers.contains("started your Collection Log over"));
	}

	// The Hardcore Worlds reading is each push's own, taken as it gathers, so a login on another world
	// never sends the last login's "world": "hardcore" or its XP.
	@Test
	public void aPushReadsHardcoreWorldsForItsOwnLoginOnly() throws Exception
	{
		when(client.getWorldType()).thenReturn(java.util.EnumSet.of(net.runelite.api.WorldType.MEMBERS,
			net.runelite.api.WorldType.HARDCORE_MAIN));
		when(client.getOverallExperience()).thenReturn(5_000_000L);
		syncHandler.run();
		settle();
		ArgumentCaptor<Long> hardcore = ArgumentCaptor.forClass(Long.class);
		verify(syncService).syncCollectionLog(you(), any(), any(), any(), any(), anyInt(), any(), eq("main"),
			hardcore.capture(), anyBoolean(), any());
		assertTrue("on Hardcore Worlds the push says so", hardcore.getValue() >= 0);
		syncs.get(0).complete(new SyncService.SyncResult(true, false, "Hardcore"));
		settle();

		logout();
		when(client.getWorldType()).thenReturn(java.util.EnumSet.of(net.runelite.api.WorldType.MEMBERS));
		login();
		syncHandler.run();
		settle();
		verify(syncService, times(2)).syncCollectionLog(any(), any(), any(), any(), any(), anyInt(), any(), eq("main"),
			hardcore.capture(), anyBoolean(), any());
		assertEquals("the next login, on the main game, is a main-game push", -1L, (long) hardcore.getValue());
	}

	@Test
	public void shareClanSyncsAtOnceEitherWayWhileSyncIsOn() throws Exception
	{
		// Off: killclog.com stops naming the clan now, not at the next sync, Automatic Sync off included.
		config.automatic = false;
		config.clan = false;
		configChanged("shareClan");
		settle();
		assertEquals(1, syncs.size());
		syncs.get(0).complete(new SyncService.SyncResult(true, false, "Cleared"));
		settle();

		config.clan = true;
		configChanged("shareClan");
		settle();
		assertEquals(2, syncs.size());
		syncs.get(1).complete(new SyncService.SyncResult(true, false, "Shared"));
		settle();

		// Sync off: the setting only shapes the next sync, and nothing goes.
		config.sync = false;
		configChanged("killclogSync");
		config.clan = false;
		configChanged("shareClan");
		settle();
		assertEquals(2, syncs.size());
	}

	@Test
	public void syncsFollowersReadOffWithItAndTurnOnWithIt() throws Exception
	{
		config.sync = false;
		configChanged("killclogSync");
		verify(configManager).setConfiguration("killclog", "automaticSync", false);
		verify(configManager).unsetConfiguration("killclog", "characterModel");
		config.automatic = false;
		config.character = false;

		// RuneLite can't gray a setting out: a follower ticked while Sync is off doesn't stay ticked.
		config.automatic = true;
		configChanged("automaticSync");
		verify(configManager, times(2)).setConfiguration("killclog", "automaticSync", false);
		config.automatic = false;

		config.sync = true;
		configChanged("killclogSync");
		verify(configManager).unsetConfiguration("killclog", "automaticSync");
		verify(configManager).setConfiguration("killclog", "characterModel", true);
	}

	@Test
	public void optOutMidFlightThenOptInQueuesBehindTheOldRequest() throws Exception
	{
		syncHandler.run();
		settle();
		assertEquals(1, syncs.size());

		config.sync = false;
		configChanged("killclogSync");
		verify(statusRow).setSyncArrowEnabled(false);
		verify(statusRow).setCharacterPublishEnabled(false);
		verify(configManager).unsetConfiguration("killclog", "characterModel");
		config.character = false;

		config.sync = true;
		configChanged("killclogSync");
		verify(statusRow).setSyncArrowEnabled(true);
		settle();
		assertEquals(1, syncs.size());

		syncs.get(0).complete(new SyncService.SyncResult(true, false, "Old"));
		settle();
		assertEquals(2, syncs.size());
		verify(statusRow, never()).showSyncResult(anyBoolean(), anyBoolean(), eq("Old"));
		verify(chatNotifier, never()).send(ChatNotice.SYNC_RESULT, "Old");

		syncs.get(1).complete(new SyncService.SyncResult(true, false, "New"));
		settle();
		verify(statusRow).showSyncResult(true, true, "New");
	}

	private static SyncService.SyncResult restarting()
	{
		return new SyncService.SyncResult(false, false,
			"Collection Log sync failed. Try again later.", true, 20);
	}

	@Test
	public void serverContentionRetriesOnceThenReports() throws Exception
	{
		syncHandler.run();
		settle();
		syncs.get(0).complete(new SyncService.SyncResult(false, false, "Another sync holds the lock", true, 5));
		settle();
		verify(statusRow).showSyncProgress(true, "retrying...", false);
		assertEquals(5_000L, executor.lastDelayMs());
		assertEquals(2, syncs.size());

		syncs.get(1).complete(new SyncService.SyncResult(false, false, "Another sync holds the lock", true, 5));
		settle();
		assertEquals(2, syncs.size());
		verify(statusRow).showSyncResult(true, false, "Another sync holds the lock");
		verify(chatNotifier).send(ChatNotice.SYNC_RESULT, "Another sync holds the lock");
	}

	@Test
	public void aRestartingServerNeverReachesChatWhenTheQuietRetryLands() throws Exception
	{
		when(localClogCache.ownLogReadyForActive()).thenReturn(true);
		captureListener.run();
		settle();
		assertEquals(1, syncs.size());

		String failed = "Collection Log sync failed. Try again later.";
		syncs.get(0).complete(new SyncService.SyncResult(false, false, failed, true, 20));
		settle();
		// Nobody is watching an automatic sync: it waits twice the advised delay.
		assertEquals(40_000L, executor.lastDelayMs());
		assertEquals(2, syncs.size());
		verify(statusRow, never()).showSyncResult(anyBoolean(), anyBoolean(), eq(failed));
		verify(chatNotifier, never()).send(ChatNotice.SYNC_RESULT, failed);

		syncs.get(1).complete(new SyncService.SyncResult(true, false, "Synced"));
		settle();
		verify(statusRow).showSyncResult(false, true, "Synced");
		verify(chatNotifier, never()).send(eq(ChatNotice.SYNC_RESULT), any());
	}

	@Test
	public void aServerStillDownAfterTheQuietRetryIsReportedOnce() throws Exception
	{
		when(localClogCache.ownLogReadyForActive()).thenReturn(true);
		captureListener.run();
		settle();

		String failed = "Collection Log sync failed. Try again later.";
		syncs.get(0).complete(new SyncService.SyncResult(false, false, failed, true, 20));
		settle();
		syncs.get(1).complete(new SyncService.SyncResult(false, false, failed, true, 20));
		settle();
		assertEquals(2, syncs.size());
		verify(statusRow).showSyncResult(false, false, failed);
		verify(chatNotifier, times(1)).send(ChatNotice.SYNC_RESULT, failed);
	}

	@Test
	public void aFailedSyncRestsTheAutomaticOnesLongerEachTimeAndAClickStillSends() throws Exception
	{
		long[] now = {0};
		((PublicationCoordinator) field("publication")).clock = () -> now[0];
		String failed = "Collection Log sync failed. Try again later.";
		when(localClogCache.ownLogReadyForActive()).thenReturn(true);
		long[] rests = {60_000, 120_000, 240_000, 480_000, 600_000, 600_000};
		for (int i = 0; i < rests.length; i++)
		{
			captureListener.run();
			settle();
			assertEquals(i + 1, syncs.size());
			syncs.get(i).complete(new SyncService.SyncResult(false, false, failed, false, 1));
			settle();
			// Every loading screen and capture inside the rest sends nothing and says nothing.
			now[0] += rests[i] - 1;
			captureListener.run();
			captureListener.run();
			settle();
			assertEquals(i + 1, syncs.size());
			now[0] += 1;
		}
		verify(chatNotifier, times(rests.length)).send(ChatNotice.SYNC_RESULT, failed);
		// The server's own wait, when longer, is the rest.
		captureListener.run();
		settle();
		syncs.get(6).complete(new SyncService.SyncResult(false, false, failed, false, 3_600));
		settle();
		now[0] += 3_599_999;
		captureListener.run();
		settle();
		assertEquals(7, syncs.size());
		// A click sends inside the rest; once a sync lands, the next failure rests a minute again.
		syncHandler.run();
		runClient();
		settle();
		assertEquals(8, syncs.size());
		syncs.get(7).complete(new SyncService.SyncResult(true, false, "Synced"));
		settle();
		now[0] += 1;
		captureListener.run();
		settle();
		syncs.get(8).complete(new SyncService.SyncResult(false, false, failed, false, 1));
		settle();
		now[0] += 60_000;
		captureListener.run();
		settle();
		assertEquals(10, syncs.size());
	}

	// A click that landed left the automatic syncs silent for the rest of the wait, a day at the longest.
	@Test
	public void aSyncThatLandsEndsTheRestAndOneThatNeverWentChangesNothing() throws Exception
	{
		long[] now = {0};
		((PublicationCoordinator) field("publication")).clock = () -> now[0];
		String failed = "Collection Log sync failed. Try again later.";
		when(localClogCache.ownLogReadyForActive()).thenReturn(true);
		captureListener.run();
		settle();
		syncs.get(0).complete(new SyncService.SyncResult(false, false, failed, false, 3_600));
		settle();
		now[0] += 1_000;
		// A click with nothing new to send never reached the server: the rest goes on.
		syncHandler.run();
		runClient();
		settle();
		syncs.get(1).complete(SyncService.UNCHANGED);
		settle();
		captureListener.run();
		settle();
		assertEquals(2, syncs.size());
		// A click that lands ends it there.
		syncHandler.run();
		runClient();
		settle();
		syncs.get(2).complete(new SyncService.SyncResult(true, false, "Synced"));
		settle();
		captureListener.run();
		settle();
		assertEquals(4, syncs.size());

		// Nor does one that never went start the waits over: the second failure running still rests two minutes.
		syncs.get(3).complete(new SyncService.SyncResult(false, false, failed, false, 1));
		settle();
		now[0] += 60_000;
		captureListener.run();
		settle();
		syncs.get(4).complete(SyncService.UNCHANGED);
		settle();
		captureListener.run();
		settle();
		syncs.get(5).complete(new SyncService.SyncResult(false, false, failed, false, 1));
		settle();
		now[0] += 119_999;
		captureListener.run();
		settle();
		assertEquals(6, syncs.size());
		now[0] += 1;
		captureListener.run();
		settle();
		assertEquals(7, syncs.size());
	}

	@Test
	public void aRefusalMadeHereRestsNothing() throws Exception
	{
		long[] now = {0};
		((PublicationCoordinator) field("publication")).clock = () -> now[0];
		when(localClogCache.ownLogReadyForActive()).thenReturn(true);
		captureListener.run();
		settle();
		syncs.get(0).complete(new SyncService.SyncResult(false, false, "Still checking this account. Try again in a moment."));
		settle();
		captureListener.run();
		settle();
		assertEquals(2, syncs.size());
	}

	@Test
	public void aCaptureWhileTheFirstPushIsInTheAirDoesNotShortenTheQuietRetry() throws Exception
	{
		when(localClogCache.ownLogReadyForActive()).thenReturn(true);
		captureListener.run();
		settle();
		assertEquals(1, syncs.size());
		// A log walk is still landing pages, which arms the ten second debounce.
		captureListener.run();
		assertEquals(10_000L, executor.lastDelayMs());

		syncs.get(0).complete(restarting());
		// The retry takes over from the debounce rather than yielding to it.
		assertEquals(40_000L, executor.lastDelayMs());
		assertEquals(1, executor.live());
		settle();
		assertEquals(2, syncs.size());
	}

	@Test
	public void everyEpisodeGetsItsOwnQuietRetry() throws Exception
	{
		long[] now = {0};
		((PublicationCoordinator) field("publication")).clock = () -> now[0];
		when(localClogCache.ownLogReadyForActive()).thenReturn(true);
		captureListener.run();
		settle();
		syncs.get(0).complete(restarting());
		settle();
		syncs.get(1).complete(restarting());
		settle();
		assertEquals(2, syncs.size());

		// Once the failed sync's rest is over.
		now[0] = 60_000;
		captureListener.run();
		settle();
		assertEquals(3, syncs.size());
		syncs.get(2).complete(restarting());
		settle();
		assertEquals(4, syncs.size());
	}

	@Test
	public void logoutDuringTheWaitDropsTheQuietRetry() throws Exception
	{
		when(localClogCache.ownLogReadyForActive()).thenReturn(true);
		captureListener.run();
		settle();
		syncs.get(0).complete(restarting());
		assertEquals(1, executor.live());

		logout();
		assertEquals(0, executor.live());
		settle();
		assertEquals(1, syncs.size());
		verify(chatNotifier, never()).send(eq(ChatNotice.SYNC_RESULT), any());
	}

	@Test
	public void aCharacterPublishWaitsThroughTheRetryAndPublishesOnce() throws Exception
	{
		publishHandler.run();
		settle();
		publishes.get(0).complete(new ProfileAppearanceService.PublishResult(
			ProfileAppearanceService.Outcome.PROFILE_REQUIRED, null));
		settle();
		assertEquals(1, syncs.size());
		syncs.get(0).complete(restarting());
		// Someone is waiting on this one, so it gets the advised delay as it is.
		assertEquals(20_000L, executor.lastDelayMs());

		// A second click during the wait is ignored: the publish is still parked.
		publishHandler.run();
		settle();
		assertEquals(2, syncs.size());
		assertEquals(1, publishes.size());
		verify(statusRow, never()).showCharacterPublishStatus(eq(CharacterStatus.FAILED),
			anyBoolean(), any());

		syncs.get(1).complete(new SyncService.SyncResult(true, false, "Synced"));
		settle();
		assertEquals(2, publishes.size());
	}

	@Test
	public void publishRendersThenReportsAndIgnoresADoubleClick() throws Exception
	{
		publishHandler.run();
		publishHandler.run();
		settle();
		assertEquals(1, publishes.size());
		verify(appearance).publishCurrent(you(), any());
		verify(statusRow).showCharacterPublishStatus(CharacterStatus.RENDERING, false, null);

		publishes.get(0).complete(new ProfileAppearanceService.PublishResult(
			ProfileAppearanceService.Outcome.PUBLISHED, "ok"));
		settle();
		verify(statusRow).showCharacterPublishStatus(CharacterStatus.PUBLISHED, true, "ok");

		publishHandler.run();
		settle();
		assertEquals(2, publishes.size());
	}

	@Test
	public void aCharacterRequestIsForTheLoginItBeganInAndStandsDownWhenItEnds() throws Exception
	{
		publishHandler.run();
		settle();
		ArgumentCaptor<ProfileAppearanceService.Authorization> stillWanted =
			ArgumentCaptor.forClass(ProfileAppearanceService.Authorization.class);
		verify(appearance).publishCurrent(you(), stillWanted.capture());
		assertTrue(stillWanted.getValue().getAsBoolean());

		// Logged out, then back in on the same account: a new login, and the request from the old one never acts.
		logout();
		login();
		assertFalse(stillWanted.getValue().getAsBoolean());
	}

	@Test
	public void aShiftClickDeletesAndAPublishWaitsItsTurn() throws Exception
	{
		deleteHandler.run();
		publishHandler.run();
		settle();
		assertEquals(1, deletes.size());
		assertEquals(0, publishes.size());
		verify(appearance).deleteCurrent(you(), any());
		verify(statusRow).showCharacterPublishStatus(CharacterStatus.DELETING, false, null);

		deletes.get(0).complete(new ProfileAppearanceService.PublishResult(
			ProfileAppearanceService.Outcome.DELETED, null));
		settle();
		verify(statusRow).showCharacterPublishStatus(CharacterStatus.DELETED, true, null);

		publishHandler.run();
		settle();
		assertEquals(1, publishes.size());
		assertEquals(1, deletes.size());
	}

	@Test
	public void aDeleteWithoutAnAnswerFailsAndFreesTheSlot() throws Exception
	{
		deleteHandler.run();
		settle();
		deletes.get(0).completeExceptionally(new java.io.IOException("offline"));
		settle();
		verify(statusRow).showCharacterPublishStatus(CharacterStatus.FAILED, true, null);

		publishHandler.run();
		settle();
		assertEquals("the slot is free for the next request", 1, publishes.size());
	}

	@Test
	public void profileRequiredRunsOneQuietPrerequisiteSyncThenRetriesOnce() throws Exception
	{
		publishHandler.run();
		settle();
		publishes.get(0).complete(new ProfileAppearanceService.PublishResult(
			ProfileAppearanceService.Outcome.PROFILE_REQUIRED, null));
		settle();
		assertEquals(1, syncs.size());
		verify(statusRow, never()).showSyncProgress(anyBoolean(), any(), anyBoolean());
		verify(chatNotifier, never()).send(any(), any());

		syncs.get(0).complete(new SyncService.SyncResult(true, false, "Synced"));
		settle();
		assertEquals(ProfileAppearanceService.PUBLISH_RETRY_DELAY_MS, executor.lastDelayMs());
		assertEquals(2, publishes.size());
		verify(statusRow, never()).showSyncResult(anyBoolean(), anyBoolean(), any());
		// Rendering shows on the click, again when the publish parks behind the sync, and again on the retry.
		verify(statusRow, times(3)).showCharacterPublishStatus(CharacterStatus.RENDERING, false, null);

		publishes.get(1).complete(new ProfileAppearanceService.PublishResult(
			ProfileAppearanceService.Outcome.PROFILE_REQUIRED, "still"));
		settle();
		verify(statusRow).showCharacterPublishStatus(CharacterStatus.FAILED, true, "still");
		assertEquals(1, syncs.size());
		assertEquals(2, publishes.size());
	}

	@Test
	public void failedPrerequisiteSyncFailsThePublishAndFreesTheSlot() throws Exception
	{
		publishHandler.run();
		settle();
		publishes.get(0).complete(new ProfileAppearanceService.PublishResult(
			ProfileAppearanceService.Outcome.PROFILE_REQUIRED, null));
		settle();
		syncs.get(0).complete(new SyncService.SyncResult(false, false, "Server unavailable"));
		settle();
		verify(statusRow).showCharacterPublishStatus(CharacterStatus.FAILED, true, null);
		verify(statusRow, never()).showSyncResult(anyBoolean(), anyBoolean(), any());
		verify(chatNotifier).send(ChatNotice.SYNC_RESULT, "Server unavailable");
		assertEquals(1, publishes.size());

		publishHandler.run();
		settle();
		assertEquals(2, publishes.size());
	}

	@Test
	public void logoutDuringThePrerequisiteSyncWithdrawsThePublish() throws Exception
	{
		publishHandler.run();
		settle();
		publishes.get(0).complete(new ProfileAppearanceService.PublishResult(
			ProfileAppearanceService.Outcome.PROFILE_REQUIRED, null));
		settle();
		assertEquals(1, syncs.size());
		clearInvocations(panel, statusRow);

		logout();
		settle();
		verify(statusRow).showCharacterPublishStatus(CharacterStatus.CLEAR, false, null);

		syncs.get(0).complete(new SyncService.SyncResult(true, false, "Synced"));
		settle();
		verify(statusRow, never()).showCharacterPublishStatus(eq(CharacterStatus.FAILED), anyBoolean(), any());
		verify(statusRow, never()).showSyncResult(anyBoolean(), anyBoolean(), any());
		assertEquals(1, publishes.size());
	}

	@Test
	public void disablingCharacterPublishingSilencesTheFlightAndReenablingAllowsANewOne() throws Exception
	{
		publishHandler.run();
		settle();
		assertEquals(1, publishes.size());

		config.character = false;
		configChanged("characterModel");
		settle();
		verify(statusRow).setCharacterPublishEnabled(false);
		verify(statusRow).showCharacterPublishStatus(CharacterStatus.CLEAR, false, null);
		publishes.get(0).complete(new ProfileAppearanceService.PublishResult(
			ProfileAppearanceService.Outcome.PUBLISHED, "late"));
		settle();
		verify(statusRow, never()).showCharacterPublishStatus(eq(CharacterStatus.PUBLISHED), anyBoolean(), any());

		config.character = true;
		configChanged("characterModel");
		verify(statusRow).setCharacterPublishEnabled(true);
		publishHandler.run();
		settle();
		assertEquals(2, publishes.size());
	}

	@Test
	public void restartKeepsTheOccupiedSlotAndQueuesTheNextRequest() throws Exception
	{
		syncHandler.run();
		settle();
		assertEquals(1, syncs.size());
		clearInvocations(panel, statusRow, chatNotifier);

		// RuneLite disables and re-enables the same plugin instance.
		plugin.shutDown();
		drainEdt();
		plugin.startUp();
		// The re-enabled plugin's login init runs on the client thread before the next press.
		runClient();
		ArgumentCaptor<Runnable> handler = ArgumentCaptor.forClass(Runnable.class);
		verify(statusRow).setKillclogSyncHandler(handler.capture());
		syncHandler = handler.getValue();
		clearInvocations(panel, statusRow);

		syncHandler.run();
		settle();
		assertEquals(1, syncs.size());

		syncs.get(0).complete(new SyncService.SyncResult(true, false, "Old"));
		settle();
		assertEquals(2, syncs.size());
		verify(statusRow, never()).showSyncResult(anyBoolean(), anyBoolean(), eq("Old"));
		verify(chatNotifier, never()).send(ChatNotice.SYNC_RESULT, "Old");

		syncs.get(1).complete(new SyncService.SyncResult(true, false, "New"));
		settle();
		verify(statusRow).showSyncResult(true, true, "New");
	}

	@Test
	public void theGamesLootCreditReachesTheUnlocksKill() throws Exception
	{
		// The game names the NPC behind each loot (RuneLite's ServerNpcLoot): the plugin hands it on with the items' names,
		// its name's colour tags gone (as RuneLite's Loot Tracker reads it), so it reaches that NPC's own kill and not the
		// one it landed beside.
		net.runelite.api.NPCComposition maggotKing = mock(net.runelite.api.NPCComposition.class);
		when(maggotKing.getName()).thenReturn("<col=ffff00>Maggot King</col>");
		net.runelite.api.ItemComposition fang = mock(net.runelite.api.ItemComposition.class);
		when(fang.getName()).thenReturn("Elder venator fang");
		when(((net.runelite.client.game.ItemManager) field("itemManager")).getItemComposition(33634)).thenReturn(fang);
		LiveClogSync sync = (LiveClogSync) field("liveClogSync");
		sync.rememberKill(new ClogUnlockParser.KillContext("Maggot King", 603), 1000);
		sync.rememberKill(new ClogUnlockParser.KillContext("Zulrah", 50), client.getTickCount());
		plugin.onServerNpcLoot(new net.runelite.client.events.ServerNpcLoot(maggotKing,
			List.of(new net.runelite.client.game.ItemStack(33634, 1))));
		java.util.Map<String, ?> credits = TestViews.field(sync, "credits");
		org.junit.Assert.assertTrue(credits.toString(), credits.containsKey("elder venator fang"));
		ClogUnlockParser.KillContext kill = TestViews.field(credits.get("elder venator fang"), "context");
		assertEquals("Maggot King", kill.boss);
	}

	@Test
	public void aDropOfAnItemYourLogHoldsCountsOnceMoreOnTheMainGameOnly() throws Exception
	{
		// Each NPC drop reaches the log as its slot (a noted drop as its item), counted by its stack, and the panel shows
		// it. A League's drops are the League character's.
		ClogIndex index = mock(ClogIndex.class);
		when(index.isParsed()).thenReturn(true);
		when(index.canonicalItemId(anyInt())).thenAnswer(call -> call.getArgument(0));
		when(index.canonicalItemId(13273)).thenReturn(25624);
		when(index.categoryKeysForItem(12922)).thenReturn(List.of("zulrah"));
		when(index.categoryKeysForItem(25624)).thenReturn(List.of("abyssal_sire"));
		replace("clogIndex", index);
		net.runelite.client.game.ItemManager items = (net.runelite.client.game.ItemManager) field("itemManager");
		net.runelite.api.ItemComposition fang = mock(net.runelite.api.ItemComposition.class);
		when(fang.getName()).thenReturn("Tanzanite fang");
		when(items.getItemComposition(anyInt())).thenReturn(fang);
		when(items.canonicalize(anyInt())).thenAnswer(call -> call.getArgument(0));
		when(items.canonicalize(12923)).thenReturn(12922);
		when(localClogCache.addLiveDupe(any(), anyInt(), anyInt(), any())).thenReturn(true);
		net.runelite.api.NPCComposition zulrah = mock(net.runelite.api.NPCComposition.class);
		when(zulrah.getName()).thenReturn("Zulrah");
		ticks(20);
		assertTrue(((WorldSession) field("world")).mainSettled());
		clearInvocations(panel, statusRow);

		// Every held item of a loot counts, an item the game files under another slot (an Unsired) as that slot.
		plugin.onServerNpcLoot(new net.runelite.client.events.ServerNpcLoot(zulrah,
			List.of(new net.runelite.client.game.ItemStack(12923, 2), new net.runelite.client.game.ItemStack(13273, 1))));
		drainEdt();
		verify(localClogCache).addLiveDupe(RSN, 12922, 2, List.of("zulrah"));
		verify(localClogCache).addLiveDupe(RSN, 25624, 1, List.of("abyssal_sire"));
		verify(panel).refreshLocalClog(RSN);
		verify(panel, never()).onWalkComplete(any());

		// Until a hop's world settles, its loot counts nowhere.
		clearInvocations(localClogCache, panel, statusRow);
		hop();
		ticks(1);
		plugin.onServerNpcLoot(new net.runelite.client.events.ServerNpcLoot(zulrah,
			List.of(new net.runelite.client.game.ItemStack(12923, 1))));
		drainEdt();
		verify(localClogCache, never()).addLiveDupe(any(), anyInt(), anyInt(), any());
		ticks(20);

		clearInvocations(localClogCache, panel, statusRow);
		LocalClogCache league = announceLeague();
		when(league.addLiveDupe(any(), anyInt(), anyInt(), any())).thenReturn(true);
		hop();
		ticks(20);
		plugin.onServerNpcLoot(new net.runelite.client.events.ServerNpcLoot(zulrah,
			List.of(new net.runelite.client.game.ItemStack(12923, 1))));
		drainEdt();
		assertTrue(((WorldSession) field("world")).settled());
		verify(localClogCache, never()).addLiveDupe(any(), anyInt(), anyInt(), any());
		verify(league, never()).addLiveDupe(any(), anyInt(), anyInt(), any());
		verify(panel, never()).refreshLocalClog(any());

		// A Hardcore World is the main game's, its log the same store: its drops count.
		when(((KillclogService) field("killclogService")).activeLeague()).thenReturn(null);
		world(net.runelite.api.WorldType.MEMBERS, net.runelite.api.WorldType.HARDCORE_MAIN);
		hop();
		ticks(20);
		plugin.onServerNpcLoot(new net.runelite.client.events.ServerNpcLoot(zulrah,
			List.of(new net.runelite.client.game.ItemStack(12923, 1))));
		drainEdt();
		verify(localClogCache).addLiveDupe(RSN, 12922, 1, List.of("zulrah"));
	}

	@Test
	public void aDropTheCacheDoesNotCountLeavesThePanelAlone() throws Exception
	{
		ClogIndex index = mock(ClogIndex.class);
		when(index.isParsed()).thenReturn(true);
		replace("clogIndex", index);
		net.runelite.api.ItemComposition bones = mock(net.runelite.api.ItemComposition.class);
		when(bones.getName()).thenReturn("Bones");
		when(((net.runelite.client.game.ItemManager) field("itemManager")).getItemComposition(anyInt())).thenReturn(bones);
		net.runelite.api.NPCComposition goblin = mock(net.runelite.api.NPCComposition.class);
		when(goblin.getName()).thenReturn("Goblin");
		ticks(20);
		clearInvocations(panel, statusRow);
		plugin.onServerNpcLoot(new net.runelite.client.events.ServerNpcLoot(goblin,
			List.of(new net.runelite.client.game.ItemStack(526, 1))));
		drainEdt();
		verify(panel, never()).refreshLocalClog(any());
	}

	@Test
	public void theLastKillEndsWithItsAccountAndWithThePlugin() throws Exception
	{
		// 11/15 reviews: the login screen forgets the kill, so the next account's unlocks never take it, and so does a
		// disable: RuneLite re-enables the same instance, maybe on another account.
		LiveClogSync sync = (LiveClogSync) field("liveClogSync");
		sync.rememberKill(new ClogUnlockParser.KillContext("Maggot King", 603), 1000);
		sync.credit("Maggot King", List.of("Elder venator fang"), 1000);
		logout();
		assertForgotten(sync);

		sync.rememberKill(new ClogUnlockParser.KillContext("Maggot King", 604), 1100);
		sync.credit("Maggot King", List.of("Elder venator fang"), 1100);
		plugin.shutDown();
		drainEdt();
		assertForgotten(sync);
		plugin.startUp();
	}

	@Test
	public void aHopIntoAnotherGameLeavesTheLastOnesKillsBehind() throws Exception
	{
		LiveClogSync sync = (LiveClogSync) field("liveClogSync");
		ticks(1);
		sync.rememberKill(new ClogUnlockParser.KillContext("Maggot King", 603), 1000);
		sync.credit("Maggot King", List.of("Elder venator fang"), 1000);
		// A hop inside the same game keeps them: the drop can still be on its way.
		hop();
		ticks(1);
		org.junit.Assert.assertNotNull(TestViews.field(sync, "last"));

		announceLeague();
		hop();
		ticks(1);
		assertForgotten(sync);
	}

	@Test
	public void aHopOntoAHardcoreWorldLeavesTheMainGamesKillsBehind() throws Exception
	{
		LiveClogSync sync = (LiveClogSync) field("liveClogSync");
		ticks(1);
		sync.rememberKill(new ClogUnlockParser.KillContext("Maggot King", 603), 1000);
		world(net.runelite.api.WorldType.MEMBERS, net.runelite.api.WorldType.HARDCORE_MAIN);
		hop();
		ticks(1);
		assertForgotten(sync);
	}

	// Every hop dropped it, a hop inside the same game too, where the item then waited for the next reading of the
	// log and came back without its moment or its kill.
	@Test
	public void anUnlockHeardJustBeforeAHopLandsOnlyInItsOwnGamesLog() throws Exception
	{
		LiveClogSync live = mock(LiveClogSync.class);
		replace("liveClogSync", live);
		ticks(1);
		unlockMessage();
		hop();
		tickAndRunUnlocks();
		verify(live).handleUnlock(any(), anyInt(), anyInt(), any(), any(), any(), eq(localClogCache), any(), any(), anyBoolean());

		unlockMessage();
		world(net.runelite.api.WorldType.MEMBERS, net.runelite.api.WorldType.HARDCORE_MAIN);
		hop();
		tickAndRunUnlocks();
		unlockMessage();
		announceLeague();
		hop();
		tickAndRunUnlocks();
		verify(live, times(1)).handleUnlock(any(), anyInt(), anyInt(), any(), any(), any(), any(), any(), any(), anyBoolean());
	}

	// An unlock heard before any tick said which game this is belongs to none of them.
	@Test
	public void anUnlockHeardBeforeTheGameIsKnownIsLeftBehindByAHop() throws Exception
	{
		LiveClogSync live = mock(LiveClogSync.class);
		replace("liveClogSync", live);
		replace("game", null);
		unlockMessage();
		hop();
		tickAndRunUnlocks();
		verify(live, never()).handleUnlock(any(), anyInt(), anyInt(), any(), any(), any(), any(), any(), any(), anyBoolean());
	}

	private static void assertForgotten(LiveClogSync sync)
	{
		org.junit.Assert.assertNull(TestViews.field(sync, "last"));
		org.junit.Assert.assertTrue(TestViews.<java.util.Map<?, ?>>field(sync, "kills").isEmpty());
		org.junit.Assert.assertTrue(TestViews.<java.util.Map<?, ?>>field(sync, "credits").isEmpty());
	}

	@Test
	public void aReEnableKeepsTheRealAppearanceTheGameLastSent() throws Exception
	{
		plugin.shutDown();
		plugin.startUp();
		verify(appearance, never()).clearOriginalAppearance();
		// A logout still drops it.
		logout();
		verify(appearance).clearOriginalAppearance();
	}

	@Test
	public void shutDownDropsAScheduledPush() throws Exception
	{
		syncHandler.run();
		runClient();
		assertEquals(1, executor.live());
		plugin.shutDown();
		assertEquals(0, executor.live());
		settle();
		assertTrue(syncs.isEmpty());
	}

	private void world(net.runelite.api.WorldType first, net.runelite.api.WorldType... rest)
	{
		when(client.getWorldType()).thenReturn(java.util.EnumSet.of(first, rest));
	}

	private void ticks(int count)
	{
		for (int i = 0; i < count; i++)
		{
			plugin.onGameTick(new net.runelite.api.events.GameTick());
		}
	}

	private void varp(int id)
	{
		net.runelite.api.events.VarbitChanged event = new net.runelite.api.events.VarbitChanged();
		event.setVarpId(id);
		plugin.onVarbitChanged(event);
	}

	private AccountType sentType(int call)
	{
		ArgumentCaptor<AccountType> type = ArgumentCaptor.forClass(AccountType.class);
		verify(syncService, times(call)).syncCollectionLog(any(),  type.capture(),  any(),  any(),  any(),  anyInt(),
			any(),  any(),  anyLong(),  anyBoolean(),  any());
		return type.getAllValues().get(call - 1);
	}

	@Test
	public void onALeagueWorldNothingSyncsOrPublishes() throws Exception
	{
		world(net.runelite.api.WorldType.SEASONAL, net.runelite.api.WorldType.MEMBERS);
		syncHandler.run();
		settle();
		publishHandler.run();
		settle();
		assertTrue(syncs.isEmpty());
		assertTrue(publishes.isEmpty());
	}

	@Test
	public void theAccountTypeIsSentOnlyOnceTheMainWorldHasSettled() throws Exception
	{
		syncHandler.run();
		settle();
		org.junit.Assert.assertNull("an unsettled reading is never sent", sentType(1));
		syncs.get(0).complete(new SyncService.SyncResult(true, false, "Synced"));
		ticks(10);
		syncHandler.run();
		settle();
		assertEquals(AccountType.REGULAR, sentType(2));
		syncs.get(1).complete(new SyncService.SyncResult(true, false, "Synced"));
		net.runelite.api.events.VarbitChanged changed = new net.runelite.api.events.VarbitChanged();
		changed.setVarbitId(net.runelite.api.gameval.VarbitID.IRONMAN);
		plugin.onVarbitChanged(changed);
		ticks(9);
		syncHandler.run();
		settle();
		org.junit.Assert.assertNull("a type change settles again first", sentType(3));
	}

	@Test
	public void countersAndCombatAchievementsWaitForASettledMainWorld() throws Exception
	{
		LocalCaCache caCache = (LocalCaCache) field("localCaCache");
		when(localClogCache.hasDataFor(RSN)).thenReturn(true);
		when(client.getVarpValue(VarPlayerID.COLLECTION_COUNT)).thenReturn(5);
		when(client.getVarpValue(VarPlayerID.COLLECTION_COUNT_MAX)).thenReturn(10);
		varp(VarPlayerID.COLLECTION_COUNT);
		// A task done before the world settles asks for a read, which still waits.
		net.runelite.api.events.VarbitChanged done = new net.runelite.api.events.VarbitChanged();
		done.setVarbitId(CombatAchievementTier.EASY.completedVarbit);
		plugin.onVarbitChanged(done);
		ticks(9);
		verify(localClogCache, never()).updateTotalsUpward(any(), anyInt(), anyInt());
		verify(caCache, never()).cacheResult(any(), anyLong(), any(), any(), anyInt());
		ticks(1);
		verify(localClogCache).updateTotalsUpward(RSN, 5, 10);
		verify(caCache).cacheResult(eq(RSN), anyLong(), any(), any(), anyInt());
		world(net.runelite.api.WorldType.SEASONAL);
		varp(VarPlayerID.COLLECTION_COUNT);
		ticks(20);
		verify(localClogCache).updateTotalsUpward(RSN, 5, 10);
		verify(caCache).cacheResult(eq(RSN), anyLong(), any(), any(), anyInt());
	}

	/** A task done reads your Combat Achievements again from the task's own varp, once, on the next tick (2.9.0). */
	@Test
	public void aTaskDoneReadsYourCombatAchievementsAgainFromItsOwnVarp() throws Exception
	{
		LocalCaCache caCache = (LocalCaCache) field("localCaCache");
		ticks(10);
		clearInvocations(caCache);
		varp(VarPlayerID.CA_TASK_COMPLETED_5);
		varp(VarPlayerID.CA_TASK_COMPLETED_20);
		verify(caCache, never()).cacheResult(any(), anyLong(), any(), any(), anyInt());
		ticks(3);
		verify(caCache).cacheResult(eq(RSN), anyLong(), any(), any(), anyInt());
		varp(VarPlayerID.COLLECTION_COUNT);
		ticks(3);
		verify(caCache).cacheResult(eq(RSN), anyLong(), any(), any(), anyInt());
	}

	/** A League world's Combat Achievements are the League character's: they're never read as your own (2.8.3). */
	@Test
	public void aLeagueWorldsCombatAchievementsAreNeverRead() throws Exception
	{
		LocalCaCache caCache = (LocalCaCache) field("localCaCache");
		// On the League the server announced, the world settles as the League's, so only the main game's check stands
		// between its counts and your own.
		announceLeague();
		ticks(20);
		assertTrue(((WorldSession) field("world")).settled());
		// A task done there moves the game's counts, which asks for a read.
		net.runelite.api.events.VarbitChanged done = new net.runelite.api.events.VarbitChanged();
		done.setVarbitId(CombatAchievementTier.EASY.completedVarbit);
		plugin.onVarbitChanged(done);
		ticks(1);
		verify(caCache, never()).cacheResult(any(), anyLong(), any(), any(), anyInt());
	}

	/** Your Combat Achievements reading is the login's that read it: each login, and each logout, hands the cache its session. */
	@Test
	public void eachLoginHandsTheCombatAchievementsItsSession() throws Exception
	{
		LocalCaCache caCache = (LocalCaCache) field("localCaCache");
		verify(caCache).serve(org.mockito.ArgumentMatchers.argThat(session -> session.loggedIn()
			&& RSN.equals(session.getName()) && session.getAccountHash() == HASH));
		gameState = GameState.LOGIN_SCREEN;
		((SessionTracker) field("sessions")).update(client);
		verify(caCache).serve(org.mockito.ArgumentMatchers.argThat(session -> !session.loggedIn()));
	}

	/**
	 * The game tick's order, written down: the world settles (the counters and CA tiers it held back), the account
	 * takes up its own log, that log's name-change line, the CA read, and last the automatic lookup, which reads what
	 * every step before it decided. One tick, so the order is one list in the plugin rather than a priority on each
	 * of eight subscribers.
	 */
	@Test
	public void theTicksStepsRunInTheOrderTheyDependOn() throws Exception
	{
		LocalCaCache caCache = (LocalCaCache) field("localCaCache");
		boolean[] ready = {false};
		when(localClogCache.serve(any())).thenAnswer(invocation -> ready[0]);
		when(localClogCache.hasDataFor(RSN)).thenReturn(true);
		when(client.getVarpValue(VarPlayerID.COLLECTION_COUNT)).thenReturn(5);
		when(client.getVarpValue(VarPlayerID.COLLECTION_COUNT_MAX)).thenReturn(10);
		((ClogSessionState) field("sessionState")).requestAutoLookup(true);
		ticks(9);
		verify(localClogCache, never()).updateTotalsUpward(any(), anyInt(), anyInt());
		verify(statusRow, never()).setControls(any());

		// The tick the world settles on is the one the account's log is ready on, and the name it wore before shows.
		ready[0] = true;
		when(localClogCache.consumeRenameNotice()).thenReturn("Old Name", (String) null);
		clearInvocations(localClogCache, chatNotifier, caCache, panel, statusRow);
		ticks(1);
		org.mockito.InOrder order = org.mockito.Mockito.inOrder(localClogCache, chatNotifier, caCache, panel, statusRow);
		order.verify(localClogCache).updateTotalsUpward(RSN, 5, 10);
		order.verify(statusRow).setControls(any());
		order.verify(localClogCache).consumeRenameNotice();
		order.verify(chatNotifier).send(ChatNotice.SYNC_RESULT,
			"Kill Clog followed your name change from 'Old Name' - your Collection Log came along.");
		order.verify(caCache).cacheResult(eq(RSN), anyLong(), any(), any(), anyInt());
		order.verify(localClogCache).serve(any());
		order.verify(statusRow).setControls(any());
	}

	/** The login's lookup of you starts before the world settles; the tiers read once it has are handed to it. */
	@Test
	public void theGamesCombatAchievementsAreHandedToThePanelWhenRead() throws Exception
	{
		when(localClogCache.serve(any())).thenReturn(true);
		((ClogSessionState) field("sessionState")).requestAutoLookup(true);
		ticks(9);
		SwingUtilities.invokeAndWait(() ->
		{
		});
		verify(panel).doLookup();
		verify(panel, never()).onOwnCaRead(any());
		ticks(1);
		SwingUtilities.invokeAndWait(() ->
		{
		});
		verify(panel).onOwnCaRead(RSN);
		// One reading, handed over once: nothing reads the game again until a tier's varbit moves.
		ticks(5);
		SwingUtilities.invokeAndWait(() ->
		{
		});
		verify(panel).onOwnCaRead(RSN);
	}

	/** An empty log that's set up (a new account, a fresh Hardcore Worlds run) is ready at login and catches up. */
	@Test
	public void anEmptySetUpLogIsReadyAtLoginAndPushesOnce() throws Exception
	{
		when(localClogCache.serve(any())).thenReturn(true);
		when(localClogCache.ownLogReady(RSN)).thenReturn(true);
		when(localClogCache.ownLogHasItems(RSN)).thenReturn(false);
		((ClogSessionState) field("sessionState")).requestAutoLookup(true);
		ticks(10);
		verify(statusRow, never()).setControls(PanelStatusRow.Controls.LOCKED);
		verify(statusRow, times(2)).setControls(PanelStatusRow.Controls.READY);
		settle();
		assertEquals("the login's catch-up push", 1, syncs.size());
	}

	/** A count read off the player's own log page goes to their main log, once the world has settled, and no League's. */
	@Test
	public void aPageCountIsKeptOnlyOnASettledMainWorld() throws Exception
	{
		java.lang.reflect.Method read = KillClogPlugin.class.getDeclaredMethod("pageCountRead", String.class, int.class);
		read.setAccessible(true);
		ticks(9);
		read.invoke(plugin, "Revenant kills", 57);
		verify(localClogCache, never()).setPageCount(any(), any(), anyInt());
		ticks(1);
		org.mockito.Mockito.clearInvocations(panel, statusRow);
		read.invoke(plugin, "Revenant kills", 57);
		verify(localClogCache).setPageCount(RSN, "Revenant kills", 57);
		SwingUtilities.invokeAndWait(() ->
		{
		});
		verify(panel).onWalkComplete(RSN);
		// The page guard reads the count the main log holds (ClogPbs, the page before's own).
		java.lang.reflect.Method held = KillClogPlugin.class.getDeclaredMethod("heldPageCount", String.class);
		held.setAccessible(true);
		when(localClogCache.pageCount(RSN, "Revenant kills")).thenReturn(57);
		assertEquals(57, held.invoke(plugin, "Revenant kills"));
		LocalClogCache league = announceLeague();
		ticks(10);
		read.invoke(plugin, "Revenant kills", 60);
		verify(localClogCache, never()).setPageCount(RSN, "Revenant kills", 60);
		verify(league, never()).setPageCount(any(), any(), anyInt());
	}

	/** A page's own time, read as its page draws, waits for the page to stand alone and is kept by the game tick. */
	@Test
	public void aPagesReadingIsKeptAtTheGameTick()
	{
		net.runelite.api.widgets.Widget[] lines = new net.runelite.api.widgets.Widget[3];
		String[] text = {"Vorkath", "Obtained: <col=ffff00>5/6</col>", "Personal Best: <col=ffffff>1:02.40</col>"};
		for (int i = 0; i < lines.length; i++)
		{
			lines[i] = mock(net.runelite.api.widgets.Widget.class);
			when(lines[i].getText()).thenReturn(text[i]);
		}
		net.runelite.api.widgets.Widget header = mock(net.runelite.api.widgets.Widget.class);
		when(header.getDynamicChildren()).thenReturn(lines);
		when(client.getWidget(net.runelite.api.gameval.InterfaceID.Collection.HEADER_TEXT)).thenReturn(header);
		when(client.getGameCycle()).thenReturn(1000);
		when(client.getVarpValue(net.runelite.api.gameval.VarPlayerID.COLLECTION_PERSONAL_BEST_TRANSMIT)).thenReturn(104);
		varp(net.runelite.api.gameval.VarPlayerID.COLLECTION_PERSONAL_BEST_TRANSMIT);
		plugin.onScriptPostFired(new net.runelite.api.events.ScriptPostFired(net.runelite.api.ScriptID.COLLECTION_DRAW_LIST));
		verify(configManager, never()).setRSProfileConfiguration(eq("killclog"), eq("pagepb.vorkath"), any());
		// Nothing else drawn or sent: only the game tick, half a second on, can keep it.
		when(client.getGameCycle()).thenReturn(1030);
		ticks(1);
		verify(configManager).setRSProfileConfiguration("killclog", "pagepb.vorkath", 62.4);
	}

	private void unlockMessage() throws Exception
	{
		net.runelite.api.events.ChatMessage unlock = new net.runelite.api.events.ChatMessage();
		unlock.setType(net.runelite.api.ChatMessageType.GAMEMESSAGE);
		unlock.setMessage("New item added to your collection log: Twisted bow");
		plugin.onChatMessage(unlock);
		settle();
	}

	/** The tick an unlock heard before it runs after (onGameTick hands it to the client thread). */
	private void tickAndRunUnlocks() throws Exception
	{
		ticks(1);
		settle();
	}

	@Test
	public void anUnlockRunsAtTheTicksEndAfterTheGamesLootCredit() throws Exception
	{
		// 11/15 review: a chat line can be handled a client cycle before the tick's credit is posted, and an unlock read
		// before its credit would take its page's boss kill for a plain monster's drop.
		LiveClogSync live = mock(LiveClogSync.class);
		replace("liveClogSync", live);
		net.runelite.api.events.ChatMessage unlock = new net.runelite.api.events.ChatMessage();
		unlock.setType(net.runelite.api.ChatMessageType.GAMEMESSAGE);
		unlock.setMessage("New item added to your collection log: Twisted bow");
		plugin.onChatMessage(unlock);
		settle();
		verify(live, never()).handleUnlock(any(), anyInt(), anyInt(), any(), any(), any(), any(), any(), any(), anyBoolean());
		// The game tick hands it to the client thread, which runs it after every subscriber to the tick, LootManager's
		// credit among them (Hooks.tick).
		ticks(1);
		verify(live, never()).handleUnlock(any(), anyInt(), anyInt(), any(), any(), any(), any(), any(), any(), anyBoolean());
		settle();
		verify(live).handleUnlock(eq("Twisted bow"), eq(-1), eq(-1), any(), any(), any(), any(), any(), any(), anyBoolean());

		// An unlock not yet run when the account ends never runs for the next.
		plugin.onChatMessage(unlock);
		logout();
		gameState = net.runelite.api.GameState.LOGGED_IN;
		ticks(1);
		settle();
		verify(live).handleUnlock(any(), anyInt(), anyInt(), any(), any(), any(), any(), any(), any(), anyBoolean());

		// Nor when the plugin stops: RuneLite starts the same instance again, maybe on another account. One heard after
		// the start still runs.
		plugin.onChatMessage(unlock);
		plugin.shutDown();
		drainEdt();
		plugin.startUp();
		ticks(1);
		settle();
		verify(live).handleUnlock(any(), anyInt(), anyInt(), any(), any(), any(), any(), any(), any(), anyBoolean());
		plugin.onChatMessage(unlock);
		ticks(1);
		settle();
		verify(live, times(2)).handleUnlock(any(), anyInt(), anyInt(), any(), any(), any(), any(), any(), any(),
			anyBoolean());
	}

	@Test
	public void everyUnlockHeardInATickRunsAtItsEndTheClanBroadcastsToo() throws Exception
	{
		// 11/15 review: the clan broadcast is the only unlock line for players with popup-only notifications, so it
		// waits for the tick's loot credit as the game's own line does, and a tick that hears two runs both.
		LiveClogSync live = mock(LiveClogSync.class);
		replace("liveClogSync", live);
		net.runelite.api.events.ChatMessage broadcast = new net.runelite.api.events.ChatMessage();
		broadcast.setType(net.runelite.api.ChatMessageType.CLAN_MESSAGE);
		broadcast.setMessage(RSN + " received a new collection log item: Elder maul (12/1600)");
		plugin.onChatMessage(broadcast);
		unlockMessage();
		verify(live, never()).handleUnlock(any(), anyInt(), anyInt(), any(), any(), any(), any(), any(), any(), anyBoolean());
		tickAndRunUnlocks();
		verify(live).handleUnlock(eq("Elder maul"), eq(12), eq(1600), any(), any(), any(), any(), any(), any(),
			anyBoolean());
		verify(live).handleUnlock(eq("Twisted bow"), eq(-1), eq(-1), any(), any(), any(), any(), any(), any(), anyBoolean());
	}

	@Test
	public void yourOwnChatNeverRerunsYourLookup() throws Exception
	{
		LiveClogSync live = mock(LiveClogSync.class);
		replace("liveClogSync", live);
		when(panel.getDisplayedRsn()).thenReturn(RSN);
		for (net.runelite.api.ChatMessageType type : new net.runelite.api.ChatMessageType[]{
			net.runelite.api.ChatMessageType.PUBLICCHAT, net.runelite.api.ChatMessageType.PRIVATECHATOUT})
		{
			net.runelite.api.events.ChatMessage said = new net.runelite.api.events.ChatMessage();
			said.setType(type);
			// A private message carries the name it went to.
			said.setName(type == net.runelite.api.ChatMessageType.PUBLICCHAT ? RSN : "Friend");
			said.setMessage("hello");
			plugin.onChatMessage(said);
		}
		settle();
		verify(panel, never()).doLookup();
		// A new Collection Log item still updates the panel, through the unlock.
		unlockMessage();
		tickAndRunUnlocks();
		verify(live).handleUnlock(eq("Twisted bow"), eq(-1), eq(-1), any(), any(), any(), eq(localClogCache), any(), any(),
			anyBoolean());
		verify(panel, never()).doLookup();
	}

	@Test
	public void anUnknownWorldsUnlockReachesNoLog() throws Exception
	{
		LiveClogSync live = mock(LiveClogSync.class);
		replace("liveClogSync", live);
		world(net.runelite.api.WorldType.SEASONAL);
		unlockMessage();
		tickAndRunUnlocks();
		verify(live, never()).handleUnlock(any(), anyInt(), anyInt(), any(), any(), any(), any(), any(), any(), anyBoolean());
		world(net.runelite.api.WorldType.MEMBERS);
		unlockMessage();
		tickAndRunUnlocks();
		verify(live).handleUnlock(any(), anyInt(), anyInt(), any(), any(), any(), eq(localClogCache), any(), any(), eq(false));
		ticks(10);
		unlockMessage();
		tickAndRunUnlocks();
		verify(live).handleUnlock(any(), anyInt(), anyInt(), any(), any(), any(), eq(localClogCache), any(), any(), eq(true));
	}

	@Test
	public void theCollectionLogWalkRunsOnlyOnTheMainGame() throws Exception
	{
		// The walk reads the obtained counter every tick; nothing else here does without a local log.
		world(net.runelite.api.WorldType.SEASONAL);
		ticks(3);
		verify(client, never()).getVarpValue(VarPlayerID.COLLECTION_COUNT);
		world(net.runelite.api.WorldType.MEMBERS);
		ticks(1);
		verify(client).getVarpValue(VarPlayerID.COLLECTION_COUNT);
	}

	@Test
	public void theLoginReadsTheTaskListsBeforeWorkingOutTheCatalogFromThem() throws Exception
	{
		logout();
		int threshold = 0;
		for (CombatAchievementTier tier : CombatAchievementTier.values())
		{
			threshold += tier.totalTasks * tier.pointsPerTask;
			when(client.getVarbitValue(tier.thresholdVarbit)).thenReturn(threshold);
		}
		// The game's lists: one Master task, which a group of up to four is spared.
		net.runelite.api.EnumComposition none = mock(net.runelite.api.EnumComposition.class);
		when(none.getKeys()).thenReturn(new int[0]);
		when(client.getEnum(anyInt())).thenReturn(none);
		net.runelite.api.EnumComposition master = mock(net.runelite.api.EnumComposition.class);
		when(master.getKeys()).thenReturn(new int[]{0});
		when(master.getIntValue(0)).thenReturn(100);
		when(client.getEnum(3985)).thenReturn(master);
		net.runelite.api.StructComposition task = mock(net.runelite.api.StructComposition.class);
		when(task.getIntValue(1306)).thenReturn(7);
		when(task.getIntValue(1312)).thenReturn(55);
		when(task.getIntValue(1425)).thenReturn(4);
		when(client.getStructComposition(100)).thenReturn(task);
		loggedIn();
		// Read the other way round, the login's catalog counts no group's spared tasks until its next reading.
		CaCatalog catalog = TestViews.field(plugin, "caCatalog");
		assertEquals(CombatAchievementTier.MASTER.totalTasks - 1,
			(int) catalog.totals(4).get(CombatAchievementTier.MASTER));
	}

	@Test
	public void aLoginStraightOntoALeagueWorldLeavesTheMainStoreToTheMainGame() throws Exception
	{
		logout();
		LocalClogCache league = announceLeague();
		loggedIn();
		ticks(1);
		verify(league, atLeastOnce()).serve(you());
		verify(localClogCache, never()).serve(you());

		// A hop to the main game: the main store takes up the same login.
		world(net.runelite.api.WorldType.MEMBERS);
		hop();
		ticks(1);
		verify(localClogCache, atLeastOnce()).serve(you());
	}

	@Test
	public void aCharacterRequestWithdrawnWhileItHandsOverToASyncNeverPublishesForTheNextLogin() throws Exception
	{
		publishHandler.run();
		settle();
		assertEquals(1, publishes.size());

		// The answer "sync first" lands on another thread and passes its checks; then the player logs out and another
		// account logs in before it hands over.
		java.util.concurrent.CountDownLatch checked = new java.util.concurrent.CountDownLatch(1);
		java.util.concurrent.CountDownLatch resume = new java.util.concurrent.CountDownLatch(1);
		java.util.concurrent.atomic.AtomicInteger reads = new java.util.concurrent.atomic.AtomicInteger();
		KillClogConfig held = mock(KillClogConfig.class);
		when(held.killclogSync()).thenReturn(true);
		when(held.automaticSync()).thenReturn(true);
		when(held.characterModel()).thenAnswer(invocation ->
		{
			if (!SwingUtilities.isEventDispatchThread() && reads.incrementAndGet() == 1)
			{
				checked.countDown();
				assertTrue(resume.await(5, TimeUnit.SECONDS));
			}
			return true;
		});
		Object publication = field("publication");
		Field config = PublicationCoordinator.class.getDeclaredField("config");
		config.setAccessible(true);
		config.set(publication, held);
		CompletableFuture<Void> answer = CompletableFuture.runAsync(() -> publishes.get(0).complete(
			new ProfileAppearanceService.PublishResult(ProfileAppearanceService.Outcome.PROFILE_REQUIRED, null)));
		assertTrue(checked.await(5, TimeUnit.SECONDS));
		logout();
		Player next = mock(Player.class);
		when(next.getName()).thenReturn("Other");
		when(client.getLocalPlayer()).thenReturn(next);
		when(client.getAccountHash()).thenReturn(HASH + 1);
		login();
		resume.countDown();
		answer.get(5, TimeUnit.SECONDS);
		settle();
		for (CompletableFuture<SyncService.SyncResult> sync : new ArrayList<>(syncs))
		{
			sync.complete(new SyncService.SyncResult(true, false, "Synced"));
		}
		settle();
		verify(appearance, times(1)).publishCurrent(any(), any());
	}

	@Test
	public void aPublishRetriedAfterItsSyncNeverActsForTheNextLogin() throws Exception
	{
		publishHandler.run();
		settle();
		publishes.get(0).complete(new ProfileAppearanceService.PublishResult(ProfileAppearanceService.Outcome.PROFILE_REQUIRED, null));
		settle();
		assertEquals(1, syncs.size());
		syncs.get(0).complete(new SyncService.SyncResult(true, false, "Synced"));
		// Only the delayed retry waits on the scheduler now.
		drainEdt();

		// The retry passes its own check on the scheduler's thread; then the player logs out and another logs in.
		java.util.concurrent.CountDownLatch checked = new java.util.concurrent.CountDownLatch(1);
		java.util.concurrent.CountDownLatch resume = new java.util.concurrent.CountDownLatch(1);
		java.util.concurrent.atomic.AtomicBoolean first = new java.util.concurrent.atomic.AtomicBoolean(true);
		KillClogConfig held = mock(KillClogConfig.class);
		when(held.killclogSync()).thenReturn(true);
		when(held.automaticSync()).thenReturn(true);
		when(held.characterModel()).thenAnswer(invocation ->
		{
			if (!SwingUtilities.isEventDispatchThread() && first.compareAndSet(true, false))
			{
				checked.countDown();
				assertTrue(resume.await(5, TimeUnit.SECONDS));
			}
			return true;
		});
		Field config = PublicationCoordinator.class.getDeclaredField("config");
		config.setAccessible(true);
		config.set(field("publication"), held);
		CompletableFuture<Void> retry = CompletableFuture.runAsync(executor::runAll);
		try
		{
			assertTrue(checked.await(5, TimeUnit.SECONDS));
			logout();
			Player next = mock(Player.class);
			when(next.getName()).thenReturn("Other");
			when(client.getLocalPlayer()).thenReturn(next);
			when(client.getAccountHash()).thenReturn(HASH + 1);
			login();
		}
		finally
		{
			resume.countDown();
		}
		retry.get(5, TimeUnit.SECONDS);
		settle();
		verify(appearance, times(1)).publishCurrent(any(), any());
	}

	// Work begun in one login never acts for the next: each case holds the work between a check and what it allows,
	// while the player logs out and another account logs in.

	@Test
	public void aPublishPressedJustBeforeALogoutNeverActsForTheNextLogin() throws Exception
	{
		pressedThenNextAccount(publishHandler, true);
		assertEquals(0, publishes.size());
	}

	@Test
	public void aDeletePressedJustBeforeALogoutNeverActsForTheNextLogin() throws Exception
	{
		pressedThenNextAccount(deleteHandler, true);
		assertEquals(0, deletes.size());
	}

	@Test
	public void aSyncPressedJustBeforeALogoutNeverSyncsTheNextLogin() throws Exception
	{
		pressedThenNextAccount(syncHandler, false);
		assertEquals(0, syncs.size());
	}

	@Test
	public void anOptInJustBeforeALogoutNeverSyncsTheNextLogin() throws Exception
	{
		try (Hold hold = new Hold(1))
		{
			KillClogConfig held = held(hold, false);
			Field pluginConfig = KillClogPlugin.class.getDeclaredField("config");
			pluginConfig.setAccessible(true);
			pluginConfig.set(plugin, held);
			ConfigChanged optIn = new ConfigChanged();
			optIn.setGroup("killclog");
			optIn.setKey("killclogSync");
			CompletableFuture<Void> done = hold.onEdt(() -> plugin.onConfigChanged(optIn));
			hold.reached();
			nextAccount();
			hold.close();
			done.get(5, TimeUnit.SECONDS);
		}
		settle();
		assertEquals(0, syncs.size());
	}

	@Test
	public void aServerAdvisedRetryNeverSyncsTheNextLogin() throws Exception
	{
		syncHandler.run();
		settle();
		assertEquals(1, syncs.size());
		try (Hold hold = new Hold(1))
		{
			held(hold, false);
			CompletableFuture<Void> done = hold.onWorker(() ->
				syncs.get(0).complete(new SyncService.SyncResult(false, false, "Busy", true, 2)));
			hold.reached();
			nextAccount();
			hold.close();
			done.get(5, TimeUnit.SECONDS);
		}
		settle();
		assertEquals(1, syncs.size());
	}

	@Test
	public void aQueuedSyncNeverRunsForTheNextLogin() throws Exception
	{
		syncHandler.run();
		settle();
		syncHandler.run();
		settle();
		assertEquals("the second press waits behind the first", 1, syncs.size());
		try (Hold hold = new Hold(2))
		{
			held(hold, false);
			CompletableFuture<Void> done = hold.onWorker(() ->
				syncs.get(0).complete(new SyncService.SyncResult(true, false, "Synced")));
			hold.reached();
			nextAccount();
			hold.close();
			done.get(5, TimeUnit.SECONDS);
		}
		settle();
		assertEquals(1, syncs.size());
	}

	@Test
	public void aStaleCharacterAnswerNeverFreesTheNextLoginsRequest() throws Exception
	{
		publishHandler.run();
		settle();
		nextAccount();
		publishHandler.run();
		settle();
		assertEquals("the next login's own request goes", 2, publishes.size());
		// The old login's answer lands after the new request began: the new one still holds the one-at-a-time slot.
		publishes.get(0).complete(new ProfileAppearanceService.PublishResult(ProfileAppearanceService.Outcome.PUBLISHED, null));
		settle();
		publishHandler.run();
		settle();
		assertEquals(2, publishes.size());
	}

	@Test
	public void aSyncsChatLineNeverReachesTheNextLogin() throws Exception
	{
		syncHandler.run();
		settle();
		clearInvocations(chatNotifier);
		syncs.get(0).complete(new SyncService.SyncResult(true, false, "Synced"));
		nextAccount();
		settle();
		verify(chatNotifier, never()).send(ChatNotice.SYNC_RESULT, "Synced");
	}

	@Test
	public void turningAutomaticSyncOffTakesDownTheSyncInTheAir() throws Exception
	{
		when(localClogCache.ownLogReadyForActive()).thenReturn(true);
		captureListener.run();
		settle();
		assertEquals(1, syncs.size());
		config.automatic = false;
		configChanged("automaticSync");
		syncs.get(0).complete(new SyncService.SyncResult(true, false, "Synced"));
		settle();
		verify(statusRow).resetSyncFeedback();
	}

	// A character request waits only on its own sync, which only it ends, and that sync always ends it.

	@Test
	public void aLoginTheServerTurnedAwayStillGivesALaterCharacterItsSync() throws Exception
	{
		syncHandler.run();
		settle();
		syncs.get(0).complete(SyncService.SyncResult.stopping("Update required"));
		settle();
		profileRequired(0);
		assertEquals("the character's own sync goes as a click's would", 2, syncs.size());
	}

	@Test
	public void aRetryFromAnEndedLoginNeverCancelsTheNextLoginsClick() throws Exception
	{
		syncHandler.run();
		settle();
		try (Hold hold = new Hold(1))
		{
			held(hold, false);
			CompletableFuture<Void> done = hold.onWorker(() ->
				syncs.get(0).complete(new SyncService.SyncResult(false, false, "Busy", true, 2)));
			hold.reached();
			nextAccount();
			syncHandler.run();
			runClient();
			hold.close();
			done.get(5, TimeUnit.SECONDS);
		}
		settle();
		assertEquals("the next login's click still goes", 2, syncs.size());
	}

	@Test
	public void anEarlierSyncNeverStandsInForTheNextCharactersOwn() throws Exception
	{
		profileRequired(0);
		assertEquals(1, syncs.size());
		nextAccount();
		// The next login's request waits on its own sync, queued behind the old one still in the air.
		profileRequired(1);
		assertEquals(1, syncs.size());
		syncs.get(0).complete(new SyncService.SyncResult(true, false, "Synced"));
		settle();
		assertEquals("its own sync goes", 2, syncs.size());
		assertFalse(syncs.get(1).isDone());
		assertEquals("the next character goes on only after its own sync", 2, publishes.size());
	}

	@Test
	public void turningAutomaticSyncOffWhileACharacterQueuesItsSyncKeepsThatSync() throws Exception
	{
		when(localClogCache.ownLogReadyForActive()).thenReturn(true);
		captureListener.run();
		settle();
		assertEquals(1, syncs.size());
		publishHandler.run();
		settle();
		config.automatic = false;
		Object publication = field("publication");
		Field gateField = PublicationCoordinator.class.getDeclaredField("syncGate");
		gateField.setAccessible(true);
		Object gate = gateField.get(publication);
		java.util.concurrent.atomic.AtomicReference<Thread> off = new java.util.concurrent.atomic.AtomicReference<>();
		CompletableFuture<Void> turnedOff;
		// Automatic sync goes off just as the character queues its sync behind the automatic push in the air.
		synchronized (gate)
		{
			turnedOff = CompletableFuture.runAsync(() ->
			{
				off.set(Thread.currentThread());
				((PublicationCoordinator) publication).cancelAutomaticSync();
			});
			long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
			while ((off.get() == null || off.get().getState() != Thread.State.BLOCKED) && System.nanoTime() < until)
			{
				Thread.yield();
			}
			assertEquals(Thread.State.BLOCKED, off.get().getState());
			publishes.get(0).complete(new ProfileAppearanceService.PublishResult(ProfileAppearanceService.Outcome.PROFILE_REQUIRED, null));
			settle();
		}
		turnedOff.get(5, TimeUnit.SECONDS);
		syncs.get(0).complete(new SyncService.SyncResult(true, false, "Synced"));
		settle();
		assertEquals("the character's own sync still goes", 2, syncs.size());
	}

	@Test
	public void turningAutomaticSyncOffDuringItsRetryTakesItsLineDown() throws Exception
	{
		when(localClogCache.ownLogReadyForActive()).thenReturn(true);
		captureListener.run();
		settle();
		syncs.get(0).complete(new SyncService.SyncResult(false, false, "Busy", true, 2));
		drainEdt();
		config.automatic = false;
		configChanged("automaticSync");
		settle();
		verify(statusRow).resetSyncFeedback();
		assertEquals("the retry never goes", 1, syncs.size());
	}

	// A push keeps everything it is through the gate's queue and a retry: its retry, its game, its character.

	@Test
	public void aRetryThatQueuesBehindAClickStaysTheOneRetry() throws Exception
	{
		syncHandler.run();
		settle();
		syncs.get(0).complete(busy());
		// A click while the retry waits on its timer goes as that retry: the one advised retry, spent.
		syncHandler.run();
		runClient();
		settle();
		assertEquals(2, syncs.size());
		syncs.get(1).complete(busy());
		settle();
		assertEquals("being the retry, it never retries again", 2, syncs.size());
	}

	@Test
	public void aCharacterRequestNeverLosesItsSyncToAnOlderRetry() throws Exception
	{
		// The first request's sync and a click merge while they wait on the timer.
		publishHandler.run();
		settle();
		publishes.get(0).complete(new ProfileAppearanceService.PublishResult(ProfileAppearanceService.Outcome.PROFILE_REQUIRED, null));
		runClient();
		syncHandler.run();
		runClient();
		settle();
		assertEquals(1, syncs.size());
		// The character setting off and on withdraws the first request; a second one waits on its own sync.
		config.character = false;
		configChanged("characterModel");
		config.character = true;
		configChanged("characterModel");
		publishHandler.run();
		settle();
		publishes.get(1).complete(new ProfileAppearanceService.PublishResult(ProfileAppearanceService.Outcome.PROFILE_REQUIRED, null));
		runClient();
		syncs.get(0).complete(busy());
		settle();
		assertEquals(2, syncs.size());
		syncs.get(1).complete(new SyncService.SyncResult(true, false, "Synced"));
		settle();
		assertEquals("the second request goes on after the retry that carried its sync", 3, publishes.size());
	}

	@Test
	public void aRetryIsForTheGameItsAttemptWasFor() throws Exception
	{
		((PublicationCoordinator) field("publication")).scheduleAutomaticSync();
		announceLeague();
		settle();
		assertEquals(List.of("demonic-pacts"), sentModes());
		world(net.runelite.api.WorldType.MEMBERS);
		ticks(1);
		syncs.get(0).complete(busy());
		settle();
		assertEquals(List.of("demonic-pacts", "demonic-pacts"), sentModes());
	}

	@Test
	public void aLaterMainGameClickIsNeverReplacedByAnEarlierLeagueRetry() throws Exception
	{
		announceLeague();
		syncHandler.run();
		settle();
		world(net.runelite.api.WorldType.MEMBERS);
		ticks(1);
		syncHandler.run();
		runClient();
		syncs.get(0).complete(busy());
		settle();
		assertTrue(sentModes().contains("main"));
	}

	@Test
	public void automaticSyncOffJustAsARetryIsDecidedLeavesNoRetryingLine() throws Exception
	{
		when(localClogCache.ownLogReadyForActive()).thenReturn(true);
		captureListener.run();
		settle();
		try (Hold hold = new Hold(1))
		{
			KillClogConfig held = held(hold, false);
			CompletableFuture<Void> done = hold.onWorker(() -> syncs.get(0).complete(busy()));
			hold.reached();
			when(held.automaticSync()).thenReturn(false);
			config.automatic = false;
			configChanged("automaticSync");
			hold.close();
			done.get(5, TimeUnit.SECONDS);
		}
		settle();
		verify(statusRow, never()).showSyncProgress(false, "retrying...", false);
		verify(statusRow, atLeastOnce()).resetSyncFeedback();
		assertEquals(1, syncs.size());
	}

	// Two pushes go as one the same way in whatever order they meet; a push that will not go ends what it began.

	@Test
	public void aLaterClickLeadsAnEarlierOneWaitingForTheSlot() throws Exception
	{
		syncHandler.run();
		settle();
		// A League click waits for the slot; then, back on the main game, a later click waits on its timer.
		announceLeague();
		ticks(1);
		syncHandler.run();
		runClient();
		executor.runAll();
		runClient();
		world(net.runelite.api.WorldType.MEMBERS);
		ticks(1);
		syncHandler.run();
		runClient();
		syncs.get(0).complete(new SyncService.SyncResult(true, false, "Synced"));
		settle();
		assertEquals(List.of("main", "main"), sentModes());
	}

	@Test
	public void aLateTimerFromAWithdrawnRequestNeverOverwritesTheNewerOnesSync() throws Exception
	{
		syncHandler.run();
		settle();
		publishHandler.run();
		settle();
		publishes.get(0).complete(new ProfileAppearanceService.PublishResult(ProfileAppearanceService.Outcome.PROFILE_REQUIRED, null));
		syncHandler.run();
		runClient();
		Runnable old = (Runnable) read(read(field("publication"), "pendingTimer"), "command");
		// The first request is withdrawn and a second one asks for its own sync; then the first's timer fires late.
		config.character = false;
		configChanged("characterModel");
		config.character = true;
		configChanged("characterModel");
		publishHandler.run();
		settle();
		publishes.get(1).complete(new ProfileAppearanceService.PublishResult(ProfileAppearanceService.Outcome.PROFILE_REQUIRED, null));
		settle();
		old.run();
		settle();
		syncs.get(0).complete(new SyncService.SyncResult(true, false, "Synced"));
		settle();
		syncs.get(syncs.size() - 1).complete(new SyncService.SyncResult(true, false, "Synced"));
		settle();
		assertEquals("the second request goes on after its sync", 3, publishes.size());
	}

	@Test
	public void aRetryForAWorldWhoseGameIsUnknownTakesItsLineDown() throws Exception
	{
		syncHandler.run();
		settle();
		syncs.get(0).complete(busy());
		drainEdt();
		world(net.runelite.api.WorldType.SEASONAL);
		settle();
		assertEquals(1, syncs.size());
		verify(statusRow, atLeastOnce()).resetSyncFeedback();
	}

	@Test
	public void aMainGameRetryAfterAHopToALeagueWaitsForTheNextMainSync() throws Exception
	{
		syncHandler.run();
		settle();
		assertEquals(List.of("main"), sentModes());
		// A League world can't name the main account type, so the main log is not sent from there.
		announceLeague();
		syncs.get(0).complete(busy());
		settle();
		assertEquals(List.of("main"), sentModes());
		verify(statusRow, atLeastOnce()).resetSyncFeedback();
	}

	@Test
	public void anOldTimerThatWaitsAtTheGateNeverTakesTheNextLoginsCharacterSync() throws Exception
	{
		syncHandler.run();
		runClient();
		Runnable old = (Runnable) read(read(field("publication"), "pendingTimer"), "command");
		nextAccount();
		// The old login's timer escaped its cancellation and fires now.
		old.run();
		settle();
		assertTrue(syncs.isEmpty());
		syncHandler.run();
		settle();
		profileRequired(0);
		assertEquals(1, syncs.size());
		syncs.get(0).complete(new SyncService.SyncResult(true, false, "Synced"));
		settle();
		assertEquals("the next login's character sync still goes", 2, syncs.size());
	}

	// A completion acts only while its attempt is the latest and nothing has cancelled it; a withdrawn character
	// request sends nothing.

	@Test
	public void anOlderRefusalNeverStopsTheLoginAfterANewerClickSucceeds() throws Exception
	{
		// A click waits behind the first push; the first push's refusal lands, then the waiting click succeeds.
		syncHandler.run();
		settle();
		syncHandler.run();
		settle();
		assertEquals(1, syncs.size());
		syncs.get(0).complete(SyncService.SyncResult.stopping("Old refusal"));
		settle();
		assertEquals(2, syncs.size());
		syncs.get(1).complete(new SyncService.SyncResult(true, false, "Synced"));
		settle();
		((PublicationCoordinator) field("publication")).scheduleAutomaticSync();
		settle();
		assertEquals("automatic sync still goes for this login", 3, syncs.size());
	}

	@Test
	public void aCancelledCompletionNeverSpendsTheNextOptInsRetry() throws Exception
	{
		syncHandler.run();
		settle();
		PublicationCoordinator publication = (PublicationCoordinator) field("publication");
		try (Hold hold = new Hold(1))
		{
			KillClogConfig held = held(hold, false);
			CompletableFuture<Void> done = hold.onWorker(() -> syncs.get(0).complete(busy()));
			hold.reached();
			// Opted out and straight back in while the old answer waits.
			when(held.killclogSync()).thenReturn(false);
			publication.cancelSync();
			when(held.killclogSync()).thenReturn(true);
			publication.pushNow(((SessionTracker) field("sessions")).current(), publication.syncEra(), true);
			runClient();
			hold.close();
			done.get(5, TimeUnit.SECONDS);
		}
		settle();
		assertEquals(2, syncs.size());
		syncs.get(1).complete(busy());
		settle();
		assertEquals("the opt-in keeps its own one retry", 3, syncs.size());
	}

	@Test
	public void aWithdrawnCharacterRequestSendsNothing() throws Exception
	{
		publishHandler.run();
		settle();
		ArgumentCaptor<ProfileAppearanceService.Authorization> authorization =
			ArgumentCaptor.forClass(ProfileAppearanceService.Authorization.class);
		verify(appearance).publishCurrent(you(), authorization.capture());
		java.util.concurrent.atomic.AtomicInteger sent = new java.util.concurrent.atomic.AtomicInteger();
		assertTrue(authorization.getValue().sendIf(sent::incrementAndGet));
		// Publish Character Model off: from the moment that returns, the request's send never goes.
		config.character = false;
		configChanged("characterModel");
		assertFalse(authorization.getValue().sendIf(sent::incrementAndGet));
		assertEquals(1, sent.get());
	}

	// A withdrawal's cleanup names what it withdraws; a press takes its era with its login; the server's wait holds.

	@Test
	public void aWithdrawalsCleanupLeavesARequestPressedAfterIt() throws Exception
	{
		PublicationCoordinator publication = (PublicationCoordinator) field("publication");
		// The withdrawal has moved the character's era; a press in the new era lands before its cleanup runs.
		Field era = PublicationCoordinator.class.getDeclaredField("characterEra");
		era.setAccessible(true);
		int moved = (int) era.get(publication) + 1;
		era.set(publication, moved);
		publishHandler.run();
		settle();
		assertEquals(1, publishes.size());
		java.lang.reflect.Method withdraw = PublicationCoordinator.class.getDeclaredMethod("withdrawCharacter", int.class);
		withdraw.setAccessible(true);
		withdraw.invoke(publication, moved);
		publishes.get(0).complete(new ProfileAppearanceService.PublishResult(ProfileAppearanceService.Outcome.PUBLISHED, null));
		settle();
		verify(statusRow).showCharacterPublishStatus(CharacterStatus.PUBLISHED, true, null);
	}

	@Test
	public void anOptOutsCleanupLeavesAPushAskedAfterIt() throws Exception
	{
		PublicationCoordinator publication = (PublicationCoordinator) field("publication");
		int moved = ((KillclogSyncGate<?>) read(publication, "syncGate")).cancel();
		// Pressed in the new era, waiting on its timer when the old withdrawal's cleanup runs.
		syncHandler.run();
		runClient();
		java.lang.reflect.Method withdraw = PublicationCoordinator.class.getDeclaredMethod("withdrawSync", int.class);
		withdraw.setAccessible(true);
		withdraw.invoke(publication, moved);
		settle();
		assertEquals(1, syncs.size());
	}

	@Test
	public void aClickHeldAsItsSyncIsTurnedOffNeverSends() throws Exception
	{
		PublicationCoordinator publication = (PublicationCoordinator) field("publication");
		try (Hold hold = new Hold(1))
		{
			held(hold, false);
			CompletableFuture<Void> done = hold.onEdt(syncHandler::run);
			hold.reached();
			publication.cancelSync();
			hold.close();
			done.get(5, TimeUnit.SECONDS);
		}
		settle();
		assertTrue(syncs.isEmpty());
	}

	@Test
	public void aClickQueuedBehindACharactersSyncKeepsTheServersWait() throws Exception
	{
		profileRequired(0);
		assertEquals(1, syncs.size());
		syncHandler.run();
		settle();
		syncs.get(0).complete(new SyncService.SyncResult(false, false, "Busy", true, 20));
		assertEquals("the click rides the advised wait", 20_000L, executor.lastDelayMs());
	}

	@Test
	public void everyClickDuringTheServersWaitRidesIt() throws Exception
	{
		profileRequired(0);
		syncHandler.run();
		settle();
		syncs.get(0).complete(new SyncService.SyncResult(false, false, "Busy", true, 20));
		assertEquals(20_000L, executor.lastDelayMs());
		syncHandler.run();
		runClient();
		assertEquals("a second click rides it too", 20_000L, executor.lastDelayMs());
	}

	@Test
	public void aRequestFromAWithdrawnEraNeverBlocksANewerPress() throws Exception
	{
		publishHandler.run();
		settle();
		assertEquals(1, publishes.size());
		// The withdrawal has moved the era; its cleanup has not run yet when the player presses again.
		movedCharacterEra();
		publishHandler.run();
		settle();
		assertEquals("the newer press goes", 2, publishes.size());
	}

	@Test
	public void aLateCleanupLeavesANewerRequestsFinishedStatus() throws Exception
	{
		int moved = movedCharacterEra();
		publishHandler.run();
		settle();
		publishes.get(0).complete(new ProfileAppearanceService.PublishResult(ProfileAppearanceService.Outcome.PUBLISHED, null));
		settle();
		java.lang.reflect.Method withdraw = PublicationCoordinator.class.getDeclaredMethod("withdrawCharacter", int.class);
		withdraw.setAccessible(true);
		withdraw.invoke(field("publication"), moved);
		drainEdt();
		verify(statusRow, never()).showCharacterPublishStatus(CharacterStatus.CLEAR, false, null);
	}

	/** The first half of a character withdrawal: its era moved, its cleanup not yet run. The new era. */
	private int movedCharacterEra() throws Exception
	{
		Field era = PublicationCoordinator.class.getDeclaredField("characterEra");
		era.setAccessible(true);
		int moved = (int) era.get(field("publication")) + 1;
		era.set(field("publication"), moved);
		return moved;
	}

	@Test
	public void aLateAutomaticCleanupLeavesACaptureAskedAfterIt() throws Exception
	{
		PublicationCoordinator publication = (PublicationCoordinator) field("publication");
		publication.scheduleAutomaticSync();
		settle();
		syncs.get(0).complete(new SyncService.SyncResult(false, false, "Wait", true, 20));
		// Automatic sync off, its first half only: the era moves while the cleanup has not run yet. Back on, a new
		// capture is asked while the old retry still waits.
		Field gate = PublicationCoordinator.class.getDeclaredField("syncGate");
		gate.setAccessible(true);
		KillclogSyncGate<?> syncGate = (KillclogSyncGate<?>) gate.get(publication);
		int silenced = syncGate.withdrawAutomatic();
		int cutoff = syncGate.automaticEra();
		publication.scheduleAutomaticSync();
		java.lang.reflect.Method withdraw = PublicationCoordinator.class.getDeclaredMethod("withdrawAutomatic",
			int.class, int.class);
		withdraw.setAccessible(true);
		withdraw.invoke(publication, silenced, cutoff);
		settle();
		assertEquals("the capture asked after the cutoff goes", 2, syncs.size());
	}

	/** The server's "another sync holds the lock, try again in 2 s". */
	private static SyncService.SyncResult busy()
	{
		return new SyncService.SyncResult(false, false, "Busy", true, 2);
	}

	/** The game each sync so far was sent for. */
	private List<String> sentModes()
	{
		List<String> modes = new ArrayList<>();
		for (org.mockito.invocation.Invocation call : org.mockito.Mockito.mockingDetails(syncService).getInvocations())
		{
			if (call.getMethod().getName().equals("syncCollectionLog"))
			{
				modes.add(call.getArgument(7));
			}
		}
		return modes;
	}

	private static Object read(Object target, String name) throws Exception
	{
		for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass())
		{
			try
			{
				Field field = type.getDeclaredField(name);
				field.setAccessible(true);
				return field.get(target);
			}
			catch (NoSuchFieldException e)
			{
				// the field lives on a superclass
			}
		}
		throw new NoSuchFieldException(name);
	}

	/** A publish pressed now that the server answers "sync the log first": its own sync starts. */
	private void profileRequired(int publish) throws Exception
	{
		publishHandler.run();
		settle();
		publishes.get(publish).complete(new ProfileAppearanceService.PublishResult(ProfileAppearanceService.Outcome.PROFILE_REQUIRED, null));
		settle();
	}

	/** A press on the Swing thread, held at its first read of a setting while another account logs in. */
	private void pressedThenNextAccount(Runnable press, boolean characterRead) throws Exception
	{
		try (Hold hold = new Hold(1))
		{
			held(hold, characterRead);
			CompletableFuture<Void> done = hold.onEdt(press::run);
			hold.reached();
			nextAccount();
			hold.close();
			done.get(5, TimeUnit.SECONDS);
		}
		settle();
	}

	/** The publication flow's settings, the character's or sync's read held; everything else on. */
	private KillClogConfig held(Hold hold, boolean characterRead) throws Exception
	{
		KillClogConfig held = mock(KillClogConfig.class);
		when(held.automaticSync()).thenReturn(true);
		if (characterRead)
		{
			when(held.killclogSync()).thenReturn(true);
			when(held.characterModel()).thenAnswer(invocation -> hold.read());
		}
		else
		{
			when(held.characterModel()).thenReturn(true);
			when(held.killclogSync()).thenAnswer(invocation -> hold.read());
		}
		Field config = PublicationCoordinator.class.getDeclaredField("config");
		config.setAccessible(true);
		config.set(field("publication"), held);
		return held;
	}

	/** Logged out, then another account logs in. */
	private void nextAccount() throws Exception
	{
		logout();
		Player next = mock(Player.class);
		when(next.getName()).thenReturn("Other");
		when(client.getLocalPlayer()).thenReturn(next);
		when(client.getAccountHash()).thenReturn(HASH + 1);
		login();
	}

	/** Holds one thread at its {@code at}-th read of a setting until let go: the moment between a check and its act. */
	private static final class Hold implements AutoCloseable
	{
		private final java.util.concurrent.CountDownLatch reached = new java.util.concurrent.CountDownLatch(1);
		private final java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
		private final java.util.concurrent.atomic.AtomicInteger reads = new java.util.concurrent.atomic.AtomicInteger();
		private final int at;
		private volatile Thread worker;

		Hold(int at)
		{
			this.at = at;
		}

		boolean read() throws InterruptedException
		{
			if (Thread.currentThread() == worker && reads.incrementAndGet() == at)
			{
				reached.countDown();
				assertTrue(go.await(8, TimeUnit.SECONDS));
			}
			return true;
		}

		CompletableFuture<Void> onEdt(Work work)
		{
			CompletableFuture<Void> done = new CompletableFuture<>();
			SwingUtilities.invokeLater(() -> run(work, done));
			return done;
		}

		CompletableFuture<Void> onWorker(Work work)
		{
			CompletableFuture<Void> done = new CompletableFuture<>();
			new Thread(() -> run(work, done)).start();
			return done;
		}

		private void run(Work work, CompletableFuture<Void> done)
		{
			worker = Thread.currentThread();
			try
			{
				work.run();
				done.complete(null);
			}
			catch (Throwable e)
			{
				done.completeExceptionally(e);
			}
		}

		void reached() throws InterruptedException
		{
			assertTrue("the work reached its check", reached.await(5, TimeUnit.SECONDS));
		}

		@Override
		public void close()
		{
			go.countDown();
		}
	}

	@FunctionalInterface
	private interface Work
	{
		void run() throws Exception;
	}

	@Test
	public void aLeagueLearnedAfterTheLoginStillLeavesTheMainStoreToTheMainGame() throws Exception
	{
		// A cold client: the running League arrives with the sync index, a few ticks after the login.
		logout();
		world(net.runelite.api.WorldType.SEASONAL, net.runelite.api.WorldType.MEMBERS);
		loggedIn();
		ticks(1);
		clearInvocations(localClogCache);
		announceLeague();
		ticks(2);
		verify(localClogCache).serve(org.mockito.ArgumentMatchers.argThat((Session s) -> s != null && !s.loggedIn()));
		verify(localClogCache, never()).serve(you());
	}

	@Test
	public void aWorldWhoseGameIsUnknownStillShowsTheMainLog() throws Exception
	{
		logout();
		world(net.runelite.api.WorldType.DEADMAN);
		loggedIn();
		verify(localClogCache, atLeastOnce()).serve(you());
	}

	@Test
	public void aHopFromTheMainGameToALeagueKeepsTheMainStore() throws Exception
	{
		ticks(1);
		clearInvocations(localClogCache);
		announceLeague();
		hop();
		ticks(2);
		verify(localClogCache, never()).serve(org.mockito.ArgumentMatchers.argThat((Session s) -> s != null && !s.loggedIn()));
	}

	@Test
	public void anAccountThatArrivesAfterTheLoginStillMakesIt() throws Exception
	{
		SessionTracker sessions = (SessionTracker) field("sessions");
		logout();
		when(client.getAccountHash()).thenReturn(-1L);
		loggedIn();
		assertFalse(sessions.current().loggedIn());

		// The game sends the account a tick later.
		when(client.getAccountHash()).thenReturn(HASH);
		ticks(1);
		assertEquals(RSN, sessions.current().getName());
		assertEquals(HASH, sessions.current().getAccountHash());
	}

	@Test
	public void aCharacterRequestAsksItsOwnLoginEvenIfNothingCancelledIt() throws Exception
	{
		publishHandler.run();
		settle();
		ArgumentCaptor<ProfileAppearanceService.Authorization> stillWanted =
			ArgumentCaptor.forClass(ProfileAppearanceService.Authorization.class);
		verify(appearance).publishCurrent(you(), stillWanted.capture());

		// No listener hears the change, so only the request's own check stands between it and the next login.
		SessionTracker sessions = (SessionTracker) field("sessions");
		Field listeners = SessionTracker.class.getDeclaredField("listeners");
		listeners.setAccessible(true);
		((java.util.List<?>) listeners.get(sessions)).clear();
		when(client.getAccountHash()).thenReturn(HASH + 1);
		sessions.update(client);
		assertFalse(stillWanted.getValue().getAsBoolean());
	}

	/** The game says LOGGED_IN, as it does at a login and after every hop. */
	private void loggedIn()
	{
		gameState = GameState.LOGGED_IN;
		GameStateChanged event = new GameStateChanged();
		event.setGameState(GameState.LOGGED_IN);
		plugin.onGameStateChanged(event);
	}

	/** A world hop: HOPPING, then LOGGED_IN on the new world. */
	private void hop()
	{
		gameState = GameState.HOPPING;
		GameStateChanged event = new GameStateChanged();
		event.setGameState(GameState.HOPPING);
		plugin.onGameStateChanged(event);
		loggedIn();
	}

	/** The server announces a League, and the player is on one of its worlds. */
	private LocalClogCache announceLeague() throws Exception
	{
		when(((KillclogService) field("killclogService")).activeLeague()).thenReturn("demonic-pacts");
		LocalClogCache league = mock(LocalClogCache.class);
		when(league.serve(any())).thenReturn(true);
		TestViews.leagueCacheFactory(plugin, id ->
		{
			assertEquals("demonic-pacts", id);
			return league;
		});
		world(net.runelite.api.WorldType.SEASONAL, net.runelite.api.WorldType.MEMBERS);
		return league;
	}

	@Test
	public void theAnnouncedLeagueSyncsItsOwnLogAndPbsToItsOwnPath() throws Exception
	{
		LocalClogCache league = announceLeague();
		when(((KillclogService) field("killclogService")).leagueProfileType("demonic-pacts")).thenReturn("DEMONIC_PACTS_LEAGUE");
		assertEquals(Double.valueOf(9.6), leaguePbs(league).get("Zulrah"));
		publishHandler.run();
		settle();
		assertTrue("a League appearance never publishes", publishes.isEmpty());
		// And says why, rather than a bare failure to click again.
		verify(statusRow).showCharacterPublishStatus(CharacterStatus.FAILED, true,
			"Characters are published and removed from the main game only.");
	}

	@Test
	public void aWorldNotKnownYetNamesNoReason() throws Exception
	{
		world(net.runelite.api.WorldType.MEMBERS);
		gameState = GameState.CONNECTION_LOST;
		publishHandler.run();
		settle();
		verify(statusRow).showCharacterPublishStatus(eq(CharacterStatus.FAILED), eq(true), org.mockito.ArgumentMatchers.isNull());
		verify(statusRow, never()).showCharacterPublishStatus(any(), anyBoolean(),
			eq("Characters are published and removed from the main game only."));
	}

	@Test
	public void aLeagueSyncScheduledBeforeAHopStillSyncsThatLeague() throws Exception
	{
		LocalClogCache league = announceLeague();
		((PublicationCoordinator) field("publication")).scheduleAutomaticSync();
		world(net.runelite.api.WorldType.MEMBERS);
		ticks(10);
		settle();
		verify(syncService).syncCollectionLog(you(),  org.mockito.ArgumentMatchers.isNull(),  any(),  any(),  any(),  anyInt(),  eq(league),  eq("demonic-pacts"),  anyLong(),  anyBoolean(),  any());
		verify(syncService, never()).syncCollectionLog(any(),  any(),  any(),  any(),  any(),  anyInt(),
			eq(localClogCache),  eq("main"),  anyLong(),  anyBoolean(),  any());
	}

	@Test
	public void aMainCaptureOverALeaguesWaitingSyncSendsBothGames() throws Exception
	{
		// One game's waiting push never stands in for another's: a League capture waits on its quiet time, the
		// player hops to a main world and captures there before it goes, and both games sync, each once.
		LocalClogCache league = announceLeague();
		PublicationCoordinator publication = (PublicationCoordinator) field("publication");
		publication.scheduleAutomaticSync();
		world(net.runelite.api.WorldType.MEMBERS);
		ticks(10);
		publication.scheduleAutomaticSync();
		settle();
		assertEquals(java.util.Collections.singletonList("main"), sentModes());
		syncs.get(0).complete(new SyncService.SyncResult(true, false, "Synced"));
		settle();
		assertEquals(java.util.Arrays.asList("main", "demonic-pacts"), sentModes());
		verify(syncService).syncCollectionLog(you(),  org.mockito.ArgumentMatchers.isNull(),  any(),  any(),  any(),
			anyInt(),  eq(league),  eq("demonic-pacts"),  anyLong(),  anyBoolean(),  any());
		syncs.get(1).complete(new SyncService.SyncResult(true, false, "Synced"));
		settle();
		assertEquals("nothing more", 2, syncs.size());
	}

	@Test
	public void aMainRetryKeepsALeaguesWaitingSyncOwedItsOwn() throws Exception
	{
		// The server asks a main sync to retry while, after a hop, a League capture waits on its quiet time: the retry
		// never drops it, and the League syncs once the retry's attempt ends.
		PublicationCoordinator publication = (PublicationCoordinator) field("publication");
		publication.scheduleAutomaticSync();
		settle();
		assertEquals(java.util.Collections.singletonList("main"), sentModes());
		announceLeague();
		ticks(10);
		publication.scheduleAutomaticSync();
		syncs.get(0).complete(busy());
		settle();
		assertEquals(java.util.Arrays.asList("main", "demonic-pacts"), sentModes());
	}

	@Test
	public void aMainCaptureOwedOnALeagueWorldWaitsForAMainWorld() throws Exception
	{
		// A main capture waits, the player hops to a League and captures there: the League syncs once, and the main
		// game's owed push waits for a main world instead of following this one into a second League sync.
		PublicationCoordinator publication = (PublicationCoordinator) field("publication");
		publication.scheduleAutomaticSync();
		announceLeague();
		ticks(10);
		publication.scheduleAutomaticSync();
		settle();
		assertEquals(java.util.Collections.singletonList("demonic-pacts"), sentModes());
		syncs.get(0).complete(new SyncService.SyncResult(true, false, "Synced"));
		settle();
		assertEquals("the League once", java.util.Collections.singletonList("demonic-pacts"), sentModes());
		// The hop back: the main store serves this login again and its own catch-up carries the main capture.
		when(localClogCache.serve(any())).thenReturn(true);
		when(localClogCache.ownLogReady(any())).thenReturn(true);
		world(net.runelite.api.WorldType.MEMBERS);
		hop();
		ticks(10);
		settle();
		assertEquals(java.util.Arrays.asList("demonic-pacts", "main"), sentModes());
	}

	@Test
	public void aMainCaptureOwedGoesWhenTheLeaguesSyncEndsOnAMainWorld() throws Exception
	{
		// The League's sync carried a main capture as owed, and the player is back on a main world when it ends: the
		// main game's own push goes then.
		PublicationCoordinator publication = (PublicationCoordinator) field("publication");
		publication.scheduleAutomaticSync();
		announceLeague();
		ticks(10);
		publication.scheduleAutomaticSync();
		settle();
		assertEquals(java.util.Collections.singletonList("demonic-pacts"), sentModes());
		world(net.runelite.api.WorldType.MEMBERS);
		ticks(10);
		syncs.get(0).complete(new SyncService.SyncResult(true, false, "Synced"));
		settle();
		assertEquals(java.util.Arrays.asList("demonic-pacts", "main"), sentModes());
	}

	@Test
	public void aLeaguesPushOwedAfterAMainClickGoesQuietly() throws Exception
	{
		// A click is for its own game: the League capture it carried goes after it as the automatic push it was, so the
		// chat says "Syncing" once, for the click.
		announceLeague();
		((PublicationCoordinator) field("publication")).scheduleAutomaticSync();
		world(net.runelite.api.WorldType.MEMBERS);
		ticks(10);
		syncHandler.run();
		// The click reads its game on the client thread before the League's quiet time is up.
		runClient();
		settle();
		assertEquals(java.util.Collections.singletonList("main"), sentModes());
		syncs.get(0).complete(new SyncService.SyncResult(true, false, "Synced"));
		settle();
		assertEquals(java.util.Arrays.asList("main", "demonic-pacts"), sentModes());
		verify(chatNotifier, times(1)).send(ChatNotice.SYNC_RESULT, "Syncing Collection Log...");
	}

	@Test
	public void thePluginOpensALeaguesStoreFromTheMainFoldersFuture() throws Exception
	{
		// The plugin's own opener, which every other test replaces: a League store asked for while the main store is
		// still loading waits for the main folder and opens its own under it, so a League's captures reach disk.
		java.util.concurrent.CompletableFuture<net.runelite.client.util.Filepath> mainFolder =
			new java.util.concurrent.CompletableFuture<>();
		when(localClogCache.folder()).thenReturn(mainFolder);
		@SuppressWarnings("unchecked")
		java.util.function.Function<String, LocalClogCache> opener =
			(java.util.function.Function<String, LocalClogCache>) field("leagueCacheFactory");
		LocalClogCache league = opener.apply("demonic-pacts");
		org.junit.rules.TemporaryFolder folders = new org.junit.rules.TemporaryFolder();
		folders.create();
		try
		{
			assertFalse("nothing to open under yet", league.folder().isDone());
			java.io.File dir = folders.newFolder();
			mainFolder.complete(TestFolders.folder(dir));
			org.junit.Assert.assertNotNull(league.folder().get(5, java.util.concurrent.TimeUnit.SECONDS));
			assertTrue(new java.io.File(dir, "leagues/demonic-pacts").isDirectory());
		}
		finally
		{
			league.shutdown();
			folders.delete();
		}
	}

	@Test
	public void aLeaguesRetryAfterAHopStaysWithThatLeague() throws Exception
	{
		LocalClogCache league = announceLeague();
		((PublicationCoordinator) field("publication")).scheduleAutomaticSync();
		world(net.runelite.api.WorldType.MEMBERS);
		ticks(10);
		settle();
		syncs.get(0).complete(new SyncService.SyncResult(false, false, "Another sync holds the lock", true, 5));
		settle();
		assertEquals(2, syncs.size());
		verify(syncService, times(2)).syncCollectionLog(you(),  org.mockito.ArgumentMatchers.isNull(),  any(),
			any(),  any(),  anyInt(),  eq(league),  eq("demonic-pacts"),  anyLong(),  anyBoolean(),  any());
	}

	@Test
	public void aLeagueClickQueuedBehindASyncStaysWithThatLeague() throws Exception
	{
		LocalClogCache league = announceLeague();
		syncHandler.run();
		settle();
		assertEquals(1, syncs.size());
		syncHandler.run();
		settle();
		world(net.runelite.api.WorldType.MEMBERS);
		ticks(10);
		// The main world's own catch-up queues behind the same flight.
		((PublicationCoordinator) field("publication")).scheduleAutomaticSync();
		settle();
		syncs.get(0).complete(new SyncService.SyncResult(true, false, "First"));
		settle();
		assertEquals(2, syncs.size());
		verify(syncService, times(2)).syncCollectionLog(you(),  org.mockito.ArgumentMatchers.isNull(),  any(),
			any(),  any(),  anyInt(),  eq(league),  eq("demonic-pacts"),  anyLong(),  anyBoolean(),  any());
	}

	@Test
	public void aSyncFiringBeforeTheNewWorldSettlesTriesOnceMore() throws Exception
	{
		((PublicationCoordinator) field("publication")).scheduleAutomaticSync();
		world(net.runelite.api.WorldType.SEASONAL);
		fireOnce();
		assertTrue("an unknown world syncs nothing", syncs.isEmpty());
		assertEquals("its own catch-up gets one more try", 1, executor.live());
		fireOnce();
		assertTrue(syncs.isEmpty());
		assertEquals("and no more after that", 0, executor.live());
	}

	@Test
	public void aLeagueRuneLiteDoesNotKnowYetSendsNoPbs() throws Exception
	{
		LocalClogCache league = announceLeague();
		when(configManager.getRSProfileKey()).thenReturn("rsprofile.earlier");
		assertTrue(leaguePbs(league).isEmpty());
	}

	/** Main, an earlier League and this League each hold a Zulrah PB; returns what the League sync sent. */
	@SuppressWarnings("unchecked")
	private java.util.Map<String, Double> leaguePbs(LocalClogCache league) throws Exception
	{
		recordPbs();
		syncHandler.run();
		settle();
		ArgumentCaptor<java.util.Map<String, Double>> pbs = ArgumentCaptor.forClass(java.util.Map.class);
		verify(syncService).syncCollectionLog(you(),  org.mockito.ArgumentMatchers.isNull(),  pbs.capture(),  any(),  any(),  anyInt(),  eq(league),  eq("demonic-pacts"),  anyLong(),  anyBoolean(),  any());
		return pbs.getValue();
	}

	private void recordPbs()
	{
		when(configManager.getRSProfiles()).thenReturn(List.of(
			new RuneScapeProfile(RSN, RuneScapeProfileType.STANDARD, HASH, "main"),
			new RuneScapeProfile(RSN, RuneScapeProfileType.RAGING_ECHOES_LEAGUE, HASH, "earlier"),
			new RuneScapeProfile(RSN, RuneScapeProfileType.DEMONIC_PACTS_LEAGUE, HASH, "league")));
		StoredPbs.stub(configManager, new Object[][]{{"personalbest", "rsprofile.main", "zulrah", 5.0},
			{"personalbest", "rsprofile.earlier", "zulrah", 7.0}, {"personalbest", "rsprofile.league", "zulrah", 9.6}});
	}

	/** Two fragments of your account and another account's, with times in RuneLite's store and the adventure log. */
	private void ladderPbs()
	{
		when(configManager.getRSProfiles()).thenReturn(List.of(
			new RuneScapeProfile(RSN, RuneScapeProfileType.STANDARD, HASH, "main"),
			new RuneScapeProfile(RSN, RuneScapeProfileType.STANDARD, HASH, "frag"),
			new RuneScapeProfile("Someone", RuneScapeProfileType.STANDARD, 99L, "other")));
		Object[][] stored = {
			{"personalbest", "rsprofile.main", "zulrah", 60.0},
			{"personalbest", "rsprofile.frag", "zulrah", 55.5},
			{"personalbest", "rsprofile.other", "zulrah", 1.0},
			{"personalbest", "rsprofile.main", "chambers of xeric solo", 1500.0},
			{"personalbest", "rsprofile.main", "chambers of xeric 5 players", 1200.0},
			{"killclog", "rsprofile.main", "advlogpb.chambers of xeric solo", 1400.0},
			{"killclog", "rsprofile.frag", "advlogpb.chambers of xeric 5 players", 1200.0},
			{"personalbest", "rsprofile.main", "chambers of xeric challenge mode 3 players", 2000.0},
			{"killclog", "rsprofile.main", "advlogpb.vorkath", 70.0},
			{"personalbest", "rsprofile.frag", "leviathan", 150.0},
			{"killclog", "rsprofile.other", "advlogpb.leviathan", 2.0}};
		StoredPbs.stub(configManager, stored);
	}

	@Test
	@SuppressWarnings("unchecked")
	public void theLadderPayloadKeepsTeamSizesSplitAndNamesEachBestsLane() throws Exception
	{
		ladderPbs();
		syncHandler.run();
		settle();
		ArgumentCaptor<java.util.Map<String, Double>> collapsed = ArgumentCaptor.forClass(java.util.Map.class);
		ArgumentCaptor<java.util.Map<String, PbRecord>> detailed = ArgumentCaptor.forClass(java.util.Map.class);
		verify(syncService).syncCollectionLog(you(),  any(),  collapsed.capture(),  detailed.capture(),  any(),  anyInt(),  eq(localClogCache),  eq("main"),  anyLong(),  anyBoolean(),  any());

		java.util.Map<String, String> got = new java.util.TreeMap<>();
		detailed.getValue().forEach((key, pb) -> got.put(key, pb.seconds + " " + pb.source.wire()));
		java.util.Map<String, String> want = new java.util.TreeMap<>();
		want.put("zulrah", "55.5 store");
		want.put("chambers of xeric solo", "1400.0 advlog");
		want.put("chambers of xeric 5 players", "1200.0 advlog");
		want.put("chambers of xeric challenge mode 3 players", "2000.0 store");
		want.put("vorkath", "70.0 advlog");
		want.put("the leviathan", "150.0 store");
		assertEquals("the adventure log is the game's: it takes RuneLite's time; another account never counts", want, got);
		assertEquals(Double.valueOf(55.5), collapsed.getValue().get("Zulrah"));
		assertEquals(Double.valueOf(1200.0), collapsed.getValue().get("Chambers of Xeric"));
		// Each boss's one time is the best of the records above, so a time only the game's own log holds is there too.
		assertEquals(Double.valueOf(70.0), collapsed.getValue().get("Vorkath"));
	}

	@Test
	public void yourPbsComeFromTheViewedGamesOwnProfiles() throws Exception
	{
		KillclogService service = (KillclogService) field("killclogService");
		ticks(1);
		recordPbs();
		when(service.leagueProfileType("demonic-pacts")).thenReturn("DEMONIC_PACTS_LEAGUE");
		assertEquals(PersonalBests.formatSeconds(5.0), selfPb.apply(null, "Zulrah"));
		assertEquals(PersonalBests.formatSeconds(9.6), selfPb.apply("demonic-pacts", "Zulrah"));
		when(service.leagueProfileType("demonic-pacts")).thenReturn(null);
		org.junit.Assert.assertNull("a League RuneLite does not know yet shows no PB", selfPb.apply("demonic-pacts", "Zulrah"));
	}

	@Test
	public void yourPbsForEveryBossComeFromOneReadOfTheProfiles() throws Exception
	{
		ticks(1);
		ladderPbs();
		// What each boss read before: RuneLite's profiles listed again for every boss.
		java.util.List<String> bosses = new java.util.ArrayList<>();
		java.util.List<String> want = new java.util.ArrayList<>();
		for (net.runelite.client.hiscore.HiscoreSkill skill : net.runelite.client.hiscore.HiscoreSkill.values())
		{
			if (skill.getType() == net.runelite.client.hiscore.HiscoreSkillType.BOSS)
			{
				bosses.add(skill.getName());
				want.add(new PersonalBests(configManager, PersonalBests.profileKeys(configManager.getRSProfiles(),
					HASH, RuneScapeProfileType.STANDARD.name())).pbText(skill.getName()));
			}
		}
		org.junit.Assert.assertTrue(want.contains(PersonalBests.formatSeconds(55.5)));
		org.junit.Assert.assertTrue(want.contains("(5 players) " + PersonalBests.formatSeconds(1200.0)));
		clearInvocations(configManager);
		java.util.function.UnaryOperator<String> pbs = selfPbs.apply(null);
		java.util.List<String> got = new java.util.ArrayList<>();
		bosses.forEach(boss -> got.add(pbs.apply(boss)));
		assertEquals(want, got);
		verify(configManager, org.mockito.Mockito.times(1)).getRSProfiles();
	}

	@Test
	public void yourPbsFollowTheLoggedInAccount() throws Exception
	{
		recordPbs();
		// The login event can come before the name; the hash still arrives with the next tick.
		ticks(1);
		assertEquals(PersonalBests.formatSeconds(5.0), selfPb.apply(null, "Zulrah"));
		gameState = GameState.LOGIN_SCREEN;
		logout();
		org.junit.Assert.assertNull("no account, no PB", selfPb.apply(null, "Zulrah"));
		gameState = GameState.LOGGED_IN;
		when(client.getAccountHash()).thenReturn(HASH + 1);
		ticks(1);
		org.junit.Assert.assertNull("another account never shows these", selfPb.apply(null, "Zulrah"));
	}

	@Test
	public void aLogoutDropsTheCollectionLogsStructureAndReadsItAgainAtOnce() throws Exception
	{
		ClogIndex index = (ClogIndex) field("clogIndex");
		TestViews.publish(index, java.util.Collections.emptyMap(), java.util.Collections.emptyMap());
		clearInvocations(client);
		gameState = GameState.LOGIN_SCREEN;
		logout();
		// Read again even though one was held: the logout dropped it, and lookups at the login screen need it.
		verify(client).getEnum(ClogIndex.ENUM_CLOG_TABS);
	}

	@Test
	public void startingAtTheLoginScreenReadsTheCollectionLogsStructure() throws Exception
	{
		plugin.shutDown();
		gameState = GameState.LOGIN_SCREEN;
		clearInvocations(client);
		plugin.startUp();
		runClient();
		verify(client).getEnum(ClogIndex.ENUM_CLOG_TABS);
	}

	@Test
	public void aLogoutTellsThePanelNobodyIsLoggedIn() throws Exception
	{
		// Logged out, a lookup of your name reads every site like anyone's, so it shows your character and clan.
		gameState = GameState.LOGIN_SCREEN;
		logout();
		drainEdt();
		verify(panel).setLoggedInPlayer(null, null);
	}

	@Test
	public void aLogoutFromAMainWorldEndsAFlip() throws Exception
	{
		when(((KillclogService) field("killclogService")).activeLeague()).thenReturn("demonic-pacts");
		ticks(1);
		drainEdt();
		verify(panel).followWorld(null, null, "demonic-pacts");
		gameState = GameState.LOGIN_SCREEN;
		logout();
		drainEdt();
		verify(panel, times(2)).followWorld(null, null, "demonic-pacts");
	}

	@Test
	public void aRestartHandsThePanelTheWorldsGameAgain() throws Exception
	{
		LocalClogCache league = announceLeague();
		ticks(1);
		drainEdt();
		verify(panel).followWorld("demonic-pacts", league, "demonic-pacts");
		plugin.shutDown();
		LocalClogCache reopened = mock(LocalClogCache.class);
		TestViews.leagueCacheFactory(plugin, id -> reopened);
		plugin.startUp();
		ticks(1);
		drainEdt();
		verify(panel).followWorld("demonic-pacts", reopened, "demonic-pacts");
	}

	@Test
	public void aWorldWithNoKnownGameStillShowsYouAtLogin() throws Exception
	{
		world(net.runelite.api.WorldType.DEADMAN);
		when(localClogCache.serve(any())).thenReturn(true);
		GameStateChanged login = new GameStateChanged();
		login.setGameState(GameState.LOGGED_IN);
		plugin.onGameStateChanged(login);
		ticks(1);
		drainEdt();
		verify(panel).doLookup();
	}

	@Test
	public void theLoginLookupWaitsForTheLeaguesOwnLog() throws Exception
	{
		LocalClogCache league = announceLeague();
		when(league.serve(any())).thenReturn(true);
		GameStateChanged login = new GameStateChanged();
		login.setGameState(GameState.LOGGED_IN);
		plugin.onGameStateChanged(login);
		ticks(1);
		drainEdt();
		verify(panel).doLookup();
	}

	@Test
	public void theLoginLookupLeavesALookupOfSomeoneElseStanding() throws Exception
	{
		when(localClogCache.serve(any())).thenReturn(true);
		// Looked up at the login screen, where no provider may have named the player yet.
		when(panel.getDisplayedRsn()).thenReturn("Friend");
		GameStateChanged login = new GameStateChanged();
		login.setGameState(GameState.LOGGED_IN);
		plugin.onGameStateChanged(login);
		ticks(1);
		drainEdt();
		verify(panel, org.mockito.Mockito.atLeastOnce()).getDisplayedRsn();
		verify(panel, never()).setPlayerName(any());
		verify(panel, never()).doLookup();

		// A lookup of yourself gives way to the login's own.
		gameState = GameState.LOGIN_SCREEN;
		logout();
		drainEdt();
		when(panel.getDisplayedRsn()).thenReturn(RSN.toLowerCase(java.util.Locale.ROOT));
		gameState = GameState.LOGGED_IN;
		plugin.onGameStateChanged(login);
		ticks(1);
		drainEdt();
		verify(panel).setPlayerName(RSN);
		verify(panel).doLookup();
	}

	@Test
	public void theLoginLookupKnowsALookupOfYouTypedAnotherWay() throws Exception
	{
		// The game spells the name with a non-breaking space; the lookup box with an underscore.
		when(client.getLocalPlayer().getName()).thenReturn("My\u00A0Name");
		when(localClogCache.serve(any())).thenReturn(true);
		when(panel.getDisplayedRsn()).thenReturn("my_name");
		GameStateChanged login = new GameStateChanged();
		login.setGameState(GameState.LOGGED_IN);
		plugin.onGameStateChanged(login);
		ticks(1);
		drainEdt();
		verify(panel).doLookup();
	}

	@Test
	public void aLeagueWorldPointsThePanelAndChatAtItsLeague() throws Exception
	{
		KillClogChatCommand chat = (KillClogChatCommand) field("kclogCommand");
		ticks(1);
		drainEdt();
		verify(panel).followWorld(null, null, null);
		LocalClogCache league = announceLeague();
		ticks(3);
		drainEdt();
		verify(panel).followWorld("demonic-pacts", league, "demonic-pacts");
		verify(chat).readLeague("demonic-pacts", league);
		world(net.runelite.api.WorldType.MEMBERS);
		ticks(1);
		drainEdt();
		// A main world while a League runs: the panel reads main, and can switch to the League.
		verify(panel).followWorld(null, null, "demonic-pacts");
		verify(chat, times(2)).readLeague(null, null);
		world(net.runelite.api.WorldType.SEASONAL, net.runelite.api.WorldType.MEMBERS);
		ticks(1);
		gameState = GameState.LOGIN_SCREEN;
		logout();
		drainEdt();
		verify(panel, times(2)).followWorld(null, null, "demonic-pacts");
		when(((KillclogService) field("killclogService")).activeLeague()).thenReturn(null);
		gameState = GameState.LOGGED_IN;
		world(net.runelite.api.WorldType.MEMBERS);
		ticks(1);
		drainEdt();
		verify(panel, times(2)).followWorld(null, null, null);
	}

	@Test
	public void aLeagueCaptureSchedulesItsOwnSync() throws Exception
	{
		LocalClogCache league = announceLeague();
		ticks(1);
		ArgumentCaptor<Runnable> listener = ArgumentCaptor.forClass(Runnable.class);
		verify(league).setOwnLogChangedListener(listener.capture());
		listener.getValue().run();
		assertEquals("an empty capture schedules nothing", 0, executor.live());
		when(league.ownLogReadyForActive()).thenReturn(true);
		listener.getValue().run();
		verify(statusRow).setControls(PanelStatusRow.Controls.READY);
		assertEquals(1, executor.live());
		settle();
		verify(syncService).syncCollectionLog(you(),  org.mockito.ArgumentMatchers.isNull(),  any(),  any(),  any(),  anyInt(),  eq(league),  eq("demonic-pacts"),  anyLong(),  anyBoolean(),  any());
	}

	@Test
	public void theLeagueStoreChecksWhoseItIsAndEndsWithTheSession() throws Exception
	{
		LocalClogCache league = announceLeague();
		GameStateChanged login = new GameStateChanged();
		login.setGameState(GameState.LOGGED_IN);
		plugin.onGameStateChanged(login);
		ticks(1);
		settle();
		verify((KillclogService) field("killclogService")).refreshIndex();
		verify(league, org.mockito.Mockito.atLeastOnce()).serve(you());
		logout();
		verify(league).serve(org.mockito.ArgumentMatchers.argThat((Session session) -> !session.loggedIn()));
	}

	@Test
	public void onlyALoginClearsTheSitesFailuresNeverALoadingScreen() throws Exception
	{
		KillclogService service = (KillclogService) field("killclogService");
		ClogService temple = (ClogService) field("clogService");
		RuneProfileService runeProfile = (RuneProfileService) field("runeProfileService");
		org.mockito.Mockito.clearInvocations(service, temple, runeProfile);
		// A teleport's loading screen ends in LOGGED_IN on the same login: a site that is down stays rested.
		GameStateChanged loaded = new GameStateChanged();
		loaded.setGameState(GameState.LOGGED_IN);
		plugin.onGameStateChanged(loaded);
		plugin.onGameStateChanged(loaded);
		verify(service, never()).clearFailures();
		verify(temple, never()).clearTempleFailures();
		verify(runeProfile, never()).clearFailures();
		logout();
		login();
		verify(service, times(1)).clearFailures();
		verify(temple, times(1)).clearTempleFailures();
		verify(runeProfile, times(1)).clearFailures();
	}

	@Test
	public void unlocksWalksAndSearchesLandInTheWorldsOwnLog() throws Exception
	{
		LiveClogSync live = mock(LiveClogSync.class);
		ClogWalk walk = mock(ClogWalk.class);
		replace("liveClogSync", live);
		replace("clogWalk", walk);
		LocalClogCache league = announceLeague();
		unlockMessage();
		tickAndRunUnlocks();
		searchClick();
		verify(live).handleUnlock(any(), anyInt(), anyInt(), any(), any(), any(), eq(league), any(), any(), anyBoolean());
		verify(walk).onGameTick(any(), any(), eq(league), any(), any(), any(), anyBoolean());
		verify(walk).onCollectionLogSearch(any(), any(), eq(league), any());
		verify(live, never()).handleUnlock(any(), anyInt(), anyInt(), any(), any(), any(), eq(localClogCache), any(), any(), anyBoolean());
		verify(walk, never()).onGameTick(any(), any(), eq(localClogCache), any(), any(), any(), anyBoolean());
		verify(walk, never()).onCollectionLogSearch(any(), any(), eq(localClogCache), any());
		world(net.runelite.api.WorldType.MEMBERS);
		unlockMessage();
		tickAndRunUnlocks();
		searchClick();
		verify(live).handleUnlock(any(), anyInt(), anyInt(), any(), any(), any(), eq(localClogCache), any(), any(), anyBoolean());
		verify(walk).onGameTick(any(), any(), eq(localClogCache), any(), any(), any(), anyBoolean());
		verify(walk).onCollectionLogSearch(any(), any(), eq(localClogCache), any());
	}

	@Test
	public void aLeagueWorldSettlesAndReadsItsOwnCounters() throws Exception
	{
		LiveClogSync live = mock(LiveClogSync.class);
		replace("liveClogSync", live);
		ClogWalk walk = mock(ClogWalk.class);
		replace("clogWalk", walk);
		LocalClogCache league = announceLeague();
		// An unlock runs after the tick following it (onGameTick): heard after eight ticks, it runs on the ninth, before
		// the world settles on the tenth, and reads no counters.
		ticks(8);
		unlockMessage();
		tickAndRunUnlocks();
		verify(live).handleUnlock(any(), anyInt(), anyInt(), any(), any(), any(), eq(league), any(), any(), eq(false));
		verify(walk, never()).onGameTick(any(), any(), any(), any(), any(), any(), eq(true));
		unlockMessage();
		tickAndRunUnlocks();
		verify(live).handleUnlock(any(), anyInt(), anyInt(), any(), any(), any(), eq(league), any(), any(), eq(true));
		verify(walk).onGameTick(any(), any(), eq(league), any(), any(), any(), eq(true));
	}

	@Test
	public void aNewLeagueOpensItsOwnStoreAndClosesTheLast() throws Exception
	{
		ClogWalk walk = mock(ClogWalk.class);
		replace("clogWalk", walk);
		KillclogService service = (KillclogService) field("killclogService");
		java.util.Map<String, LocalClogCache> stores = new java.util.HashMap<>();
		TestViews.leagueCacheFactory(plugin, id -> stores.computeIfAbsent(id, key -> mock(LocalClogCache.class)));
		when(service.activeLeague()).thenReturn("raging-echoes");
		world(net.runelite.api.WorldType.SEASONAL, net.runelite.api.WorldType.MEMBERS);
		ticks(1);
		when(service.activeLeague()).thenReturn("demonic-pacts");
		ticks(1);
		verify(stores.get("raging-echoes")).close();
		verify(walk).onGameTick(any(), any(), eq(stores.get("demonic-pacts")), any(), any(), any(), anyBoolean());
	}

	@Test
	public void aRegionLoadKeepsTheWorldSettledAndAHopDoesNot() throws Exception
	{
		ticks(10);
		GameStateChanged loading = new GameStateChanged();
		loading.setGameState(GameState.LOADING);
		plugin.onGameStateChanged(loading);
		syncHandler.run();
		settle();
		assertEquals(AccountType.REGULAR, sentType(1));
		syncs.get(0).complete(new SyncService.SyncResult(true, false, "Synced"));
		GameStateChanged hop = new GameStateChanged();
		hop.setGameState(GameState.HOPPING);
		plugin.onGameStateChanged(hop);
		syncHandler.run();
		settle();
		org.junit.Assert.assertNull(sentType(2));
	}

	@Test
	public void theIconSitsWhereKillClogAlwaysHas() throws Exception
	{
		// RuneLite's sidebar is reordered by hand, so Kill Clog only sets where it starts; a player who set a priority
		// starts here too, until they drag the icon.
		assertEquals(6, ((net.runelite.client.ui.NavigationButton) field("navButton")).getPriority());
	}

	/** The flag lookups read, as the plugin hands it to the hiscores. */
	private java.util.function.BooleanSupplier hardcoreWorldFlag() throws Exception
	{
		ArgumentCaptor<java.util.function.BooleanSupplier> flag = ArgumentCaptor.forClass(java.util.function.BooleanSupplier.class);
		verify((HiscoreService) field("hiscoreService"), atLeastOnce()).setOnHardcoreWorld(flag.capture());
		return flag.getValue();
	}

	@Test
	public void theTickCopiesTheHardcoreWorldBeforeItsAutomaticLookup() throws Exception
	{
		// The first tick on a Hardcore world starts your own lookup; it must already read that world's hiscores.
		java.util.function.BooleanSupplier flag = hardcoreWorldFlag();
		world(net.runelite.api.WorldType.MEMBERS, net.runelite.api.WorldType.HARDCORE_MAIN);
		java.util.List<Boolean> seen = new java.util.ArrayList<>();
		when(localClogCache.serve(any())).thenAnswer(invocation ->
		{
			seen.add(flag.getAsBoolean());
			return true;
		});
		GameStateChanged login = new GameStateChanged();
		login.setGameState(GameState.LOGGED_IN);
		plugin.onGameStateChanged(login);
		ticks(1);
		assertFalse("the automatic lookup ran", seen.isEmpty());
		assertTrue("its world was already copied: " + seen, seen.get(seen.size() - 1));
	}

	@Test
	public void leavingAHardcoreWorldClearsTheFlagBeforeTheNextTick() throws Exception
	{
		java.util.function.BooleanSupplier flag = hardcoreWorldFlag();
		world(net.runelite.api.WorldType.MEMBERS, net.runelite.api.WorldType.HARDCORE_MAIN);
		ticks(1);
		assertTrue(flag.getAsBoolean());
		for (GameState leaving : new GameState[]{GameState.HOPPING, GameState.LOGIN_SCREEN, GameState.CONNECTION_LOST})
		{
			ticks(1);
			assertTrue(flag.getAsBoolean());
			GameStateChanged event = new GameStateChanged();
			event.setGameState(leaving);
			plugin.onGameStateChanged(event);
			assertFalse(leaving + " clears it at once", flag.getAsBoolean());
		}
	}

	@Test
	public void aTickCaughtByShutdownLeavesTheHardcoreWorldFlagClear() throws Exception
	{
		// 11/4: a tick reading the world's flags while shutdown runs on another thread set the flag again after
		// shutdown cleared it, and a re-enable on the login screen then asked the Hardcore Main hiscores.
		java.util.function.BooleanSupplier onHardcoreWorld = hardcoreWorldFlag();
		world(net.runelite.api.WorldType.MEMBERS, net.runelite.api.WorldType.HARDCORE_MAIN);
		ticks(1);
		assertTrue(onHardcoreWorld.getAsBoolean());

		Thread[] shutdown = new Thread[1];
		when(client.getWorldType()).thenAnswer(invocation ->
		{
			if (shutdown[0] == null)
			{
				shutdown[0] = new Thread(() -> plugin.shutDown());
				shutdown[0].start();
				// Shutdown gets every chance to finish while the tick still holds the world's flags.
				shutdown[0].join(300);
			}
			return java.util.EnumSet.of(net.runelite.api.WorldType.MEMBERS, net.runelite.api.WorldType.HARDCORE_MAIN);
		});
		ticks(1);
		shutdown[0].join(3000);
		assertFalse(shutdown[0].isAlive());
		assertFalse("shutdown's clear stands", onHardcoreWorld.getAsBoolean());
		ticks(1);
		assertFalse("a tick after shutdown copies nothing", onHardcoreWorld.getAsBoolean());
		plugin.startUp();
	}

	private void searchClick()
	{
		net.runelite.api.MenuEntry entry = mock(net.runelite.api.MenuEntry.class);
		when(entry.getOption()).thenReturn("Search");
		when(entry.getParam1()).thenReturn(InterfaceID.COLLECTION << 16);
		plugin.onMenuOptionClicked(new net.runelite.api.events.MenuOptionClicked(entry));
	}

	private void replace(String name, Object value) throws Exception
	{
		Field field = KillClogPlugin.class.getDeclaredField(name);
		field.setAccessible(true);
		field.set(plugin, value);
	}

	private Object field(String name) throws Exception
	{
		Field field = KillClogPlugin.class.getDeclaredField(name);
		field.setAccessible(true);
		return field.get(plugin);
	}

	private void logout()
	{
		gameState = GameState.LOGIN_SCREEN;
		GameStateChanged event = new GameStateChanged();
		event.setGameState(GameState.LOGIN_SCREEN);
		plugin.onGameStateChanged(event);
	}

	/** The same account logs in again: a new login. */
	private void login() throws Exception
	{
		gameState = GameState.LOGGED_IN;
		((SessionTracker) field("sessions")).update(client);
	}

	/** The player and account this test logs in as. */
	private static Session you()
	{
		return org.mockito.ArgumentMatchers.argThat((Session session) -> session != null && RSN.equals(session.getName())
			&& session.getAccountHash() == HASH);
	}

	private void configChanged(String key)
	{
		ConfigChanged event = new ConfigChanged();
		event.setGroup("killclog");
		event.setKey(key);
		plugin.onConfigChanged(event);
	}

	/** Pump the executor, the client thread and the EDT until nothing is left to run. */
	private void runClient()
	{
		while (!clientQueue.isEmpty())
		{
			clientQueue.poll().run();
		}
	}

	/** One pass: the timers due now, then what they hand the client thread. */
	private void fireOnce() throws Exception
	{
		executor.runAll();
		while (!clientQueue.isEmpty())
		{
			clientQueue.poll().run();
		}
		drainEdt();
	}

	private void settle() throws Exception
	{
		while (executor.live() > 0 || !clientQueue.isEmpty())
		{
			executor.runAll();
			while (!clientQueue.isEmpty())
			{
				clientQueue.poll().run();
			}
			drainEdt();
		}
		drainEdt();
	}

	private static void drainEdt() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
		});
	}

	private Object dependency(Field field)
	{
		switch (field.getName())
		{
			case "client": return client;
			case "clogIndex": return new ClogIndex();
			case "caCatalog": return new CaCatalog();
			case "caTasks": return new CaTasks();
			case "config": return config;
			case "panelProvider": return (Provider<KillClogPanel>) () -> panel;
			case "clientThread": return clientThread;
			case "localClogCache": return localClogCache;
			case "syncService": return syncService;
			case "profileAppearanceService": return appearance;
			case "executor": return executor;
			case "chatNotifier": return chatNotifier;
			case "configManager": return configManager;
			case "menuManager":
				Provider<MenuManager> menus = mock(Provider.class);
				when(menus.get()).thenReturn(mock(MenuManager.class));
				return menus;
			default: return mock(field.getType());
		}
	}

	/** Records scheduled and executed tasks; nothing runs until the test pumps it. */
	private static final class QueuedScheduler extends ScheduledThreadPoolExecutor
	{
		private final List<Task> tasks = new ArrayList<>();
		private long lastDelayMs = -1;

		QueuedScheduler()
		{
			super(1);
		}

		@Override
		public void execute(Runnable command)
		{
			tasks.add(new Task(command));
		}

		@Override
		public ScheduledFuture<?> schedule(Runnable command, long delay, TimeUnit unit)
		{
			lastDelayMs = unit.toMillis(delay);
			Task task = new Task(command, lastDelayMs);
			tasks.add(task);
			return task;
		}

		int live()
		{
			int count = 0;
			for (Task task : tasks)
			{
				if (task.live())
				{
					count++;
				}
			}
			return count;
		}

		long lastDelayMs()
		{
			return lastDelayMs;
		}

		/** Run every live task in queue order, including any queued while running. */
		void runAll()
		{
			for (int i = 0; i < tasks.size(); i++)
			{
				Task task = tasks.get(i);
				if (task.live())
				{
					task.run();
				}
			}
		}
	}

	private static final class Task implements ScheduledFuture<Object>
	{
		private final Runnable command;
		// What is left of its delay: time never passes in these tests.
		private final long delayMs;
		private boolean cancelled;
		private boolean done;

		Task(Runnable command)
		{
			this(command, 0);
		}

		Task(Runnable command, long delayMs)
		{
			this.command = command;
			this.delayMs = delayMs;
		}

		boolean live()
		{
			return !cancelled && !done;
		}

		void run()
		{
			done = true;
			command.run();
		}

		@Override
		public boolean cancel(boolean mayInterruptIfRunning)
		{
			if (done)
			{
				return false;
			}
			cancelled = true;
			return true;
		}

		@Override
		public boolean isCancelled()
		{
			return cancelled;
		}

		@Override
		public boolean isDone()
		{
			return done || cancelled;
		}

		@Override
		public Object get()
		{
			return null;
		}

		@Override
		public Object get(long timeout, TimeUnit unit)
		{
			return null;
		}

		@Override
		public long getDelay(TimeUnit unit)
		{
			return unit.convert(delayMs, TimeUnit.MILLISECONDS);
		}

		@Override
		public int compareTo(Delayed other)
		{
			return 0;
		}
	}

	@Test
	public void automaticSyncOffStopsAnAutomaticSyncAtEitherHandoff() throws Exception
	{
		when(localClogCache.ownLogReadyForActive()).thenReturn(true);

		// Off after the timer fires, before the client thread gathers the push.
		captureListener.run();
		executor.runAll();
		config.automatic = false;
		configChanged("automaticSync");
		settle();
		assertTrue(syncs.isEmpty());

		// Off after the gather, before the dispatch.
		config.automatic = true;
		captureListener.run();
		fireOnce();
		config.automatic = false;
		configChanged("automaticSync");
		settle();
		assertTrue(syncs.isEmpty());

		// The chalice still sends.
		syncHandler.run();
		settle();
		assertEquals(1, syncs.size());
	}

	@Test
	public void anAutomaticSyncClaimedAsAutomaticSyncTurnsOffNeverSends() throws Exception
	{
		when(localClogCache.ownLogReadyForActive()).thenReturn(true);
		captureListener.run();
		executor.runAll();
		// Off between the timer's own check and its claim on the slot, so the cancel found nothing to stop.
		config.automatic = false;
		settle();
		assertTrue(syncs.isEmpty());
	}

	@Test
	public void aRetiredAutomaticSyncLeavesALaterCharacterPublishAlone() throws Exception
	{
		when(localClogCache.ownLogReadyForActive()).thenReturn(true);
		captureListener.run();
		fireOnce();
		config.automatic = false;
		configChanged("automaticSync");

		// A character publish that needs the profile first queues its sync behind the retired one.
		publishHandler.run();
		runClient();
		publishes.get(0).complete(new ProfileAppearanceService.PublishResult(
			ProfileAppearanceService.Outcome.PROFILE_REQUIRED, null));
		settle();
		assertEquals(1, syncs.size());
		syncs.get(0).complete(new SyncService.SyncResult(true, false, "Synced"));
		settle();
		assertEquals(2, publishes.size());
	}

	@Test
	public void anAutomaticRetryDroppedWhileItWaitsLeavesTheNextClickItsRetry() throws Exception
	{
		when(localClogCache.ownLogReadyForActive()).thenReturn(true);
		captureListener.run();
		settle();
		assertEquals(1, syncs.size());
		// The server says busy: the automatic sync's one retry waits on its timer.
		syncs.get(0).complete(new SyncService.SyncResult(false, false, "Busy", true, 2));
		config.automatic = false;
		configChanged("automaticSync");
		settle();
		assertEquals(1, syncs.size());

		// The next click still gets its own retry.
		syncHandler.run();
		settle();
		syncs.get(1).complete(new SyncService.SyncResult(false, false, "Busy", true, 2));
		settle();
		assertEquals(3, syncs.size());
	}

	@Test
	public void aDroppedAutomaticSyncNeverGivesAClickInFlightASecondRetry() throws Exception
	{
		when(localClogCache.ownLogReadyForActive()).thenReturn(true);
		syncHandler.run();
		settle();
		syncs.get(0).complete(new SyncService.SyncResult(false, false, "Busy", true, 2));
		settle();
		assertEquals(2, syncs.size());

		// While the click's one retry is in flight, a capture's automatic sync is dropped.
		captureListener.run();
		config.automatic = false;
		configChanged("automaticSync");
		settle();
		syncs.get(1).complete(new SyncService.SyncResult(false, false, "Busy", true, 2));
		settle();
		assertEquals(2, syncs.size());
	}
}
