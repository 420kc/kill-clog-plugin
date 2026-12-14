package com.killclog;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

public class TooltipDataBuilderTest
{
	private final TooltipDataBuilder builder = new TooltipDataBuilder(null, new ClogIndex());

	private static ClogResult clogWith(Map<String, List<Integer>> categories,
		Map<String, List<ClogResult.ClogItem>> obtained)
	{
		return new ClogResult("Tester", obtained, categories, new HashMap<>(), null, null);
	}

	private static ClogResult vorkathClog()
	{
		Map<String, List<Integer>> categories = new HashMap<>();
		categories.put("vorkath", Arrays.asList(22106, 21907, 22006));
		Map<String, List<ClogResult.ClogItem>> obtained = new HashMap<>();
		obtained.put("vorkath", Arrays.asList(
			new ClogResult.ClogItem(22106, 2, null),
			new ClogResult.ClogItem(21907, 1, null)));
		return clogWith(categories, obtained);
	}

	@Test
	public void testBuildTooltipDataCountsAgainstCatalog()
	{
		TooltipData data = builder.buildTooltipData("Vorkath", "vorkath", 42, vorkathClog());

		assertNotNull(data);
		assertEquals("Vorkath", data.name);
		assertEquals(42, data.rank);
		assertEquals(2, data.obtainedCount);
		assertEquals(3, data.totalItems);
		assertTrue(data.rankTracked);
		assertEquals(Integer.valueOf(2), data.obtainedCounts.get(22106));
	}

	@Test
	public void aPageCountsWhatThePlayerHoldsFromAnywhereInTheLogOnce()
	{
		Map<String, List<ClogResult.ClogItem>> obtained = new HashMap<>();
		obtained.put("callisto", Arrays.asList(new ClogResult.ClogItem(100, 2, null), new ClogResult.ClogItem(101, 1, null)));
		obtained.put("venenatis", Arrays.asList(new ClogResult.ClogItem(100, 5, null)));
		ClogResult clog = clogWith(new HashMap<>(), obtained);

		// The page lists item 100 twice: one slot, held under another page, at its highest count.
		TooltipData data = builder.buildPageData("Shared", Arrays.asList(100, 102, 100), clog);
		assertEquals("Shared", data.name);
		assertEquals(2, data.totalItems);
		assertEquals(Arrays.asList(100, 102), data.allItemIds);
		assertEquals(1, data.obtainedCount);
		assertEquals(Integer.valueOf(5), data.obtainedCounts.get(100));
		assertFalse(data.rankTracked);
		assertNull(builder.buildPageData("Shared", Arrays.asList(100), null));
	}

	@Test
	public void aBossCardCarriesTheKillEachItemArrivedOnWhereTheLogKeptItForThatBoss()
	{
		int mask = 26241;
		Map<String, List<Integer>> categories = new HashMap<>();
		categories.put("vorkath", Arrays.asList(22106, 21907, 22006));
		categories.put("the_whisperer", Arrays.asList(mask, 28246));
		categories.put("vardorvis", Arrays.asList(mask, 28248));
		Map<String, List<ClogResult.ClogItem>> obtained = new HashMap<>();
		obtained.put("vorkath", Arrays.asList(
			new ClogResult.ClogItem(22106, 2, "2026-11-30", 716, "Vorkath"),
			new ClogResult.ClogItem(21907, 1, null),
			// A kill another count credited (an awakened fight's) is no kill this card counts.
			new ClogResult.ClogItem(22006, 1, null, 7, "Vorkath (awakened)")));
		// An item several bosses list arrives under each of their pages with the one kill that dropped it.
		ClogResult.ClogItem fromVardorvis = new ClogResult.ClogItem(mask, 1, null, 812, "Vardorvis");
		obtained.put("the_whisperer", Collections.singletonList(fromVardorvis));
		obtained.put("vardorvis", Collections.singletonList(fromVardorvis));
		ClogResult clog = clogWith(categories, obtained);

		TooltipData vorkath = builder.buildTooltipData("Vorkath", "vorkath", 1, clog);
		assertEquals(Map.of(22106, 716), vorkath.kills);
		assertEquals(Map.of(mask, 812), builder.buildTooltipData("Vardorvis", "vardorvis", 1, clog).kills);
		assertTrue("the Whisperer's card never shows Vardorvis's kill beside its own KC",
			builder.buildTooltipData("The Whisperer", "the_whisperer", 1, clog).kills.isEmpty());
		assertTrue("a page card isn't a boss's", builder.buildPageData("Page", Arrays.asList(22106), clog).kills.isEmpty());
	}

