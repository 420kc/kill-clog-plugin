package com.killclog;

import com.google.gson.Gson;
import com.google.inject.Provides;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.concurrent.*;
import javax.inject.*;
import javax.swing.SwingUtilities;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.*;
import net.runelite.api.events.*;
import net.runelite.api.gameval.*;
import net.runelite.api.widgets.Widget;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.chat.ChatCommandManager;
import net.runelite.client.config.*;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.*;
import net.runelite.client.game.*;
import net.runelite.client.menus.MenuManager;
import net.runelite.client.plugins.*;
import net.runelite.client.ui.*;
import net.runelite.client.util.*;

/**
 * Kill Clog's plugin: builds the services and the panel, and routes the game's events to them in the order they depend
 * on (the tick's order is pinned by a test, so it stays one handler rather than a subscriber per feature). It is the
 * session tracker's only listener, so the stores, the CA store and the publication flow follow each login from here.
 * RuneLite keeps this instance across disable and enable: the panel and the publication flow are built once and kept,
 * everything else at each start.
 */
@Slf4j
@PluginDescriptor(
	name = "Kill Clog",
	description = "HiScores and Collection Log Overhaul",
	tags = {"boss", "kc", "kill count", "collection log", "clog", "hiscores", "pvm", "pb",
		"personal best", "ironman", "comparison", "sync", "templeosrs", "runeprofile",
		"combat achievements", "lookup", "player lookup", "hiscores replacement", "leaderboard", "profile",
		"ehb", "pets", "raids", "clues", "stats"},
	internalName = "kill-clog",
	legacyDataDirectory = "kill-clog"
)
public class KillClogPlugin extends Plugin
{
	private static final int CLOG_SEARCH_TOGGLE_SCRIPT = 4084;
	private static final String RUNEPROFILE_PLUGIN_NAME = "RuneProfile";

	/** Config keys whose changes require rebuilding the right-click lookup menu entry. */
	private static final java.util.Set<String> MENU_CONFIG_KEYS = java.util.Set.of(
		"playerMenuLookup", "menuLabel", "menuOnPlayers", "menuOnFriendsList",
		"menuOnIgnoreList", "menuOnClanList", "menuOnGuestClanList",
		"menuOnChatChannels", "menuOnChat", "menuOnPrivateMessages", "menuOnGroupIronman");

	@Inject
	private Client client;

	@Inject
	private ChatIconManager chatIconManager;

	@Inject
	private KillClogConfig config;

	@Inject
	private ClientToolbar clientToolbar;

	// RuneLite injects every installed plugin, turned on or not, before it decides whether to start it: the panel
	// is built in startUp, so a plugin left off builds nothing and asks no site for anything.
	@Inject
	private Provider<KillClogPanel> panelProvider;
	private KillClogPanel panel;
	// The panel's killclog.com controls and status line, which the publication and this plugin speak to.
	private PanelStatusRow statusRow;

	@Inject
	private Provider<MenuManager> menuManager;

	@Inject
	private PluginManager pluginManager;

	@Inject
	private NameAutocompleter nameAutocompleter;

	@Inject
	private ClientThread clientThread;

	@Inject
	private ItemManager itemManager;

	@Inject
	private SpriteManager spriteManager;

	@Inject
	private ClogService clogService;

	@Inject
	private RuneProfileService runeProfileService;

	@Inject
	private KillclogService killclogService;

	@Inject
	private HiscoreService hiscoreService;

	@Inject
	private LocalClogCache localClogCache;

	@Inject
	private SyncService syncService;

	@Inject
	private ProfileAppearanceService profileAppearanceService;

	@Inject
	private ScheduledExecutorService executor;

	@Inject
	private LocalCaCache localCaCache;

	@Inject
	private ChatCommandManager chatCommandManager;

	@Inject
	private KillClogChatCommand kclogCommand;

	@Inject
	private KillClogChatEmoji chatEmoji;

	@Inject
	private KillClogChatNotifier chatNotifier;

	@Inject
	private ConfigManager configManager;

	private NavigationButton navButton;
	// Whether the plugin is running, set by start and shutdown under this lock, so a step on another thread that ends after
	// shutdown can't undo it: the tick's copy of the Hardcore world flag.
	private final Object lifecycleLock = new Object();
	private boolean running;
	private PlayerClans playerClans;
	// Who is logged in, decided in this one place; the stores, the panel and the publication flow follow it.
	private final SessionTracker sessions = new SessionTracker();
	@Inject
	private Gson gson;
	// Opens a League's own store; a test seam.
	private java.util.function.Function<String, LocalClogCache> leagueCacheFactory = id ->
		LocalClogCache.league(gson, localClogCache.folder(), id);
	// The store the Collection Log walk started with; a different one means start over.
	private LocalClogCache walkCache;
	private final WorldSession world = new WorldSession(
		() -> client.getGameState() == GameState.LOGGED_IN
			? GameMode.of(client.getWorldType(), killclogService.activeLeague()) : null,
		() -> killclogService.activeLeague(), () -> localClogCache, id -> leagueCacheFactory.apply(id),
		store ->
		{
			store.setOwnLogChangedListener(() -> ownLogChanged(store));
			store.serve(sessions.current());
		});
	private final AdvLogPbs.Watch advLog = new AdvLogPbs.Watch();
	// The account takes up its own log once per login, hop or loading screen and per store, latched when the open
	// store says so (its folder and the account's log arrive on later ticks than the login).
	private boolean accountActivated;
	// Whether this login's world is a Hardcore world, copied each tick while running; lookups ask that world's hiscores
	// beside the regular ones, and a logout, hop or shutdown clears it.
	private volatile boolean onHardcoreWorld;
	// Whether this login has been on the main game: the main store keeps it from then on (serveMainStore).
	private boolean mainReached;
	// The game this login's last tick was in (main, a League, Hardcore Worlds, or unknown); null until its first tick.
	private String game;

