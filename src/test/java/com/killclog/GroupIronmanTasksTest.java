package com.killclog;

import com.google.gson.Gson;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import net.runelite.api.Client;
import net.runelite.api.gameval.VarbitID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A Group Ironman group is spared the tasks it is too small for, as the game's own scripts decide (5243, 5262, 4766). */
public class GroupIronmanTasksTest
{
	private static final long HASH = 77L;
	// The game's Ironman varbit for a Group Ironman, and for a plain Ironman.
	private static final int GROUP_IRONMAN = 4;
	private static final int IRONMAN = 1;

	@Rule
	public TemporaryFolder temporaryFolder = new TemporaryFolder();

	private static CaTasks.Task task(int index, CombatAchievementTier tier, int exemptUpTo)
	{
		return new CaTasks.Task(index, tier, "Speed", "Task " + index, "Do it.", exemptUpTo);
	}

	@Test
	public void aGroupIsSparedATaskUpToItsLimitAndOnlyAGroupOfTwoToFive()
	{
		CaTasks.Task fiveScale = task(0, CombatAchievementTier.MASTER, 4);
		assertFalse("not in a group", CaTasks.exempt(fiveScale, 0));
		assertFalse("a group of one is no group", CaTasks.exempt(fiveScale, 1));
		assertTrue(CaTasks.exempt(fiveScale, 2));
		assertTrue("up to its limit", CaTasks.exempt(fiveScale, 4));
		assertFalse("past it", CaTasks.exempt(fiveScale, 5));
		CaTasks.Task any = task(1, CombatAchievementTier.MASTER, 6);
		assertTrue(CaTasks.exempt(any, 5));
		assertFalse("the game knows no group of six", CaTasks.exempt(any, 6));
		for (int none : new int[]{0, -1})
		{
			assertFalse("a task with no limit spares nobody", CaTasks.exempt(task(2, CombatAchievementTier.EASY, none), 2));
		}
	}

	@Test
	public void onlyAGroupIronmanHasAGroupThoughAnOldSizeLingers()
	{
		assertEquals(4, CaTasks.groupSize(client(GROUP_IRONMAN, 4)));
		assertEquals("Hardcore Group", 3, CaTasks.groupSize(client(5, 3)));
		assertEquals("Unranked Group", 2, CaTasks.groupSize(client(6, 2)));
		assertEquals("an Ironman who left a group", 0, CaTasks.groupSize(client(IRONMAN, 4)));
		assertEquals(0, CaTasks.groupSize(client(0, 4)));
	}

	@Test
	public void aGroupIronmansCatalogIsTheWholeGamesCountedFromTheListsAndTheirOwnLessWhatTheyreSpared()
	{
		CaTasks tasks = tasks();
		// The thresholds a group of four is sent: its Master task left out.
		Client client = client(GROUP_IRONMAN, 4);
		int threshold = 0;
		for (CombatAchievementTier tier : CombatAchievementTier.values())
		{
			threshold += (tier == CombatAchievementTier.MASTER ? 1 : tier == CombatAchievementTier.GRANDMASTER ? 2 : 1)
				* tier.pointsPerTask;
			when(client.getVarbitValue(tier.thresholdVarbit)).thenReturn(threshold);
		}
		CaCatalog catalog = new CaCatalog();
		assertFalse("before the lists are read the lowered thresholds say nothing", catalog.capture(client, new CaTasks()));
		assertNull(catalog.totals());

		assertTrue(catalog.capture(client, tasks));
		assertEquals("the whole game's, for everyone looked up", counts(1, 1, 1, 1, 2, 2), catalog.totals());
		assertEquals("a group of four is spared the Master task", counts(1, 1, 1, 1, 1, 2), catalog.totals(4));
		assertEquals("a group of three, the Grandmaster one too", counts(1, 1, 1, 1, 1, 1), catalog.totals(3));
		assertEquals("no group, the whole", catalog.totals(), catalog.totals(0));
	}