	@Test
	public void aKillFindsItsCardByTheNameTheChatGivesItsCount()
	{
		// card name, its page, the count's name in the kill count message (RuneLite's ChatCommandsPluginTest lines)
		String[][] cases = {
			{"The Whisperer", "the_whisperer", "Whisperer"},
			{"The Gauntlet", "the_gauntlet", "Gauntlet"},
			{"The Corrupted Gauntlet", "the_gauntlet", "Corrupted Gauntlet"},
			{"Chambers of Xeric", "chambers_of_xeric", "Chambers of Xeric Challenge Mode"},
			{"Theatre of Blood", "theatre_of_blood", "Theatre of Blood: Hard Mode"},
			{"Barrows Chests", "barrows_chests", "Barrows chest"},
			{"Lunar Chests", "moons_of_peril", "Lunar Chest"},
			{"Calvar'ion", "vetion_and_calvarion", "Calvar'ion"},
			{"TzTok-Jad", "the_fight_caves", "TzTok-Jad"},
		};
		for (String[] c : cases)
		{
			Map<String, List<Integer>> categories = new HashMap<>();
			categories.put(c[1], Arrays.asList(1, 2));
			Map<String, List<ClogResult.ClogItem>> obtained = new HashMap<>();
			obtained.put(c[1], Collections.singletonList(new ClogResult.ClogItem(1, 1, null, 77, c[2])));
			assertEquals(c[2] + " on " + c[0], Map.of(1, 77),
				builder.buildTooltipData(c[0], c[1], 1, clogWith(categories, obtained)).kills);
		}
		// An Entry Mode count isn't the raid card's KC or its hard mode's, so its kill shows on no card.
		Map<String, List<Integer>> categories = new HashMap<>();
		categories.put("tombs_of_amascut", Arrays.asList(1, 2));
		Map<String, List<ClogResult.ClogItem>> obtained = new HashMap<>();
		obtained.put("tombs_of_amascut", Collections.singletonList(
			new ClogResult.ClogItem(1, 1, null, 9, "Tombs of Amascut: Entry Mode")));
		assertTrue(builder.buildTooltipData("Tombs of Amascut", "tombs_of_amascut", 1, clogWith(categories, obtained))
			.kills.isEmpty());
	}

	@Test
	public void testBuildTooltipDataMissingCategoryIsNull()
	{
		assertNull(builder.buildTooltipData("Zulrah", "zulrah", 1, vorkathClog()));
		assertNull(builder.buildTooltipData("Vorkath", "vorkath", 1, null));
	}

	@Test
	public void testBuildClueRareDataFallsBackToStaticCatalog()
	{
		// No third_age category in the result: the fixed catalog supplies the
		// grid and obtained items are gathered from every category globally.
		Map<String, List<Integer>> categories = new HashMap<>();
		Map<String, List<ClogResult.ClogItem>> obtained = new HashMap<>();
		int thirdAgeItem = PanelData.THIRD_AGE_ITEMS[0];
		obtained.put("hard_treasure_trails", Collections.singletonList(
			new ClogResult.ClogItem(thirdAgeItem, 1, null)));

		TooltipData data = builder.buildClueRareData("3rd Age",
			PanelData.CLOG_THIRD_AGE, clogWith(categories, obtained));

		assertNotNull(data);
		assertEquals(PanelData.THIRD_AGE_ITEMS.length, data.totalItems);
		assertEquals(1, data.obtainedCount);
		assertTrue(data.obtainedIds.contains(thirdAgeItem));
		assertFalse(data.rankTracked);
	}

	@Test
	public void testBuildCustomRareDataScansAllCategoriesAndKeepsMaxCount()
	{
		Map<String, List<Integer>> categories = new HashMap<>();
		Map<String, List<ClogResult.ClogItem>> obtained = new HashMap<>();
		obtained.put("vorkath", Collections.singletonList(new ClogResult.ClogItem(995, 3, null)));
		obtained.put("zulrah", Collections.singletonList(new ClogResult.ClogItem(995, 7, null)));

		TooltipData data = builder.buildPageData("Hard Rare",
			Arrays.asList(995, 4151), clogWith(categories, obtained));

		assertNotNull(data);
		assertEquals(1, data.obtainedCount);
		assertEquals(2, data.totalItems);
		assertEquals(Integer.valueOf(7), data.obtainedCounts.get(995));
		assertFalse(data.obtainedIds.contains(4151));
	}

	@Test
	public void testBuildUnsyncedTooltipDataRidesTheCatalog()
	{
		Map<String, List<Integer>> categories = new HashMap<>();
		categories.put("vorkath", Arrays.asList(22106, 21907));
		ClogResult catalog = clogWith(categories, new HashMap<>());

		TooltipData data = builder.buildUnsyncedTooltipData(
			"Vorkath", "vorkath", 42, null, 1483, catalog);

		assertNotNull(data);
		assertEquals(-1, data.obtainedCount);
		assertEquals(2, data.totalItems);
		assertTrue(data.obtainedIds.isEmpty());
		assertTrue(data.rankTracked);
		assertNull("its kills read KC, as a synced card's", data.kcLabel);
		assertEquals(1483, data.kc);
		assertNull(builder.buildUnsyncedTooltipData("Zulrah", "zulrah", 1, null, 1, catalog));
		assertNull(builder.buildUnsyncedTooltipData("Vorkath", "vorkath", 1, null, 1, null));
	}

	@Test
	public void testBuildUnsyncedItemDataIsUntrackedAndDimmed()
	{
		ClogResult catalog = clogWith(new HashMap<>(), new HashMap<>());

		TooltipData data = builder.buildUnsyncedItemData("3rd Age",
			TooltipData.itemList(PanelData.THIRD_AGE_ITEMS), catalog);

		assertNotNull(data);
		assertEquals(-1, data.obtainedCount);
		assertEquals(PanelData.THIRD_AGE_ITEMS.length, data.totalItems);
		assertFalse(data.rankTracked);
		assertEquals(-1, data.kc);
	}
}
