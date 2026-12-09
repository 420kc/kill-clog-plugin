package com.killclog;

import com.google.gson.*;
import java.util.*;
import java.util.concurrent.*;
import javax.annotation.Nullable;
import javax.inject.*;
import lombok.*;
import lombok.extern.slf4j.Slf4j;
import okhttp3.OkHttpClient;

/**
 * Sends the logged-in player's own Collection Log to killclog.com
 * ({@code POST https://killclog.com/api/player/<rsn>/sync/<game>}). Off until the player turns the sync on
 * ({@link KillClogConfig#killclogSync()}).
 *
 * Only the logged-in account can send, and only its own log: what this client captured and unlocked live. Another
 * player's data has no path here.
 */
@Slf4j
@Singleton
@RequiredArgsConstructor(access = AccessLevel.PACKAGE, onConstructor_ = @Inject)
class SyncService
{
	// Attributed on the server per client build.
	static final String CLIENT_VERSION = "2.8.8";

	private final OkHttpClient httpClient;
	private final Gson gson;
	// The game's Collection Log as this client reads it, shared when killclog.com holds another.
	@Inject
	private ClogIndex clogIndex;
	// Your Combat Achievements as this login read them from the game.
	@Inject
	private LocalCaCache localCaCache;
	// Your clan as the game shows it, for each sync.
	@Setter
	@Nullable
	private volatile PlayerClans clans;
	// The structure killclog.com holds, as its last sync reply named it; null until one has.
	private volatile String serverStructureHash;
	// Every loading screen schedules a push: one identical to the last that killclog.com took, within a day, stays home.
	static final long RESEND_UNCHANGED_MS = 24 * 60 * 60 * 1000L;
	private volatile String acceptedPush;
	private volatile long acceptedAt;
	/** What a push killclog.com already holds answers: nothing went, so nothing is said. */
	static final SyncResult UNCHANGED = new SyncResult(true, false, "");

	/** Outcome of a sync attempt, surfaced for chat feedback. */
	@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
	static final class SyncResult
	{
		final boolean ok;
		final boolean dryRun;
		final String message;
		/** Server says another sync holds this player's lock: retry, don't fail. */
		final boolean retryAdvised;
		/** The wait a failed request asks for, its own Retry-After or a second at least; 0 when nothing was sent. */
		final int retryAfterSeconds;
		/** The server turned this account away for the session (opted out, the name another's, an update needed). */
		final boolean stopsSession;

		SyncResult(boolean ok, boolean dryRun, String message)
		{
			this(ok, dryRun, message, false, 0, false);
		}

		SyncResult(boolean ok, boolean dryRun, String message, boolean retryAdvised, int retryAfterSeconds)
		{
			this(ok, dryRun, message, retryAdvised, retryAfterSeconds, false);
		}

		/** A refusal that holds for the session: automatic pushes stop until the next login or a click. */
		static SyncResult stopping(String message)
		{
			return new SyncResult(false, false, message, false, 0, true);
		}

	}

