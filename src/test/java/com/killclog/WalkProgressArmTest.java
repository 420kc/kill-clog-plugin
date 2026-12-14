package com.killclog;

import org.junit.Test;
import static org.junit.Assert.*;

/** Arming a walk starts it clean, even over one still under way. */
public class WalkProgressArmTest
{
	@Test
	public void armingAgainForgetsTheWalkBefore()
	{
		WalkProgress walk = new WalkProgress();
		walk.arm(10, 5, 100);
		walk.captureScriptArguments(new Object[]{0, 4151, 1}, 12);
		walk.arm(20, 6, 100);
		assertTrue(walk.isActive());
		assertTrue(walk.obtained.isEmpty());
		assertTrue(walk.obtainedIds.isEmpty());
		assertEquals(-1, walk.finalizeTickCount);
		assertEquals(20, walk.startTickCount);
		assertEquals(6, walk.clogCount);
	}
}
