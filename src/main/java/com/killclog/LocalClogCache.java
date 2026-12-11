package com.killclog;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import javax.annotation.Nullable;
import javax.inject.*;
import lombok.*;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.util.Filepath;

/**
 * Multi-account, disk-backed collection log store.
 *
 * <p>Each account that captures on this PC has one own log, {@code <hash>.json},
 * written only by the client logged into that account; other players' lookups
 * live apart in {@code lookups/<name>.json} and can never ship. The folder is
 * opened on this store's disk thread: RuneLite's own move, then every own log
 * and the newest lookups load into memory ({@link StoreFiles} reads and writes
 * them). Until that finishes the store is not ready and serves nothing; after
 * it, reads and writes are memory-only and disk only receives debounced saves,
 * except that each login reads its account's own log fresh, on the disk thread:
 * another client on this PC may have played that account since this one loaded it.
 *
 * <p>One guard: everything the store holds in memory (the logs, the name index, the
 * login it serves, its fresh reads and its queued saves) is read and changed only
 * under the store's own monitor, so a check and the change it allows are never
 * pulled apart. The disk thread does the file work outside it and hands each result
 * back under it. Its methods answer at once, as the game thread's captures need.
 */
@Slf4j
@Singleton
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class LocalClogCache
{
	// Lookups kept, in memory and on disk: an instant repaint of a name looked up again, and a fallback while Temple is
	// down. A lookup fetches fresh either way, so this is a convenience, sized for it.
	private static final int LOOKUP_CAP = 64;
	private static final long DEBOUNCE_MS = 500;
	private static final long RETRY_MS = 5_000;
	// A name two local accounts both carry maps to nothing.
	private static final String AMBIGUOUS = "";

	private final Gson gson;
	private final ScheduledExecutorService diskWriter;
	private final CompletableFuture<Filepath> opened = new CompletableFuture<>();
	// The opened folder; null keeps the store in memory.
	@Nullable
	private Filepath logs;
	private boolean ready;

	// Own logs by account hash, and the advisory name index over them.
	private final Map<String, PlayerClogData> own = new HashMap<>();
	private final Map<String, String> ownerByName = new HashMap<>();
	private final Map<String, PlayerClogData> lookups = new LinkedHashMap<String, PlayerClogData>(16, 0.75f, true)
	{
		@Override
		protected boolean removeEldestEntry(Map.Entry<String, PlayerClogData> eldest)
		{
			if (size() <= LOOKUP_CAP)
			{
				return false;
			}
			forgetLookupFile(eldest.getValue().playerName);
			return true;
		}
	};

	// The login this store serves, as the session tracker hands it over.
	private Session session = Session.none(0);
	// The logged-in account, set once its own log is serving.
	private String activeHashKey;
	// The name a name change left behind, until the plugin's tick says so in chat.
	private String pendingRenameNotice;
	// The accounts whose own log this session has read fresh from disk, and those being read.
	private final Set<String> readThisSession = new HashSet<>();
	private final Set<String> reading = new HashSet<>();

	// Debounced saves by file: bursts of category navigation collapse to one write.
	private final Map<String, Runnable> pendingByFile = new HashMap<>();
	private final Map<String, PlayerClogData> unsavedFiles = new HashMap<>();
	// A file's failed saves since one last landed, and whether the plugin's stop is the one flushing (disk thread).
	private final Map<String, Integer> failures = new HashMap<>();
	private boolean stopping;

	private Runnable ownLogChangedListener;
	// Copies of items your log holds, from loot since the log was last read: shown, never synced. A read, a new login
	// or a Hardcore run's reset clears them, so the game's own count replaces them.
	private final Map<Integer, Integer> liveDupes = new HashMap<>();
	// What the game's count saw arrive this login with no unlock line, for the next full read to date.
	private final SessionFinds sessionFinds = new SessionFinds();

	@Inject
	public LocalClogCache(Gson gson)
	{
		this(gson, newDiskWriter());
	}

	/**
	 * A League's own store, in its folder under the main store's. A League world can log in while the main store is
	 * still loading, so it opens once the main folder is known, never reading it early (read early, it was null and
	 * the League's captures stayed in memory all session) and never blocking a thread for it.
	 */
	static LocalClogCache league(Gson gson, CompletableFuture<Filepath> main, String id)
	{
		LocalClogCache store = new LocalClogCache(gson, newDiskWriter());
		main.whenComplete((folder, error) -> store.open(() -> folder == null ? null : folder.join("leagues", id)));
		return store;
	}

	private static ScheduledExecutorService newDiskWriter()
	{
		ScheduledThreadPoolExecutor writer = new ScheduledThreadPoolExecutor(1, r ->
		{
			Thread t = new Thread(r, "kill-clog-disk");
			t.setDaemon(true);
			return t;
		});
		writer.setKeepAliveTime(30, TimeUnit.SECONDS);
		writer.allowCoreThreadTimeOut(true);
		return writer;
	}

	private static String cacheKey(String playerName)
	{
		return RsnInputPolicy.key(playerName);
	}

	/**
	 * Resolve the folder and load it, all on the disk thread. A folder that
	 * cannot be opened keeps this session in memory; the next start retries.
	 */
	void open(Callable<Filepath> folder)
	{
		diskWriter.execute(() ->
		{
			Filepath resolved;
			try
			{
				resolved = folder.call();
			}
			catch (Exception e)
			{
				resolved = null;
				log.warn("Kill Clog data folder unavailable this session: {}", e.getMessage());
			}
			load(resolved);
		});
	}

	/** The opened folder, once the store is ready; null for a memory-only session. */
	CompletableFuture<Filepath> folder()
	{
		return opened;
	}

	private void load(@Nullable Filepath folder)
	{
		Map<String, PlayerClogData> loadedOwn = new HashMap<>();
		List<PlayerClogData> loadedLookups = new ArrayList<>();
		if (folder != null)
		{
			try
			{
				// RuneLite makes plugin-data, not this folder: a fresh install's first start has none yet.
				folder.createDirectories();
				for (Filepath file : StoreFiles.list(folder))
				{
					if (!file.getFileName().matches("[0-9a-f]{16}\\.json"))
					{
						continue;
					}
					PlayerClogData data = readRecord(file);
					if (data == null || !file.getFileName().equals(ownFile(data.ownerHash)))
					{
						// Damaged bytes are kept aside, never overwritten by the next save. A second client starting
						// on this folder may move them first; either way the rest still loads, so no account's log is
						// left unread and then saved over.
						setAside(folder, file);
						continue;
					}
					loadedOwn.put(data.ownerHash, data);
				}
				Filepath lookupDir = folder.join(StoreFiles.LOOKUPS);
				if (lookupDir.isDirectory())
				{
					List<Filepath> files = StoreFiles.list(lookupDir);
					files.sort(Comparator.comparing(LocalClogCache::modified).reversed());
					for (Filepath file : files.subList(0, Math.min(LOOKUP_CAP, files.size())))
					{
						PlayerClogData data = readRecord(file);
						if (data != null && data.playerName != null)
						{
							loadedLookups.add(0, data);
						}
					}
					// The cap holds on disk too: every name looked up, or seen running a chat command, left a file
					// for good, about 76 KB each.
					for (Filepath file : files.subList(Math.min(LOOKUP_CAP, files.size()), files.size()))
					{
						file.deleteIfExists();
					}
				}
			}
			catch (IOException | RuntimeException e)
			{
				log.warn("Kill Clog could not read its folder: {}", e.getMessage());
			}
		}
		synchronized (this)
		{
			// Anything written while loading is newer and stays.
			loadedOwn.forEach(own::putIfAbsent);
			for (PlayerClogData data : loadedLookups)
			{
				lookups.putIfAbsent(cacheKey(data.playerName), data);
			}
			ownerByName.clear();
			own.forEach((hash, data) -> index(data.playerName, hash));
			logs = folder;
			ready = true;
		}
		opened.complete(folder);
	}

	/** An own log's file name, or null for a stamp that is not an account hash. */
	@Nullable
	static String ownFile(String hashKey)
	{
		try
		{
			return StoreFiles.ownFileName(hashKey);
		}
		catch (RuntimeException e)
		{
			return null;
		}
	}

	private static FileTime modified(Filepath file)
	{
		try
		{
			return file.getLastModifiedTime();
		}
		catch (IOException e)
		{
			return FileTime.fromMillis(0);
		}
	}

	private PlayerClogData readRecord(Filepath file)
	{
		PlayerClogData data = StoreFiles.read(gson, file, PlayerClogData.class);
		if (data == null || data.categories == null)
		{
			return null;
		}
		if (data.obtained == null)
		{
			data.obtained = new HashMap<>();
		}
		// Files written before live unlocks bumped lastChanged can hold items
		// newer than the stamp; heal on load so the notice never trails the shelf.
		try
		{
			bumpLastChanged(data, newestObtainedDate(data.obtained));
			data.categories.values().forEach(page -> page.forEach(Integer::intValue));
		}
		catch (RuntimeException e)
		{
			// A page or item that isn't one, obtained or in the log's own list, is damage too, like bytes that don't
			// parse.
			return null;
		}
		return data;
	}

	private void index(String name, String hash)
	{
		if (name != null)
		{
			ownerByName.merge(cacheKey(name), hash, (a, b) -> a.equals(b) ? a : AMBIGUOUS);
		}
	}

	/** An account's log under the name it wears now: a name it wore before no longer points at it. */
	private void reindex(String name, String hash)
	{
		ownerByName.values().removeIf(hash::equals);
		index(name, hash);
	}

	/**
	 * The login this store serves, from the session tracker, and the account taking up its own log: false until the
	 * store is ready and the log has been read fresh for this login, so the plugin asks again each tick. A different
	 * stored name is a name change: the log follows the account, and one chat line says so. A new session ends the
	 * last one first: its account, its fresh reads and any notice still queued.
	 */
	public synchronized boolean serve(Session next)
	{
		if (next.getNumber() != session.getNumber())
		{
			activeHashKey = null;
			readThisSession.clear();
			liveDupes.clear();
			pendingRenameNotice = null;
			sessionFinds.reset();
		}
		session = next;
		if (!ready || !next.loggedIn())
		{
			return false;
		}
		String hash = Long.toString(next.getAccountHash());
		if (logs != null && !readThisSession.contains(hash))
		{
			readFresh(hash);
			return false;
		}
		if (hash.equals(activeHashKey))
		{
			return true;
		}
		String name = next.getName();
		activeHashKey = hash;
		PlayerClogData data = own.get(activeHashKey);
		if (data != null && data.playerName != null && !cacheKey(data.playerName).equals(cacheKey(name)))
		{
			pendingRenameNotice = data.playerName;
			data.playerName = name;
			reindex(name, activeHashKey);
			submitSave(activeHashKey, true, data);
		}
		return true;
	}

	/**
	 * Reads an account's own log from disk on the disk thread, behind any save this client still has queued for it, so
	 * the newest copy serves: another client may have played the account since this one loaded the folder, and an
	 * older copy here would save over what it captured, a drop's date and kill count included. A copy this client
	 * has not saved yet is its own newest and stays.
	 */
	private void readFresh(String hash)
	{
		if (!reading.add(hash))
		{
			return;
		}
		long number = session.getNumber();
		String file = ownFile(hash);
		Filepath folder = logs;
		Runnable read = () ->
		{
			PlayerClogData data = null;
			try
			{
				Filepath path = folder != null && file != null ? folder.join(file) : null;
				boolean onDisk = path != null && !unsaved(file) && path.isFile();
				data = onDisk ? readRecord(path) : null;
				if (onDisk && (data == null || !hash.equals(data.ownerHash)))
				{
					// Damaged since the folder loaded: kept aside as load() keeps it, and the copy in memory serves.
					setAside(folder, path);
				}
			}
			finally
			{
				readFreshDone(hash, file, number, data);
			}
		};
		try
		{
			diskWriter.execute(read);
		}
		catch (RejectedExecutionException e)
		{
			// A store closing for good serves what it holds.
			reading.remove(hash);
			readThisSession.add(hash);
		}
	}

	/** A fresh read's log takes over unless this client has saved since; the read counts for its own login only. */
	private synchronized void readFreshDone(String hash, @Nullable String file, long number, @Nullable PlayerClogData data)
	{
		if (data != null && hash.equals(data.ownerHash) && !unsavedFiles.containsKey(file))
		{
			own.put(hash, data);
			// Renamed on another client: the log names the account as it is now.
			reindex(data.playerName, hash);
		}
		reading.remove(hash);
		if (session.getNumber() == number)
		{
			readThisSession.add(hash);
		}
	}

	private synchronized boolean unsaved(String file)
	{
		return unsavedFiles.containsKey(file);
	}

	/** One chat line per name change, consumed by the plugin's tick. */
	public synchronized String consumeRenameNotice()
	{
		String name = pendingRenameNotice;
		pendingRenameNotice = null;
		return name;
	}

	/** Called on each capture landing; it only schedules (see {@link #notifyOwnLogChanged}). */
	public synchronized void setOwnLogChangedListener(Runnable listener)
	{
		ownLogChangedListener = listener;
	}

	/** The sync pre-flight: this store still serves that login, with its account's own log. */
	public synchronized boolean servesAccount(Session expected)
	{
		return expected.getNumber() == session.getNumber() && serving(expected.getName())
			&& Long.toString(expected.getAccountHash()).equals(activeHashKey);
	}

	/** A side effect that happens only while that login is the one served, under the same monitor as {@link #serve}. */
	public synchronized <T> T commitIfSessionCurrent(Session expected, Supplier<T> commit)
	{
		return expected.getNumber() == session.getNumber() ? commit.get() : null;
	}

	/** Flush accepted saves on the same queue; a new session cannot overtake them. */
	public void shutdown()
	{
		diskWriter.execute(() ->
		{
			stopping = true;
			try
			{
				queuedFiles().forEach(this::flush);
			}
			finally
			{
				stopping = false;
			}
		});
	}

	private synchronized List<String> queuedFiles()
	{
		return new ArrayList<>(pendingByFile.keySet());
	}

	/** A League store that is done for good: flush its saves, then let its writer end. */
	public void close()
	{
		shutdown();
		diskWriter.shutdown();
	}

	/** Whether this name is the logged-in player's, whose captures this store takes. */
	public synchronized boolean isActivePlayer(String name)
	{
		return RsnInputPolicy.sameName(session.getName(), name);
	}

	/** Whether this name's own log is the one serving: the logged-in player's, taken up for this login. */
	public synchronized boolean serving(String name)
	{
		return ready && activeHashKey != null && isActivePlayer(name);
	}

	/** The serving account's own log, when this name is the one it serves. */
	private PlayerClogData ownLog(String name)
	{
		return serving(name) ? own.get(activeHashKey) : null;
	}

	/** What a read serves: your own log for the logged-in name, else a lookup, else a local alt's own log. */
	private PlayerClogData record(String name)
	{
		if (!ready || name == null)
		{
			return null;
		}
		if (isActivePlayer(name))
		{
			return ownLog(name);
		}
		String key = cacheKey(name);
		PlayerClogData lookup = lookups.get(key);
		if (lookup != null)
		{
			return lookup;
		}
		String hash = ownerByName.get(key);
		return hash != null ? own.get(hash) : null;
	}

	/** A lookup's copy let go, its file with it: its site now says the player has no log. An own log is untouched. */
	synchronized void forgetLookup(String name)
	{
		PlayerClogData gone = lookups.remove(cacheKey(name));
		if (gone != null)
		{
			forgetLookupFile(gone.playerName);
		}
	}

	/** Whether the log kept for this player is a lookup's copy, which their site can let go ({@link #forgetLookup}). */
	synchronized boolean keepsLookup(String name)
	{
		PlayerClogData data = record(name);
		return data != null && data == lookups.get(cacheKey(name));
	}

	/**
	 * A looked-up player's log, kept for display: it lands among the lookups, never in an own log, so it can never
	 * ride a killclog.com push.
	 */
	public synchronized void cacheResult(ClogResult result)
	{
		cacheResult(result, Collections.emptySet());
	}

	/** A TempleOSRS lookup: a record kept from before 2.8.0 never refills its stamps (ClogDates.checkStamps). */
	public synchronized void cacheResult(ClogResult result, Set<String> checkStamps)
	{
		cacheResult(result, false, checkStamps);
	}

	/**
	 * A walk landing in your own log (the Collection Log Search walk): the log is set up from here, and the capture
	 * listener schedules its push like any other capture's.
	 */
	public synchronized void cacheOwnLog(ClogResult result)
	{
		cacheResult(result, true, Collections.emptySet());
	}

	private synchronized void cacheResult(ClogResult result, boolean ownLog, Set<String> checkStamps)
	{
		if (result == null || result.getPlayerName() == null || !ready)
		{
			return;
		}

		String name = result.getPlayerName();
		if (ownLog && !serving(name))
		{
			// Captures wait for the account's own log, as they always waited for its identity.
			return;
		}
		if (ownLog)
		{
			liveDupes.clear();
		}
		// Only an account's own captures enter its own log; provider results, the
		// logged-in player's included, stay lookups. That is the whole trust rule.
		Map<String, PlayerClogData> store = ownLog ? own : lookups;
		String slot = ownLog ? activeHashKey : cacheKey(name);

		// Preserve varp-sourced totals if they are higher than public providers report.
		PlayerClogData existing = store.get(slot);

		PlayerClogData data = existing != null ? shallowCopy(existing) : new PlayerClogData();
		data.playerName = name;
		data.uniqueObtained = result.getUniqueObtained();
		data.uniqueTotal = result.getUniqueTotal();
		if (ownLog && data.uniqueTotal <= 0 && existing != null)
		{
			// Zero is not a settled catalog size; retain the last known total.
			data.uniqueTotal = existing.uniqueTotal;
		}
		if (existing != null && !ownLog)
		{
			if (existing.uniqueObtained > data.uniqueObtained)
			{
				data.uniqueObtained = existing.uniqueObtained;
			}
			if (existing.uniqueTotal > data.uniqueTotal)
			{
				data.uniqueTotal = existing.uniqueTotal;
			}
		}
		// The game only ever counts gambles up, so a log that doesn't carry the count keeps the one held.
		data.highGambles = Math.max(data.highGambles, result.getHighGambles());
		// A page count's newest reading wins (PageCounts), so a log that doesn't carry one keeps the one held.
		Map<String, Integer> counts = data.pageCounts != null ? new HashMap<>(data.pageCounts) : new HashMap<>();
		counts.putAll(result.getPageCounts());
		data.pageCounts = counts;
		// Upward-only, like the totals above: a provider snapshot must not
		// drag the last-updated notice behind a live merge stamped moments ago.
		bumpLastChanged(data, result.getLastChanged());
		if (result.getProviderAccountType() != null)
		{
			data.providerAccountType = result.getProviderAccountType();
		}
		// A provider result builds on what the lookup held; a capture replaces it whole.
		boolean builds = !ownLog && existing != null;
		data.obtained = builds ? new HashMap<>(data.obtained) : new HashMap<>();
		data.categories = builds ? new HashMap<>(data.categories) : new HashMap<>();

		// What each held item carries, whichever page holds it: an item keeps its date and kill when the game renames
		// or moves its page, and the earlier date where two pages disagree.
		Map<Integer, ClogResult.ClogItem> held = new HashMap<>();
		if (existing != null)
		{
			existing.obtained.values().forEach(items -> items.forEach(item -> held.merge(item.getId(), item, ClogResult.ClogItem::earlier)));
		}
		for (Map.Entry<String, List<ClogResult.ClogItem>> entry
			: result.getObtainedItems().entrySet())
		{
			data.obtained.put(entry.getKey(), preserveItemMetadata(entry.getValue(), held, checkStamps));
		}
		// Page lists are the catalog's, shared and never changed in place.
		data.categories.putAll(result.getCategoryItems());

		if (ownLog)
		{
			data.firstPartySetupComplete = true;
			data.pendingUnlocks = PendingClogUnlock.reconcile(data.pendingUnlocks, data.obtained, activeHashKey);
			// After the pending unlocks, so a line's own moment wins.
			dateUnnamedFinds(data.obtained, existing != null ? existing.obtained : Collections.emptyMap());
			sessionFinds.read(result.getUniqueObtained());
			bumpLastChanged(data, newestObtainedDate(data.obtained));
		}
		// An unchanged full walk needs neither a disk write nor a web-sync signal.
		if (ownLog && sameCapture(data, existing))
		{
			if (unsavedFiles.containsKey(fileKey(slot, true, name)))
			{
				submitSave(slot, true, existing);
			}
			return;
		}
		store.put(slot, data);
		if (ownLog && existing == null)
		{
			data.ownerHash = slot;
			index(name, slot);
		}
		submitSave(slot, ownLog, data);
		log.debug("Cached clog data for '{}' ({} categories)", name, data.obtained.size());
		if (ownLog)
		{
			notifyOwnLogChanged();
		}
	}

	/**
	 * The items this read found that the log lacked, with no date from a line: dated when the game's count rose for
	 * them, if they are exactly what it saw arrive unnamed this login (SessionFinds). A held item the read lacks is an
	 * id the log now reads otherwise (a log saved before its forms folded) or a rollback, and dates nothing.
	 */
	private void dateUnnamedFinds(Map<String, List<ClogResult.ClogItem>> read,
		Map<String, List<ClogResult.ClogItem>> held)
	{
		Set<Integer> had = new HashSet<>();
		held.values().forEach(items -> items.forEach(item -> had.add(item.getId())));
		Set<Integer> found = new HashSet<>();
		read.values().forEach(items -> items.forEach(item ->
		{
			if (item.getDate() == null && !had.contains(item.getId()))
			{
				found.add(item.getId());
			}
		}));
		Set<Integer> all = new HashSet<>();
		read.values().forEach(items -> items.forEach(item -> all.add(item.getId())));
		Long cameAt = all.containsAll(had) ? sessionFinds.cameAt(found.size()) : null;
		if (cameAt == null)
		{
			return;
		}
		String date = liveUnlockDate(cameAt);
		for (Map.Entry<String, List<ClogResult.ClogItem>> page : read.entrySet())
		{
			List<ClogResult.ClogItem> items = new ArrayList<>(page.getValue());
			items.replaceAll(item -> found.contains(item.getId()) ? item.withDate(date) : item);
			page.setValue(items);
		}
	}

	private static boolean sameCapture(PlayerClogData data, PlayerClogData prior)
	{
		if (prior == null || data.uniqueObtained != prior.uniqueObtained
			|| data.uniqueTotal != prior.uniqueTotal
			|| !Objects.equals(data.playerName, prior.playerName)
			|| !Objects.equals(data.ownerHash, prior.ownerHash)
			|| data.providerAccountType != prior.providerAccountType
			|| !Objects.equals(data.lastChanged, prior.lastChanged)
			|| !Objects.equals(data.pendingUnlocks, prior.pendingUnlocks)
			|| data.firstPartySetupComplete != prior.firstPartySetupComplete
			|| !Objects.equals(data.categories, prior.categories))
		{
			return false;
		}
		return Objects.equals(data.obtained, prior.obtained);
	}



	// Fires after any in-client observation lands (a walk, a live
	// unlock), whatever path delivered it - the killclog.com sync trigger
	// lives here at the data seam so no capture route can be forgotten.
	// The listener only schedules a debounced task: it runs under this cache's
	// lock, so it stays cheap and never waits on another thread (a read back
	// into this cache is fine, the lock is the same thread's).
	private void notifyOwnLogChanged()
	{
		Runnable listener = ownLogChangedListener;
		if (listener != null)
		{
			listener.run();
		}
	}


	/**
	 * Replace an obtained list while carrying forward per-item metadata the
	 * incoming entries lack. Widget captures and most provider results rebuild
	 * items bare (no date, no obtained-at kc; killclog.com's carries the kills its
	 * sync sent), and a resync must never cost
	 * a drop its provenance. Incoming values win whenever present.
	 */
	private static List<ClogResult.ClogItem> preserveItemMetadata(
		List<ClogResult.ClogItem> incoming, Map<Integer, ClogResult.ClogItem> priorById, Set<String> checkStamps)
	{
		if (incoming == null)
		{
			return new ArrayList<>();
		}
		List<ClogResult.ClogItem> merged = new ArrayList<>(incoming.size());
		for (ClogResult.ClogItem item : incoming)
		{
			ClogResult.ClogItem prior = priorById.get(item.getId());
			merged.add(item.filledFrom(prior != null && ClogDates.isCheckStamp(prior.getDate(), checkStamps)
				? prior.withDate(null) : prior));
		}
		return merged;
	}

	void rememberPendingUnlock(String playerName, List<Integer> candidates)
	{
		rememberPendingUnlock(playerName, candidates, liveUnlockDate());
	}

	synchronized void rememberPendingUnlock(String playerName, List<Integer> candidates, String date)
	{
		if (candidates == null || candidates.size() < 2 || candidates.size() > 256) return;
		// Missing candidates need a completed local baseline on the serving account.
		PlayerClogData data = ownLog(playerName);
		if (data == null || !data.firstPartySetupComplete) return;
		String validDate = ClogDates.local(date);
		if (validDate == null) return;
		PendingClogUnlock event = new PendingClogUnlock(candidates, validDate, activeHashKey);
		List<PendingClogUnlock> pending = data.pendingUnlocks != null
			? new ArrayList<>(data.pendingUnlocks) : new ArrayList<>();
		pending.removeIf(prior -> prior == null || !activeHashKey.equals(prior.ownerHash)
			|| ClogDates.iso(prior.date) == null);
		// Personal and clan notifications describe the same still-unresolved unlock.
		for (PendingClogUnlock prior : pending)
		{
			if (prior != null && event.candidates.equals(prior.candidates)) return;
		}
		while (pending.size() >= 32) pending.remove(0);
		pending.add(event);
		data.pendingUnlocks = pending;
		sessionFinds.named(System.currentTimeMillis());
		submitSave(activeHashKey, true, data);
	}

	public synchronized boolean mergeObtainedItem(String playerName, int itemId,
		List<String> categoryKeys, Map<String, List<Integer>> categoryItems,
		int obtainedAtKc, String obtainedFrom)
	{
		PlayerClogData data = ownLog(playerName);
		if (data == null || categoryKeys == null || categoryItems == null)
		{
			return false;
		}

		// Record item history here; game counters update the unique total separately.
		boolean changed = false;
		for (String categoryKey : categoryKeys)
		{
			List<Integer> allItems = categoryItems.get(categoryKey);
			if (allItems == null || !allItems.contains(itemId))
			{
				continue;
			}

			data.categories.put(categoryKey, new ArrayList<>(allItems));
			List<ClogResult.ClogItem> obtained = new ArrayList<>(
				data.obtained.getOrDefault(categoryKey, Collections.emptyList()));
			boolean alreadyObtained = false;
			for (ClogResult.ClogItem item : obtained)
			{
				if (item.getId() == itemId)
				{
					alreadyObtained = true;
					break;
				}
			}
			if (!alreadyObtained)
			{
				// Dated at the moment it happens: undated items are invisible
				// to the recents shelf. Format matches the provider date strings
				// so sorting and display stay uniform.
				String unlockDate = liveUnlockDate();
				obtained.add(new ClogResult.ClogItem(itemId, 1, unlockDate, obtainedAtKc, obtainedFrom));
				data.obtained.put(categoryKey, obtained);
				// The summary's last-updated notice reads lastChanged; a live
				// unlock is exactly such a change.
				bumpLastChanged(data, unlockDate);
				changed = true;
			}
		}

		if (changed)
		{
			sessionFinds.named(System.currentTimeMillis());
			submitSave(activeHashKey, true, data);
			log.debug("Merged live clog item {} for '{}'", itemId, playerName);
			notifyOwnLogChanged();
		}
		return changed;
	}

	private static final DateTimeFormatter LIVE_UNLOCK_DATE_FMT =
		DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

	private static String liveUnlockDate()
	{
		return liveUnlockDate(System.currentTimeMillis());
	}

	private static String liveUnlockDate(long at)
	{
		return LocalDateTime.ofInstant(Instant.ofEpochMilli(at), ZoneOffset.UTC).format(LIVE_UNLOCK_DATE_FMT);
	}

	// Upward-only. Every date here shares the yyyy-MM-dd HH:mm:ss shape, so
	// string order is chronological order.
	private static void bumpLastChanged(PlayerClogData data, String date)
	{
		data.lastChanged = later(data.lastChanged, date);
	}

	/** The later of two dates, either of which may be missing. */
	private static String later(String a, String b)
	{
		return a == null || (b != null && b.compareTo(a) > 0) ? b : a;
	}

	/** Newest obtained-item date across all categories, or null when none carry one. */
	/* package */ static String newestObtainedDate(Map<String, List<ClogResult.ClogItem>> obtained)
	{
		String newest = null;
		for (List<ClogResult.ClogItem> items : obtained.values())
		{
			for (ClogResult.ClogItem item : items)
			{
				newest = later(newest, item.getDate());
			}
		}
		return newest;
	}

	/**
	 * Whether a provider's answer for your name is another account's log. Your log, once read whole, holds everything
	 * your account does, so an answer listing many items it lacks is another account's: the name changed hands and the
	 * provider still holds its last owner's log. None of its dates are yours, and nor is a figure worked out from it
	 * (TempleOSRS's EHC). A Hardcore Worlds run is judged by its dates instead (mergeProviderDates).
	 */
	public synchronized boolean anothersLog(String playerName, Map<String, List<ClogResult.ClogItem>> providerItems)
	{
		PlayerClogData data = ready && serving(playerName) ? own.get(activeHashKey) : null;
		if (data == null || !data.firstPartySetupComplete || data.runStartedAt != null)
		{
			return false;
		}
		Set<Integer> held = new HashSet<>();
		data.obtained.values().forEach(items -> items.forEach(item -> held.add(item.getId())));
		return ClogResult.listsAnothersItems(held, providerItems);
	}

	/**
	 * Overlay provider dates onto cached items that have none. Membership and
	 * counts never change here: the chalice and live merges own those. This
	 * heals the recents shelf for items merged before live-unlock dating
	 * existed, or obtained while the plugin was off. A date this log took from one of the provider's import or
	 * catch-up stamps (ClogDates.checkStamps) before 2.8.0 comes off: it was the provider's moment, never the item's.
	 */
	public synchronized boolean mergeProviderDates(String playerName,
		Map<String, List<ClogResult.ClogItem>> providerItems, Set<String> checkStamps)
	{
		if (playerName == null || providerItems == null || providerItems.isEmpty() || !ready)
		{
			return false;
		}
		boolean self = serving(playerName);
		String slot = self ? activeHashKey : cacheKey(playerName);
		PlayerClogData data = self ? own.get(slot) : lookups.get(slot);
		if (data == null || anothersLog(playerName, providerItems))
		{
			return false;
		}
		// A Hardcore Worlds run's log takes no date from before its reset: the provider may still hold the ended run's,
		// in an answer asked before the reset too.
		String runStart = ClogDates.iso(data.runStartedAt);
		Map<Integer, String> providerDates = new HashMap<>();
		for (List<ClogResult.ClogItem> items : providerItems.values())
		{
			for (ClogResult.ClogItem item : items)
			{
				String when = runStart == null ? item.getDate() : ClogDates.iso(item.getDate());
				if (when != null && (runStart == null || Instant.parse(when).compareTo(Instant.parse(runStart)) >= 0))
				{
					providerDates.putIfAbsent(item.getId(), item.getDate());
				}
			}
		}
		if (providerDates.isEmpty() && checkStamps.isEmpty())
		{
			return false;
		}

		boolean changed = false;
		for (Map.Entry<String, List<ClogResult.ClogItem>> entry : data.obtained.entrySet())
		{
			List<ClogResult.ClogItem> items = new ArrayList<>(entry.getValue());
			boolean listChanged = false;
			for (int i = 0; i < items.size(); i++)
			{
				ClogResult.ClogItem item = items.get(i);
				if (ClogDates.isCheckStamp(item.getDate(), checkStamps))
				{
					items.set(i, item.withDate(null));
					listChanged = true;
					continue;
				}
				String date = item.getDate() == null ? providerDates.get(item.getId()) : null;
				if (date != null)
				{
					items.set(i, item.withDate(date));
					listChanged = true;
					// A healed date can outrank the notice's current stamp; the shelf
					// and the last-updated line must tell the same story.
					bumpLastChanged(data, date);
				}
			}
			if (listChanged)
			{
				data.obtained.put(entry.getKey(), items);
				changed = true;
			}
		}

		if (changed)
		{
			submitSave(slot, self, data);
			log.debug("Merged provider dates into local clog cache for '{}'", playerName);
		}
		return changed;
	}

	public synchronized boolean hasObtainedItem(String playerName, int itemId, List<String> categoryKeys)
	{
		PlayerClogData data = record(playerName);
		if (data == null || categoryKeys == null)
		{
			return false;
		}
		for (String categoryKey : categoryKeys)
		{
			List<ClogResult.ClogItem> obtained = data.obtained.get(categoryKey);
			if (obtained == null)
			{
				continue;
			}
			for (ClogResult.ClogItem item : obtained)
			{
				if (item.getId() == itemId)
				{
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * Live-unlock totals update: raises only. The unlock-time varp read can
	 * lag the chat message by a tick, and lowering here would revert the
	 * unique bump the merge just made. Chalice sync stays the downward
	 * authority.
	 */
	public synchronized boolean updateTotalsUpward(String playerName, int obtained, int total)
	{
		PlayerClogData data = ownLog(playerName);
		if (data == null)
		{
			return false;
		}
		sessionFinds.counted(obtained, System.currentTimeMillis());
		// Zero is no signal; without this guard a partial cache with -1 totals
		// would report 0 > -1 as a change and trigger a redundant full panel lookup.
		boolean changed = false;
		if (obtained > 0 && obtained > data.uniqueObtained)
		{
			data.uniqueObtained = obtained;
			changed = true;
		}
		if (total > 0 && total > data.uniqueTotal)
		{
			data.uniqueTotal = total;
			changed = true;
		}
		if (changed)
		{
			submitSave(activeHashKey, true, data);
			log.debug("Updated clog totals for '{}': {}/{}", playerName, data.uniqueObtained, data.uniqueTotal);
		}
		return changed;
	}

	/**
	 * Your High-level Gambles as the game's varbit reads, raised only: the game never counts them down, and a reading
	 * taken before the login's varbits arrive is a 0. True when the count rose.
	 */
	public synchronized boolean updateHighGamblesUpward(String playerName, int gambles)
	{
		PlayerClogData data = ownLog(playerName);
		if (data == null || gambles <= data.highGambles)
		{
			return false;
		}
		data.highGambles = gambles;
		submitSave(activeHashKey, true, data);
		return true;
	}

	/**
	 * A page count read off the player's own log page (PageCounts): the newest reading replaces the last, and a change
	 * syncs. It waits to be sent until killclog.com takes a sync with it ({@link #pageCountsSent}).
	 */
	public synchronized void setPageCount(String playerName, String label, int count)
	{
		PlayerClogData data = ownLog(playerName);
		if (data == null || data.pageCounts != null && Objects.equals(data.pageCounts.get(label), count))
		{
			return;
		}
		data.pageCounts = data.pageCounts != null ? new HashMap<>(data.pageCounts) : new HashMap<>();
		data.pageCounts.put(label, count);
		data.pageCountsUnsent = data.pageCountsUnsent != null ? new HashSet<>(data.pageCountsUnsent) : new HashSet<>();
		data.pageCountsUnsent.add(label);
		submitSave(activeHashKey, true, data);
		notifyOwnLogChanged();
	}

	/** The serving account's own count for a label, or null when its log holds none. */
	@Nullable
	public synchronized Integer pageCount(String playerName, String label)
	{
		PlayerClogData data = ownLog(playerName);
		return data != null && data.pageCounts != null ? data.pageCounts.get(label) : null;
	}

	/**
	 * killclog.com took a sync carrying these counts: each still held as sent no longer waits to go. One read again
	 * since, to another number, still waits.
	 */
	public synchronized void pageCountsSent(String playerName, Map<String, Integer> sent)
	{
		PlayerClogData data = ownLog(playerName);
		if (data == null || data.pageCountsUnsent == null || data.pageCounts == null || sent.isEmpty())
		{
			return;
		}
		Set<String> unsent = new HashSet<>(data.pageCountsUnsent);
		sent.forEach((label, count) ->
		{
			if (Objects.equals(data.pageCounts.get(label), count))
			{
				unsent.remove(label);
			}
		});
		if (unsent.size() != data.pageCountsUnsent.size())
		{
			data.pageCountsUnsent = unsent.isEmpty() ? null : unsent;
			submitSave(activeHashKey, true, data);
		}
	}

	public synchronized boolean hasDataFor(String playerName)
	{
		return record(playerName) != null;
	}

	/**
	 * Whether the serving account's own log can sync: set up (an empty log included, which is the whole truth of a new
	 * account or a fresh Hardcore Worlds run) or holding items. An empty log waited for its first item, so a Hardcore
	 * character stayed off killclog.com through a run with nothing logged.
	 */
	public synchronized boolean ownLogReady(String playerName)
	{
		// Setup is only ever set on an own log (a lookup never carries it), so either says this one can sync.
		return ownLogHasItems(playerName) || ownLogSetUp(playerName);
	}

	/** {@link #ownLogReady} for the logged-in player. */
	public synchronized boolean ownLogReadyForActive()
	{
		return ownLogReady(session.getName());
	}

	/** Whether this player completed the full local Collection Log Search walk. */
	public synchronized boolean ownLogSetUp(String playerName)
	{
		PlayerClogData data = record(playerName);
		return data != null && data.firstPartySetupComplete;
	}

	public synchronized ClogResult toClogResult(String playerName, Map<Integer, String> itemNames)
	{
		PlayerClogData data = record(playerName);
		return data != null ? result(data, itemNames != null ? itemNames : new HashMap<>(),
			data == ownLog(playerName) ? liveDupes : Map.of()) : null;
	}

	/** A copy of an item your log already holds, as it drops: true when the panel shows one more. */
	public synchronized boolean addLiveDupe(String playerName, int itemId, int quantity, List<String> pages)
	{
		if (ownLog(playerName) == null || !hasObtainedItem(playerName, itemId, pages))
		{
			return false;
		}
		liveDupes.merge(itemId, quantity, Integer::sum);
		return true;
	}

	/** Defensive copies, since callers may mutate their maps. A sync payload drops empty categories. */
	private static ClogResult result(PlayerClogData data, Map<Integer, String> itemNames, Map<Integer, Integer> dupes)
	{
		boolean sync = dupes == null;
		Map<String, List<ClogResult.ClogItem>> obtainedCopy = new HashMap<>();
		for (Map.Entry<String, List<ClogResult.ClogItem>> entry : data.obtained.entrySet())
		{
			if (!sync || !entry.getValue().isEmpty())
			{
				List<ClogResult.ClogItem> items = new ArrayList<>(entry.getValue());
				if (!sync)
				{
					items.replaceAll(item -> item.withCount(item.getCount() + dupes.getOrDefault(item.getId(), 0)));
				}
				obtainedCopy.put(entry.getKey(), items);
			}
		}
		ClogResult result = new ClogResult(data.playerName, obtainedCopy, ClogResult.copyPages(data.categories), itemNames,
			data.lastChanged, data.providerAccountType);
		// Only a real count: a zero is one the game hasn't said, to the panel and to a sync alike.
		if (data.uniqueObtained > 0)
		{
			result.setUniqueObtained(data.uniqueObtained);
		}
		if (data.uniqueTotal > 0)
		{
			result.setUniqueTotal(data.uniqueTotal);
		}
		result.setRunStartedAt(data.runStartedAt);
		result.setRunStartXp(data.runStartXp);
		result.setHighGambles(data.highGambles);
		if (data.pageCounts != null)
		{
			// A sync carries only the counts read since killclog.com last took one: another PC may hold a newer one.
			Map<String, Integer> counts = new HashMap<>(data.pageCounts);
			if (sync)
			{
				counts.keySet().retainAll(data.pageCountsUnsent != null ? data.pageCountsUnsent : Set.of());
			}
			result.setPageCounts(counts);
		}
		return result;
	}

	// Hardcore Worlds: how many readings running have agreed, whose log they were, their count and their XP.
	private static final int STOOD = 5;
	private int stood;
	private PlayerClogData read;
	private int readCount;
	private final long[] readXp = new long[STOOD];

	/**
	 * Hardcore Worlds: a reset sends the character back to Tutorial Island with nothing, so its total XP falls and so
	 * does the game's own count of its Collection Log ({@code counted}, below zero when the game hasn't said). The
	 * own log then starts over, dated, and the game's own Collection Log fills it again; true when it did. Either
	 * fall is a reset: the XP below the highest kept, or the count more than two below it, which is a reset made on
	 * another PC whose XP has since passed what this one saw (a slot or two the game retires is not one). One reading
	 * decides nothing, low or high: {@link #STOOD} ticks running must show the same count and no lower XP. The XP
	 * that fell is then the highest of them, and the XP kept the lowest. The first reading of a streak to stand is
	 * saved when it is higher, so a reset across a relog is still seen. A tick with no reading ({@code overallXp} zero
	 * or less: the world has not settled) ends the streak.
	 */
	public synchronized boolean startOverOnReset(String playerName, long overallXp, int counted)
	{
		PlayerClogData data = overallXp > 0 ? ownLog(playerName) : null;
		if (data == null)
		{
			read = null;
			return false;
		}
		stood = data == read && counted == readCount && overallXp >= readXp[(stood - 1) % STOOD] ? stood + 1 : 1;
		read = data;
		readCount = counted;
		readXp[(stood - 1) % STOOD] = overallXp;
		if (stood < STOOD)
		{
			return false;
		}
		long xp = readXp[stood % STOOD];
		boolean reset = overallXp < data.overallXp || counted >= 0 && data.runCount > 0 && counted + 2 < data.runCount;
		if (reset)
		{
			PlayerClogData fresh = new PlayerClogData();
			fresh.playerName = data.playerName;
			fresh.ownerHash = data.ownerHash;
			fresh.uniqueTotal = data.uniqueTotal;
			fresh.categories = new HashMap<>();
			fresh.obtained = new HashMap<>();
			fresh.runStartedAt = Instant.now().toString();
			fresh.runStartXp = xp;
			sessionFinds.reset();
			liveDupes.clear();
			own.put(activeHashKey, fresh);
			data = fresh;
		}
		boolean rose = xp > data.overallXp || counted > data.runCount;
		data.overallXp = Math.max(data.overallXp, xp);
		data.runCount = Math.max(data.runCount, counted);
		if (reset || rose && stood == STOOD)
		{
			submitSave(activeHashKey, true, data);
		}
		return reset;
	}

	/**
	 * Whether this player's own log holds any item. Lookups and empty logs both answer false; whether the log can
	 * sync (the chalice, the automatic sync) is {@link #ownLogReady}, which an empty set-up log also passes.
	 */
	public synchronized boolean ownLogHasItems(String playerName)
	{
		PlayerClogData data = record(playerName);
		return data != null && (isActivePlayer(playerName) || data != lookups.get(cacheKey(playerName)))
			&& data.obtained.values().stream().anyMatch(items -> !items.isEmpty());
	}

	/**
	 * The sync payload: the serving account's own log, which by construction
	 * holds only what this client captured.
	 */
	public synchronized ClogResult ownLogForSync(String playerName)
	{
		PlayerClogData data = ownLog(playerName);
		return data != null ? result(data, new HashMap<>(), null) : null;
	}

	// Disk I/O, always on the diskWriter thread: queued under the monitor, written outside it.

	private String fileKey(String slot, boolean ownLog, String name)
	{
		return ownLog ? StoreFiles.ownFileName(slot) : StoreFiles.LOOKUPS + "/" + fileName(name);
	}

	/**
	 * Queue a debounced save of a snapshot. An own log's slot is its account
	 * hash and its file is fixed when queued, so a save can never land in
	 * another account's file whoever is logged in when the debounce fires.
	 */
	private void submitSave(String slot, boolean ownLog, PlayerClogData data)
	{
		Filepath folder = logs;
		PlayerClogData snapshot = shallowCopy(data);
		String file = fileKey(slot, ownLog, snapshot.playerName);
		unsavedFiles.put(file, snapshot);
		if (folder == null)
		{
			return;
		}
		Filepath dest = folder.join(file);
		Runnable[] save = new Runnable[1];
		save[0] = () ->
		{
			try
			{
				dest.getParent().createDirectories();
				StoreFiles.write(gson, folder, dest, snapshot);
				saved(file, snapshot);
			}
			catch (IOException | RuntimeException e)
			{
				if (retry(file, save[0]) == 1)
				{
					log.warn("Kill Clog could not save '{}': {}", file, e.getMessage());
				}
			}
		};
		submitDiskWrite(file, save[0]);
	}

	/**
	 * A save that fails, its file held open by another program most often, waits again as a queued one does: tried
	 * again after a wait that doubles to 80 seconds, replaced by any newer save, and written by shutdown's flush,
	 * whose own failure leaves the wait already running to try next. A drop's date and kill can't be read from the
	 * game a second time. Answers how many of the file's saves have failed running.
	 */
	private synchronized int retry(String file, Runnable save)
	{
		int failed = failures.merge(file, 1, Integer::sum);
		if (pendingByFile.putIfAbsent(file, save) == null && !stopping)
		{
			scheduleFlush(file, save, RETRY_MS << Math.min(failed - 1, 4));
		}
		return failed;
	}

	/** A written snapshot is saved; an older write must not clear a newer one still pending. */
	private synchronized void saved(String file, PlayerClogData snapshot)
	{
		unsavedFiles.remove(file, snapshot);
		failures.remove(file);
	}

	/** A damaged log, moved aside under a name no load reads, so no save writes over the evidence. */
	private static void setAside(Filepath folder, Filepath file)
	{
		try
		{
			atomicMove(file, folder.join(".unreadable-" + file.getFileName() + "-" + System.currentTimeMillis() + ".json"));
		}
		catch (IOException e)
		{
			log.debug("Kill Clog could not set aside '{}': {}", file.getFileName(), e.getMessage());
		}
	}

	/**
	 * The cap holds on disk within a session too, not only at the next start: a lookup that falls out of memory
	 * takes its file with it, on the disk thread and in place of any save still queued for it.
	 */
	private void forgetLookupFile(String name)
	{
		Filepath folder = logs;
		if (folder == null || name == null)
		{
			return;
		}
		String file = fileKey(null, false, name);
		unsavedFiles.remove(file);
		Filepath dest = folder.join(file);
		submitDiskWrite(file, () ->
		{
			try
			{
				dest.deleteIfExists();
			}
			catch (IOException | RuntimeException e)
			{
				log.debug("Kill Clog could not remove '{}': {}", file, e.getMessage());
			}
		});
	}

	/**
	 * Submit a disk write for a file, coalescing bursts within DEBOUNCE_MS into a single write.
	 * The latest snapshot wins, including during the nonblocking shutdown flush.
	 */
	private void submitDiskWrite(String file, Runnable task)
	{
		if (pendingByFile.put(file, task) == null)
		{
			scheduleFlush(file, task, DEBOUNCE_MS);
		}
	}

	private void scheduleFlush(String file, Runnable task, long delayMs)
	{
		try
		{
			diskWriter.schedule(() -> flush(file), delayMs, TimeUnit.MILLISECONDS);
		}
		catch (RejectedExecutionException ignored)
		{
			// A writer that has shut down takes nothing more; the file stays unsaved and the next capture resaves it.
			pendingByFile.remove(file, task);
			log.debug("Disk write rejected (executor shutting down)");
		}
	}

	/** Runs a file's latest queued write, if one is still waiting. */
	private void flush(String file)
	{
		Runnable latest;
		synchronized (this)
		{
			latest = pendingByFile.remove(file);
		}
		if (latest != null)
		{
			latest.run();
		}
	}

	/** Genuinely atomic where the filesystem allows it; plain replace as the
	 *  documented fallback (some filesystems refuse ATOMIC_MOVE). */
	static void atomicMove(Filepath from, Filepath to) throws IOException
	{
		try
		{
			from.moveTo(to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		}
		catch (AtomicMoveNotSupportedException e)
		{
			from.moveTo(to, StandardCopyOption.REPLACE_EXISTING);
		}
	}

	/**
	 * A lookup's file name: lowercased, spaces as underscores, [a-z0-9_-] only.
	 * RuneLite refuses Windows device names (con, aux, nul...) with any
	 * extension, so those take a leading '+' that no real name can produce.
	 */
	static String fileName(String playerName)
	{
		String stem = cacheKey(playerName).replace(' ', '_').replaceAll("[^a-z0-9_-]", "");
		return (stem.matches("con|prn|aux|nul|(com|lpt)[1-9]") ? "+" : "") + stem + ".json";
	}

	/** Shallow copy sufficient for async disk write. */
	private static PlayerClogData shallowCopy(PlayerClogData src)
	{
		PlayerClogData copy = new PlayerClogData();
		copy.playerName = src.playerName;
		copy.lastChanged = src.lastChanged;
		copy.ownerHash = src.ownerHash;
		copy.providerAccountType = src.providerAccountType;
		copy.uniqueObtained = src.uniqueObtained;
		copy.uniqueTotal = src.uniqueTotal;
		copy.highGambles = src.highGambles;
		copy.pageCounts = src.pageCounts != null ? new HashMap<>(src.pageCounts) : null;
		copy.pageCountsUnsent = src.pageCountsUnsent != null ? new HashSet<>(src.pageCountsUnsent) : null;
		copy.categories = new HashMap<>(src.categories);
		copy.obtained = new HashMap<>(src.obtained);
		copy.firstPartySetupComplete = src.firstPartySetupComplete;
		copy.pendingUnlocks = src.pendingUnlocks != null ? new ArrayList<>(src.pendingUnlocks) : null;
		copy.overallXp = src.overallXp;
		copy.runCount = src.runCount;
		copy.runStartedAt = src.runStartedAt;
		copy.runStartXp = src.runStartXp;
		return copy;
	}
}