	/**
	 * Build the ingest body from this client's in-game observations and POST it; completes with a failed-shape result
	 * rather than throwing. {@code session} is the login the push was gathered in and {@code cache} the mode's own
	 * store; {@code accountType} is the one the client's varbits say, never a provider's; {@code always} sends even what
	 * killclog.com already holds (a click, or a character publish that needs the profile). {@code sending} runs just
	 * before a push goes.
	 */
	CompletableFuture<SyncResult> syncCollectionLog(Session session,
		@Nullable AccountType accountType, Map<String, Double> personalBests,
		Map<String, PbRecord> detailedPersonalBests,
		KillclogSyncGate<?> syncGate, int attempt, LocalClogCache cache, String mode, long hardcoreXp, boolean always,
		Runnable sending)
	{
		String rsn = session.getName();
		long accountHash = session.getAccountHash();
		if (rsn == null || rsn.isBlank())
		{
			return CompletableFuture.completedFuture(
				new SyncResult(false, false, "No player to sync."));
		}

		// Only this session's account, its own log serving, can be the payload; the send itself is fenced again under
		// the store's lock (commitIfSessionCurrent), so a logout since the gather stops it.
		if (!cache.servesAccount(session))
		{
			return CompletableFuture.completedFuture(new SyncResult(false, false,
				"Still checking this account. Try again in a moment."));
		}

		// The payload is the player's own local log: their captures and live unlocks, only items this client saw
		// first-hand, so a provider's answer (a lookup before login, a search of another character) can never pass as
		// the player's own. The one thing a provider adds is TempleOSRS's date on an item held without one
		// (ClogService.overlayProviderDates).
		ClogResult clog = cache.ownLogForSync(rsn);
		if (clog == null || clog.getObtainedItems().isEmpty() && !cache.ownLogReady(rsn))
		{
			// Never set up on this PC: say what to do. A set-up empty log syncs (a new Hardcore Worlds run shows at once).
			return CompletableFuture.completedFuture(new SyncResult(false, false,
				"Open your Collection Log to set up Kill Clog automatically."));
		}

		String body = requestBody(accountHash, accountType, clog, personalBests, detailedPersonalBests, mode, hardcoreXp,
			localCaCache != null ? localCaCache.thisLogin(session) : null);
		final int observedCount = ClogResult.coverageCount(clog);
		String url = KillClogEndpoint.apiBaseUrl() + "/player/" + HttpUtil.pathSegment(rsn) + "/sync/" + mode;
		String push = url + body;
		if (!always && push.equals(acceptedPush)
			&& System.currentTimeMillis() - acceptedAt < RESEND_UNCHANGED_MS)
		{
			return CompletableFuture.completedFuture(UNCHANGED);
		}
		sending.run();

		log.debug("Syncing Collection Log for '{}' to {} ({} items)",
			rsn, url, observedCount);
		final int pbCount = personalBests != null ? personalBests.size() : 0;
		String sent = withOverallXp(body, hardcoreXp);
		CompletableFuture<HttpUtil.HttpResult> request = cache.commitIfSessionCurrent(
			session, () -> syncGate.commitIfCurrent(attempt,
				() -> HttpUtil.httpPostJson(httpClient, url, sent, null)));
		if (request == null)
		{
			return CompletableFuture.completedFuture(
				new SyncResult(false, false, "Sync session ended before send."));
		}
		return request.thenApply(r ->
		{
			SyncResult result = outcome(r, rsn, observedCount, pbCount);
			if (result.ok && !result.dryRun)
			{
				acceptedAt = System.currentTimeMillis();
				acceptedPush = url + unchangedNext(body);
				cache.pageCountsSent(rsn, clog.getPageCounts());
			}
			return result;
		});
	}

	/**
	 * A taken push as the next would send it with nothing changed: its page counts go once taken (pageCountsSent), and
	 * the game's structure once killclog.com's reply says it holds it. Compared against that, an unchanged log stays home.
	 */
	private String unchangedNext(String body)
	{
		JsonObject root = gson.fromJson(body, JsonObject.class);
		root.remove(PageCounts.FIELD);
		if (structureToShare() == null)
		{
			root.remove("clog_structure");
		}
		return wire(gson, root);
	}

	/**
	 * A Hardcore Worlds push also carries your total XP, the run's highest for killclog.com; it never makes a push new.
	 * {@code hardcoreXp} is the push's own reading, taken as it gathered: the total XP, 0 before the world settles, -1
	 * off Hardcore Worlds.
	 */
	String withOverallXp(String body, long hardcoreXp)
	{
		if (hardcoreXp <= 0)
		{
			return body;
		}
		JsonObject root = gson.fromJson(body, JsonObject.class);
		root.addProperty("overall_xp", hardcoreXp);
		return wire(gson, root);
	}

