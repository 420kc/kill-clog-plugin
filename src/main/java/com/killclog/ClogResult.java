package com.killclog;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.*;
import lombok.*;
import net.runelite.api.clan.ClanTitle;

/** A player's Collection Log as one source gave it, or as chosen and combined from several. */
public class ClogResult
{
	/** The player's name, capitalized as its source writes it. */
	@Getter
	private final String playerName;
	/** Each page's obtained items with their counts, by page key. */
	@Getter
	private final Map<String, List<ClogItem>> obtainedItems;
	/** Every item id on each page, by page key. */
	@Getter
	private final Map<String, List<Integer>> categoryItems;
	/** Item names by id; concurrent, since the client thread writes it and the Swing thread reads it. */
	private final Map<Integer, String> itemNames;
	/** When the player last synced clog data, or null for providers without it */
	@Getter
	private final String lastChanged;
	/**
	 * A killclog.com sync's: the day (its first moment, UTC ISO) the log was last known whole, the record listing every
	 * item the account had counted; null when it never was, and on any other log.
	 */
	String wholeOn;
	/** Account type reported by the active provider, or null if unknown */
	@Getter
	private final AccountType providerAccountType;
	/** Game-reported unique obtained count (varp 2943), or -1 if unavailable */
	@Getter
	@Setter
	private int uniqueObtained = -1;
	/** Game-reported total clog slots (varp 2944), or -1 if unavailable */
	@Getter
	@Setter
	private int uniqueTotal = -1;
	/** The Barbarian Assault page's High-level Gambles, from the player's own client or sync; -1 when unknown */
	@Getter
	@Setter
	private int highGambles = -1;
	/** The counts only the game's own pages show (PageCounts), label to count, from the player's client or sync */
	@Getter
	@Setter
	private Map<String, Integer> pageCounts = new HashMap<>();
	/** TempleOSRS's EHP and EHC for the account's own flavour, or -1 when Temple gave none */
	@Getter
	@Setter
	private double templeEhp = -1;
	@Getter
	@Setter
	private double templeEhc = -1;
	/** The clan and title the player's own Kill Clog sync last named, or null */
	@Getter
	@Setter
	private String syncedClan;
	/** The Combat Achievements the player's own Kill Clog sync last sent, or null */
	@Getter
	@Setter
	private CombatAchievementResult syncedCa;

	// Hardcore Worlds: when a reset started this log over, and at what XP, for the sync.
	@Getter
	@Setter
	private String runStartedAt;
	@Getter
	@Setter
	private long runStartXp;
	/** Whether their sync has said at all: then a null clan means "in none", not "unknown" */
	@Getter
	@Setter
	private boolean syncedClanKnown;
	@Getter
	@Setter
	private ClanTitle syncedClanTitle;
	/** True when TempleOSRS returned usable collection-log data for this lookup */
	@Getter
	private boolean fromTemple;
	/** True when RuneProfile returned usable collection-log data for this lookup */
	@Getter
	private boolean fromRuneProfile;
	/** True when the player's own killclog.com sync returned itemized clog data */
	@Getter
	private boolean fromKillclog;
	/** True when the result includes the local player's completed game capture. */
	@Getter
	private boolean fromLocal;
	/**
	 * The log whose dated items fill Recent, whichever log won the grid: the one with the newest dated item, as on
	 * killclog.com, so a RuneProfile log that wins the grid by a few items keeps TempleOSRS's dates. Null means this
	 * log's own. Always a single provider's log, never a combine.
	 */
	private ClogResult datedHistory;

	public ClogResult(
		String playerName,
		Map<String, List<ClogItem>> obtainedItems,
		Map<String, List<Integer>> categoryItems,
		Map<Integer, String> itemNames,
		String lastChanged,
		AccountType providerAccountType)
	{
		this.playerName = playerName;
		this.obtainedItems = obtainedItems;
		this.categoryItems = categoryItems;
		this.itemNames = new ConcurrentHashMap<>();
		if (itemNames != null)
		{
			this.itemNames.putAll(itemNames);
		}
		this.lastChanged = lastChanged;
		this.providerAccountType = providerAccountType;
	}

