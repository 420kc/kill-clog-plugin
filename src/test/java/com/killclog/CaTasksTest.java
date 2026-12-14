package com.killclog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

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
}
