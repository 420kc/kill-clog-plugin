package com.killclog;

import java.util.*;
import javax.annotation.Nullable;

/**
 * What the game's Collection Log count saw arrive on this client since login, so a full read of the log can date the
 * items no unlock line named. Every unlock moves the count whatever the player's notification setting; the line only
 * comes with it on. The login's first count is where it starts, so what came before it (on another client, or with
 * Kill Clog off) is no arrival of this login's. Held by LocalClogCache, under its lock.
 */
final class SessionFinds
{
	// A line and the count it moves land on one tick, in either order, except after a reconnect or a hop: the count is
	// only read once the world settles (10 ticks), so a line can come that much before it.
	private static final long SAME_UNLOCK_MS = 15000;

	private int count = -1;
	// When each arrival no line named came, oldest first.
	private final Deque<Long> unnamed = new ArrayDeque<>();
	// Lines that came before the count moved for them.
	private final Deque<Long> namedAhead = new ArrayDeque<>();

	/** The game's settled count as it reads now; it only rises here, as it only rises in the game. */
	void counted(int now, long at)
	{
		if (now <= 0)
		{
			return;
		}
		if (count < 0)
		{
			count = now;
			return;
		}
		for (; count < now; count++)
		{
			while (!namedAhead.isEmpty() && at - namedAhead.peekFirst() > SAME_UNLOCK_MS)
			{
				namedAhead.pollFirst();
			}
			if (namedAhead.pollFirst() == null)
			{
				unnamed.addLast(at);
			}
		}
	}

	/** An unlock line named its item (dated it, or left it pending a read): its arrival is not one to date. */
	void named(long at)
	{
		if (!unnamed.isEmpty() && at - unnamed.peekLast() <= SAME_UNLOCK_MS)
		{
			unnamed.pollLast();
			return;
		}
		namedAhead.addLast(at);
	}

	/**
	 * When the items a full read found new and undated came: the count's last unnamed rise, when they are exactly the
	 * arrivals it saw, and fewer than {@link ClogDates#CHECK_BATCH}. Null otherwise: one more or fewer means some came
	 * from elsewhere, and five or more at once are a catch-up, never dated.
	 */
	@Nullable
	Long cameAt(int undatedFinds)
	{
		return undatedFinds > 0 && undatedFinds < ClogDates.CHECK_BATCH && undatedFinds == unnamed.size()
			? unnamed.peekLast() : null;
	}

	/** A full read holds everything up to its count: what the count saw before it is spent. */
	void read(int readCount)
	{
		count = Math.max(count, readCount);
		unnamed.clear();
		namedAhead.clear();
	}

	/** A new login, account or Hardcore run starts from its own first count. */
	void reset()
	{
		count = -1;
		unnamed.clear();
		namedAhead.clear();
	}
}