	/**
	 * A copy for a combine that shares its source's item and page maps: they are never written after construction,
	 * except itemNames, whose one shared map keeps the names already found for the next lookup. Only the name, the
	 * account type and where the log came from belong to the copy.
	 */
	private ClogResult(ClogResult source, AccountType accountType)
	{
		this(source, accountType, source.obtainedItems, source.categoryItems);
	}

	private ClogResult(ClogResult source, AccountType accountType, Map<String, List<ClogItem>> obtainedItems,
		Map<String, List<Integer>> categoryItems)
	{
		this.playerName = source.playerName;
		this.obtainedItems = obtainedItems;
		this.categoryItems = categoryItems;
		this.itemNames = source.itemNames;
		this.lastChanged = source.lastChanged;
		this.wholeOn = source.wholeOn;
		this.providerAccountType = accountType;
		this.uniqueObtained = source.uniqueObtained;
		this.uniqueTotal = source.uniqueTotal;
		this.highGambles = source.highGambles;
		this.pageCounts = new HashMap<>(source.pageCounts);
		this.fromTemple = source.fromTemple;
		this.fromRuneProfile = source.fromRuneProfile;
		this.fromKillclog = source.fromKillclog;
		this.fromLocal = source.fromLocal;
		this.templeEhp = source.templeEhp;
		this.templeEhc = source.templeEhc;
		this.syncedClan = source.syncedClan;
		this.syncedCa = source.syncedCa;
		this.runStartedAt = source.runStartedAt;
		this.runStartXp = source.runStartXp;
		this.syncedClanKnown = source.syncedClanKnown;
		this.syncedClanTitle = source.syncedClanTitle;
		this.datedHistory = source.datedHistory;
	}

	/**
	 * This log with the sources a combine found it in. A cached answer is shared by lookups that overlap, and their
	 * requests can end differently (a timeout, a cancel), so a combine never changes it: each returns a copy of its
	 * own.
	 */
	private ClogResult copyWithProvenance(boolean temple, boolean runeProfile, boolean killclog,
		AccountType fallbackType)
	{
		AccountType accountType = providerAccountType != null ? providerAccountType : fallbackType;
		return copyWithProvenanceAndAccountType(temple, runeProfile, killclog, accountType);
	}

	private ClogResult copyWithProvenanceAndAccountType(boolean temple, boolean runeProfile,
		boolean killclog, AccountType accountType)
	{
		ClogResult copy = new ClogResult(this, accountType);
		copy.fromTemple = temple;
		copy.fromRuneProfile = runeProfile;
		copy.fromKillclog = killclog;
		return copy;
	}

	/**
	 * Mark where a log came from as it leaves its source, on a copy, never the cached one. A combine can be handed your
	 * own log in the place a site's would be, so the place it sits in never says where it came from.
	 */
	ClogResult withSources(boolean temple, boolean runeProfile, boolean killclog)
	{
		return copyWithProvenanceAndAccountType(
			temple, runeProfile, killclog, providerAccountType);
	}

	/** This log with the account type its site's profile names, on a copy; itself when there is none to give. */
	ClogResult withAccountType(AccountType type)
	{
		return type == null ? this : new ClogResult(this, type);
	}

