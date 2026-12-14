package com.killclog;

import java.lang.reflect.Field;
import org.junit.Test;
import static org.junit.Assert.*;

/** Five failures in a minute trip the breaker for a minute, then twice as long each trip until a success. */
public class CircuitBreakerTest
{
	private final CircuitBreaker breaker = new CircuitBreaker("test");

	private void trip()
	{
		for (int i = 0; i < 5; i++)
		{
			breaker.failure();
		}
	}

	private long cooldown() throws Exception
	{
		Field field = CircuitBreaker.class.getDeclaredField("cooldownMs");
		field.setAccessible(true);
		return (long) field.get(breaker);
	}

	@Test
	public void fourFailuresLeaveItClosedAndTheFifthTripsItForAMinute() throws Exception
	{
		for (int i = 0; i < 4; i++)
		{
			breaker.failure();
		}
		assertFalse(breaker.isOpen());
		breaker.failure();
		assertTrue(breaker.isOpen());
		assertEquals(60_000, cooldown());
	}

	/** Moves the breaker's clock back by {@code ms}: its trip and every failure it holds happened that much earlier. */
	private void age(long ms) throws Exception
	{
		Field tripped = CircuitBreaker.class.getDeclaredField("trippedAt");
		tripped.setAccessible(true);
		tripped.set(breaker, (long) tripped.get(breaker) - ms);
		Field recent = CircuitBreaker.class.getDeclaredField("recentFailures");
		recent.setAccessible(true);
		long[] failures = (long[]) recent.get(breaker);
		for (int i = 0; i < failures.length; i++)
		{
			failures[i] = failures[i] > 0 ? failures[i] - ms : 0;
		}
	}

	@Test
	public void requestsStillInFlightFailingInsideThePauseNeverLengthenIt() throws Exception
	{
		// One lookup asks four boards and retries each once: eight failures land together.
		trip();
		breaker.failure();
		breaker.failure();
		breaker.failure();
		assertEquals(60_000, cooldown());
		age(61_000);
		assertFalse("the first pause is a minute", breaker.isOpen());
	}

	@Test
	public void eachTripAfterTheFirstDoublesUpToHalfAnHour() throws Exception
	{
		trip();
		assertEquals(60_000, cooldown());
		age(61_000);
		breaker.failure();
		assertFalse("one failure after the pause isn't a trip", breaker.isOpen());
		for (int i = 0; i < 4; i++)
		{
			breaker.failure();
		}
		assertTrue(breaker.isOpen());
		assertEquals(120_000, cooldown());
		for (int trip = 0; trip < 6; trip++)
		{
			age(31 * 60_000);
			trip();
		}
		assertEquals(30 * 60_000, cooldown());
	}

	@Test
	public void aSuccessClosesItAndStartsAgainFromAMinute() throws Exception
	{
		trip();
		age(61_000);
		trip();
		assertEquals(120_000, cooldown());
		breaker.success();
		assertFalse(breaker.isOpen());
		trip();
		assertEquals(60_000, cooldown());
	}

	@Test
	public void anAnswerBetweenFailuresLeavesTheCountRunningUntilTheBreakerTrips()
	{
		for (int i = 0; i < 4; i++)
		{
			breaker.failure();
		}
		breaker.success();
		breaker.failure();
		assertTrue("only a trip is closed by a success", breaker.isOpen());
	}
}
