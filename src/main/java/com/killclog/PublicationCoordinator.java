package com.killclog;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import javax.swing.SwingUtilities;
import lombok.*;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.*;
import net.runelite.client.hiscore.HiscoreSkill;

/**
 * The plugin's publication flow: the debounced killclog.com sync push with its one slot and the push waiting for it,
 * and the character publish that may run one sync of the log first and try again once. Event subscriptions stay in
 * the plugin; it forwards the moments that matter (captures, login, logout, opt-in, opt-out, shutdown) and hands the
 * panel's feedback in through {@link Feedback}.
 *
 * <p>One owner: every bit of the flow's state belongs to a serial executor, and every other thread (the client's, the
 * panel's, a timer's, a network reply's) only posts to it, so a check and the change it allows are never pulled apart.
 * Work that leaves the owner (the client thread's gather, the network) carries tokens back: the login it is for, the
 * era it was asked in (an opt-out, logout or shutdown moves it on at once), and its attempt's number. The two places a
 * request goes out, the sync gate's commit and the character's send, check their tokens under their own lock, so
 * nothing goes once its withdrawal has returned.
 */
@Slf4j
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class PublicationCoordinator
{
	/** The panel's side of the flow. Every call arrives on the Swing thread. */
	interface Feedback
	{
		void showSyncProgress(boolean manual, String text, boolean autoClear);

		void showSyncResult(boolean manual, boolean ok, String message);

		void showCharacterPublishStatus(CharacterStatus status, boolean autoClear, String failureMessage);

		/** The sync's own line and memory taken down, nothing else on the row. */
		void resetSyncFeedback();
	}

	// Quiet time: a log walk lands page after page, and one push carries them all once the captures stop for this
	// long. A walk that never pauses still sends a minute after its first capture.
	static final int SYNC_DEBOUNCE_SECONDS = 10;
	static final long SYNC_MAX_WAIT_MS = 60_000L;
	private static final String SYNC_FAILED = "Collection Log sync failed. See the client log.";
	static final int NONE = -1;

	private final KillClogConfig config;
	private final ConfigManager configManager;
	private final ClientThread clientThread;
	private final ScheduledExecutorService executor;
	private final SessionTracker sessions;
	private final SyncService syncService;
	private final ProfileAppearanceService profileAppearanceService;
	private final KillClogChatNotifier chatNotifier;
	private final Feedback feedback;
	private final Supplier<AccountType> localAccountType;
	// The world's game mode, each mode's own store and a League's RuneLite PB profile type;
	// no mode means nothing is sent.
	private final Supplier<String> mode;
	// On the client thread: the world's Hardcore Worlds reading (total XP, 0 before it settles, -1 off it), taken with
	// the game each push gathers for, so a push never carries another login's.
	private final LongSupplier hardcoreXp;
	private final Function<String, LocalClogCache> modeCache;
	private final Function<String, String> leagueProfileType;

	// The owner, and everything only its tasks touch.
	private final SerialExecutor owner = new SerialExecutor();
	private final KillclogSyncGate<Push> syncGate = new KillclogSyncGate<>(Push::merge);
	private ScheduledFuture<?> pendingTimer;
	// The push that timer sends; a timer whose push is no longer this one was superseded.
	private Push pendingPush;
	// Whether the push waiting is an automatic one, which a capture may push back, and when its first capture came.
	private boolean pendingAutomatic;
	private long quietSince;
	// The login the server turned away (opted out, the name another account's, an update needed): its automatic
	// pushes stop, so the log stops leaving the client, until the next login or a click's attempt.
	private long stoppedSession = -1;
	// A sync killclog.com failed rests the automatic ones: a minute, doubling to ten, or as long as the server asked.
	// While it is down, a push and its failure line would otherwise follow every loading screen. A click still sends,
	// the next sync that lands ends the doubling, and a refusal made here (no log set up yet) rests nothing.
	private long restUntil;
	private int failures;
	/* package */ java.util.function.LongSupplier clock = System::currentTimeMillis;
	// The attempt whose line ("syncing...", "retrying...") the row shows, 0 for none: a line comes down only for its own.
	private volatile int lineAttempt;

	// The character request, one at a time. The generation only grows: a withdrawal moves it on, so work from before
	// can never act, wait or free the slot again. A request keeps its slot through its log's sync and retry. Read on
	// the Swing thread to fence status lines, so volatile; changed only by the owner.
	private volatile int characterGeneration;
	private int characterHolder = NONE;
	private int characterWaiting = NONE;
	private boolean characterPrerequisiteAttempted;
	private Session characterSession = Session.none(0);
	private int characterRequestEra;
	// The character's withdrawal fence: turning publication off, or a logout, moves the era at once, and a request's
	// final send checks it in the same step, so nothing goes once the withdrawal has returned.
	private final Object characterFence = new Object();
	private int characterEra;

	boolean characterPublishingEnabled()
	{
		return config.killclogSync() && config.characterModel();
	}

	/**
	 * One push of the log: the login it is for, taken where it began (a press, the opt-in, a capture); the era it was
	 * asked in; its game (null follows the world); whether a player asked for it; the character request it is the sync
	 * for, by generation (NONE for none); when it was asked; the games whose one advised retry it has spent; and the
	 * attempt whose line speaks for it while it waits (0 for none).
	 */
	@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
	static final class Push
	{
		private static final java.util.concurrent.atomic.AtomicLong ASKED = new java.util.concurrent.atomic.AtomicLong();

		final Session session;
		final int era;
		final String mode;
		final boolean manual;
		final int forCharacter;
		final long asked;
		final Set<String> retried;
		final int line;
		// Whether this is the server's retry of its own ask: fixed, so the lead between two never shifts with merging.
		final boolean retryOfAsk;
		// Automatic sync's era it was asked in, and whether it carries a server-advised wait (kept through merging).
		final int automaticEra;
		final boolean holdsWait;
		// Other games' pushes it took in when they met, each owed its own push once this one's attempt ends: one game's
		// waiting push never stands in for another's (a main capture over a League's).
		final Set<String> owed;

		/** A push asked for now, with the eras it was asked in. */
		static Push ask(Session session, int era, int automaticEra, String mode, boolean manual, int forCharacter)
		{
			return new Push(session, era, mode, manual, forCharacter, ASKED.incrementAndGet(), Collections.emptySet(), 0,
				false, automaticEra, false, Collections.emptySet());
		}

		/** The server's one retry, for the game its attempt resolved, its line kept by that attempt, and its wait. */
		Push retriedIn(String game, int attempt)
		{
			Set<String> spent = new HashSet<>(retried);
			spent.add(game);
			return new Push(session, era, game, manual, forCharacter, asked, Collections.unmodifiableSet(spent), attempt,
				true, automaticEra, true, owed);
		}

		Push withoutCharacter()
		{
			return new Push(session, era, mode, manual, NONE, asked, retried, line, retryOfAsk, automaticEra, holdsWait,
				owed);
		}

		/**
		 * This push, owing a waiting one's game its own push once this one's attempt ends. Its own game adds nothing: this
		 * push carries that game's store as it stands when it goes. Another login's or era's waiting push owes nothing.
		 */
		Push owing(Push waiting)
		{
			if (waiting.session.getNumber() != session.getNumber() || waiting.era != era)
			{
				return this;
			}
			Set<String> owes = new HashSet<>(owed);
			owes.add(game(waiting.mode));
			owes.addAll(waiting.owed);
			owes.remove(game(mode));
			// The later Automatic sync era stands, as a merge keeps it, so a push owed here is never refused for an older one.
			return new Push(session, era, mode, manual, forCharacter, asked, retried, line, retryOfAsk,
				Math.max(automaticEra, waiting.automaticEra), holdsWait, Collections.unmodifiableSet(owes));
		}

		/** Whether its one advised retry is spent for its game: it never retries again. */
		boolean retry()
		{
			return retried.contains(mode);
		}

		/** A click's or a character's: it goes past Automatic sync being off, and nothing automatic stands in for it. */
		boolean deliberate()
		{
			return manual || forCharacter != NONE;
		}

		/** The later of two to lead: a click over an automatic push, then the later asked, a retry after its own push. */
		private static boolean leads(Push one, Push other)
		{
			if (one.manual != other.manual)
			{
				return one.manual;
			}
			if (one.asked != other.asked)
			{
				return one.asked > other.asked;
			}
			return one.retryOfAsk && !other.retryOfAsk;
		}

		/**
		 * Two pushes go as one, the same in whatever order and grouping they meet: pushes of two logins, or of two eras
		 * of one, never mix (the newer stands whole; both only grow); within one, the lead's game and age, a click if
		 * either was, the newer character request (generations only grow), the retries spent by either, any
		 * server-advised wait either carries, and every other game either was asked for, owed (a push and its own retry
		 * are one ask, so the game its retry resolved owes nothing).
		 */
		static Push merge(Push one, Push other)
		{
			if (one.session.getNumber() != other.session.getNumber())
			{
				return one.session.getNumber() > other.session.getNumber() ? one : other;
			}
			if (one.era != other.era)
			{
				return one.era > other.era ? one : other;
			}
			Push lead = leads(other, one) ? other : one;
			Push led = lead == one ? other : one;
			Set<String> spent = new HashSet<>(one.retried);
			spent.addAll(other.retried);
			Set<String> owed = new HashSet<>(one.owed);
			owed.addAll(other.owed);
			if (led.asked != lead.asked)
			{
				owed.add(game(led.mode));
			}
			owed.remove(game(lead.mode));
			return new Push(lead.session, lead.era, lead.mode, one.manual || other.manual,
				Math.max(one.forCharacter, other.forCharacter), lead.asked, Collections.unmodifiableSet(spent),
				Math.max(one.line, other.line), lead.retryOfAsk, Math.max(one.automaticEra, other.automaticEra),
				one.holdsWait || other.holdsWait, Collections.unmodifiableSet(owed));
		}

		/** The game a push is for: a push that follows the world is the main game's. */
		private static String game(String mode)
		{
			return mode == null ? GameMode.MAIN : mode;
		}
	}

	// ── entry points: any thread; each takes its tokens where it begins, then posts to the owner ──

	/** A capture, login or settled identity, on the client thread: one quiet push for this game after the debounce. */
	void scheduleAutomaticSync()
	{
		int automatic = syncGate.automaticEra();
		int era = syncGate.era();
		Push push = Push.ask(sessions.current(), era, automatic, mode.get(), false, NONE);
		owner.execute(() -> schedule(SYNC_DEBOUNCE_SECONDS, push));
	}

	/**
	 * Manual web pushes (the panel sync button, an explicit opt-in) narrate in chat;
	 * automatic ones (capture debounce and login catch-up) default to silent
	 * panel feedback. Chat still follows its separate setting.
	 */
	void pushNow(Session origin, int era, boolean manual)
	{
		pushNow(origin, era, manual, NONE);
	}

	/** The sync's era now: a press or an opt-in takes it with its login, before anything else. */
	int syncEra()
	{
		return syncGate.era();
	}

	private void pushNow(Session origin, int era, boolean manual, int forCharacter)
	{
		int automatic = syncGate.automaticEra();
		// The game it pushes is read on the client thread; a logout before the hop drops it.
		clientThread.invoke(() ->
		{
			String game = mode.get();
			owner.execute(() ->
			{
				if (sessions.isCurrent(origin))
				{
					schedule(0, Push.ask(origin, era, automatic, game, manual, forCharacter));
				}
				else
				{
					failWaiting(forCharacter);
				}
			});
		});
	}

	/**
	 * The panel's sync control: push now, skipping any debounce in wait. The gate remembers a click made while a
	 * request is in the air, so a control that only flashes its icon never loses a press.
	 */
	void manualSync()
	{
		int era = syncGate.era();
		Session pressed = sessions.current();
		if (config.killclogSync())
		{
			pushNow(pressed, era, true);
		}
	}

	/** Opt-out, logout, shutdown: the era moves on at once, so nothing begun before claims, commits or speaks. */
	void cancelSync()
	{
		int era = syncGate.cancel();
		owner.execute(() -> withdrawSync(era));
		// A request already in the air keeps the slot until it completes (no overlap on re-enable); its completion
		// finds its era passed and stays silent.
	}

	/**
	 * Automatic sync turned off: an automatic push not yet sent never goes, waiting on its timer or its retry, and one
	 * in the air is silenced, its line taken down; a click or a character's own sync goes on.
	 */
	void cancelAutomaticSync()
	{
		int silenced = syncGate.withdrawAutomatic();
		int cutoff = syncGate.automaticEra();
		owner.execute(() -> withdrawAutomatic(silenced, cutoff));
	}

	/** The owner's half of an opt-out: only what was asked before it goes; a push asked in the new era stays. */
	private void withdrawSync(int era)
	{
		if (pendingPush != null && pendingPush.era < era)
		{
			dropPending();
		}
	}

	/** Whether turning Automatic sync off (to {@code cutoff}) withdraws this push: automatic, asked before it. */
	private static boolean withdrawnBy(Push push, int cutoff)
	{
		return !push.deliberate() && push.automaticEra < cutoff;
	}

	/** The owner's half of Automatic sync off: only an automatic push asked before it; one asked since stays. */
	private void withdrawAutomatic(int silenced, int cutoff)
	{
		takeLineDown(silenced);
		if (pendingPush != null && withdrawnBy(pendingPush, cutoff))
		{
			takeLineDown(pendingPush.line);
			dropPending();
		}
	}

	void publishCharacter()
	{
		int era = characterEra();
		Session pressed = sessions.current();
		owner.execute(() -> startCharacterRequest(pressed, era, NONE, CharacterStatus.RENDERING,
			profileAppearanceService::publishCurrent, this::handleCharacterPublishResult));
	}

	/**
	 * Shift-click on the character: removes it from killclog.com, so the profile goes back to having none. It shares
	 * the publish's one-at-a-time slot and its status line.
	 */
	void deleteCharacter()
	{
		int era = characterEra();
		Session pressed = sessions.current();
		owner.execute(() -> startCharacterRequest(pressed, era, NONE, CharacterStatus.DELETING,
			profileAppearanceService::deleteCurrent, this::characterDone));
	}

	/** Publication turned off, or a logout: no character request goes out from the moment this returns. */
	void cancelCharacterPublish()
	{
		int era;
		synchronized (characterFence)
		{
			era = ++characterEra;
		}
		owner.execute(() -> withdrawCharacter(era));
	}

	/** The owner's half of a character withdrawal: a request pressed in the new era is newer than it, and stays. */
	private void withdrawCharacter(int era)
	{
		// Held or already finished, a request pressed in this era or later is newer than the withdrawal.
		if (characterRequestEra >= era)
		{
			return;
		}
		int generation = ++characterGeneration;
		characterHolder = NONE;
		characterWaiting = NONE;
		characterPrerequisiteAttempted = false;
		showCharacterPublishStatus(generation, CharacterStatus.CLEAR, false);
	}

	private int characterEra()
	{
		synchronized (characterFence)
		{
			return characterEra;
		}
	}

	// ── sync push: the owner's ─────────────────────────────────────────

	/**
	 * Whether a push goes now: sync is on, its era and login last; a click always; a character's own sync while that
	 * request still waits on it; an automatic one with Automatic sync on and its login not turned away.
	 */
	private boolean sends(Push push)
	{
		if (!config.killclogSync() || push.era != syncGate.era() || !sessions.isCurrent(push.session))
		{
			return false;
		}
		if (push.manual)
		{
			return true;
		}
		if (push.forCharacter != NONE)
		{
			return waitingFor(push.forCharacter);
		}
		return config.automaticSync() && push.automaticEra == syncGate.automaticEra()
			&& push.session.getNumber() != stoppedSession && clock.getAsLong() >= restUntil;
	}

	/** The settings still want it sent: sync on, and an automatic push with Automatic sync on. Any thread. */
	private boolean stillWanted(Push push)
	{
		return config.killclogSync() && (push.deliberate() || config.automaticSync());
	}

	/** A push whose character request was withdrawn is just a push again, so it goes, or not, on its own terms. */
	private Push live(Push push)
	{
		return push.forCharacter == NONE || waitingFor(push.forCharacter) ? push : push.withoutCharacter();
	}

	/**
	 * A push after its delay. A push that can't go fails the character request it was for, so none waits forever. An
	 * automatic push while another automatic one waits starts its quiet time again, up to the minute's cap; one behind
	 * a click, a character's sync or a retry rides it. A click or a character's sync takes over what waits, merged.
	 */
	private void schedule(int delaySeconds, Push asked)
	{
		Push push = live(asked);
		if (!sends(push))
		{
			abandon(push, 0);
			return;
		}
		long now = clock.getAsLong();
		long delayMs = delaySeconds * 1000L;
		if (pendingPush != null && !sends(live(pendingPush)))
		{
			// Waiting work a withdrawal has made obsolete never stands in for a live push; its cleanup may still be
			// on its way.
			takeLineDown(pendingPush.line);
			dropPending();
		}
		if (pendingPush != null)
		{
			if (!push.deliberate())
			{
				// Merged either way, so another game's waiting push is never dropped for this one.
				long left = quietSince + SYNC_MAX_WAIT_MS - now;
				startTimer(pendingAutomatic && !push.retry() && left > 0 ? Math.min(delayMs, left)
					: pendingTimer.getDelay(TimeUnit.MILLISECONDS), Push.merge(pendingPush, push));
				return;
			}
			if (pendingPush.holdsWait && pendingTimer != null)
			{
				// The server asked for this wait: a click or a character's sync asked meanwhile rides what is left of
				// it, by the timer's own clock.
				delayMs = Math.max(delayMs, pendingTimer.getDelay(TimeUnit.MILLISECONDS));
			}
			push = Push.merge(pendingPush, push);
		}
		quietSince = now;
		startTimer(delayMs, push);
	}

	private void startTimer(long delayMs, Push push)
	{
		if (pendingTimer != null)
		{
			pendingTimer.cancel(false);
		}
		pendingPush = push;
		pendingAutomatic = !push.deliberate() && !push.retry();
		try
		{
			pendingTimer = executor.schedule(() -> owner.execute(() -> fire(push)), delayMs, TimeUnit.MILLISECONDS);
		}
		catch (RuntimeException e)
		{
			pendingPush = null;
			pendingTimer = null;
			abandon(push, 0);
		}
	}

	/** The push waiting on its timer, if any, never fires. */
	private void dropPending()
	{
		if (pendingTimer != null)
		{
			pendingTimer.cancel(false);
		}
		pendingTimer = null;
		pendingPush = null;
	}

	/** A timer fired: its push goes, unless another has taken its place since. */
	private void fire(Push push)
	{
		if (push != pendingPush)
		{
			return;
		}
		pendingPush = null;
		pendingTimer = null;
		send(push);
	}

	private void launchQueued()
	{
		Push queued = syncGate.takeQueued();
		if (queued != null)
		{
			schedule(0, queued);
		}
	}

	private void send(Push asked)
	{
		Push push = live(asked);
		if (!sends(push))
		{
			abandon(push, 0);
			return;
		}
		int attempt = syncGate.begin(push, push.era,
			push.deliberate() ? KillclogSyncGate.DELIBERATE : push.automaticEra);
		if (attempt == KillclogSyncGate.BUSY)
		{
			return;
		}
		if (attempt == KillclogSyncGate.STALE)
		{
			abandon(push, 0);
			return;
		}
		if (push.manual)
		{
			// A click's attempt begins: its login's automatic pushes go again.
			stoppedSession = -1;
		}
		clientThread.invoke(() ->
		{
			// Any throw before the request takes ownership must release the slot, or sync is silently dead until
			// restart: the client thread swallows the exception and the player sees nothing.
			try
			{
				gather(push, attempt);
			}
			catch (RuntimeException e)
			{
				log.warn("killclog sync push failed before dispatch", e);
				owner.execute(() -> failBeforeSend(push, attempt));
			}
		});
	}

	/** On the client thread: the game, its store, the account type and the PBs the attempt carries. */
	private void gather(Push push, int attempt)
	{
		if (standsDown(push, attempt))
		{
			return;
		}
		// A League sync reads only that League's store and profile, so it finishes after a hop off its worlds; a
		// main sync needs a settled main world, so it follows this one. A retry is for the game its attempt resolved:
		// a main one off the main game is let go, since the main account type answers only on a settled main world.
		String world = mode.get();
		long hardcore = hardcoreXp.getAsLong();
		String gameMode = push.retry() ? (GameMode.MAIN.equals(push.mode) && !GameMode.MAIN.equals(world) ? null
			: push.mode) : push.mode == null || GameMode.MAIN.equals(push.mode) ? world : push.mode;
		LocalClogCache cache = gameMode == null ? null : modeCache.apply(gameMode);
		if (!push.session.loggedIn() || gameMode == null || cache == null)
		{
			// Fired before a new world settled: its login catch-up waited behind this timer.
			boolean again = push.mode != null && gameMode == null && !push.manual && !push.retry();
			owner.execute(() -> stopped(push, attempt, again));
			return;
		}
		boolean main = GameMode.MAIN.equals(gameMode);
		// A League is one account status for everyone: its sync never carries a main type.
		AccountType accountType = main ? localAccountType.get() : null;
		if (push.manual)
		{
			chatNotifier.send(ChatNotice.SYNC_RESULT, "Syncing Collection Log...");
		}
		List<String> profileKeys = PersonalBests.profileKeys(configManager.getRSProfiles(), push.session.getAccountHash(),
			main ? RuneScapeProfileType.STANDARD.name() : leagueProfileType.apply(gameMode));
		Map<String, Double> pbs = new LinkedHashMap<>();
		Map<String, PbRecord> detailedPbs = gatherPersonalBests(profileKeys, pbs);
		// Off the client thread before dispatch: the pre-flight and the request's build are no work for a game tick.
		long pushHardcore = main ? hardcore : -1;
		executor.execute(() -> dispatch(push, attempt, accountType, pbs, detailedPbs, cache, gameMode, pushHardcore));
	}

	/**
	 * Queued behind a logout, an opt-out or Automatic sync going off, an attempt never gathers or sends for the next
	 * account: it stops instead.
	 */
	private boolean standsDown(Push push, int attempt)
	{
		if (!syncGate.live(attempt) || !sessions.isCurrent(push.session) || !stillWanted(push))
		{
			owner.execute(() -> stopped(push, attempt, false));
			return true;
		}
		return false;
	}

	/** The attempt never went: its slot frees, it ends what it began, and the push waiting goes. */
	private void stopped(Push push, int attempt, boolean scheduleCatchUp)
	{
		syncGate.release(attempt);
		abandon(push, attempt);
		launchQueued();
		pushOwed(push);
		if (scheduleCatchUp)
		{
			// The catch-up follows the world, so a world still unknown when it fires gets no more.
			schedule(SYNC_DEBOUNCE_SECONDS, Push.ask(push.session, push.era, push.automaticEra, null, false, NONE));
		}
	}

	/** Off the owner (the pre-flight can block): the request, its reply posted back to the owner. */
	private void dispatch(Push push, int attempt, AccountType accountType, Map<String, Double> pbs,
		Map<String, PbRecord> detailedPbs, LocalClogCache cache, String gameMode, long hardcore)
	{
		if (standsDown(push, attempt))
		{
			return;
		}
		try
		{
			syncService.syncCollectionLog(push.session, accountType, pbs, detailedPbs, syncGate, attempt, cache, gameMode,
				hardcore, push.deliberate(), () -> owner.execute(() -> sending(push, attempt)))
				.whenComplete((result, error) -> owner.execute(() -> completed(push, attempt, gameMode, result, error)));
		}
		catch (RuntimeException e)
		{
			log.warn("killclog sync push failed at dispatch", e);
			owner.execute(() -> failBeforeSend(push, attempt));
		}
	}

	/** The push really goes: only then does the row say so (one killclog.com already holds stays quiet). */
	private void sending(Push push, int attempt)
	{
		if (push.forCharacter == NONE && syncGate.live(attempt))
		{
			lineAttempt = attempt;
			say(push, () -> feedback.showSyncProgress(push.manual, "syncing...", false));
		}
	}

	private void completed(Push push, int attempt, String gameMode, SyncService.SyncResult result, Throwable error)
	{
		boolean live = syncGate.release(attempt);
		boolean character = push.forCharacter != NONE;
		if (live && result != null && config.killclogSync())
		{
			// Server-advised contention retry: another client of this account held the lock. A character request
			// rides that one allowed retry.
			if (result.retryAdvised && !push.retry())
			{
				retry(push, attempt, gameMode, result.retryAfterSeconds);
				launchQueued();
				return;
			}
			if (result.stopsSession)
			{
				stoppedSession = push.session.getNumber();
			}
			// A sync the server took ends the rest; one with nothing new never reached it, so it says nothing.
			else if (result.ok && result != SyncService.UNCHANGED)
			{
				failures = 0;
				restUntil = 0;
			}
			else if (result.retryAfterSeconds > 0)
			{
				restUntil = clock.getAsLong()
					+ Math.max(Math.min(600_000L, 60_000L << Math.min(failures++, 4)), result.retryAfterSeconds * 1000L);
			}
			if (character)
			{
				// Only the request this sync was for goes on or fails; a withdrawn one has nothing to say.
				if (takeWaiting(push.forCharacter))
				{
					if (result.ok && !result.dryRun && characterPublishingEnabled())
					{
						scheduleCharacterPublishAfterSync(push.forCharacter);
					}
					else
					{
						failCharacterPublish(push.forCharacter, null);
					}
				}
			}
			else if (result != SyncService.UNCHANGED)
			{
				sayResult(push, result.ok, result.message);
			}
			if (push.manual || !result.ok)
			{
				chatFor(push.session, result.message);
			}
		}
		else if (live)
		{
			if (character)
			{
				failWaiting(push.forCharacter);
			}
			else if (error != null)
			{
				sayResult(push, false, SYNC_FAILED);
			}
		}
		else
		{
			// Silenced or from a passed era: what it began ends quietly.
			abandon(push, attempt);
		}
		launchQueued();
		pushOwed(push);
	}

	/**
	 * Each other game a finished attempt carried gets its own push now, an automatic one: a click was for its own game.
	 * The main game's goes only from a main world, since a main push follows the world it gathers on; off one, the main
	 * store's own catch-up on the next main world carries it. The world is read on the client thread.
	 */
	private void pushOwed(Push push)
	{
		if (push.owed.isEmpty())
		{
			return;
		}
		clientThread.invoke(() ->
		{
			boolean onMain = GameMode.MAIN.equals(mode.get());
			owner.execute(() ->
			{
				for (String game : push.owed)
				{
					if (onMain || !GameMode.MAIN.equals(game))
					{
						schedule(0, Push.ask(push.session, push.era, push.automaticEra, game, false, NONE));
					}
				}
			});
		});
	}

	/**
	 * The server's one advised retry, after its own delay: a capture's shorter debounce must not stand in for it.
	 * Nobody is watching an automatic sync, so it waits out a slow restart; a player waiting on a click or a
	 * character publish gets the advised delay as it is.
	 */
	private void retry(Push push, int attempt, String gameMode, int retryAfterSeconds)
	{
		Push retry = live(push.retriedIn(gameMode, attempt));
		if (!sends(retry))
		{
			abandon(push, attempt);
			return;
		}
		int delay = Math.max(retryAfterSeconds, 2);
		// A click or a character's sync asked meanwhile rides this retry; an automatic push waiting gives way to it, and
		// another game's is owed its own push after it, never dropped.
		Push next = pendingPush == null ? retry
			: pendingPush.deliberate() ? Push.merge(retry, pendingPush) : retry.owing(pendingPush);
		dropPending();
		schedule(retry.deliberate() ? delay : delay * 2, next);
		if (retry.forCharacter != NONE)
		{
			showCharacterPublishStatus(retry.forCharacter, CharacterStatus.RENDERING, false);
		}
		else if (pendingPush == next)
		{
			lineAttempt = attempt;
			say(push, () -> feedback.showSyncProgress(push.manual, "retrying...", false));
		}
	}

	/** Failures always chat; chat sends need the client thread, which invoke runs at once when already on it. */
	private void failBeforeSend(Push push, int attempt)
	{
		boolean live = syncGate.release(attempt);
		if (push.forCharacter != NONE)
		{
			failWaiting(push.forCharacter);
		}
		else if (live)
		{
			sayResult(push, false, SYNC_FAILED);
		}
		if (live)
		{
			chatFor(push.session, SYNC_FAILED);
		}
		launchQueued();
		pushOwed(push);
	}

	/**
	 * A push that will not go after all, perhaps after saying "syncing..." or "retrying...": the character request it
	 * was for fails, or its line comes down, if the row still shows it ({@code attempt}'s, or the one it waits under).
	 */
	private void abandon(Push push, int attempt)
	{
		if (push.forCharacter != NONE)
		{
			failWaiting(push.forCharacter);
			return;
		}
		takeLineDown(attempt);
		takeLineDown(push.line);
	}

	/** The push's last word on the row, which then answers to no attempt. */
	private void sayResult(Push push, boolean ok, String message)
	{
		lineAttempt = 0;
		say(push, () -> feedback.showSyncResult(push.manual, ok, message));
	}

	/** The row's sync line comes down, only if it is this attempt's (never a newer sync's, never the next login's). */
	private void takeLineDown(int attempt)
	{
		if (attempt == 0 || lineAttempt != attempt)
		{
			return;
		}
		lineAttempt = 0;
		SwingUtilities.invokeLater(() ->
		{
			if (lineAttempt == 0)
			{
				feedback.resetSyncFeedback();
			}
		});
	}

	/** A line for the row, said only while its era and login last and sync is on, and the row still answers to it. */
	private void say(Push push, Runnable line)
	{
		int shown = lineAttempt;
		SwingUtilities.invokeLater(() ->
		{
			if (lineAttempt == shown && push.era == syncGate.era() && config.killclogSync()
				&& sessions.isCurrent(push.session))
			{
				line.run();
			}
		});
	}

	/** A sync's chat line, said only while its login lasts: the next login never hears the last one's. */
	private void chatFor(Session session, String message)
	{
		clientThread.invoke(() ->
		{
			if (sessions.isCurrent(session))
			{
				chatNotifier.send(ChatNotice.SYNC_RESULT, message);
			}
		});
	}

	// ── character publish: the owner's ─────────────────────────────────

	/** A character request: publish or delete, for the logged-in player of the main game. */
	@FunctionalInterface
	private interface CharacterRequest
	{
		CompletableFuture<ProfileAppearanceService.PublishResult> start(Session session,
			ProfileAppearanceService.Authorization authorized);
	}

	@FunctionalInterface
	private interface CharacterOutcome
	{
		void handle(ProfileAppearanceService.PublishResult result, Throwable error, int generation);
	}

	/**
	 * One character request at a time, for the login it was pressed in ({@code origin}) and the withdrawal era of the
	 * press: its status line at once, then on the client thread the request, unless that login has ended or left the
	 * main game (it fails, or a withdrawn one stands down). A request that {@code continues} an earlier one (its
	 * generation) takes its place only while that one is still current and holds the slot, keeping its login and era.
	 */
	private void startCharacterRequest(Session origin, int era, int continues, CharacterStatus progress,
		CharacterRequest request, CharacterOutcome outcome)
	{
		if (!characterPublishingEnabled())
		{
			return;
		}
		// A holder from a withdrawn era (its cleanup still on the way) never blocks a newer press.
		if (continues == NONE ? characterHolder != NONE && characterRequestEra >= era || era != characterEra()
			|| !sessions.isCurrent(origin)
			: continues != characterGeneration || characterHolder != continues)
		{
			return;
		}
		if (continues == NONE)
		{
			characterSession = origin;
			characterRequestEra = era;
			characterPrerequisiteAttempted = false;
		}
		int generation = ++characterGeneration;
		characterHolder = generation;
		Session session = characterSession;
		int requestEra = characterRequestEra;
		showCharacterPublishStatus(generation, progress, false);
		clientThread.invokeLater(() ->
		{
			if (generation != characterGeneration)
			{
				return;
			}
			String world = mode.get();
			boolean main = GameMode.MAIN.equals(world);
			if (!characterPublishingEnabled() || !session.loggedIn() || !sessions.isCurrent(session) || !main)
			{
				// Only a League names the reason: a world Kill Clog keeps no store for, or one not known yet (a loading
				// screen, a lost connection), has no mode.
				owner.execute(() -> failCharacterPublish(generation,
					main || world == null ? null : "Characters are published and removed from the main game only."));
				return;
			}
			request.start(session, new ProfileAppearanceService.Authorization()
			{
				@Override
				public boolean getAsBoolean()
				{
					return generation == characterGeneration && characterPublishingEnabled() && sessions.isCurrent(session);
				}

				@Override
				public boolean sendIf(Runnable send)
				{
					// One step with a withdrawal (cancelCharacterPublish moves the era under this lock).
					synchronized (characterFence)
					{
						if (requestEra != characterEra || !sessions.isCurrent(session))
						{
							return false;
						}
						send.run();
						return true;
					}
				}
			}).whenComplete((result, error) -> owner.execute(() -> outcome.handle(result, error, generation)));
		});
	}

	private void handleCharacterPublishResult(ProfileAppearanceService.PublishResult result,
		Throwable error, int generation)
	{
		if (generation != characterGeneration || !characterPublishingEnabled())
		{
			return;
		}
		if (error == null && result != null && result.outcome == ProfileAppearanceService.Outcome.PROFILE_REQUIRED
			&& characterHolder == generation && !characterPrerequisiteAttempted)
		{
			// It waits on one sync of its log first, for its own login and era.
			characterPrerequisiteAttempted = true;
			characterWaiting = generation;
			showCharacterPublishStatus(generation, CharacterStatus.RENDERING, false);
			pushNow(characterSession, syncGate.era(), false, generation);
		}
		else
		{
			characterDone(result, error, generation);
		}
	}

	/** A publish or delete is over: failed without an answer, else the row shows how it ended. */
	private void characterDone(ProfileAppearanceService.PublishResult result, Throwable error, int generation)
	{
		if (error != null || result == null)
		{
			failCharacterPublish(generation, null);
		}
		else if (finishCharacter(generation))
		{
			showCharacterPublishStatus(generation, CharacterStatus.terminal(result.outcome), true, result.message);
		}
	}

	/** The attempt is over and failed: the slot frees and the row says so, only while the attempt is still current. */
	private void failCharacterPublish(int generation, String message)
	{
		if (finishCharacter(generation))
		{
			showCharacterPublishStatus(generation, CharacterStatus.FAILED, true, message);
		}
	}

	/** The request still current, holding the slot, ends and frees it; false for anything withdrawn or stale. */
	private boolean finishCharacter(int generation)
	{
		if (generation != characterGeneration || characterHolder != generation)
		{
			return false;
		}
		characterHolder = NONE;
		characterWaiting = NONE;
		return true;
	}

	/** Whether this request is still current and waits on its sync. */
	private boolean waitingFor(int generation)
	{
		return generation != NONE && characterWaiting == generation && generation == characterGeneration;
	}

	/** Its sync ended: the request stops waiting; false when it was no longer the one waiting. */
	private boolean takeWaiting(int generation)
	{
		if (!waitingFor(generation))
		{
			return false;
		}
		characterWaiting = NONE;
		return true;
	}

	/** The sync a request waited on can't go or broke: the request fails, if it still waited on it. */
	private void failWaiting(int generation)
	{
		if (takeWaiting(generation))
		{
			failCharacterPublish(generation, null);
		}
	}

	/** The publish again once its log's sync landed: the same request, keeping its slot, login and era. */
	private void scheduleCharacterPublishAfterSync(int generation)
	{
		try
		{
			executor.schedule(() -> owner.execute(() -> startCharacterRequest(null, NONE, generation,
					CharacterStatus.RENDERING, profileAppearanceService::publishCurrent, this::handleCharacterPublishResult)),
				ProfileAppearanceService.PUBLISH_RETRY_DELAY_MS, TimeUnit.MILLISECONDS);
		}
		catch (RuntimeException e)
		{
			failCharacterPublish(generation, null);
		}
	}

	private void showCharacterPublishStatus(int generation, CharacterStatus status, boolean autoClear)
	{
		showCharacterPublishStatus(generation, status, autoClear, null);
	}

	private void showCharacterPublishStatus(int generation, CharacterStatus status, boolean autoClear,
		String failureMessage)
	{
		SwingUtilities.invokeLater(() ->
		{
			if (generation == characterGeneration && (status == CharacterStatus.CLEAR || characterPublishingEnabled()))
			{
				feedback.showCharacterPublishStatus(status, autoClear, failureMessage);
			}
		});
	}

	// ── personal-best cargo ────────────────────────────────────────────

	/**
	 * RuneLite's Chat Commands keeps the local player's personal bests, and no site serves them: only a sync carries
	 * them. One account's bests end up spread over many RuneLite profiles, so this reads every profile the account's
	 * hash owns ({@link PersonalBests#records}). Main-game profiles only: a League's or a speedrun world's shares the
	 * name but holds times set with that world's boosts, and taking the fastest would pass those off as the player's
	 * real record. Client thread (config reads).
	 */
	private Map<String, PbRecord> gatherPersonalBests(List<String> profileKeys, Map<String, Double> pbs)
	{
		PersonalBests store = new PersonalBests(configManager, profileKeys);
		Map<String, PbRecord> out = new LinkedHashMap<>();
		for (HiscoreSkill boss : PanelData.BOSSES)
		{
			// Each team size's time as the card shows it: RuneLite's store, the game's own records over it.
			Map<String, PbRecord> records = store.records(boss.getName());
			records.forEach((key, record) -> out.merge(key, record, PbRecord::pick));
			// The boss's best at any team size, from those same records.
			records.values().stream().mapToDouble(record -> record.seconds).min()
				.ifPresent(seconds -> pbs.put(boss.getName(), seconds));
		}
		log.debug("killclog sync pb gather: {} owned profiles, {} bosses from RuneLite's store, {} detailed pbs"
			+ " (the store, the adventure log, the Collection Log, kills seen)", profileKeys.size(), pbs.size(), out.size());
		return out;
	}
}