	/**
	 * This log on the game's own pages: each page the game has lists the game's items and holds every item the log
	 * has, wherever the source filed it, as the game counts an item on every page that lists it. TempleOSRS files
	 * the Ring of 3rd Age under its Mimic and keeps the Rare pages' leftovers on the tier pages; on the game's pages
	 * neither shows. Pages the game doesn't have (Kill Clog's own 3rd Age, Gilded and Mimic, a provider's old page
	 * name) keep what the source sent, and a page the source never knew, no key and none of its items anywhere, stays
	 * unknown rather than empty, though its slots still count in the total: a log counts against every slot the game
	 * has, so one a source sent before the game grew a page isn't shown out of the old number. With no pages read yet
	 * it is this log as sent.
	 */
	ClogResult onPages(Map<String, List<Integer>> pages, IntUnaryOperator canonical)
	{
		if (pages.isEmpty())
		{
			return this;
		}
		Map<Integer, ClogItem> held = new HashMap<>();
		for (List<ClogItem> items : obtainedItems.values())
		{
			for (ClogItem item : items)
			{
				int id = canonical.applyAsInt(item.id);
				ClogItem as = item.withId(id);
				held.merge(id, as, (a, b) -> b.count > a.count || b.count == a.count && a.date == null
					? b.withKillOf(a) : a.withKillOf(b));
			}
		}
		Set<Integer> listed = new HashSet<>(held.keySet());
		Set<Integer> slots = new HashSet<>();
		pages.values().forEach(ids -> ids.forEach(id -> slots.add(canonical.applyAsInt(id))));
		for (List<Integer> ids : categoryItems.values())
		{
			for (int id : ids)
			{
				listed.add(canonical.applyAsInt(id));
			}
		}
		Map<String, List<ClogItem>> obtained = new HashMap<>(obtainedItems);
		Map<String, List<Integer>> categories = new HashMap<>(categoryItems);
		pages.forEach((page, ids) ->
		{
			if (!categoryItems.containsKey(page) && ids.stream().noneMatch(id -> listed.contains(canonical.applyAsInt(id))))
			{
				return;
			}
			List<ClogItem> onPage = new ArrayList<>();
			for (int id : ids)
			{
				ClogItem item = held.get(canonical.applyAsInt(id));
				if (item != null)
				{
					onPage.add(item);
				}
			}
			categories.put(page, ids);
			if (onPage.isEmpty())
			{
				obtained.remove(page);
			}
			else
			{
				obtained.put(page, onPage);
			}
		});
		ClogResult copy = new ClogResult(this, providerAccountType, obtained, categories);
		copy.uniqueTotal = Math.max(uniqueTotal, slots.size());
		return copy;
	}

	/**
	 * This log, on a copy, with the other's kill on each item it holds with none; this one when that changes nothing.
	 * Only kills cross: a sync can hold a kill this log never saw (one added to the player's profile by hand, or seen
	 * on another PC), while the log keeps its own items, counts, dates and sources.
	 */
	ClogResult withKillsFrom(ClogResult other)
	{
		Map<Integer, ClogItem> kills = new HashMap<>();
		for (ClogItem item : other.allObtained())
		{
			if (item.hasKill())
			{
				kills.putIfAbsent(item.id, item);
			}
		}
		Map<String, List<ClogItem>> obtained = copyPages(obtainedItems);
		obtained.values().forEach(items -> items.replaceAll(item -> item.withKillOf(kills.getOrDefault(item.id, item))));
		return obtained.equals(obtainedItems) ? this : new ClogResult(this, providerAccountType, obtained, categoryItems);
	}

	ClogResult withLocalSource(boolean local)
	{
		ClogResult copy = withSources(fromTemple, fromRuneProfile, fromKillclog);
		copy.fromLocal = local;
		return copy;
	}

	/**
	 * Keeps TempleOSRS's figures, the synced clan and Combat Achievements, the gamble count, the page counts and the
	 * kills ({@link #withKillsFrom}) when the other side of a combine carried them and this didn't: only the player's
	 * own sync knows the counts and the kills, so a provider's fuller log mustn't drop them.
	 */
	private ClogResult carryFrom(ClogResult other)
	{
		if (other != null)
		{
			highGambles = Math.max(highGambles, other.highGambles);
			other.pageCounts.forEach(pageCounts::putIfAbsent);
			syncedCa = syncedCa != null ? syncedCa : other.syncedCa;
		}
		if (other != null && templeEhp < 0 && templeEhc < 0)
		{
			templeEhp = other.templeEhp;
			templeEhc = other.templeEhc;
		}
		if (other != null && !syncedClanKnown)
		{
			syncedClan = other.syncedClan;
			syncedClanKnown = other.syncedClanKnown;
			syncedClanTitle = other.syncedClanTitle;
		}
		return other != null ? withKillsFrom(other) : this;
	}

