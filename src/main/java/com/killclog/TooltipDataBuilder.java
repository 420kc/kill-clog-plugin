package com.killclog;

import java.util.*;
import java.util.function.UnaryOperator;
import javax.annotation.Nullable;
import lombok.*;
import net.runelite.client.game.ItemManager;
import net.runelite.client.hiscore.HiscoreSkill;

/** Builds each card's {@link TooltipData} from a {@link ClogResult}; it touches no widget. */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class TooltipDataBuilder
{
	private final ItemManager itemManager;
	@Nullable
	private ClogIndex clogIndex;

	void setClogIndex(@Nullable ClogIndex clogIndex)
	{
		this.clogIndex = clogIndex;
	}

	/** A page's card data, or null when the log has no items for the page. */
	TooltipData buildTooltipData(String displayName, String category, int rank, ClogResult clogResult)
	{
		return buildTooltipData(displayName, category, rank, -1, null, clogResult);
	}

	/** A boss cell's, which also carries the hiscores' kill count and the local player's PB for the header line. */
	TooltipData buildTooltipData(String displayName, String category, int rank, int kc, String pb, ClogResult clogResult)
	{
		if (clogResult == null) return null;

		List<ClogResult.ClogItem> obtained = clogResult.getObtainedItems().get(category);
		List<Integer> allItems = canonicalItemIds(clogResult.getCategoryItems().get(category));

		if ((obtained == null || obtained.isEmpty()) && (allItems == null || allItems.isEmpty()))
		{
			return null;
		}

		Map<Integer, Integer> obtainedCounts = obtainedCounts(obtained);
		Set<Integer> obtainedIds = new HashSet<>(obtainedCounts.keySet());

		// No catalog for the category means the total is unknown (-1, shown as "X/?"), never obtainedIds.size(): that
		// would call every category complete for a source that reports only obtained items.
		int totalItems = allItems != null ? allItems.size() : -1;
		int obtainedCount = allItems != null
			? ClogHelper.countObtained(allItems, obtainedIds) : obtainedIds.size();

		List<Integer> itemList = allItems != null ? allItems : new ArrayList<>(obtainedIds);
		return itemData(displayName, obtainedCount, totalItems, itemList, obtainedIds, obtainedCounts, clogResult)
			.kills(kills(itemList, clogResult, displayName))
			.rank(rank)
			.kc(kc)
			.pb(pb)
			.build();
	}

	/** What every item card carries: its name, its items with what the player holds of them, and their names. */
	private TooltipData.TooltipDataBuilder itemData(String name, int obtainedCount, int totalItems, List<Integer> items,
		Set<Integer> obtainedIds, Map<Integer, Integer> obtainedCounts, ClogResult clogResult)
	{
		return TooltipData.builder()
			.name(name)
			.obtainedCount(obtainedCount)
			.totalItems(totalItems)
			.allItemIds(items)
			.obtainedIds(obtainedIds)
			.obtainedCounts(obtainedCounts)
			.itemNames(itemNamesFor(items, clogResult));
	}

	/**
	 * The kill each of these items arrived on, for the ones the log kept it for, counted by this card: its boss's count
	 * or its raid's hard mode's, matched by the name every lane reaches (the chat's "Whisperer" is the card's "The
	 * Whisperer"). An item several pages list (a Virtus mask) shows its kill only on the card whose count it was, and a
	 * count the card doesn't show (an awakened boss's) shows on none.
	 */
	private Map<Integer, Integer> kills(List<Integer> items, ClogResult clogResult, String card)
	{
		Set<String> counts = new HashSet<>(List.of(PersonalBests.words(card)));
		for (Raid raid : PanelData.RAIDS)
		{
			if (raid.getHard() != null && raid.getSkill() != null && raid.getSkill().getName().equals(card))
			{
				counts.add(PersonalBests.words(raid.getHard().getName()));
			}
		}
		Map<Integer, Integer> kills = new HashMap<>();
		// The name's words last, and only for this card's items, looked up in a set: a synced log can hold thousands of
		// kills, and a card without the game's page list holds as many items as its page in the log.
		Set<Integer> own = new HashSet<>(items);
		for (ClogResult.ClogItem item : clogResult.allObtained())
		{
			if (item.getObtainedAtKc() > 0 && item.getObtainedFrom() != null
				&& own.contains(canonicalItemId(item.getId()))
				&& counts.contains(PersonalBests.words(item.getObtainedFrom())))
			{
				kills.putIfAbsent(canonicalItemId(item.getId()), item.getObtainedAtKc());
			}
		}
		return kills;
	}

	/**
	 * A boss cell's card on either side, from that player's hiscores and log: the log's, else the catalog preview with
	 * their kills; null when neither holds the boss. A raid's hard mode holds its raid's card, so its cell opens, colors
	 * and counts as the raid.
	 */
	@Nullable
	TooltipData bossCard(HiscoreSkill boss, @Nullable HiscoreResult result, @Nullable ClogResult clog,
		UnaryOperator<String> pb, @Nullable ClogResult catalog)
	{
		HiscoreSkill card = PanelData.card(boss);
		String name = card.getName();
		String hiscoreName = PanelData.hiscoreName(name);
		String category = ClogService.bossToCategory(hiscoreName);
		int rank = result != null ? result.getRank(hiscoreName) : -1;
		int kc = result != null ? result.getKc(hiscoreName) : -1;
		TooltipData data = buildTooltipData(name, category, rank, kc, pb.apply(name), clog);
		if (data != null)
		{
			preloadItemImages(data);
		}
		return bossCellCard(data != null ? data : buildUnsyncedTooltipData(name, category, rank, null, kc, catalog),
			card, result, pb, clog);
	}

	/**
	 * What a boss card wears over its log: Sol Heredit's Glory where its kills lead, a raid's hard mode's KC and PB, the
	 * PB looked up by the hard mode's name, and any count only the game's page shows (PageCounts, a raid's Entry line)
	 * from that player's log.
	 */
	@Nullable
	static TooltipData bossCellCard(@Nullable TooltipData data, HiscoreSkill card, @Nullable HiscoreResult result,
		UnaryOperator<String> pb, @Nullable ClogResult clog)
	{
		return PageCounts.onCard(ClogService.bossToCategory(card.getName()),
			withHardMode(ColosseumGlory.onCard(card.getName(), data, result), card, result, pb), clog);
	}

	/** A raid's card with its hard mode's KC and PB, the PB looked up by the hard mode's name; others as they are. */
	@Nullable
	static TooltipData withHardMode(@Nullable TooltipData data, HiscoreSkill raid, @Nullable HiscoreResult result,
		UnaryOperator<String> pb)
	{
		Raid r = PanelData.raid(raid);
		HiscoreSkill hard = r != null ? r.getHard() : null;
		if (data == null || hard == null)
		{
			return data;
		}
		return data.toBuilder()
			.hardLabel(r.getHardLabel())
			.hardKc(result != null ? result.getKc(hard.getName()) : -1)
			.hardRank(result != null ? result.getRank(hard.getName()) : -1)
			.hardPb(pb.apply(hard.getName()))
			.build();
	}

	/**
	 * A clue tier card on either side: the synced log's, else the catalog preview with the tier's
	 * completions. A null catalog leaves out the preview.
	 */
	@Nullable
	TooltipData buildClueTierCard(HiscoreSkill tier, @Nullable HiscoreResult result, @Nullable ClogResult clog,
		@Nullable ClogResult catalog)
	{
		String category = PanelData.CLUE_CATEGORIES.get(tier);
		if (category == null)
		{
			return null;
		}
		String name = Cells.capitalizeTier(tier);
		int rank = result != null ? result.getActivityRank(tier.getName()) : -1;
		TooltipData data = buildTooltipData(name, category, rank, clog);
		if (data != null)
		{
			return data;
		}
		int score = result != null ? result.getActivityScore(tier.getName()) : -1;
		return buildUnsyncedTooltipData(name, category, rank, Cells.cluesCompletedLabel(tier), score, catalog);
	}

	TooltipData buildUnsyncedTooltipData(String displayName, String category, int rank,
		String kcLabel, int kc, ClogResult catalog)
	{
		if (catalog == null) return null;
		List<Integer> allItems = canonicalItemIds(catalog.getCategoryItems().get(category));
		if (allItems == null || allItems.isEmpty())
		{
			return null;
		}
		return buildUnsyncedTooltipData(displayName, allItems, rank, kcLabel, kc, true, catalog);
	}

	/** A clue rare collection's card data (3rd Age or Gilded), or null when it has no items. */
	TooltipData buildClueRareData(String name, String clogCategory, ClogResult clogResult)
	{
		if (clogResult == null) return null;
		List<Integer> allItems = canonicalItemIds(
			clogResult.getCategoryItems().get(clogCategory));
		if (allItems == null || allItems.isEmpty())
		{
			allItems = canonicalItemIds(staticClueRareItems(clogCategory));
		}
		// What the player holds of each, anywhere in the log, as every page reads.
		return allItems.isEmpty() ? null : buildPageData(name, allItems, clogResult);
	}

	/** Each obtained item's highest count, keyed by canonical id. */
	private Map<Integer, Integer> obtainedCounts(@Nullable List<ClogResult.ClogItem> obtained)
	{
		Map<Integer, Integer> counts = new LinkedHashMap<>();
		if (obtained != null)
		{
			for (ClogResult.ClogItem item : obtained)
			{
				counts.merge(canonicalItemId(item.getId()), item.getCount(), Integer::max);
			}
		}
		return counts;
	}

	private static List<Integer> staticClueRareItems(String clogCategory)
	{
		if (PanelData.CLOG_THIRD_AGE.equals(clogCategory))
		{
			return TooltipData.itemList(PanelData.THIRD_AGE_ITEMS);
		}
		if (PanelData.CLOG_GILDED.equals(clogCategory))
		{
			return TooltipData.itemList(PanelData.GILDED_ITEMS);
		}
		return new ArrayList<>();
	}

	/**
	 * A Clue Summary rare row's data, for either player: from their log when there is one (rows 0 and 1 are its 3rd
	 * age and gilded pages, rows 2 to 4 the tiers' rare items, held from anywhere in it), else the catalog's dimmed
	 * preview of the row.
	 */
	@Nullable
	TooltipData rareRow(int row, @Nullable ClogResult clog, @Nullable ClogResult catalog)
	{
		RareRow rare = PanelData.RARE_ROWS.get(row);
		String name = rare.getName();
		TooltipData data = clog == null ? null : row < 2
			? buildClueRareData(name, rare.getKey(), clog)
			: buildPageData(name, TooltipData.itemList(rare.getItems()), clog);
		if (data == null)
		{
			data = buildUnsyncedTooltipData(name, rare.getKey(), -1, null, -1, catalog);
		}
		return data != null ? data : buildUnsyncedItemData(name, TooltipData.itemList(rare.getItems()), catalog);
	}

	/**
	 * A set of items, such as a Collection Log page from the game, with what the player holds of each
	 * anywhere in the log: an item counts once however many pages list it, the way the game counts it.
	 */
	TooltipData buildPageData(String name, List<Integer> itemIds, ClogResult clogResult)
	{
		if (clogResult == null) return null;
		Map<Integer, Integer> held = obtainedCounts(clogResult.allObtained());

		List<Integer> allItemsList = canonicalItemIds(itemIds);
		Set<Integer> obtainedIds = new HashSet<>();
		Map<Integer, Integer> obtainedCounts = new LinkedHashMap<>();
		for (int itemId : allItemsList)
		{
			Integer count = held.get(itemId);
			if (count != null)
			{
				obtainedIds.add(itemId);
				obtainedCounts.put(itemId, count);
			}
		}

		return itemData(name, obtainedIds.size(), allItemsList.size(), allItemsList, obtainedIds, obtainedCounts,
			clogResult).rankTracked(false).build();
	}

	TooltipData buildUnsyncedItemData(String name, List<Integer> itemIds, ClogResult catalog)
	{
		if (catalog == null || itemIds == null || itemIds.isEmpty())
		{
			return null;
		}
		return buildUnsyncedTooltipData(name, itemIds, -1, null, -1, false, catalog);
	}

	private TooltipData buildUnsyncedTooltipData(String displayName, List<Integer> itemIds,
		int rank, String kcLabel, int kc, boolean rankTracked, ClogResult catalog)
	{
		List<Integer> canonicalItems = canonicalItemIds(itemIds);
		// The catalog's items with no player holding any: the count unknown, nothing obtained.
		return itemData(displayName, -1, canonicalItems.size(), canonicalItems, new HashSet<>(), new LinkedHashMap<>(),
			catalog).rank(rank).rankTracked(rankTracked).kcLabel(kcLabel).kc(kc).build();
	}

	private Map<Integer, String> itemNamesFor(List<Integer> itemIds, ClogResult clogResult)
	{
		Map<Integer, String> names = new LinkedHashMap<>();
		ClogIndex.putItemNames(names, itemIds, clogResult, clogIndex);
		return names;
	}

	private List<Integer> canonicalItemIds(@Nullable List<Integer> itemIds)
	{
		if (itemIds == null)
		{
			return null;
		}
		Set<Integer> distinct = new java.util.LinkedHashSet<>();
		for (int itemId : itemIds)
		{
			distinct.add(canonicalItemId(itemId));
		}
		return new ArrayList<>(distinct);
	}

	private int canonicalItemId(int itemId)
	{
		return clogIndex != null
			? clogIndex.canonicalItemId(itemId) : ClogIndex.fallbackCanonicalItemId(itemId);
	}

	/** Trigger async loads for all tooltip items. */
	void preloadItemImages(TooltipData data)
	{
		for (int itemId : data.allItemIds)
		{
			int count = data.obtainedIds.contains(itemId)
				? data.obtainedCounts.getOrDefault(itemId, 1) : 1;
			itemManager.getImage(itemId, count, false);
		}
	}
}
