package com.killclog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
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
}