	public boolean isItemResolved(int id)
	{
		return itemNames.containsKey(id);
	}

	public void markItemResolved(int id)
	{
		itemNames.putIfAbsent(id, "Item " + id);
	}

	public void markItemResolved(int id, String name)
	{
		if (name == null || name.isBlank() || "null".equalsIgnoreCase(name))
		{
			return;
		}
		itemNames.put(id, name);
	}

	public String getItemName(int id)
	{
		return itemNames.get(id);
	}

	/**
	 * The fuller of TempleOSRS's and RuneProfile's logs, TempleOSRS on a tie, as on killclog.com. Recent's dates don't
	 * depend on the winner: {@link #datedHistory} keeps them whichever log wins.
	 */
	public static ClogResult pickFullerProvider(ClogResult temple, ClogResult rp)
	{
		ClogResult winner = chooseFuller(temple, rp);
		if (winner == null)
		{
			return null;
		}
		// Where the log came from is what each was marked with, never the place it was handed in: your own log can sit
		// where TempleOSRS's would.
		ClogResult loser = winner == temple ? rp : temple;
		return winner.copyWithProvenance(either(temple, rp, ClogResult::isFromTemple),
			either(temple, rp, ClogResult::isFromRuneProfile), either(temple, rp, ClogResult::isFromKillclog),
			loser != null ? loser.providerAccountType : null)
			.withLocalSource(either(temple, rp, ClogResult::isFromLocal)).carryFrom(loser)
			.withDatedHistory(temple, rp);
	}

	/**
	 * Whether this sync shows TempleOSRS's log to be another account's: it last changed on an earlier day than the sync
	 * was last known whole, and lists items that whole log lacks ({@link #listsAnothersItems}), so it is a name's last
	 * owner's or an ended run's (cases/log-choice.tsv). A log TempleOSRS changed since may hold drops the sync hasn't
	 * sent yet. RuneProfile's log carries no day of its last change, and what this PC captured is never judged.
	 */
	private boolean outdates(ClogResult temple)
	{
		String changed = ClogDates.iso(temple.lastChanged);
		if (wholeOn == null || changed == null || changed.compareTo(wholeOn) >= 0 || temple.fromLocal)
		{
			return false;
		}
		Set<Integer> whole = new HashSet<>();
		allObtained().forEach(item -> whole.add(item.getId()));
		return listsAnothersItems(whole, temple.obtainedItems);
	}

	/**
	 * Whether a provider's log lists more than {@link #FOREIGN_ITEMS} items a whole log of the account lacks: a whole
	 * log holds every item the account has, so those are another account's. The one rule for a name's last owner's
	 * log, on your own card ({@link LocalClogCache#anothersLog}) and in every lookup ({@link #pick}).
	 */
	static boolean listsAnothersItems(Set<Integer> whole, Map<String, List<ClogItem>> provider)
	{
		return provider.values().stream().flatMap(List::stream).map(ClogItem::getId)
			.filter(id -> !whole.contains(id)).distinct().count() > FOREIGN_ITEMS;
	}

	// More unheld items than the game and the providers file under second ids (19 measured), and fewer than the
	// smallest last owner's log seen (77, 12/9).
	static final int FOREIGN_ITEMS = 25;

	/**
	 * The log a lookup shows of TempleOSRS's, RuneProfile's and the player's own sync's: the fuller provider's
	 * ({@link #pickFullerProvider}), then the fullest with the sync ({@link #pickFullest}). Another account's
	 * TempleOSRS log ({@link #outdates}) is no log first, wherever it would place: it neither races nor fills Recent,
	 * and its EHC, its figure for that log, goes with it; its EHP comes from its stats for the name, and stays.
	 */
	public static ClogResult pick(ClogResult temple, ClogResult rp, ClogResult killclog)
	{
		if (killclog == null || temple == null || !killclog.outdates(temple))
		{
			return pickFullest(pickFullerProvider(temple, rp), killclog);
		}
		ClogResult shown = pickFullest(pickFullerProvider(null, rp), killclog).carryFrom(temple);
		shown.templeEhc = -1;
		return shown;
	}

