package com.killclog;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.runelite.api.Client;
import net.runelite.api.EnumComposition;
import net.runelite.api.StructComposition;
import net.runelite.api.gameval.VarbitID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mockito.AdditionalAnswers;
import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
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
		assertEquals("an Ultimate Ironman", 0, CaTasks.groupSize(client(2, 4)));
		assertEquals("a Hardcore Ironman", 0, CaTasks.groupSize(client(3, 4)));
		assertEquals("no kind the game has", 0, CaTasks.groupSize(client(7, 4)));
	}

	@Test
	public void eachTaskReadsTheLargestGroupItSpares()
	{
		Client client = mock(Client.class);
		EnumComposition none = mock(EnumComposition.class);
		when(none.getKeys()).thenReturn(new int[0]);
		when(client.getEnum(anyInt())).thenReturn(none);
		EnumComposition master = mock(EnumComposition.class);
		when(master.getKeys()).thenReturn(new int[]{0});
		when(master.getIntValue(0)).thenReturn(100);
		when(client.getEnum(3985)).thenReturn(master);
		StructComposition struct = mock(StructComposition.class);
		when(struct.getIntValue(1306)).thenReturn(7);
		when(struct.getIntValue(1312)).thenReturn(55);
		when(struct.getIntValue(1425)).thenReturn(4);
		when(client.getStructComposition(100)).thenReturn(struct);
		CaTasks tasks = new CaTasks();
		assertTrue(tasks.ensureParsed(client));
		CaTasks.Task read = tasks.monsters().get(0).tasks.get(0);
		assertEquals(CombatAchievementTier.MASTER, read.tier);
		assertTrue(CaTasks.exempt(read, 4));
		assertFalse(CaTasks.exempt(read, 5));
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
		assertTrue(catalog.capture(client, new CaTasks()));
		assertNull("before the lists are read the lowered thresholds say nothing of the whole game", catalog.totals(0));
		assertEquals("but are the group's own", counts(1, 1, 1, 1, 1, 2), catalog.totals(4));

		assertTrue(catalog.capture(client, tasks));
		assertEquals("the whole game's, for everyone looked up", counts(1, 1, 1, 1, 2, 2), catalog.totals(0));
		assertEquals("a group of four is spared the Master task", counts(1, 1, 1, 1, 1, 2), catalog.totals(4));
		assertEquals("a group of three, the Grandmaster one too", counts(1, 1, 1, 1, 1, 1), catalog.totals(3));
		assertEquals("no group, the whole", catalog.totals(0), catalog.totals(0));
		assertEquals("no group the game has, the whole", catalog.totals(0), catalog.totals(7));

		// A later reading before the lists are read again keeps what they gave, its own group's counts on top.
		assertTrue(catalog.capture(client, new CaTasks()));
		assertEquals(counts(1, 1, 1, 1, 2, 2), catalog.totals(0));
		assertEquals(counts(1, 1, 1, 1, 1, 1), catalog.totals(3));
	}

	@Test
	public void aSourcesCountsSayItsGroupFromTwoToFive()
	{
		CaCatalog catalog = new CaCatalog();
		TestViews.set(catalog, "totals", Map.of(0, counts(9, 9, 9, 9, 9, 9), 2, counts(2, 9, 9, 9, 9, 9),
			3, counts(9, 3, 9, 9, 9, 9), 4, counts(9, 9, 4, 9, 9, 9), 5, counts(9, 9, 9, 5, 9, 9)));
		for (int size = 2; size <= 5; size++)
		{
			assertEquals(size, catalog.groupOf(catalog.totals(size)));
		}
		assertEquals("the whole game's are no group's", 0, catalog.groupOf(catalog.totals(0)));
		assertEquals("nor anything before the catalog is read", 0, new CaCatalog().groupOf(counts(2, 9, 9, 9, 9, 9)));
	}

	@Test
	public void aResultKeepsItsRowsCountsWithItsTasksAndTakesTheGroupItIsRebasedOn()
	{
		Map<CombatAchievementTier, Integer> four = counts(1, 1, 1, 1, 1, 2);
		// Read before the catalog: its rows' counts outlast the task list, so they can say its group once it's read.
		CombatAchievementResult early = CombatAchievementResult.fromRows(rows(four), new CaCatalog())
			.withTasks(new int[CaTasks.DONE_VARPS.length], 0);
		assertEquals(four, early.getSourceTotals());
		assertEquals(4, catalog().groupOf(early.getSourceTotals()));
		// The same counts for another group: the group is taken.
		CombatAchievementResult mate = CombatAchievementResult.fromRows(rows(four), catalog());
		assertEquals(4, mate.getGroupSize());
		assertEquals(0, mate.rebasedOn(four, 0).getGroupSize());
	}

	@Test
	public void aGroupmateIsRatedAgainstTheirGroupsCountsAsTheirRowsSay()
	{
		CaCatalog catalog = catalog();
		// A group of four with every task it counts done reads Grandmaster, as their own game reads it.
		CombatAchievementResult mate = CombatAchievementResult.fromRows(rows(counts(1, 1, 1, 1, 1, 2)), catalog);
		assertEquals(4, mate.getGroupSize());
		assertEquals(CombatAchievementTier.GRANDMASTER, mate.getTier());
		assertEquals(1, TestViews.total(mate, CombatAchievementTier.MASTER));
		// The whole game's counts are no group's, and nor are counts no group has.
		CombatAchievementResult main = CombatAchievementResult.fromRows(rows(counts(1, 1, 1, 1, 2, 2)), catalog);
		assertEquals(0, main.getGroupSize());
		assertEquals(2, TestViews.total(main, CombatAchievementTier.MASTER));
		assertEquals(0, CombatAchievementResult.fromRows(rows(counts(1, 1, 1, 1, 9, 2)), catalog).getGroupSize());
		assertEquals(0, CombatAchievementResult.fromRows(rows(counts(1, 1, 1, 1, 1, 2)), null).getGroupSize());

		// Their sync and RuneProfile's say so, and the tasks their group is spared are known.
		CaTasks.Task fourScale = task(9, CombatAchievementTier.MASTER, 4);
		KillclogService sync = new KillclogService(null, new Gson(), null);
		TestViews.set(sync, "caCatalog", catalog);
		JsonObject view = new JsonObject();
		view.add("combat_achievements", rows(counts(1, 1, 1, 1, 1, 2)));
		JsonArray varps = new JsonArray();
		for (int i = 0; i < CaTasks.DONE_VARPS.length; i++)
		{
			varps.add(0);
		}
		view.add("combat_achievement_tasks", varps);
		view.add("clog", new Gson().fromJson("{\"total_obtained\":1,\"items_by_category\":{\"zulrah\":"
			+ "[{\"item_id\":12921,\"quantity\":1}]}}", JsonObject.class));
		CombatAchievementResult synced = sync.parseProofView("Mate", view.toString(), "Mate").getSyncedCa();
		assertEquals(CombatAchievementTier.GRANDMASTER, synced.getTier());
		assertTrue(synced.spared(fourScale));
		RuneProfileService runeProfile = new RuneProfileService(null, new Gson(), null);
		TestViews.set(runeProfile, "caCatalog", catalog);
		JsonObject answer = new JsonObject();
		answer.add("data", rows(counts(1, 1, 1, 1, 1, 2)));
		CombatAchievementResult fetched = runeProfile.parseCombatAchievements(answer.toString());
		assertEquals(CombatAchievementTier.GRANDMASTER, fetched.getTier());
		assertTrue(fetched.withTasks(new int[CaTasks.DONE_VARPS.length], fetched.getGroupSize()).spared(fourScale));
	}

	@Test
	public void yourGroupIsReadFromTheGameWithYourTasks() throws Exception
	{
		LocalCaCache cache = new LocalCaCache(new Gson(), new InlineScheduledExecutorService());
		TestViews.set(cache, "caCatalog", catalog());
		cache.open(TestFolders.folder(temporaryFolder.newFolder()));
		Session session = new Session(1, "Tester", HASH);
		cache.serve(session);
		// The tasks done are the game's answers, a task past the varps RuneLite names among them.
		Client client = CaTasksTest.scripted(Set.of(700), Arrays.asList(3, 700));
		when(client.getVarbitValue(VarbitID.IRONMAN)).thenReturn(GROUP_IRONMAN);
		when(client.getVarbitValue(VarbitID.GIM_GROUPSIZE)).thenReturn(4);
		new LocalCaReader().capture(client, session, cache, CaTasksTest.tasks(3, 700));
		CombatAchievementResult own = cache.getCached("Tester");
		assertEquals(4, own.getGroupSize());
		assertEquals(1, TestViews.total(own, CombatAchievementTier.MASTER));
		assertTrue(own.done(CaTasksTest.task(700)));
		assertFalse(own.done(CaTasksTest.task(3)));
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

		// A reading with no group counts the whole game's.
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
		assertArrayEquals("the task left undone is one the group is spared", new int[]{1, 1}, CaCards.counts(monsters, four));
		assertArrayEquals(new int[]{2, 3}, CaCards.counts(monsters, solo));

		CaTooltip card = new CaTooltip(true);
		card.setTasks(monsters, four);
		assertEquals("the task done though spared counts no more than the game's list does", "1/1", completed(card));
		card.setTasks(monsters, solo);
		assertEquals("2/3", completed(card));
		card.showMonster(nightmare);
		assertEquals("the boss's own card counts the same way", "2/3", completed(card));
		card.setTasks(monsters, four);
		card.showMonster(nightmare);
		assertEquals("1/1", completed(card));
	}

	@Test
	public void aSparedTaskSaysWhyAndABossTileCountsWithoutIt()
	{
		CaTasks.Monster nightmare = new CaTasks.Monster("The Nightmare", true, Arrays.asList(
			task(0, CombatAchievementTier.MASTER, 0), task(1, CombatAchievementTier.MASTER, 4),
			task(2, CombatAchievementTier.GRANDMASTER, 4)));
		CombatAchievementResult four = CombatAchievementResult.of(counts(1, 1, 1, 1, 1, 1), null)
			.withTasks(new int[CaTasks.DONE_VARPS.length], 4);
		CaTooltip card = new CaTooltip(true);
		card.setTasks(Collections.singletonList(nightmare), four);
		List<String> tiles = drawn(card);
		assertTrue("the tile counts the one task a group of four needs: " + tiles, tiles.contains("0/1"));
		assertFalse(tiles.contains("0/3"));
		card.showMonster(nightmare);
		List<String> rows = drawn(card);
		assertTrue(rows.toString(), rows.contains("(+5) Not needed in a group of 4"));
		assertTrue("a task it needs keeps its type", rows.contains("(+5) Speed"));
	}

	/** Every string the card draws. */
	private static List<String> drawn(CaTooltip card)
	{
		Dimension size = card.getPreferredSize();
		card.setSize(size);
		BufferedImage image = new BufferedImage(size.width, size.height, BufferedImage.TYPE_INT_ARGB);
		Graphics2D real = image.createGraphics();
		List<String> text = new ArrayList<>();
		Graphics2D g = mock(Graphics2D.class, AdditionalAnswers.delegatesTo(real));
		doAnswer(call ->
		{
			text.add(call.getArgument(0));
			return null;
		}).when(g).drawString(anyString(), anyInt(), anyInt());
		// Its parts paint on copies of the graphics: they record too, and leave the one image to the end.
		doReturn(g).when(g).create();
		doNothing().when(g).dispose();
		card.paint(g);
		real.dispose();
		return text;
	}

	@Test
	public void aTaskYoureSparedAndHaventDoneIsGreyedAndOneDoneIsNot()
	{
		CaTasks.Task spared = task(1, CombatAchievementTier.MASTER, 4);
		int[] none = new int[CaTasks.DONE_VARPS.length];
		int[] done = none.clone();
		done[0] = 1 << 1;
		// The row's + and type line are drawn in the label colour, at full strength only where the row isn't greyed.
		int solo = labelPixels(spared, none, 0);
		assertTrue("greyed: none of its row at full strength", labelPixels(spared, none, 4) < solo - 20);
		assertEquals("done though spared: drawn as any task done", labelPixels(spared, done, 0),
			labelPixels(spared, done, 4));
	}

	private static int labelPixels(CaTasks.Task task, int[] varps, int groupSize)
	{
		CaTasks.Monster monster = new CaTasks.Monster("The Nightmare", true, Collections.singletonList(task));
		CaTooltip card = new CaTooltip(true);
		card.setTasks(Collections.singletonList(monster),
			CombatAchievementResult.of(counts(1, 1, 1, 1, 1, 1), null).withTasks(varps, groupSize));
		card.showMonster(monster);
		Dimension size = card.getPreferredSize();
		card.setSize(size);
		BufferedImage image = new BufferedImage(size.width, size.height, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = image.createGraphics();
		card.paint(g);
		g.dispose();
		int label = NativeTooltip.labelColor.getRGB();
		int found = 0;
		// Below the card's title and completion, where only the task's row is.
		for (int y = size.height / 2; y < size.height; y++)
		{
			for (int x = 0; x < size.width; x++)
			{
				found += image.getRGB(x, y) == label ? 1 : 0;
			}
		}
		return found;
	}

	/** The whole game's counts and a group of four's and three's, as {@link #tasks()} gives them. */
	private static CaCatalog catalog()
	{
		CaCatalog catalog = new CaCatalog();
		TestViews.set(catalog, "totals", Map.of(0, counts(1, 1, 1, 1, 2, 2), 4, counts(1, 1, 1, 1, 1, 2),
			3, counts(1, 1, 1, 1, 1, 1)));
		return catalog;
	}

	/** Every tier's tasks done out of these counts, as a sync or RuneProfile sends them. */
	private static JsonArray rows(Map<CombatAchievementTier, Integer> totals)
	{
		JsonArray rows = new JsonArray();
		totals.forEach((tier, n) ->
		{
			JsonObject row = new JsonObject();
			row.addProperty("name", tier.name().toLowerCase());
			row.addProperty("completed", n);
			row.addProperty("total", n);
			rows.add(row);
		});
		return rows;
	}

	private static String completed(CaTooltip card)
	{
		return TestViews.field(TestViews.field(card, "subtitle"), "value");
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
