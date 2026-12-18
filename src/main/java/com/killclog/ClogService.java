package com.killclog;

import com.google.gson.*;
import com.google.gson.reflect.TypeToken;
import java.lang.reflect.Type;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import javax.annotation.Nullable;
import javax.inject.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import okhttp3.OkHttpClient;

/**
 * Fetches the TempleOSRS collection-log provider lane and item names from OSRS Wiki.
 * Category definitions and item names are loaded once per session and reused.
 */
@Slf4j
@Singleton
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class ClogService
{
	private static final String TEMPLE_CATEGORIES_URL =
		"https://templeosrs.com/api/collection-log/categories.php";
	private static final String TEMPLE_PLAYER_URL =
		"https://templeosrs.com/api/collection-log/player_collection_log.php";
	private static final String TEMPLE_STATS_URL =
		"https://templeosrs.com/api/player_stats.php";

	// Boss name to TempleOSRS category key overrides, from the bundled
	// catalog; the parity test pins its exact contents.
	private static final Map<String, String> BOSS_CATEGORY_OVERRIDES = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
	static
	{
		BOSS_CATEGORY_OVERRIDES.putAll(CatalogTsv.map(ClogService.class, "clog-category-overrides.tsv"));
	}

	private final OkHttpClient httpClient;
	private final Gson gson;
	private final LocalClogCache localClogCache;

	// Cached data loaded once per session.
	private volatile Map<String, List<Integer>> cachedCategories;
	// Item names come from the game cache, through the log's own index.
	@Inject
	private ClogIndex clogIndex;

	// In-flight futures prevent duplicate HTTP requests from concurrent callers.
	private final Map<String, CompletableFuture<Map<String, List<Integer>>>> categoriesFlight = new ConcurrentHashMap<>();

	// One TempleOSRS lane per player at a time; a player in here is one whose log is still being asked for.
	private final Map<String, CompletableFuture<ClogResult>> templeLanes = new ConcurrentHashMap<>();

	// Freshness gate skips TempleOSRS when the cache is still hot.
	private static final long CLOG_TTL_MS = 5 * 60 * 1000; // 5 minutes
	// How long your own log waits for TempleOSRS's dates before it shows without them; inside every source's 7 s.
	static long ownLogDatesWaitMs = 2000;
	private static final long TEMPLE_HOLDS_TTL_MS = 24 * 60 * 60 * 1000;
	static final int ANSWERS_KEPT = 64;

	// What TempleOSRS said about each player lately, one record a name (was seven maps and a set, each pruned on its
	// own): every moment is kept as when it happened, so each check is one age against its own limit.
	private final Map<String, Temple> temple = new ConcurrentHashMap<>();
	private final AtomicLong answersArrived = new AtomicLong();

	/** One player's TempleOSRS moments, 0 for never; written only inside the map's compute on its name, read on any thread. */
	private static final class Temple
	{
		static final Temple NONE = new Temple();

		// A lookup's answer with the log, its figures on it: it serves the next look for CLOG_TTL_MS without asking again,
		// and stands in for a name searched again this session while TempleOSRS can't be reached. Kept in memory only, as RuneProfile's and killclog.com's
		// are (before 2.9.2 it also went to disk, the only provider's that did).
		volatile long fetched;
		// Where the answer came in the order answers arrived: the cap keeps the newest by it, never by the clock, which
		// can step back and make every new answer look oldest. Written with the answer, so a held answer has its place.
		volatile long arrived;
		volatile ClogResult answer;
		// Your own log's date check, asked before its request, and its last answer with a log, with your EHP and EHC:
		// your log is the game's, Temple adds only these, and the result stays credited to Temple meanwhile.
		volatile long datesAsked;
		volatile long datesAnswered;
		volatile double[] ownFigures;
		// The lane failed: skipped for a failure's wait, as every lane does (HttpUtil.Lane).
		volatile long failed;
		// Not reached until it next answers: the missing log is one that hasn't loaded, never one that isn't there.
		volatile boolean unreached;
		// An answer with a log in the last day: the Collection Log card credits Temple even when this lookup's own
		// request was skipped, as for your own log, or timed out.
		volatile long held;

		boolean stale(long now)
		{
			return !unreached && now - Math.max(fetched, Math.max(datesAsked, datesAnswered)) >= CLOG_TTL_MS
				&& now - failed >= HttpUtil.Lane.FAILURE_TTL_MS && now - held >= TEMPLE_HOLDS_TTL_MS;
		}
	}

	private static boolean within(long at, long ttlMs)
	{
		return System.currentTimeMillis() - at < ttlMs;
	}

	private Temple temple(String key)
	{
		return temple.getOrDefault(key, Temple.NONE);
	}

	/**
	 * Writes a player's record, then past the per-name cap drops records whose every moment has aged out. A long outage,
	 * more players TempleOSRS couldn't reach than the cap, forgets every one but the one just written: those logs then
	 * read as unsynced until it's asked again.
	 */
	private void note(String key, Consumer<Temple> write)
	{
		temple.compute(key, (k, record) ->
		{
			Temple t = record != null ? record : new Temple();
			write.accept(t);
			return t;
		});
		if (temple.size() > HttpUtil.CACHE_CAP)
		{
			long now = System.currentTimeMillis();
			// The check and the removal are one step on each name, so a write that lands meanwhile keeps its record.
			temple.keySet().forEach(name -> temple.computeIfPresent(name, (k, t) -> t.stale(now) ? null : t));
			if (temple.values().stream().filter(t -> t.unreached).count() > HttpUtil.CACHE_CAP)
			{
				temple.keySet().forEach(name -> temple.computeIfPresent(name, (k, t) ->
				{
					if (!k.equals(key))
					{
						t.unreached = false;
					}
					return t.stale(now) ? null : t;
				}));
			}
		}
	}

	/**
	 * At most ANSWERS_KEPT players' answers held, the newest: each is a whole log (the 64 the disk store kept). Each
	 * holder's place is read once, so other lanes writing meanwhile can't move what's being sorted, and a name whose
	 * newer answer lands before its turn keeps it.
	 */
	private void keepNewestAnswers()
	{
		TreeMap<Long, String> holding = new TreeMap<>();
		temple.forEach((name, t) ->
		{
			long place = t.arrived;
			if (t.answer != null)
			{
				holding.put(place, name);
			}
		});
		while (holding.size() > ANSWERS_KEPT)
		{
			Map.Entry<Long, String> oldest = holding.pollFirstEntry();
			temple.computeIfPresent(oldest.getValue(), (k, t) ->
			{
				if (t.arrived == oldest.getKey())
				{
					t.answer = null;
				}
				return t;
			});
		}
	}

	/** Whether TempleOSRS has answered with this player's log in the last day. */
	boolean onTemple(@Nullable String playerName)
	{
		return playerName != null && within(temple(RsnInputPolicy.key(playerName)).held, TEMPLE_HOLDS_TTL_MS);
	}

	/** Clear all failure cooldowns immediately (called on login). TTL handles auto-expiry otherwise. */
	public void clearTempleFailures()
	{
		temple.keySet().forEach(name -> temple.computeIfPresent(name, (k, t) ->
		{
			t.failed = 0;
			return t;
		}));
	}

	/**
	 * Convert a boss name to its TempleOSRS collection log category key.
	 */
	public static String bossToCategory(String bossName)
	{
		String override = BOSS_CATEGORY_OVERRIDES.get(bossName);
		if (override != null)
		{
			return override;
		}
		return bossName.toLowerCase().replace("'", "")
			.replaceAll("[^a-z0-9]+", "_").replaceAll("^_|_$", "");
	}

	/**
	 * Get a cached ClogResult immediately without any API calls.
	 * Returns null if no local cache exists. Used for SWR rendering.
	 */
	public ClogResult getCachedResult(String playerName)
	{
		String key = RsnInputPolicy.key(playerName);
		if (!localClogCache.isActivePlayer(playerName))
		{
			// Anyone else: TempleOSRS's last answer this session, else a local alt's own log.
			return fallback(playerName, key);
		}
		if (!localClogCache.ownLogSetUp(playerName))
		{
			return null;
		}
		// Temple's EHP and EHC ride along as your date check attaches them, under the same freshness, so a log rebuilt
		// here (a local capture, the log opened) keeps the Experience & Efficiency card's figures.
		ClogResult own = localResult(localClogCache, playerName);
		return within(temple(key).datesAnswered, CLOG_TTL_MS) ? templeLog(own, temple(key).ownFigures) : own;
	}

	/** While TempleOSRS can't answer: its last answer this session, else a local alt's own log, else none. */
	@Nullable
	private ClogResult fallback(String playerName, String key)
	{
		ClogResult held = held(key);
		return held != null ? held : logFrom(localClogCache, playerName);
	}

	/**
	 * TempleOSRS's last answer for this name this session, on a copy of its own, or null. As when it was kept on disk,
	 * only a lookup inside its 5 minutes credits it to TempleOSRS, and its EHP and EHC ride along only inside them: a
	 * stand-in while TempleOSRS can't be reached shows the log, never figures that may have moved since.
	 */
	@Nullable
	private ClogResult held(String key)
	{
		// The moment first, then the answer: an answer landing between the two reads is at least as new as the moment.
		Temple t = temple(key);
		long fetched = t.fetched;
		ClogResult answer = t.answer;
		if (answer == null)
		{
			return null;
		}
		ClogResult copy = answer.withSources(false, false, false);
		if (!within(fetched, CLOG_TTL_MS))
		{
			copy.setTempleEhp(-1);
			copy.setTempleEhc(-1);
		}
		return copy;
	}

	/** A player's log from a store, its items named with the names loaded so far. */
	@Nullable
	private ClogResult logFrom(LocalClogCache cache, String playerName)
	{
		return cache.toClogResult(playerName, itemNames());
	}

	/** A League's own local log for the active player; the item names are the catalog's as loaded so far. */
	CompletableFuture<ClogResult> lookupLocal(LocalClogCache cache, String playerName)
	{
		return CompletableFuture.completedFuture(localResult(cache, playerName));
	}

	/** A League's own local log for the active player, now. League logs never take provider data. */
	@Nullable
	ClogResult localResult(LocalClogCache cache, String playerName)
	{
		ClogResult result = cache.isActivePlayer(playerName) ? logFrom(cache, playerName) : null;
		return result != null ? result.withLocalSource(true) : null;
	}

	/** Whether the main store serves this name's own log: the logged-in player, once their login reaches the main game. */
	boolean keepsOwnLog(String playerName)
	{
		return localClogCache.isActivePlayer(playerName);
	}

	/**
	 * Look up this service's TempleOSRS collection-log lane for a player.
	 * Active player with widget-read data is served from cache (authoritative).
	 * A lookup races this with RuneProfile and killclog.com and picks the fullest ({@link ClogProviderFanout}).
	 */
	public CompletableFuture<ClogResult> lookup(String playerName)
	{
		// Active player: local cache is authoritative.
		if (localClogCache.isActivePlayer(playerName))
		{
			if (localClogCache.hasDataFor(playerName)
				&& localClogCache.ownLogSetUp(playerName))
			{
				log.debug("Using local clog cache for active player: {}", playerName);
				// Dates-only provider overlay before serving: heals undated
				// cache entries (pre-dating live merges, or unlocks while the
				// plugin was off) so the recents shelf stays current. TTL-gated
				// and failure-proof; counts and membership stay chalice-owned.
				// Your own log never waits long for the dates: past a short wait it serves without the overlay, which
				// still lands for the next look (Dylan, 10/23: a date check longer than every source's 7 s timed the
				// whole log out at login, and the panel asked for setup over a saved log).
				return overlayProviderDates(playerName).copy()
					.completeOnTimeout(false, ownLogDatesWaitMs, TimeUnit.MILLISECONDS)
					.thenApply(fromTemple ->
					{
						ClogResult result = logFrom(localClogCache, playerName);
						if (result != null)
						{
							result = result.withLocalSource(true);
						}
						return fromTemple ? templeLog(result, temple(RsnInputPolicy.key(playerName)).ownFigures) : result;
					});
			}
			// No local cache yet, so the panel shows the sync prompt.
			return CompletableFuture.completedFuture(null);
		}

		// Fresh data: skip the TempleOSRS lane if it answered recently.
		String normalizedName = RsnInputPolicy.key(playerName);
		// The answer is read once, after its moment: the cap can let it go between two reads, and the look would then
		// serve nothing; read before its moment, an older answer could pass as fresh beside a newer one's moment.
		Temple seen = temple(normalizedName);
		long fetched = seen.fetched;
		ClogResult answer = seen.answer;
		if (within(fetched, CLOG_TTL_MS) && answer != null)
		{
			return CompletableFuture.completedFuture(answer.withSources(true, false, false));
		}

		// Skip TempleOSRS if it failed for this player within the cooldown window.
		if (within(seen.failed, HttpUtil.Lane.FAILURE_TTL_MS))
		{
			return CompletableFuture.completedFuture(fallback(playerName, normalizedName));
		}

		// Build the TempleOSRS lane; while it fails, the fallback serves.
		String encoded = URLEncoder.encode(playerName, StandardCharsets.UTF_8);
		// One TempleOSRS lane per player at a time: a second lookup joins the one in flight, which is also how
		// a log still being asked for reads as not loaded.
		return HttpUtil.singleFlightLookup(templeLanes, normalizedName, () ->
		{
			CompletableFuture<PlayerClogData> playerFuture =
				fetchClog(encoded, normalizedName);
			CompletableFuture<Map<String, List<Integer>>> categoriesFuture =
				fetchCategories();
			CompletableFuture<TempleStats> statsFuture =
				fetchStats(encoded);

			return CompletableFuture.allOf(playerFuture, categoriesFuture, statsFuture)
				.thenApply(v ->
				{
					PlayerClogData playerData = playerFuture.join();
					Map<String, List<Integer>> categories = categoriesFuture.join();
					Map<Integer, String> names = itemNames();
					TempleStats stats = statsFuture.join();

					if (playerData != null)
					{
						AccountType accountType = templeType(playerData, stats);

						double[] figures = templeFigures(playerData, stats);
						ClogResult result = templeLog(new ClogResult(
							playerData.canonicalName,
							playerData.obtainedItems,
							categories != null ? categories : new HashMap<>(),
							names,
							playerData.lastChanged,
							accountType
						), figures);
						// The answer with the moment that makes it fresh, in one write, so a look never finds one without the other.
						note(normalizedName, t ->
						{
							t.arrived = answersArrived.incrementAndGet();
							t.answer = result;
							t.held = t.fetched = System.currentTimeMillis();
						});
						keepNewestAnswers();
						return result.withSources(true, false, false);
					}

					// No log came. Remember when. TempleOSRS's answer that the player has none lets the answer held from an
					// earlier lookup go (a name's next owner would wear the last owner's log); only a TempleOSRS that
					// wasn't reached is stood in for by it. A log this PC read from the game for the name stands either way.
					note(normalizedName, t ->
					{
						t.failed = System.currentTimeMillis();
						if (!t.unreached)
						{
							t.answer = null;
						}
					});
					return fallback(playerName, normalizedName);
				});
		});
	}

	/** Whether this player's log hasn't loaded: TempleOSRS is still being asked, or hasn't answered since it failed. */
	boolean templeUnanswered(@Nullable String playerName)
	{
		if (playerName == null)
		{
			return false;
		}
		String key = RsnInputPolicy.key(playerName);
		return templeLanes.containsKey(key) || temple(key).unreached;
	}

	/**
	 * Whether the log kept for this player is TempleOSRS's last answer and TempleOSRS hasn't answered since: it may let
	 * it go. Yours never is, whatever was held for your name before you logged in: your own log is what's served.
	 */
	boolean copyAwaitsTemple(String playerName)
	{
		return templeUnanswered(playerName) && !localClogCache.isActivePlayer(playerName)
			&& temple(RsnInputPolicy.key(playerName)).answer != null;
	}

	/** The clog endpoint reports game_mode 0 for GIMs: the stats endpoint's type wins when the clog's says nothing more. */
	private static AccountType templeType(PlayerClogData player, @Nullable TempleStats stats)
	{
		AccountType type = player.accountType;
		return stats != null && stats.accountType != null && (type == null || type == AccountType.REGULAR)
			? stats.accountType : type;
	}

	/** Temple's EHP and EHC for the account's flavour, from its stats and collection log answers. */
	private static double[] templeFigures(PlayerClogData player, @Nullable TempleStats stats)
	{
		return new double[]{stats != null ? stats.ehp : -1, TempleStats.ehc(player.figures, templeType(player, stats))};
	}

	private static void setTempleFigures(@Nullable ClogResult result, @Nullable double[] figures)
	{
		if (result != null && figures != null)
		{
			result.setTempleEhp(figures[0]);
			result.setTempleEhc(figures[1]);
		}
	}

	/** A log credited to TempleOSRS, with its EHP and EHC; null stays null. */
	private static ClogResult templeLog(@Nullable ClogResult result, @Nullable double[] figures)
	{
		setTempleFigures(result, figures);
		return result != null ? result.withSources(true, false, false) : null;
	}

	@RequiredArgsConstructor
	private static class PlayerClogData
	{
		final String canonicalName;
		final Map<String, List<ClogResult.ClogItem>> obtainedItems;
		final String lastChanged;
		final AccountType accountType;
		/** The answer's data, for its figures (EHC). */
		final JsonObject figures;
		/** Its import and catch-up moments (ClogDates.checkStamps), already taken off its items. */
		final Set<String> checkStamps;
	}

	/**
	 * Fetch the provider's dated view of the active player and stamp missing
	 * dates onto the local cache. Shares the clog TTL so a self-search never
	 * fans out. The return value records a usable Temple collection-log
	 * response, even when its dates were already present locally; failures and
	 * Temple's unsynced shape resolve false so local data remains unmarked.
	 */
	private CompletableFuture<Boolean> overlayProviderDates(String playerName)
	{
		String normalizedName = RsnInputPolicy.key(playerName);
		Temple seen = temple(normalizedName);
		if (within(seen.datesAsked, CLOG_TTL_MS))
		{
			return CompletableFuture.completedFuture(within(seen.datesAnswered, CLOG_TTL_MS));
		}
		note(normalizedName, t -> t.datesAsked = System.currentTimeMillis());
		String encoded = URLEncoder.encode(playerName, StandardCharsets.UTF_8);
		// Your stats ride with the dates, under the same limit, for the Experience & Efficiency card's EHP.
		CompletableFuture<TempleStats> stats = fetchStats(encoded).exceptionally(t -> null);
		return fetchClog(encoded, normalizedName)
			.thenCombine(stats, (player, yourStats) ->
			{
				if (player == null)
				{
					note(normalizedName, ClogService::noDates);
					return false;
				}
				double[] figures = templeFigures(player, yourStats);
				if (player.obtainedItems != null)
				{
					// Another account's log gives you no dates, and its EHC is that log's; the EHP is your name's.
					if (localClogCache.anothersLog(playerName, player.obtainedItems))
					{
						figures[1] = -1;
					}
					localClogCache.mergeProviderDates(playerName, player.obtainedItems, player.checkStamps);
				}
				note(normalizedName, t -> t.ownFigures = figures);
				note(normalizedName, t -> t.datesAnswered = t.held = System.currentTimeMillis());
				return true;
			})
			.exceptionally(t ->
			{
				note(normalizedName, ClogService::noDates);
				log.debug("Provider date overlay failed for '{}'", playerName, t);
				return false;
			});
	}

	/** Your own log's date check came back without a log: it no longer counts as Temple's. */
	private static void noDates(Temple t)
	{
		t.datesAnswered = 0;
		t.ownFigures = null;
	}

	private CompletableFuture<PlayerClogData> fetchClog(String encodedPlayer, String key)
	{
		String url = TEMPLE_PLAYER_URL + "?player=" + encodedPlayer + "&categories=all";
		return HttpUtil.httpGet(httpClient, url).thenApply(response ->
		{
			// Reached only on an answer TempleOSRS gives: the log, or that it has none (a player it doesn't track
			// included). A 200 with a body it doesn't send (empty, not JSON, another shape) is no answer, so the lookup
			// says it hasn't loaded, never that the player hasn't synced (2.7.3 review).
			PlayerClogData clog = null;
			boolean answered = false;
			if (response.code == 200)
			{
				try
				{
					clog = parseClog(response.body);
					answered = true;
				}
				catch (RuntimeException e)
				{
					log.debug("Failed to parse player clog: {}", e.getMessage());
				}
			}
			boolean unreached = !answered;
			note(key, t -> t.unreached = unreached);
			return clog;
		});
	}

	/**
	 * TempleOSRS's answer about a player's log: the log, or null when it says there is none (its error, or a player
	 * it tracks from hiscores who never synced one). Throws on a body it doesn't send.
	 */
	@Nullable
	private PlayerClogData parseClog(String json)
	{
		JsonObject root = gson.fromJson(json, JsonObject.class);
		if (root == null)
		{
			throw new JsonParseException("empty answer");
		}
		if (root.has("error"))
		{
			return null;
		}
		JsonObject data = root.getAsJsonObject("data");
		if (data == null || !data.has("items"))
		{
			throw new JsonParseException("neither a log nor an error");
		}

		String lastChanged = Json.stringField(data, "last_changed");

		JsonObject itemsObj = data.getAsJsonObject("items");
		Map<String, List<ClogResult.ClogItem>> result = new HashMap<>();

		for (Map.Entry<String, JsonElement> entry : itemsObj.entrySet())
		{
			String category = entry.getKey();
			JsonArray items = entry.getValue().getAsJsonArray();
			List<ClogResult.ClogItem> itemList = new ArrayList<>();

			for (JsonElement item : items)
			{
				JsonObject obj = item.getAsJsonObject();
				int id = obj.get("id").getAsInt();
				int count = obj.has("count") ? obj.get("count").getAsInt() : 1;
				String date = obj.has("date") ? obj.get("date").getAsString() : null;
				itemList.add(new ClogResult.ClogItem(id, count, date));
			}

			result.put(category, itemList);
		}

		// A player TempleOSRS tracks from hiscores but who never synced a
		// collection log returns zero obtained items and no last_changed.
		// Treat that as no clog data, not a real 0% profile: return null so
		// the provider fanout can fall back to RuneProfile, and the panel
		// shows the unknown state instead of painting every boss as empty.
		if (lastChanged == null && result.values().stream().allMatch(List::isEmpty))
		{
			return null;
		}

		// An import or catch-up stamp is no date (ClogDates.checkStamps): those items read as undated, for a lookup's Recent and for
		// your own log's fill alike.
		Set<String> stamps = ClogDates.checkStamps(result);
		result.values().forEach(items ->
			items.replaceAll(item -> ClogDates.isCheckStamp(item.getDate(), stamps) ? item.withDate(null) : item));
		return new PlayerClogData(Json.stringField(data, "player_name_with_capitalization"), result, lastChanged,
			AccountType.fromTempleGameMode(Json.stringField(data, "game_mode")), data, stamps);
	}

	/** Every category key in the loaded catalog, or empty when it hasn't loaded. */
	public Set<String> getCatalogCategoryKeys()
	{
		Map<String, List<Integer>> cats = cachedCategories;
		return cats != null ? new HashSet<>(cats.keySet()) : Collections.emptySet();
	}

	/**
	 * Canonical item ids for a category from the cached global definitions,
	 * or null when the catalog hasn't loaded or the category is unknown.
	 * The catalog's own list, shared by every result like the game index's pages: never changed in place.
	 */
	@Nullable
	public List<Integer> getCategoryCatalogIds(String category)
	{
		Map<String, List<Integer>> cats = cachedCategories;
		if (cats == null)
		{
			return null;
		}
		return cats.get(category);
	}

	/**
	 * Prefetch the category and item-name catalog so the panel can preview
	 * the log's shape before any player has been looked up.
	 */
	public CompletableFuture<Void> warmCatalog()
	{
		return CompletableFuture.allOf(fetchCategories());
	}

	@Nullable
	public ClogResult getCatalogResult(String playerName)
	{
		Map<String, List<Integer>> cats = cachedCategories;
		if (cats == null)
		{
			return null;
		}

		// Every page, none of it obtained.
		Map<String, List<ClogResult.ClogItem>> obtained = new HashMap<>();
		cats.keySet().forEach(page -> obtained.put(page, Collections.emptyList()));
		return new ClogResult(playerName, obtained, ClogResult.copyPages(cats), new HashMap<>(itemNames()), null, null);
	}

	/**
	 * TempleOSRS's page list, which every lookup shares, fetched once at a time: a list that parses is kept, and a
	 * failure (no answer, a parse that throws or an empty list) keeps nothing, so the next ask fetches again. Rechecked
	 * inside the flight so a fetch that just landed is never repeated.
	 */
	private CompletableFuture<Map<String, List<Integer>>> fetchCategories()
	{
		Map<String, List<Integer>> held = cachedCategories;
		return held != null ? CompletableFuture.completedFuture(held) : HttpUtil.singleFlightLookup(categoriesFlight, "",
			() -> cachedCategories != null ? CompletableFuture.completedFuture(cachedCategories)
				: httpGet(TEMPLE_CATEGORIES_URL).thenApply(json ->
		{
			if (json == null)
			{
				return null;
			}
			try
			{
				Type type = new TypeToken<Map<String, List<Integer>>>()
				{
				}.getType();
				Map<String, List<Integer>> categories = new HashMap<>();
				for (Map.Entry<String, JsonElement> entry : gson.fromJson(json, JsonObject.class).entrySet())
				{
					if (entry.getValue().isJsonObject())
					{
						Map<String, List<Integer>> sectionMap = gson.fromJson(entry.getValue(), type);
						if (sectionMap != null)
						{
							categories.putAll(sectionMap);
						}
					}
				}
				if (!categories.isEmpty())
				{
					cachedCategories = categories;
				}
				return categories.isEmpty() ? null : categories;
			}
			catch (Exception e)
			{
				log.debug("Failed to parse {}: {}", TEMPLE_CATEGORIES_URL, e.getMessage());
				return null;
			}
		}));
	}

	/** The game cache's names for every log item, now; empty before the catalog is parsed. */
	private Map<Integer, String> itemNames()
	{
		ClogIndex index = clogIndex;
		return index != null ? index.itemNames() : Collections.emptyMap();
	}

	/**
	 * Fetch only the canonical player name from TempleOSRS player stats.
	 * Lightweight identity fallback when collection-log data is unavailable.
	 */
	public CompletableFuture<String> lookupRsn(String playerName)
	{
		// A TempleOSRS that just couldn't be reached for this player isn't asked for their name either.
		Temple seen = temple(RsnInputPolicy.key(playerName));
		if (seen.unreached && within(seen.failed, HttpUtil.Lane.FAILURE_TTL_MS))
		{
			return CompletableFuture.completedFuture(null);
		}
		return fetchStats(URLEncoder.encode(playerName, StandardCharsets.UTF_8))
			.thenApply(stats -> stats != null ? stats.canonicalName : null);
	}

	/**
	 * One player's TempleOSRS stats: the account type (the clog endpoint reports game_mode 0 for GIMs, the stats
	 * endpoint names the group), the name and EHP. Null when the request or the response comes up empty.
	 */
	private CompletableFuture<TempleStats> fetchStats(String encodedPlayer)
	{
		return httpGet(TEMPLE_STATS_URL + "?player=" + encodedPlayer).thenApply(json ->
		{
			if (json == null)
			{
				return null;
			}
			try
			{
				JsonObject data = gson.fromJson(json, JsonObject.class).getAsJsonObject("data");
				return data != null ? new TempleStats(data) : null;
			}
			catch (Exception e)
			{
				log.debug("Failed to parse TempleOSRS stats: {}", e.getMessage());
				return null;
			}
		});
	}

	private CompletableFuture<String> httpGet(String url)
	{
		return HttpUtil.httpGet(httpClient, url).thenApply(r -> r.body);
	}
}