	/**
	 * Combine the provider winner with the player's own killclog.com sync.
	 * The rule is the website's, as {@link #pickFullerProvider}'s is:
	 * the fullest result leads, and ties go to the player's own sync. A partial sync
	 * (six items from a fresh install) must never shrink a profile below
	 * what providers prove; a complete sync must never lose to a stale
	 * provider snapshot.
	 */
	public static ClogResult pickFullest(ClogResult provider, ClogResult killclog)
	{
		if (provider == null && killclog == null)
		{
			return null;
		}
		if (killclog == null)
		{
			// Copied even though the composed caller hands us pickFullerProvider's
			// own copy: this method must be safe on cached instances too.
			return provider.copyWithProvenance(
				provider.fromTemple, provider.fromRuneProfile, provider.fromKillclog, null)
				.withDatedHistory(provider, null);
		}
		if (provider == null)
		{
			return killclog.copyWithProvenance(
				killclog.fromTemple, killclog.fromRuneProfile, killclog.fromKillclog, null)
				.withDatedHistory(killclog, null);
		}
		boolean templeSource = either(provider, killclog, ClogResult::isFromTemple);
		boolean runeProfileSource = either(provider, killclog, ClogResult::isFromRuneProfile);
		boolean killclogSource = either(provider, killclog, ClogResult::isFromKillclog);
		// The game's counter describes the account, not the list sent: a six-item partial sync still carries the
		// account's full count, and racing on that number would let it shrink a complete provider log.
		if (coverageCount(killclog) >= coverageCount(provider))
		{
			return killclog.copyWithProvenance(
				templeSource, runeProfileSource, killclogSource,
				provider.providerAccountType).withLocalSource(either(provider, killclog, ClogResult::isFromLocal)).carryFrom(provider)
				.withDatedHistory(provider, killclog);
		}
		AccountType syncedType = killclog.providerAccountType;
		AccountType accountType = syncedType != null && syncedType.isGroupIronman()
			? syncedType : provider.providerAccountType;
		return provider.copyWithProvenanceAndAccountType(
			templeSource, runeProfileSource, killclogSource, accountType)
			.withLocalSource(either(provider, killclog, ClogResult::isFromLocal)).carryFrom(killclog)
			.withDatedHistory(provider, killclog);
	}

	/** A merge carries a source when either side came from it. */
	private static boolean either(ClogResult first, ClogResult second, Predicate<ClogResult> source)
	{
		return first != null && source.test(first) || second != null && source.test(second);
	}

	/** A page-keyed map with each page's list its own copy, so the copy and the original never share a list. */
	static <T> Map<String, List<T>> copyPages(Map<String, List<T>> pages)
	{
		Map<String, List<T>> copy = new HashMap<>();
		pages.forEach((page, items) -> copy.put(page, new ArrayList<>(items)));
		return copy;
	}

	/** Every item the log holds, page by page: an item listed on two pages comes twice. */
	List<ClogItem> allObtained()
	{
		List<ClogItem> all = new ArrayList<>();
		obtainedItems.values().forEach(all::addAll);
		return all;
	}

	/**
	 * A log that itemizes at least nine in ten of the items it counts, as {@link ClogIndex} reads a whole one: a
	 * fresh install's sync of a few items, with the account's full count beside them, isn't the log yet.
	 */
	static boolean isWholeLog(ClogResult result)
	{
		return result != null && coverageCount(result) * 10L >= result.uniqueObtained * 9L;
	}

	/**
	 * How many different items the log lists, whatever count it states: every race between logs runs on this. An
	 * item on several pages is one item.
	 */
	static int coverageCount(ClogResult result)
	{
		Set<Integer> distinct = new HashSet<>();
		for (ClogItem item : result.allObtained())
		{
			distinct.add(item.getId());
		}
		return distinct.size();
	}

