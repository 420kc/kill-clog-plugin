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

	@Test
	public void eachTripAfterTheFirstDoublesUpToHalfAnHour() throws Exception
	{
		trip();
		assertEquals(60_000, cooldown());
		breaker.failure();
		assertEquals(120_000, cooldown());
		for (int i = 0; i < 10; i++)
		{
			breaker.failure();
		}
		assertEquals(30 * 60_000, cooldown());
	}

	@Test
	public void aSuccessClosesItAndStartsAgainFromAMinute() throws Exception
	{
		trip();
		breaker.failure();
		breaker.success();
		assertFalse(breaker.isOpen());
		trip();
		assertEquals(60_000, cooldown());
	}
}