	/**
	 * The text a push sends: the body, and on a main-game sync the game's structure when it should carry it and your
	 * Combat Achievements as this login read them, so a lookup needs no other site for them.
	 */
	String requestBody(long accountHash, @Nullable AccountType accountType, ClogResult clog,
		Map<String, Double> personalBests, Map<String, PbRecord> detailedPersonalBests, String mode, long hardcoreXp,
		@Nullable CombatAchievementResult ca)
	{
		JsonObject root = buildBody(accountHash, accountType, clog, personalBests, detailedPersonalBests, hardcoreXp);
		boolean main = GameMode.MAIN.equals(mode);
		JsonObject structure = main ? structureToShare() : null;
		if (structure != null)
		{
			root.add("clog_structure", structure);
		}
		if (main && ca != null)
		{
			root.add("combat_achievements", ca.toRows());
		}
		return wire(gson, root);
	}

	/**
	 * The body as sent. Gson leaves a null field out by default, and "clan": null is how a sync says you're in no
	 * clan (or Share Clan is off): left out, killclog.com keeps the clan it holds.
	 */
	static String wire(Gson gson, JsonObject root)
	{
		return gson.newBuilder().serializeNulls().create().toJson(root);
	}

	/** The game's structure when killclog.com named a different one in its last reply, else null. */
	@Nullable
	JsonObject structureToShare()
	{
		ClogIndex index = clogIndex;
		String held = serverStructureHash;
		JsonObject structure = index != null && held != null ? ClogStructure.of(index) : null;
		return structure != null && !held.equals(ClogStructure.hash(gson, structure)) ? structure : null;
	}

	/** What one round trip means for the player, in plain words. */
	SyncResult outcome(HttpUtil.HttpResult r, String rsn, int observedCount, int pbCount)
	{
		if (r.code >= 200 && r.code < 300)
		{
			rememberStructureHash(r.body);
			boolean dryRun = responseSaysDryRun(r.body);
			return new SyncResult(true, dryRun,
				"Collection Log synced! ("
				+ observedCount + (observedCount == 1 ? " item" : " items")
				+ (pbCount > 0 ? ", " + pbCount + (pbCount == 1 ? " pb" : " pbs") : "")
				+ (dryRun ? ", not saved" : "") + ").");
		}
		// 409 sync_in_flight is two clients at once, not a failure: another client of this account holds the player's
		// lock for a moment. It asks for a short retry rather than counting a failure. The retry says so itself
		// ("retrying..."), so these words show only once it is spent.
		if (r.code == 409 && r.body != null && r.body.contains("sync_in_flight"))
		{
			return new SyncResult(false, false,
				"Another sync for this account is in flight. Try again in a moment.",
				true, parseRetryAfterSeconds(r.body));
		}
		// The server's answers about who holds a name: each gets plain words instead of a bare HTTP code.
		if (r.code == 409 && r.body != null && r.body.contains("name_active_with_another_account"))
		{
			return SyncResult.stopping(
				"This name's previous owner played recently - Kill Clog will "
				+ "accept your log after their continuity window passes.");
		}
		if (r.code == 409 && r.body != null && r.body.contains("account_hash_mismatch"))
		{
			return SyncResult.stopping("This name is registered to a different account on Kill Clog.");
		}
		// The server no longer takes this version's syncs (a League cutover): only an update helps.
		if (r.code == 426)
		{
			return SyncResult.stopping(ControlFeedback.UPDATE_REQUIRED);
		}
		if (r.code == 451)
		{
			return SyncResult.stopping("This account has opted out of Kill Clog sync.");
		}
		log.debug("killclog sync failed for '{}': HTTP {}", rsn, r.code);
		// A restarting server answers 502 to 504 for a few seconds: worth one
		// quiet retry before anyone is told. The delay is spread out so the
		// clients it turned away do not all come back together.
		boolean restarting = r.code >= 502 && r.code <= 504;
		return new SyncResult(false, false,
			"Collection Log sync failed. Try again later.",
			restarting, restarting ? 15 + ThreadLocalRandom.current().nextInt(16) : Math.max(1, r.retryAfterSeconds));
	}

	private int parseRetryAfterSeconds(String body)
	{
		try
		{
			JsonObject obj = gson.fromJson(body, JsonObject.class);
			if (obj != null && obj.has("retry_after_seconds"))
			{
				int seconds = obj.get("retry_after_seconds").getAsInt();
				// Bounded: the server advises, the client decides.
				return Math.max(1, Math.min(seconds, 30));
			}
		}
		catch (RuntimeException e)
		{
			// fall through to the default
		}
		return 2;
	}