	@Test
	public void yourOwnCountsTakeYourGroupsAndKeepItAcrossARestart() throws Exception
	{
		CaCatalog catalog = new CaCatalog();
		TestViews.set(catalog, "totals", Map.of(0, counts(1, 1, 1, 1, 2, 2), 4, counts(1, 1, 1, 1, 1, 2)));
		File directory = temporaryFolder.newFolder();
		LocalCaCache cache = new LocalCaCache(new Gson(), new InlineScheduledExecutorService());
		TestViews.set(cache, "caCatalog", catalog);
		cache.open(TestFolders.folder(directory));
		cache.serve(new Session(1, "Tester", HASH));
		cache.cacheResult("Tester", HASH, Map.of(CombatAchievementTier.MASTER, 1), new int[CaTasks.DONE_VARPS.length], 4);

		LocalCaCache restarted = new LocalCaCache(new Gson(), new InlineScheduledExecutorService());
		TestViews.set(restarted, "caCatalog", catalog);
		restarted.open(TestFolders.folder(directory));
		restarted.serve(new Session(1, "Tester", HASH));
		for (LocalCaCache read : Arrays.asList(cache, restarted))
		{
			CombatAchievementResult own = read.getCached("Tester");
			assertEquals("Master's one task left counts", 1, TestViews.total(own, CombatAchievementTier.MASTER));
			assertTrue(own.spared(task(9, CombatAchievementTier.MASTER, 4)));
			assertFalse(own.spared(task(9, CombatAchievementTier.MASTER, 3)));
		}

		// A file from before the group was kept reads as no group.
		cache.cacheResult("Tester", HASH, Map.of(CombatAchievementTier.MASTER, 1), new int[CaTasks.DONE_VARPS.length], 0);
		assertEquals(2, TestViews.total(cache.getCached("Tester"), CombatAchievementTier.MASTER));
	}

	@Test
	public void aCardCountsAndFinishesWithoutTheTasksYoureSpared()
	{
		CaTasks.Monster nightmare = new CaTasks.Monster("The Nightmare", true, Arrays.asList(
			task(0, CombatAchievementTier.MASTER, 0), task(1, CombatAchievementTier.MASTER, 4),
			task(2, CombatAchievementTier.GRANDMASTER, 4)));
		int[] varps = new int[CaTasks.DONE_VARPS.length];
		varps[0] = 1 | 1 << 2;
		CombatAchievementResult four = CombatAchievementResult.of(counts(1, 1, 1, 1, 1, 1), null).withTasks(varps, 4);
		CombatAchievementResult solo = CombatAchievementResult.of(counts(1, 1, 1, 1, 1, 1), null).withTasks(varps, 0);
		List<CaTasks.Monster> monsters = Collections.singletonList(nightmare);
		assertTrue("the task left undone is one the group is spared", CaCards.allDone(monsters, four));
		assertFalse(CaCards.allDone(monsters, solo));

		CaTooltip card = new CaTooltip();
		card.setTasks(monsters, four);
		assertEquals("the task done though spared counts no more than the game's list does", "1/1", completed(card));
		card.setTasks(monsters, solo);
		assertEquals("2/3", completed(card));
	}

	private static String completed(CaTooltip card)
	{
		return card.counts()[0] + "/" + card.counts()[1];
	}

	/** One task in each tier, a second Master one a group of up to four is spared and a Grandmaster one up to three. */
	private static CaTasks tasks()
	{
		List<CaTasks.Task> all = new ArrayList<>();
		for (CombatAchievementTier tier : CombatAchievementTier.values())
		{
			all.add(task(all.size(), tier, 0));
		}
		all.add(task(all.size(), CombatAchievementTier.MASTER, 4));
		all.add(task(all.size(), CombatAchievementTier.GRANDMASTER, 3));
		CaTasks tasks = new CaTasks();
		TestViews.set(tasks, "monsters", Collections.singletonList(new CaTasks.Monster("Everyone", false, all)));
		return tasks;
	}

	private static Map<CombatAchievementTier, Integer> counts(int... perTier)
	{
		Map<CombatAchievementTier, Integer> counts = new EnumMap<>(CombatAchievementTier.class);
		for (CombatAchievementTier tier : CombatAchievementTier.values())
		{
			counts.put(tier, perTier[tier.ordinal()]);
		}
		return counts;
	}

	private static Client client(int accountType, int groupSize)
	{
		Client client = mock(Client.class);
		when(client.getVarbitValue(VarbitID.IRONMAN)).thenReturn(accountType);
		when(client.getVarbitValue(VarbitID.GIM_GROUPSIZE)).thenReturn(groupSize);
		return client;
	}
}
