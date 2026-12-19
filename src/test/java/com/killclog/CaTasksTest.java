package com.killclog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import net.runelite.api.Client;
import net.runelite.api.EnumComposition;
import net.runelite.api.StructComposition;
import net.runelite.api.gameval.VarPlayerID;
import org.junit.Test;

public class CaTasksTest
{
	@Test
	public void aTaskIsItsBitInItsVarpThirtyTwoToAVarp()
	{
		int[] varps = new int[CaTasks.DONE_VARPS.length];
		varps[0] = 1;
		varps[1] = 1 << 1;
		varps[20] = 1 << 14;
		assertTrue(CaTasks.done(varps, 0));
		assertFalse(CaTasks.done(varps, 1));
		assertTrue("task 33 is the second bit of the second varp", CaTasks.done(varps, 33));
		assertTrue("the game's last task, 654, is bit 14 of the 21st", CaTasks.done(varps, 654));
		assertFalse("past the varps is never done", CaTasks.done(varps, 21 * 32));
		assertFalse("no varps known, nothing done", CaTasks.done(null, 0));
	}

	@Test
	public void everyTaskVarpAsksForAReadAndNothingElseDoes()
	{
		assertEquals(21, CaTasks.DONE_VARPS.length);
		for (int varp : CaTasks.DONE_VARPS)
		{
			assertTrue(CaTasks.isDoneVarp(varp));
		}
		assertTrue(CaTasks.isDoneVarp(VarPlayerID.CA_TASK_COMPLETED_20));
		assertFalse("a varbit's change has no varp", CaTasks.isDoneVarp(-1));
		assertFalse(CaTasks.isDoneVarp(VarPlayerID.COLLECTION_COUNT));
	}

	@Test
	public void theBossesComeInTheGamesOrderEachTaskNamedByItsTypeAndTheOthersLast()
	{
		// The game's six types by number (enum 3969): one Easy task of each, the first five a boss's, the last another
		// monster's; the Bosses enum hands its keys out of order, and its list shows them sorted.
		Client client = mock(Client.class);
		EnumComposition none = mock(EnumComposition.class);
		when(none.getKeys()).thenReturn(new int[0]);
		when(client.getEnum(anyInt())).thenReturn(none);
		EnumComposition easy = mock(EnumComposition.class);
		when(easy.getKeys()).thenReturn(new int[]{0, 1, 2, 3, 4, 5});
		for (int type = 1; type <= 6; type++)
		{
			when(easy.getIntValue(type - 1)).thenReturn(100 + type);
			StructComposition task = mock(StructComposition.class);
			when(task.getIntValue(1306)).thenReturn(type - 1);
			when(task.getIntValue(1311)).thenReturn(type);
			when(task.getIntValue(1312)).thenReturn(type < 3 ? 2 : type < 6 ? 1 : 99);
			when(client.getStructComposition(100 + type)).thenReturn(task);
		}
		when(client.getEnum(3981)).thenReturn(easy);
		EnumComposition bosses = mock(EnumComposition.class);
		when(bosses.getKeys()).thenReturn(new int[]{2, 1});
		for (int key = 1; key <= 2; key++)
		{
			when(bosses.getIntValue(key)).thenReturn(200 + key);
			StructComposition boss = mock(StructComposition.class);
			when(boss.getStringValue(1313)).thenReturn(key == 1 ? "Abyssal Sire" : "Zulrah");
			when(client.getStructComposition(200 + key)).thenReturn(boss);
		}
		when(client.getEnum(3987)).thenReturn(bosses);
		EnumComposition names = mock(EnumComposition.class);
		when(names.getStringValue(99)).thenReturn("Glough");
		when(client.getEnum(3971)).thenReturn(names);

		CaTasks tasks = new CaTasks();
		assertTrue(tasks.ensureParsed(client));
		List<String> read = new ArrayList<>();
		for (CaTasks.Monster m : tasks.monsters())
		{
			StringBuilder row = new StringBuilder(m.name + (m.boss ? " (boss):" : ":"));
			m.tasks.forEach(t -> row.append(" ").append(t.type));
			read.add(row.toString());
		}
		assertEquals(Arrays.asList("Abyssal Sire (boss): Kill Count Mechanical Restriction",
			"Zulrah (boss): Stamina Perfection", "Glough: Speed"), read);
	}