	private final ClogSessionState sessionState = new ClogSessionState();
	@Inject
	private ClogIndex clogIndex;
	private final LiveClogSync liveClogSync = new LiveClogSync();
	// Collection Log unlocks heard this tick, run after its subscribers (onGameTick); cleared with the account.
	private final Queue<Runnable> unlocks = new ConcurrentLinkedQueue<>();
	private final ClogWalk clogWalk = new ClogWalk();
	private final LocalCaReader localCaReader = new LocalCaReader();
	// Every Combat Achievement task as the game lists it, read at login.
	@Inject
	private CaTasks caTasks;
	@Inject
	private CaCatalog caCatalog;
	private final ClogLookupMenu lookupMenu = new ClogLookupMenu();
	private PublicationCoordinator publication;
	private SyncSettings syncSettings;
	private ClogPbs clogPbs;
	private KillLog killLog;

	@Provides
	KillClogConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(KillClogConfig.class);
	}

	@Override
	protected void startUp()
	{
		// Saved settings take their current shape before anything reads them, the panel first.
		ConfigMigrations.run(configManager);
		// Built once: RuneLite reuses this instance across disable and enable, and the publication flow keeps it.
		if (panel == null)
		{
			panel = panelProvider.get();
			statusRow = panel.getStatusRow();
			clientThread.invokeLater(() -> CardSprites.load(client, spriteManager));
		}
		else
		{
			// Re-enabled: a setting changed while Kill Clog was off reached no panel, so the ones it holds apply again.
			SwingUtilities.invokeLater(() ->
			{
				panel.onConfigChanged("activityTrayToggle");
				panel.onConfigChanged("enableComparison");
			});
		}
		// RuneLite moves the 2.4 folder in on first use. The store opens it on its
		// own disk thread; a folder that cannot open keeps this session in memory.
		localClogCache.open(this::getPluginDirectory);
		localClogCache.folder().thenAccept(folder -> localCaCache.open(folder == null ? null : folder.join("ca")));

		synchronized (lifecycleLock)
		{
			navButton = sidebarButton();
			clientToolbar.addNavigation(navButton);
			running = true;
		}
		panel.setNameAutocompleter(nameAutocompleter);
		playerClans = new PlayerClans(client, chatIconManager, runeProfileService, world::mainSettled, config::shareClan);
		panel.setClans(playerClans);
		syncService.setClans(playerClans);
		hiscoreService.setOnHardcoreWorld(() -> onHardcoreWorld);

		lookupMenu.start(config, menuManager);

		// One coordinator for as long as this plugin instance lives: RuneLite keeps the instance across disable and
		// enable, and the sync's slot, the push waiting for it and a request still in the air must outlive that, or a
		// plugin switched back on would run a second sync beside the old one.
		if (publication == null)
		{
			publication = new PublicationCoordinator(config, configManager, clientThread, executor,
				sessions, syncService, profileAppearanceService, chatNotifier, statusRow,
				() -> world.mainSettled() ? getLocalAccountType() : null, world::mode,
				() -> world.hardcoreXp(client.getWorldType(), client::getOverallExperience), world::cacheFor,
				killclogService::leagueProfileType);
			sessions.addListener(this::sessionChanged);
		}
		syncSettings = new SyncSettings(config, configManager);
		clogPbs = new ClogPbs(configManager, this::pageCountRead, this::heldPageCount);
		killLog = new KillLog(configManager);
		syncSettings.enforce();
		statusRow.setKillclogSyncHandler(publication::manualSync);
		statusRow.setCharacterPublishHandler(publication::publishCharacter);
		statusRow.setCharacterDeleteHandler(publication::deleteCharacter);
		statusRow.setLockedHandler(() -> clientThread.invokeLater(() -> chatNotifier.send(ChatNotice.SYNC_HELP,
			"Open your Collection Log once so Kill Clog can read it: the chalice and the character button unlock"
				+ " when setup finishes.")));
		panel.setSelfPbs(this::selfPbs);
		// The first tick hands the panel and chat this world's game again.
		world.showAgain();
		statusRow.setSyncArrowEnabled(config.killclogSync());
		statusRow.setCharacterPublishEnabled(publication.characterPublishingEnabled());
		// The sync trigger lives at the data seam: anything that lands in your own log (a walk, a live unlock)
		// schedules a debounced push.
		localClogCache.setOwnLogChangedListener(() -> ownLogChanged(localClogCache));

		kclogCommand.commands().forEach(chatCommandManager::registerCommandAsync);

		// If installed mid-session, run login init on the client thread
		if (client.getGameState() == GameState.LOGGED_IN)
		{
			clientThread.invokeLater(() ->
			{
				sessions.update(client);
				enterLoggedInState(false);
			});
		}
		else if (client.getGameState() == GameState.LOGIN_SCREEN)
		{
			// The game's Collection Log is readable at the login screen: lookups made there open every page.
			clientThread.invokeLater(() ->
			{
				clogIndex.ensureParsed(client, itemManager);
			});
		}

		log.debug("Kill Clog plugin started");
	}

	@Override
	protected void shutDown()
	{
		// The real appearance the game last sent is kept, like the other data, so a re-enable mid-login can publish
		// without a gear change: logout, a hop or a lost connection drops it, and a publish checks it against the
		// worn gear.
		synchronized (lifecycleLock)
		{
			running = false;
			onHardcoreWorld = false;
			clientToolbar.removeNavigation(navButton);
		}
		lookupMenu.stop(config, menuManager);
		kclogCommand.commands().keySet().forEach(chatCommandManager::unregisterCommand);
		localClogCache.shutdown();
		world.close();
		localCaCache.shutdown();
		clogWalk.reset();
		clogIndex.clear();
		caCatalog.clear();
		sessionState.reset();
		liveClogSync.reset();
		unlocks.clear();
		nameAutocompleter.clearClientSnapshot();
		localClogCache.setOwnLogChangedListener(null);
		publication.cancelCharacterPublish();
		publication.cancelSync();
		SwingUtilities.invokeLater(() -> panel.shutdown());
		// The login dies with the plugin: a surviving one would carry the old account into whoever logs in next.
		sessions.end();
		log.debug("Kill Clog plugin stopped");
	}

	private void enterLoggedInState(boolean requestLocalReads)
	{
		if (requestLocalReads)
		{
			sessionState.requestLocalReads();
		}

		killclogService.refreshIndex();
		Session session = sessions.current();
		LocalClogCache cache = world.captureCache();
		if (session.loggedIn() && cache != null)
		{
			String name = session.getName();
			AccountType acctType = getLocalAccountType();
			boolean localClogReady = cache.serve(session);
			SwingUtilities.invokeLater(() -> panel.setLoggedInPlayer(name, acctType));
			if (!requestLocalReads)
			{
				sessionState.requestLocalReads();
			}
			if (localClogReady)
			{
				ownLogServing(cache, name);
			}
			else
			{
				statusRow.setControls(PanelStatusRow.Controls.HIDDEN);
			}
		}

		nameAutocompleter.refreshClientSnapshot();
		GimBadgeLoader.load(client);
		clogIndex.ensureParsed(client, itemManager);
		caTasks.ensureParsed(client);
		caCatalog.capture(client, caTasks);
		sessionState.requestAutoLookup(config.autoLookupOnLogin());
		lookupMenu.warnIfPlayerMenuSlotUnavailable(client, config, chatNotifier, menuManager);
		reconcileClogTotalsFromVarps();
	}

	/**
	 * The log's totals, kept current without chat: the client is sent the Collection Log's counts as varps, so any
	 * unlock (and the burst at login) moves them whatever the player's notification setting. They only rise here; a
	 * whole-log walk is what lowers them. Client thread (varbit events and enterLoggedInState both arrive there).
	 */
	private void reconcileClogTotalsFromVarps()
	{
		String name = sessions.current().getName();
		if (!world.mainSettled() || name == null)
		{
			return;
		}
		if (!localClogCache.hasDataFor(name))
		{
			return;
		}
		int obtained = client.getVarpValue(VarPlayerID.COLLECTION_COUNT);
		int total = client.getVarpValue(VarPlayerID.COLLECTION_COUNT_MAX);
		// The Barbarian Assault page's own count, which the game keeps beside the log's (!gc reads the same varbit).
		int gambles = client.getVarbitValue(VarbitID.BARBASSAULT_GAMBLECOUNT);
		boolean totalsRose = localClogCache.updateTotalsUpward(name, obtained, total);
		boolean gamblesRose = localClogCache.updateHighGamblesUpward(name, gambles);
		if (totalsRose || gamblesRose)
		{
			SwingUtilities.invokeLater(() -> panel.onWalkComplete(name));
		}
	}

	/** A count read off the player's own log page (PageCounts), kept on their main log; the change syncs. */
	private void pageCountRead(String label, int count)
	{
		String name = sessions.current().getName();
		if (world.mainSettled() && name != null)
		{
			localClogCache.setPageCount(name, label, count);
			SwingUtilities.invokeLater(() -> panel.onWalkComplete(name));
		}
	}

	/** The player's own count for a label, as their main log holds it; null for none. */
	private Integer heldPageCount(String label)
	{
		String name = sessions.current().getName();
		return name != null ? localClogCache.pageCount(name, label) : null;
	}

	// Run before Fashionscape (0) and Weapon/Gear/Anim Replacer (1).
	@Subscribe(priority = 2)
	public void onPlayerChanged(PlayerChanged event)
	{
		profileAppearanceService.captureOriginalAppearance(event.getPlayer());
	}

	/**
	 * The store serves this login's own log: the chalice and the character button say whether it holds one, and a log
	 * that does is pushed once. Without that push, a debounced one that fired after logout (or during a world hop) gave
	 * up with nothing to start it again, and the session's last capture stayed unpublished; the server changes nothing
	 * when the log is the same.
	 */
	private void ownLogServing(LocalClogCache cache, String name)
	{
		boolean hasLocalClog = cache.ownLogReady(name);
		statusRow.setControls(controls(hasLocalClog));
		if (hasLocalClog)
		{
			// The log may have loaded after the settle tick's counter reads skipped it: read them for it now.
			clientThread.invokeLater(this::reconcileClogTotalsFromVarps);
			publication.scheduleAutomaticSync();
		}
	}

	/**
	 * The main store serves this login once it has been on the main game, and while its world's game is still unknown;
	 * a League world, even one learned a few ticks after the login (the running League arrives with the sync index),
	 * leaves it serving no one until a hop reaches the main game. So looking yourself up in Main game stats there reads
	 * the providers until your own main log is here, and a hop from the main game to a League keeps it.
	 * Asked again whenever the login or its world's game changes.
	 */
	private void serveMainStore()
	{
		String game = world.mode();
		mainReached |= GameMode.MAIN.equals(game);
		Session now = sessions.current();
		localClogCache.serve(mainReached || game == null ? now : Session.none(now.getNumber()));
	}

	/**
	 * Who is logged in changed: the stores take up the new login (or none), the previous account's hiscore row is
	 * refetched next time, and work from the previous login stands down. On the client thread, before anything else
	 * sees the new session.
	 */
	private void sessionChanged(Session previous, Session now)
	{
		mainReached = false;
		serveMainStore();
		world.serve(now);
		localCaCache.serve(now);
		accountActivated = false;
		if (now.loggedIn())
		{
			// A login asks every site afresh. Only a login: LOGGED_IN also follows each loading screen, and clearing there
			// sent a request to a site that was down at every teleport, and undid its breaker's backoff.
			clogService.clearTempleFailures();
			runeProfileService.clearFailures();
			killclogService.clearFailures();
		}
		if (previous.loggedIn())
		{
			hiscoreService.markDirty(previous.getName());
			publication.cancelCharacterPublish();
			publication.cancelSync();
		}
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		sessions.update(client);
		if (event.getGameState() == GameState.LOGIN_SCREEN
			|| event.getGameState() == GameState.HOPPING
			|| event.getGameState() == GameState.CONNECTION_LOST)
		{
			profileAppearanceService.clearOriginalAppearance();
			onHardcoreWorld = false;
		}
		if (event.getGameState() == GameState.LOGGED_IN)
		{
			accountActivated = false;
			reloadCardSprites();
			enterLoggedInState(true);
		}
		else if (event.getGameState() == GameState.LOGIN_SCREEN)
		{
			reloadCardSprites();
			// Logged out, your name is anyone's: its lookup reads every site, character and clan included.
			SwingUtilities.invokeLater(() -> panel.setLoggedInPlayer(null, null));
			// The sync affordance belongs to the account that just ended. Hiding
			// it also fences a success callback queued during the logout handoff.
			statusRow.setControls(PanelStatusRow.Controls.HIDDEN);
			statusRow.resetSyncFeedback();
			clogWalk.reset();
			liveClogSync.reset();
			unlocks.clear();
			game = null;
			// Read the game's own structure again at once, for lookups made before the next login.
			clogIndex.clear();
			clogIndex.ensureParsed(client, itemManager);
			sessionState.resetAutoLookupSession();
			nameAutocompleter.clearClientSnapshot();
			playerClans.clearClientSnapshot();
			killLog.reset();
			// The login itself ended in the tracker, first: its stores, its account, its hiscore row and its work.
			followWorld();
		}
		else if (event.getGameState() == GameState.HOPPING)
		{
			markLocalHiscoresDirty();
			// A walk never spans two worlds: the next one may be a different game. An unlock heard since the last tick
			// is filed on the next world's first tick only if that world is the same game, never in another game's log.
			clogWalk.reset();
			List<Runnable> heard = new ArrayList<>(unlocks);
			String from = game;
			unlocks.clear();
			unlocks.add(() ->
			{
				if (from != null && from.equals(game))
				{
					heard.forEach(Runnable::run);
				}
			});
		}
		// A region load stays on the same world; everything else may change it.
		if (event.getGameState() != GameState.LOGGED_IN && event.getGameState() != GameState.LOADING)
		{
			unsettleWorld();
		}

		// The owner is known for one POH visit, as in Chat Commands: any region load or hop forgets it, so a friend's
		// log can never linger and block a later reading, or pass for the player's own.
		if (event.getGameState() == GameState.LOADING
			|| event.getGameState() == GameState.HOPPING)
		{
			advLog.dropOwner();
		}
	}

	// Jagex republishes the local player's hiscore row on logout and world
	// hop; the cached self-row predates it, so the next self-search refetches.
	private void markLocalHiscoresDirty()
	{
		String name = sessions.current().getName();
		if (name != null)
		{
			hiscoreService.markDirty(name);
		}
	}

	// Live collection-log unlock messages update local cache immediately.
	@Subscribe
	public void onChatMessage(ChatMessage event)
	{
		if (config.showChatEmojis())
		{
			chatEmoji.rewrite(event);
		}

		// RuneLite keeps one handler per command, so registering !log here would replace RuneProfile's. The raw chat
		// line is read instead, and only while RuneProfile is off.
		String message = event.getMessage();
		if (KillClogChatCommand.isCompatibleLogCommand(event.getType(), message)
			&& !isRuneProfileActive())
		{
			executor.execute(() -> kclogCommand.handleLogCompatibility(event, message));
		}

		killLog.chat(client, event.getType(), event.getMessage(), client.getTickCount());

		// Each boss's latest kill-count message gives an unlock its "obtained at N kc": the kill of the NPC the game
		// credits its loot to, or of the boss whose page holds it (LiveClogSync). SPAM covers filtered game messages.
		if (event.getType() == ChatMessageType.GAMEMESSAGE || event.getType() == ChatMessageType.SPAM)
		{
			ClogUnlockParser.KillContext kill = ClogUnlockParser.parseKillCount(event.getMessage());
			if (kill != null)
			{
				liveClogSync.rememberKill(kill, client.getTickCount());
				liveKill(kill);
			}
		}

		if (event.getType() == ChatMessageType.GAMEMESSAGE)
		{
			String unlockName = ClogUnlockParser.parseItemName(event.getMessage());
			if (unlockName != null)
			{
				unlocks.add(() -> handleCollectionLogUnlock(unlockName, -1, -1));
			}
		}

		// A player whose notification setting is the popup alone never gets the game message; their own clan broadcast
		// is the only chat line of the unlock, and it carries the log's new obtained and total.
		if (event.getType() == ChatMessageType.CLAN_MESSAGE)
		{
			ClogUnlockParser.BroadcastUnlock broadcast =
				ClogUnlockParser.parseClanBroadcast(event.getMessage());
			if (broadcast != null && RsnInputPolicy.sameName(broadcast.playerName, sessions.current().getName()))
			{
				unlocks.add(() -> handleCollectionLogUnlock(broadcast.itemName, broadcast.obtained, broadcast.total));
			}
		}
	}

	/** The boss's count on your own profile follows the game's, so no relog waits on the hiscores. */
	private void liveKill(ClogUnlockParser.KillContext kill)
	{
		String boss = HiscoreService.bossFor(kill.boss);
		String name = sessions.current().getName();
		if (boss != null && name != null && world.mainSettled())
		{
			hiscoreService.liveKill(name, boss, kill.kc);
			SwingUtilities.invokeLater(() -> panel.liveKill(name, boss, kill.kc));
		}
	}

	private void runUnlocks()
	{
		for (Runnable unlock; (unlock = unlocks.poll()) != null; )
		{
			unlock.run();
		}
	}

	// The game names the NPC each loot came from as you receive it: an unlock of one of its items takes that NPC's
	// kill, however long the loot waited on its corpse (LiveClogSync).
	@Subscribe
	public void onServerNpcLoot(ServerNpcLoot event)
	{
		List<String> items = new ArrayList<>(event.getItems().size());
		String name = sessions.current().getName();
		LocalClogCache cache = world.mainSettled() ? world.captureCache() : null;
		boolean dupe = false;
		for (ItemStack item : event.getItems())
		{
			items.add(itemManager.getItemComposition(item.getId()).getName());
			int id = clogIndex.canonicalItemId(itemManager.canonicalize(item.getId()));
			dupe |= cache != null && cache.addLiveDupe(name, id, item.getQuantity(), clogIndex.categoryKeysForItem(id));
		}
		if (dupe)
		{
			SwingUtilities.invokeLater(() -> panel.refreshLocalClog(name));
		}
		liveClogSync.credit(Text.removeTags(event.getComposition().getName()), items, client.getTickCount());
	}

	private void handleCollectionLogUnlock(String itemName, int broadcastObtained, int broadcastTotal)
	{
		LocalClogCache cache = world.captureCache();
		if (cache == null)
		{
			return;
		}
		liveClogSync.handleUnlock(itemName, broadcastObtained, broadcastTotal, client,
			itemManager, clogIndex, cache, chatNotifier,
			panel::onWalkComplete, world.settled());
	}

	// Keeps the local player's Combat Achievements current when a task completes, from its tier's count or the task's own
	// varp, whichever the game sets first (a varp RuneLite doesn't name yet: its tier's count), and the game's catalog
	// current when a tier's threshold moves (a Combat Achievement release).
	@Subscribe
	public void onVarbitChanged(VarbitChanged event)
	{
		if (CombatAchievementTier.isCaVarbit(event.getVarbitId()) || CaTasks.isDoneVarp(event.getVarpId()))
		{
			sessionState.requestCaRead();
		}

		if (event.getVarpId() == VarPlayerID.COLLECTION_COUNT || event.getVarpId() == VarPlayerID.COLLECTION_COUNT_MAX
			|| event.getVarbitId() == VarbitID.BARBASSAULT_GAMBLECOUNT)
		{
			reconcileClogTotalsFromVarps();
		}
		clogPbs.varpChanged(client, event.getVarpId());
		if (event.getVarbitId() == VarbitID.IRONMAN)
		{
			unsettleWorld();
		}
	}

	/** Until the world settles again the game hasn't said your clan, so a sync leaves it out. */
	private void unsettleWorld()
	{
		world.unsettle();
		if (playerClans != null)
		{
			playerClans.clearClientSnapshot();
		}
	}

	/** Read the tasks done in each tier from the game's varbits and keep them for the player logged in. */
	private boolean captureLocalCa()
	{
		if (!world.mainSettled())
		{
			return false;
		}
		caCatalog.capture(client, caTasks);
		return localCaReader.capture(client, sessions.current(), localCaCache, caTasks);
	}

	private boolean isRuneProfileActive()
	{
		return pluginManager.getPlugins().stream()
			.anyMatch(plugin -> RUNEPROFILE_PLUGIN_NAME.equals(plugin.getName())
				&& pluginManager.isPluginActive(plugin));
	}

	/** A logged-in account whose own log has loaded: locked until it's set up, empty or not. */
	private static PanelStatusRow.Controls controls(boolean hasLocalClog)
	{
		return hasLocalClog ? PanelStatusRow.Controls.READY : PanelStatusRow.Controls.LOCKED;
	}

	private void ownLogChanged(LocalClogCache cache)
	{
		// A set-up log counts, an empty one too: a new account's or a fresh Hardcore Worlds run's empty log is its whole
		// truth, and its profile shows from the first login rather than the first item.
		if (cache.ownLogReadyForActive())
		{
			statusRow.setControls(PanelStatusRow.Controls.READY);
			// A first capture makes the log the settle tick's counter reads found missing: read them now, ahead of the
			// debounced push, so a new setup's first sync carries its gambles.
			clientThread.invokeLater(this::reconcileClogTotalsFromVarps);
			publication.scheduleAutomaticSync();
		}
	}

	/** A League world reads its League in the panel and chat; every other world, or none, the main game. */
	private void followWorld()
	{
		world.follow((league, leagueLog, active) ->
		{
			serveMainStore();
			kclogCommand.readLeague(league, leagueLog);
			SwingUtilities.invokeLater(() -> panel.followWorld(league, leagueLog, active));
		});
	}

	/**
	 * Your PBs for panel bosses in one game: the main game's profiles, or the League's announced one. RuneLite lists
	 * every saved profile on each ask, so the grid asks once for all its bosses.
	 */
	private java.util.function.UnaryOperator<String> selfPbs(String league)
	{
		java.util.List<String> keys = PersonalBests.profileKeys(configManager.getRSProfiles(), sessions.current().getAccountHash(),
			league == null ? RuneScapeProfileType.STANDARD.name() : killclogService.leagueProfileType(league));
		PersonalBests pbs = new PersonalBests(configManager, keys);
		return pbs::pbText;
	}

	/**
	 * The tick, in the order its steps depend on: who is logged in, the world settling (the counters and CA tiers it
	 * held back), the account taking up its own log, that log's reset and name-change lines, the account type and CA
	 * reads, the automatic lookup, which reads what every step before it decided, then the log walk and the Adventure
	 * Log. One handler on purpose: split across subscribers, the order would be a priority on each of them
	 * (PluginPublicationCharacterizationTest.theTicksStepsRunInTheOrderTheyDependOn).
	 */
	@Subscribe
	public void onGameTick(GameTick event)
	{
		clogPbs.settle(client.getGameCycle());
		// Unlocks heard since the last tick run after every subscriber to this one, RuneLite's LootManager among them,
		// which posts the game's loot credit for it: Hooks.tick posts the game tick, then runs what was invoked later. A
		// chat line can arrive a client cycle before its tick, and an unlock read before its credit would take a plain
		// monster's drop for its page's boss.
		if (!unlocks.isEmpty())
		{
			clientThread.invokeLater(this::runUnlocks);
		}
		// The names only feed the search box's autofill, so a refresh every three seconds is fresh enough.
		if (client.getTickCount() % 5 == 0)
		{
			nameAutocompleter.refreshClientSnapshot();
		}
		playerClans.refreshClientSnapshot();
		synchronized (lifecycleLock)
		{
			onHardcoreWorld = running && GameMode.hardcore(client.getWorldType());
		}
		sessions.update(client);
		boolean settledNow = world.tick();
		if (settledNow)
		{
			// Counters and CA tiers read before the world settled were skipped: take them now.
			reconcileClogTotalsFromVarps();
			sessionState.requestCaRead();
		}
		followWorld();
		// A hop into another game leaves the last one's kills behind: they never credit an item there.
		String now = world.mode() + "/" + onHardcoreWorld;
		if (!now.equals(game))
		{
			if (game != null)
			{
				liveClogSync.reset();
			}
			game = now;
		}
		long hardcoreXp = world.hardcoreXp(client.getWorldType(), client::getOverallExperience);

		// The account takes up its own log, following any name change (the server moves its own copy on the next sync).
		// In memory only; the store says no until its folder has loaded, and this tries again.
		LocalClogCache activeCache = world.captureCache();
		Session session = sessions.current();
		if (!accountActivated && activeCache != null && activeCache.serve(session))
		{
			accountActivated = true;
			ownLogServing(activeCache, session.getName());
		}
		ownLogLines(session, hardcoreXp);
		recheckAccountType(session);
		if (sessionState.pendingCaRead() && captureLocalCa())
		{
			sessionState.setPendingCaRead(false);
			// The login's lookup of you began before this reading, with last session's tiers.
			SwingUtilities.invokeLater(() -> panel.onOwnCaRead(session.getName()));
		}
		autoLookup(session);
		walkLog();
		advLog.onTick(client, configManager);
	}

	/** A Hardcore Worlds reset starts your log over, and a name change takes it along; each says so in chat. */
	private void ownLogLines(Session session, long hardcoreXp)
	{
		String hardcoreName = session.getName();
		// The log's size arrives with its count, so a count read before either did says nothing.
		int counted = client.getVarpValue(VarPlayerID.COLLECTION_COUNT_MAX) > 0 ? client.getVarpValue(VarPlayerID.COLLECTION_COUNT) : -1;
		if (localClogCache.startOverOnReset(hardcoreName, hardcoreXp, counted))
		{
			chatNotifier.send(ChatNotice.SYNC_RESULT, "Kill Clog started your Collection Log over for your new run.");
			// This tick's counter reads went to the run that ended: the fresh log takes the new run's, gambles too.
			reconcileClogTotalsFromVarps();
			ownLogServing(localClogCache, hardcoreName);
			SwingUtilities.invokeLater(() -> panel.onWalkComplete(hardcoreName));
		}
		String previousName = localClogCache.consumeRenameNotice();
		if (previousName != null)
		{
			chatNotifier.send(ChatNotice.SYNC_RESULT,
				"Kill Clog followed your name change from '" + previousName
				+ "' - your Collection Log came along.");
			String renameName = session.getName();
			if (renameName != null)
			{
				SwingUtilities.invokeLater(() -> panel.onWalkComplete(renameName));
			}
		}
	}

	private void recheckAccountType(Session session)
	{
		if (sessionState.pendingAcctTypeRecheck())
		{
			String name = session.getName();
			if (name != null)
			{
				sessionState.clearAcctTypeRecheck();
				AccountType acctType = getLocalAccountType();
				SwingUtilities.invokeLater(() -> panel.setLoggedInPlayer(name, acctType));
			}
		}
	}

	/** Your own profile looks itself up once a login, when nobody else's is showing. */
	private void autoLookup(Session session)
	{
		if (sessionState.pendingAutoLookup())
		{
			String name = session.getName();
			if (name != null)
			{
				// A world with no known game still shows the main log, as it always has.
				LocalClogCache cache = world.captureCache() != null ? world.captureCache() : localClogCache;
				if (cache.serve(session))
				{
					sessionState.markAutoLookupStarted();
					// The login often arrives before the player's name can be read. This tick waits until the store has
					// settled whose log it holds, so a file left under the name by another account can never show as
					// the player's own.
					statusRow.setControls(controls(cache.ownLogReady(name)));
					captureLocalCa();
					AccountType acctType = getLocalAccountType();
					SwingUtilities.invokeLater(() ->
					{
						panel.setLoggedInPlayer(name, acctType);

						// Do not overwrite the user's research. LOGGED_IN fires on
						// every world hop, so skip auto-lookup when viewing someone else.
						String displayed = panel.getDisplayedRsn();
						if (displayed != null && !RsnInputPolicy.sameName(displayed, name))
						{
							return;
						}

						panel.setPlayerName(name);
						panel.doLookup();
					});
				}
			}
		}
	}

	/** The Collection Log walk, started over when the world's store changes under it. */
	private void walkLog()
	{
		LocalClogCache cache = world.captureCache();
		if (cache != walkCache)
		{
			clogWalk.reset();
			walkCache = cache;
		}
		if (cache != null)
		{
			clogWalk.onGameTick(client, clogIndex, cache,
				chatNotifier, liveClogSync::resetFirstSyncWarning,
				panel::onWalkComplete, world.settled());
		}
	}

	@Subscribe
	public void onWidgetLoaded(WidgetLoaded event)
	{
		if (event.getGroupId() == InterfaceID.COLLECTION)
		{
			// Ask for a whole-log walk once the player's log is ready. The script a page runs as it opens is not the
			// whole log.
			clogWalk.onCollectionLogOpened(client);
		}

		advLog.onWidgetLoaded(event.getGroupId());
	}

	@Subscribe
	public void onScriptPreFired(ScriptPreFired event)
	{
		ScriptEvent script = event.getScriptEvent();
		if (script == null)
		{
			return;
		}

		// Native Search can run without a MenuOptionClicked event. Observe its
		// opening callback before it emits the full obtained-item stream.
		if (isCollectionLogSearchScript(event.getScriptId(), script))
		{
			onCollectionLogSearch();
		}

		clogWalk.captureScriptArguments(client, event.getScriptId(),
			script.getArguments(), client.getTickCount());
	}

	// The log drew a page: its Personal Best line, the game's own record, when it has one.
	@Subscribe
	public void onScriptPostFired(ScriptPostFired event)
	{
		if (event.getScriptId() == net.runelite.api.ScriptID.COLLECTION_DRAW_LIST)
		{
			clogPbs.pageDrawn(client);
		}
	}

	private boolean isCollectionLogSearchScript(int scriptId, ScriptEvent script)
	{
		if (scriptId != CLOG_SEARCH_TOGGLE_SCRIPT)
		{
			return false;
		}
		Widget source = script.getSource();
		Object[] args = script.getArguments();
		if (source == null || source.getId() >>> 16 != InterfaceID.COLLECTION || source.isHidden()
			|| args == null || args.length < 2 || !(args[1] instanceof Integer) || (int) args[1] != 0)
		{
			return false;
		}
		// 4084 calls toggle procedure 4085: an already visible Search or a
		// force-close argument closes it. Neither is a new full-log capture.
		Widget search = client.getWidget(InterfaceID.Collection.CONTENT_SEARCH);
		return search != null && search.isSelfHidden();
	}

	/** A pack or theme that replaced a sprite the cards wear redraws them in it, however long it took to apply. */
	@Subscribe
	public void onClientTick(ClientTick event)
	{
		if (CardSprites.changed(client))
		{
			reloadCardSprites();
		}
	}

	/** The cards' sprites read again (a pack's where one replaces them), then their colors and the character icon. */
	private void reloadCardSprites()
	{
		CardSprites.load(client, spriteManager);
		SwingUtilities.invokeLater(panel::reloadCardLook);
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		if (!event.getGroup().equals("killclog"))
		{
			return;
		}

		if (MENU_CONFIG_KEYS.contains(event.getKey()))
		{
			// Refresh the menu option when its label or locations change.
			lookupMenu.refresh(config, menuManager);
		}

		if ("killclogSync".equals(event.getKey()))
		{
			// The opt-in pushes the log of the login and era it was made in: a logout can land while this runs.
			int optedInEra = publication.syncEra();
			Session optedIn = sessions.current();
			statusRow.setSyncArrowEnabled(config.killclogSync());
			if (config.killclogSync())
			{
				syncSettings.syncTurnedOn();
				characterPublishFollowsSettings();
				// Opting in mid-session pushes the already-captured log right
				// away; nothing else fires until the next capture or unlock.
				publication.pushNow(optedIn, optedInEra, true);
			}
			else
			{
				syncSettings.enforce();
				characterPublishFollowsSettings();
				publication.cancelSync();
			}
		}
		else if ("silentAutomaticSync".equals(event.getKey()))
		{
			statusRow.refreshSyncFeedbackSettings();
		}
		else if ("automaticSync".equals(event.getKey()))
		{
			syncSettings.enforce();
			if (!config.automaticSync())
			{
				publication.cancelAutomaticSync();
			}
		}
		else if ("characterModel".equals(event.getKey()))
		{
			syncSettings.enforce();
			characterPublishFollowsSettings();
		}
		else if ("shareClan".equals(event.getKey()) && config.killclogSync())
		{
			// Share Clan takes effect at once, either way: off, killclog.com stops naming the clan now rather than at
			// the next sync, which with Automatic Sync off waits for a press. The push is the opt-in's, on this login.
			publication.pushNow(sessions.current(), publication.syncEra(), true);
		}

		SwingUtilities.invokeLater(() -> panel.onConfigChanged(event.getKey()));
	}

	private NavigationButton sidebarButton()
	{
		return NavigationButton.builder()
			.tooltip("Kill Clog")
			.icon(getIcon())
			// Kill Clog's place until a player drags the icon elsewhere: RuneLite's sidebar is reordered by hand.
			.priority(6)
			.panel(panel)
			.build();
	}

	/** The character button follows sync and the character setting together; turning either off withdraws it. */
	private void characterPublishFollowsSettings()
	{
		boolean enabled = publication.characterPublishingEnabled();
		statusRow.setCharacterPublishEnabled(enabled);
		if (!enabled)
		{
			publication.cancelCharacterPublish();
		}
	}

	private void openPanelAndLookup(String name)
	{
		SwingUtilities.invokeLater(() ->
		{
			clientToolbar.openPanel(navButton);
			panel.setPlayerName(name);
			panel.doLookup();
		});
	}

	@Subscribe
	public void onMenuEntryAdded(MenuEntryAdded event)
	{
		lookupMenu.addLookupEntry(event, client, config, this::openPanelAndLookup);
	}

	@Subscribe
	public void onMenuOptionClicked(MenuOptionClicked event)
	{
		if (isCollectionLogSearchClick(event.getMenuOption(), event.getMenuEntry().getParam1()))
		{
			// Start the walk before the game's Search action runs script 4100 for every obtained item. Opening the
			// Collection Log is too early: the page it opens on can run the same script, and that is not the whole log.
			onCollectionLogSearch();
		}
		lookupMenu.handlePlayerLookup(event, config, this::openPanelAndLookup);
	}

	private void onCollectionLogSearch()
	{
		clogIndex.ensureParsed(client, itemManager);
		LocalClogCache cache = world.captureCache();
		if (cache != null)
		{
			clogWalk.onCollectionLogSearch(client, clogIndex, cache, chatNotifier);
		}
	}

	static boolean isCollectionLogSearchClick(String option, int widgetId)
	{
		return option != null
			&& "Search".equalsIgnoreCase(Text.removeTags(option).trim())
			&& widgetId >>> 16 == InterfaceID.COLLECTION;
	}

	private AccountType getLocalAccountType()
	{
		return AccountType.fromRuneLiteVarbit(client.getVarbitValue(VarbitID.IRONMAN));
	}

	private BufferedImage getIcon()
	{
		return KillClogIcons.pluginIconOrCollectionLog(itemManager);
	}
}