	private static ClogResult chooseFuller(ClogResult temple, ClogResult rp)
	{
		if (temple == null)
		{
			return rp;
		}
		if (rp == null)
		{
			return temple;
		}
		return coverageCount(rp) > coverageCount(temple) ? rp : temple;
	}

	/** This log's Recent source, of first and second's, whose newest dated item is newest; ties by {@link #rank}. */
	private ClogResult withDatedHistory(ClogResult first, ClogResult second)
	{
		ClogResult a = first != null ? first.recentItemsSource() : null;
		ClogResult b = second != null ? second.recentItemsSource() : null;
		String newestA = newestDate(a);
		String newestB = newestDate(b);
		if (newestA == null && newestB == null)
		{
			datedHistory = null;
		}
		else if (newestB == null || newestA != null
			&& (newestA.compareTo(newestB) > 0 || newestA.equals(newestB) && rank(a) <= rank(b)))
		{
			datedHistory = a;
		}
		else
		{
			datedHistory = b;
		}
		return this;
	}

	/** Recent's tie order, the website's: TempleOSRS (or this PC's own log in its place), the Kill Clog sync, RuneProfile. */
	private static int rank(ClogResult log)
	{
		return log.fromRuneProfile && !log.fromTemple ? 2 : log.fromKillclog && !log.fromTemple ? 1 : 0;
	}

	/** The newest dated item's moment as UTC ISO text, comparable across providers' formats, or null when none. */
	private static String newestDate(ClogResult log)
	{
		if (log == null)
		{
			return null;
		}
		String newest = null;
		for (List<ClogItem> items : log.obtainedItems.values())
		{
			for (ClogItem item : items)
			{
				String iso = ClogDates.iso(item.getDate());
				if (iso != null && (newest == null || iso.compareTo(newest) > 0))
				{
					newest = iso;
				}
			}
		}
		return newest;
	}

	/** The log whose dated items fill Recent: {@link #datedHistory}, or this log's own. */
	ClogResult recentItemsSource()
	{
		return datedHistory != null ? datedHistory : this;
	}

	@RequiredArgsConstructor
	@Getter
	@EqualsAndHashCode
	@With
	public static class ClogItem
	{
		private final int id;
		private final int count;
		private final String date;
		// Where the item came from, taken as it unlocked: the game's kill-count message just before the Collection
		// Log's. 0 and null mean unknown. A player's killclog.com sync carries the ones their profile holds (2.8.7),
		// their clients' and any added to it; TempleOSRS's and RuneProfile's logs, a whole-log walk and files written
		// before this was kept never do.
		private final int obtainedAtKc;
		private final String obtainedFrom;

		public ClogItem(int id, int count, String date)
		{
			this(id, count, date, 0, null);
		}

		/** Whether the item kept the kill it arrived on: a count and the boss it was counted for. */
		boolean hasKill()
		{
			return obtainedAtKc > 0 && obtainedFrom != null;
		}

		/** This record, with the other's kill and its source when this one kept none. */
		ClogItem withKillOf(ClogItem other)
		{
			return hasKill() ? this : withObtainedAtKc(other.obtainedAtKc).withObtainedFrom(other.obtainedFrom);
		}

		/**
		 * This record with what it doesn't know taken from an earlier record of the item: a later reading never
		 * loses an earlier one's date, kill count or source.
		 */
		ClogItem filledFrom(ClogItem prior)
		{
			return prior == null ? this : withKillOf(prior).withDate(date != null ? date : prior.date);
		}

		/** Of two records of one item, the one dated earlier, filled from the other: no reading order decides. */
		ClogItem earlier(ClogItem other)
		{
			String mine = ClogDates.iso(date);
			String theirs = ClogDates.iso(other.date);
			return theirs != null && (mine == null || theirs.compareTo(mine) < 0) ? other.filledFrom(this) : filledFrom(other);
		}

	}
}