	@Test
	public void eachTaskDoneIsTheGamesOwnAnswerAsItsBitPastTheVarpsRuneLiteNamesToo()
	{
		// The game's script 4834 answers whether a task is done, reading whichever varp holds it: task 700 sits past the
		// 21 varps RuneLite names (672 bits), in a 22nd the game adds with its tasks; 0 and 5 share the first varp.
		Client client = scripted(Set.of(0, 5, 700), Arrays.asList(0, 5, 33, 700));
		when(client.getVarpValue(VarPlayerID.CA_TASK_COMPLETED_0)).thenReturn(1 | 1 << 5);

		int[] done = tasks(0, 5, 33, 700).read(client);
		verify(client).runScript(4834, 700);
		assertEquals("a 22nd word for the task past them", 22, done.length);
		assertTrue(CaTasks.done(done, 0));
		assertTrue("each done task keeps its own bit", CaTasks.done(done, 5));
		assertFalse(CaTasks.done(done, 33));
		assertTrue("a task past the varps RuneLite names reads done", CaTasks.done(done, 700));
	}

	@Test
	public void nothingDoneIsStillTwentyOneVarpsAsTheServerKeepsThem()
	{
		// Task 2,048 would need a 65th varp, past what the server keeps: never asked, where 2,047 is.
		assertEquals(CaTasks.DONE_VARPS.length, tasks(0, 33, 2047, 2048).read(scripted(Set.of(), Arrays.asList(0, 33, 2047)))
			.length);
		assertEquals(64, tasks(2047).read(scripted(Set.of(2047), Arrays.asList(2047))).length);
	}

	@Test
	public void aScriptAnsweringNothingReadsTheVarps()
	{
		// An empty stack, or a script saying not done where the varp says done: the varps as they hold them.
		Client empty = mock(Client.class);
		when(empty.getVarpValue(VarPlayerID.CA_TASK_COMPLETED_1)).thenReturn(1 << 1);
		Client none = scripted(Set.of(), Arrays.asList(33));
		when(none.getVarpValue(VarPlayerID.CA_TASK_COMPLETED_1)).thenReturn(1 << 1);
		for (Client client : Arrays.asList(empty, none))
		{
			assertTrue(CaTasks.done(tasks(33, 700).read(client), 33));
		}
	}

	@Test
	public void aScriptThatDisagreesWithTheVarpsIsNotTrusted()
	{
		// A script gone from the game leaves the last answer on the stack: every task would read done.
		Client client = mock(Client.class);
		when(client.getIntStack()).thenReturn(new int[]{1});
		when(client.getIntStackSize()).thenReturn(1);
		when(client.getVarpValue(VarPlayerID.CA_TASK_COMPLETED_1)).thenReturn(1 << 1);
		int[] done = tasks(0, 33, 700).read(client);
		assertEquals("the varps RuneLite names, as they hold them", CaTasks.DONE_VARPS.length, done.length);
		assertFalse(CaTasks.done(done, 0));
		assertTrue(CaTasks.done(done, 33));
		assertFalse(CaTasks.done(done, 700));
	}

	@Test
	public void untilTheGameListsItsTasksTheVarpsRuneLiteNamesAreRead()
	{
		Client client = mock(Client.class);
		when(client.getVarpValue(VarPlayerID.CA_TASK_COMPLETED_20)).thenReturn(1 << 14);
		int[] done = new CaTasks().read(client);
		assertEquals(CaTasks.DONE_VARPS.length, done.length);
		assertTrue("the game's last task, 654", CaTasks.done(done, 654));
	}

	/** The game's tasks, these indexes. */
	static CaTasks tasks(int... indexes)
	{
		List<CaTasks.Task> list = new ArrayList<>();
		for (int index : indexes)
		{
			list.add(task(index));
		}
		CaTasks tasks = new CaTasks();
		TestViews.set(tasks, "monsters", Collections.singletonList(new CaTasks.Monster("The Fractured Archive", true, list)));
		return tasks;
	}

	/** A client whose script 4834 says these tasks are done, of those asked. */
	static Client scripted(Set<Integer> done, List<Integer> asked)
	{
		Client client = mock(Client.class);
		int[] stack = new int[1];
		doAnswer(call ->
		{
			int index = call.getArgument(1);
			assertTrue(asked.contains(index));
			stack[0] = done.contains(index) ? 1 : 0;
			return null;
		}).when(client).runScript(eq(4834), anyInt());
		when(client.getIntStack()).thenReturn(stack);
		when(client.getIntStackSize()).thenReturn(1);
		return client;
	}

	static CaTasks.Task task(int index)
	{
		return new CaTasks.Task(index, CombatAchievementTier.EASY, "Kill Count", "", "", 0);
	}
}
