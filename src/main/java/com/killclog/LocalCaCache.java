package com.killclog;

import com.google.gson.Gson;
import java.io.IOException;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Stream;
import javax.annotation.Nullable;
import javax.inject.*;
import lombok.*;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.util.Filepath;

/**
 * Multi-account, disk-backed Combat Achievement cache for this PC's own accounts.
 *
 * <p>Self CA is read straight from the game (per-tier completed counts via
 * varbits) and kept per account in {@code ca/<hash>.json}. It is the
 * authoritative source for the logged-in player and needs no RuneProfile;
 * your sync sends this login's (2.8.3), and other players come from their own
 * sync, or {@link RuneProfileService}'s API. The folder loads whole on this
 * cache's disk thread when it opens.
 *
 * <p>One guard, as {@link LocalClogCache} has: what it holds in memory is read and
 * changed only under its monitor, and the disk thread hands its results back under it.
 */
@Slf4j
@Singleton
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class LocalCaCache
{
	// Captures by own-log file name, which carries the account hash.
	private final Map<String, CaData> accounts = new HashMap<>();
	private final Gson gson;
	// ca/ in the plugin's folder; null keeps captures in memory for the session.
	@Nullable
	private Filepath folder;
	private String activePlayer;
	// The logged-in account's file, by its hash: what it held last session stands until this one's capture.
	private String activeFile;
	// The login served now, and the one the last capture was read in: a sync sends only its own login's (thisLogin).
	private Session served;
	private Session capturedIn;
	private final ExecutorService diskWriter;

	// The game's live task counts, empty until the game answers and after shutdown.
	@Inject
	private CaCatalog caCatalog;

	@Inject
	public LocalCaCache(Gson gson)
	{
		this(gson, newDiskWriter());
	}

	/** Load ca/ on the disk thread; saves queued behind it land in the same folder. */
	void open(@Nullable Filepath folder)
	{
		diskWriter.execute(() ->
		{
			Map<String, CaData> loaded = new HashMap<>();
			if (folder != null && folder.isDirectory())
			{
				try (Stream<Filepath> walk = folder.walk(1))
				{
					walk.filter(f -> f.getFileName().matches("[0-9a-f]{16}\\.json")).forEach(file ->
					{
						CaData data = StoreFiles.read(gson, file, CaData.class);
						if (data != null && data.completed != null && !data.completed.isEmpty())
						{
							loaded.putIfAbsent(file.getFileName(), data);
						}
					});
				}
				catch (IOException | RuntimeException e)
				{
					log.warn("Kill Clog could not read its CA folder: {}", e.getMessage());
				}
			}
			opened(folder, loaded);
		});
	}

	/** Anything captured while the folder loaded is newer and stays. */
	private synchronized void opened(@Nullable Filepath folder, Map<String, CaData> loaded)
	{
		loaded.forEach(accounts::putIfAbsent);
		this.folder = folder;
	}


	private static ExecutorService newDiskWriter()
	{
		// One queue across enable/disable cycles. The daemon exits when idle,
		// so a disabled singleton does not retain a worker thread.
		return new ThreadPoolExecutor(0, 1, 30, TimeUnit.SECONDS,
			new LinkedBlockingQueue<>(), r ->
		{
			Thread t = new Thread(r, "kill-clog-ca-disk");
			t.setDaemon(true);
			return t;
		});
	}

	/** Accepted writes drain in order, including across an immediate re-enable. */
	public synchronized void shutdown()
	{
		activePlayer = null;
		activeFile = null;
		served = null;
		capturedIn = null;
	}

	/** The login whose tiers this store serves, from the session tracker. */
	public synchronized void serve(Session session)
	{
		activeFile = session.loggedIn() ? StoreFiles.ownFileName(Long.toString(session.getAccountHash())) : null;
		activePlayer = session.getName();
		served = session;
	}

	public synchronized boolean isActivePlayer(String name)
	{
		return RsnInputPolicy.sameName(activePlayer, name);
	}

	public synchronized boolean hasDataFor(String name)
	{
		return active(name) != null;
	}

	@Nullable
	private CaData active(String name)
	{
		return activeFile != null && isActivePlayer(name) ? accounts.get(activeFile) : null;
	}

	/** Store per-tier completed counts for an account (sourced from game varbits), its tasks and its group, and persist. */
	public synchronized void cacheResult(String name, long accountHash, Map<CombatAchievementTier, Integer> completed,
		@Nullable int[] tasks, int groupSize)
	{
		if (name == null || completed == null || accountHash == -1)
		{
			return;
		}
		String file = StoreFiles.ownFileName(Long.toString(accountHash));
		activeFile = file;
		capturedIn = served != null && served.getAccountHash() == accountHash && RsnInputPolicy.sameName(served.getName(), name)
			? served : null;
		Map<String, Integer> completedByTier = new LinkedHashMap<>();
		for (Map.Entry<CombatAchievementTier, Integer> entry : completed.entrySet())
		{
			completedByTier.put(entry.getKey().name(), entry.getValue());
		}
		CaData existing = accounts.get(file);
		if (existing != null && !existing.saveFailed && completedByTier.equals(existing.completed)
			&& name.equals(existing.playerName) && Arrays.equals(tasks, existing.tasks) && groupSize == existing.groupSize)
		{
			return;
		}

		CaData data = new CaData();
		data.playerName = name;
		data.lastUpdated = Instant.now().toString();
		data.completed = completedByTier;
		data.tasks = tasks;
		data.groupSize = groupSize;
		accounts.put(file, data);
		try
		{
			diskWriter.execute(() ->
			{
				Filepath folder = savesTo();
				try
				{
					if (folder == null)
					{
						// A memory-only session holds CA in memory: nothing to save, and nothing failed.
						return;
					}
					folder.createDirectories();
					StoreFiles.write(gson, folder, folder.join(file), data);
				}
				catch (IOException | RuntimeException e)
				{
					saveFailed(data);
					log.warn("Failed to save CA cache for '{}': {}", name, e.getMessage());
				}
			});
		}
		catch (RejectedExecutionException ignored)
		{
			data.saveFailed = true;
			log.debug("CA disk write rejected (executor shutting down)");
		}
	}

	/**
	 * The folder saves go to, read when each save runs. A capture can come before the folder opens (the open waits
	 * for the log's folder on a cold start): its save finds none and skips, memory keeps it, and the next login saves it.
	 */
	@Nullable
	private synchronized Filepath savesTo()
	{
		return folder;
	}

	/** A failed save is tried again by the next capture, even an unchanged one. */
	private synchronized void saveFailed(CaData data)
	{
		data.saveFailed = true;
	}

	/**
	 * Stored CA for the logged-in player as a {@link CombatAchievementResult}, or null if none is held. It is the
	 * game's word once this login has read it; a reading from an earlier session stands in until then, and a fuller
	 * sync stands over it ({@link CombatAchievementResult#shown}).
	 */
	public synchronized CombatAchievementResult getCached(String name)
	{
		CaData data = active(name);
		if (data == null)
		{
			return null;
		}
		Map<CombatAchievementTier, Integer> completed = new EnumMap<>(CombatAchievementTier.class);
		for (Map.Entry<String, Integer> entry : data.completed.entrySet())
		{
			CombatAchievementTier tier = CombatAchievementTier.fromName(entry.getKey());
			if (tier != null && entry.getValue() != null)
			{
				completed.put(tier, entry.getValue());
			}
		}
		if (completed.isEmpty())
		{
			return null;
		}
		// The game's tiers for the account's own group: a Group Ironman's tasks spared leave its totals, as the game's do.
		Map<CombatAchievementTier, Integer> live = caCatalog != null ? caCatalog.totals(data.groupSize) : null;
		return (served != null && served.equals(capturedIn) ? CombatAchievementResult.fromGame(completed, live)
			: CombatAchievementResult.of(completed, live)).withTasks(data.tasks, data.groupSize);
	}

	/** The tiers this login read from the game, for its sync; null before it has read them, so none from before go. */
	@Nullable
	synchronized CombatAchievementResult thisLogin(Session session)
	{
		return session.equals(served) && session.equals(capturedIn) ? getCached(session.getName()) : null;
	}

	static class CaData
	{
		transient boolean saveFailed;
		String playerName;
		String lastUpdated;
		Map<String, Integer> completed;
		// Each task done, the game's completion varps as read (CaTasks).
		@Nullable
		int[] tasks;
		// The Group Ironman group, 2 to 5, which spares it some tasks (the game's GIM_GROUPSIZE); 0, none.
		int groupSize;
	}
}
