package com.killclog;

import java.util.Arrays;
import lombok.*;
import lombok.extern.slf4j.Slf4j;

/**
 * One provider's circuit breaker: five failures inside a minute trip it, and it
 * then short-circuits for a minute, doubling on each trip after that, up to 30 minutes.
 * One guard, its monitor: a lookup's check reads the trip and its cooldown together.
 */
@Slf4j
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class CircuitBreaker
{
	private static final int THRESHOLD = 5;
	private static final long WINDOW_MS = 60 * 1000;
	private static final long COOLDOWN_MS = 60 * 1000;
	private static final long MAX_COOLDOWN_MS = 30 * 60 * 1000;

	private final String provider;
	private final long[] recentFailures = new long[THRESHOLD];
	private int failureIndex;
	private long trippedAt;
	private long cooldownMs = COOLDOWN_MS;

	synchronized void failure()
	{
		long now = System.currentTimeMillis();
		// A request already in flight when it tripped fails inside the pause: the same outage, so it neither counts nor
		// lengthens it (one lookup's boards would otherwise stack the first pause to eight minutes).
		if (trippedAt > 0 && now - trippedAt < cooldownMs)
		{
			return;
		}
		recentFailures[failureIndex] = now;
		failureIndex = (failureIndex + 1) % THRESHOLD;
		// The next slot holds the oldest of the last five failures.
		long oldest = recentFailures[failureIndex];
		if (oldest > 0 && now - oldest <= WINDOW_MS)
		{
			// The first trip rests a minute; each trip after it, before a success closes the breaker, rests twice as long.
			if (trippedAt > 0)
			{
				cooldownMs = Math.min(cooldownMs * 2, MAX_COOLDOWN_MS);
			}
			trippedAt = now;
			log.warn("{} circuit breaker tripped ({} failures in {}s), cooldown {}s",
				provider, THRESHOLD, WINDOW_MS / 1000, cooldownMs / 1000);
		}
	}

	/** Closes a tripped or escalated breaker; otherwise recent failures keep counting. */
	synchronized void success()
	{
		if (trippedAt > 0 || cooldownMs > COOLDOWN_MS)
		{
			reset();
		}
	}

	/** Forget every failure, close the breaker and drop the cooldown to its first tier. */
	synchronized void reset()
	{
		Arrays.fill(recentFailures, 0);
		failureIndex = 0;
		trippedAt = 0;
		cooldownMs = COOLDOWN_MS;
	}

	synchronized boolean isOpen()
	{
		return trippedAt > 0 && System.currentTimeMillis() - trippedAt < cooldownMs;
	}
}