	private void rememberStructureHash(String body)
	{
		try
		{
			JsonObject obj = body != null ? gson.fromJson(body, JsonObject.class) : null;
			String hash = Json.stringField(obj, "clog_structure_hash");
			if (hash != null)
			{
				serverStructureHash = hash;
			}
		}
		catch (RuntimeException e)
		{
			// a reply without it changes nothing
		}
	}

	private boolean responseSaysDryRun(String body)
	{
		if (body == null || body.isEmpty())
		{
			return false;
		}
		try
		{
			JsonObject obj = gson.fromJson(body, JsonObject.class);
			return obj != null && obj.has("dry_run") && obj.get("dry_run").getAsBoolean();
		}
		catch (RuntimeException e)
		{
			// The server took the sync (this is a 2xx reply), so a body that does not read is no dry run: the sync counts as saved.
			return false;
		}
	}

	/**
	 * The request's body, as the server's ingest reads it:
	 * {@code { account_hash, account_type?, unique_obtained?, unique_total?, activities?, pbs?, pbs_detailed?, clog:
	 * [{item_id, quantity, categories[], obtained_at?, obtained_kc?, obtained_from?}], client_version, clan?,
	 * page_counts? }}, and on a Hardcore Worlds world {@code world, run_started_at, run_start_xp?}. The caller adds
	 * the rest.
	 * An item on several pages is one entry; entries go by item id, so the same store always sends the same body.
	 */
	private JsonObject buildBody(long accountHash, @Nullable AccountType accountType,
		ClogResult clog, Map<String, Double> personalBests,
		Map<String, PbRecord> detailedPersonalBests, long hardcoreXp)
	{
		JsonObject root = new JsonObject();
		root.addProperty("account_hash", Long.toString(accountHash));
		if (accountType != null)
		{
			root.addProperty("account_type", accountType.name().toLowerCase(Locale.ROOT));
		}
		// The game's own counts ride along, so the site shows obtained out of the game's total, never a catalog's guess.
		if (clog.getUniqueObtained() > 0)
		{
			root.addProperty("unique_obtained", clog.getUniqueObtained());
		}
		if (clog.getUniqueTotal() > 0)
		{
			root.addProperty("unique_total", clog.getUniqueTotal());
		}
		// The Barbarian Assault page's count, in the sync's score map: killclog.com keeps the highest it was sent.
		if (clog.getHighGambles() >= 0)
		{
			JsonObject activities = new JsonObject();
			activities.addProperty(HighGambles.ACTIVITY, clog.getHighGambles());
			root.add("activities", activities);
		}
		// The counts only the game's pages show (PageCounts), the ones read since killclog.com last took a sync: it keeps
		// the newest it was sent, so a count this PC read long ago never replaces one another PC read since.
		if (!clog.getPageCounts().isEmpty())
		{
			JsonObject counts = new JsonObject();
			clog.getPageCounts().forEach(counts::addProperty);
			root.add(PageCounts.FIELD, counts);
		}
		// Personal bests: RuneLite keeps them locally per profile and no other site serves them. Raw seconds; the site
		// formats them.
		if (personalBests != null && !personalBests.isEmpty())
		{
			JsonObject pbs = new JsonObject();
			for (Map.Entry<String, Double> entry : new TreeMap<>(personalBests).entrySet())
			{
				pbs.addProperty(entry.getKey(), entry.getValue());
			}
			root.add("pbs", pbs);
		}

		// The same bests under Chat Commands' variant key with team sizes kept apart ("chambers of xeric solo" and
		// "... 5 players"), since solo and team runs rank separately; the collapsed map above stays for display. Each
		// carries where this client saw it: "store" from RuneLite's own pb store, "advlog" from the Adventure Log's
		// Counters scroll, "clog" from the Collection Log's line (with when it was read), "live" from a kill seen.
		if (detailedPersonalBests != null && !detailedPersonalBests.isEmpty())
		{
			JsonObject detailed = new JsonObject();
			for (Map.Entry<String, PbRecord> entry : new TreeMap<>(detailedPersonalBests).entrySet())
			{
				JsonObject record = new JsonObject();
				PbRecord pb = entry.getValue();
				record.addProperty("seconds", pb.seconds);
				record.addProperty("source", pb.source.wire());
				if (pb.team != null) record.addProperty("team", pb.team);
				if (pb.scale != null) record.addProperty("scale", pb.scale);
				if (pb.timer != null) record.addProperty("timer", pb.timer);
				if (pb.kc != null) record.addProperty("kc", pb.kc);
				if (pb.readAt != null) record.addProperty("read_at", pb.readAt);
				detailed.add(entry.getKey(), record);
			}
			root.add("pbs_detailed", detailed);
		}

		Map<Integer, ItemEntry> byId = new TreeMap<>();
		for (Map.Entry<String, List<ClogResult.ClogItem>> categoryEntry
			: clog.getObtainedItems().entrySet())
		{
			String category = categoryEntry.getKey();
			for (ClogResult.ClogItem item : categoryEntry.getValue())
			{
				ItemEntry entry = byId.computeIfAbsent(item.getId(),
					id -> new ItemEntry(id, item.getCount()));
				entry.quantity = Math.max(entry.quantity, item.getCount());
				String date = ClogDates.iso(item.getDate());
				if (date != null && (entry.obtainedAt == null || date.compareTo(entry.obtainedAt) < 0))
				{
					entry.obtainedAt = date;
				}
				if (entry.kill == null && item.hasKill())
				{
					entry.kill = item;
				}
				if (!entry.categories.contains(category))
				{
					entry.categories.add(category);
				}
			}
		}

		JsonArray items = new JsonArray();
		for (ItemEntry entry : byId.values())
		{
			JsonObject obj = new JsonObject();
			obj.addProperty("item_id", entry.id);
			obj.addProperty("quantity", Math.max(entry.quantity, 1));
			if (entry.obtainedAt != null) obj.addProperty("obtained_at", entry.obtainedAt);
			// The kill it dropped on, where this PC saw the drop: anyone who looks you up sees it on the card's hover.
			if (entry.kill != null)
			{
				obj.addProperty("obtained_kc", entry.kill.getObtainedAtKc());
				obj.addProperty("obtained_from", entry.kill.getObtainedFrom());
			}
			JsonArray cats = new JsonArray();
			for (String category : new TreeSet<>(entry.categories))
			{
				cats.add(category);
			}
			obj.add("categories", cats);
			items.add(obj);
		}
		root.add("clog", items);
		root.addProperty("client_version", CLIENT_VERSION);
		// A Hardcore Worlds character says so, with the reset its log started from: killclog.com starts its run over.
		if (hardcoreXp >= 0)
		{
			root.addProperty("world", "hardcore");
			root.addProperty("run_started_at", clog.getRunStartedAt());
			if (clog.getRunStartXp() > 0)
			{
				root.addProperty("run_start_xp", clog.getRunStartXp());
			}
		}
		// Your clan and title, or null for none; left out until the game has said, so killclog.com keeps what it holds.
		PlayerClans.Yours you = clans != null ? clans.forSync(clog.getPlayerName()) : null;
		if (you != null)
		{
			JsonObject clan = null;
			if (you.clan != null)
			{
				clan = new JsonObject();
				clan.addProperty("name", you.clan);
				if (you.title != null)
				{
					clan.addProperty("title_id", you.title.getId());
					clan.addProperty("title", you.title.getName());
				}
			}
			root.add("clan", clan != null ? clan : JsonNull.INSTANCE);
		}
		return root;
	}


	private static final class ItemEntry
	{
		final int id;
		int quantity;
		String obtainedAt;
		ClogResult.ClogItem kill;
		final List<String> categories = new ArrayList<>();

		ItemEntry(int id, int quantity)
		{
			this.id = id;
			this.quantity = Math.max(quantity, 1);
		}
	}
}
