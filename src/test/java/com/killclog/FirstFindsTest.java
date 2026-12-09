package com.killclog;

import static com.killclog.LocalClogCacheTest.*;
import static org.junit.Assert.*;

import com.google.gson.Gson;
import java.time.*;
import java.time.format.*;
import java.util.*;
import org.junit.*;

/**
 * A full read of your log dates the items no unlock line named, when the game's count saw exactly those arrive this
 * login: at the moment it rose. Anything else (items from another client, a catch-up of five or more, a read that
 * lacks a held item) stays undated.
 */
public class FirstFindsTest
{
	private static final long HASH = 4242L;
	private static final Map<String, List<Integer>> PAGES = categoryItems("zulrah", 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11);
	private LocalClogCache cache;

	@Before
	public void setUp()
	{
		cache = new LocalClogCache(new Gson(), new InlineScheduledExecutorService());
		cache.open(() -> null);
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
	}

	private void read(int... ids)
	{
		ClogResult walk = clog("Tester", PAGES, obtainedItems("zulrah", ids));
		walk.setUniqueObtained(ids.length);
		cache.cacheOwnLog(walk);
	}

	/** The game's count, as the plugin reads it each time it moves. */
	private void count(int obtained)
	{
		cache.updateTotalsUpward("Tester", obtained, 100);
	}

	private void line(int id)
	{
		assertTrue(cache.mergeObtainedItem("Tester", id, List.of("zulrah"), PAGES, 0, null));
	}

	private static String utcNow()
	{
		return LocalDateTime.now(ZoneOffset.UTC).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
	}

	private String date(int id)
	{
		for (ClogResult.ClogItem item : cache.toClogResult("Tester", Collections.emptyMap()).getObtainedItems().get("zulrah"))
		{
			if (item.getId() == id)
			{
				return item.getDate();
			}
		}
		throw new AssertionError("not held: " + id);
	}

	@Test
	public void anArrivalNoLineNamedIsDatedWhenTheCountRose() throws InterruptedException
	{
		read(1, 2);
		String before = utcNow();
		count(3);
		Thread.sleep(1100);
		String risen = utcNow();
		read(1, 2, 3);
		assertNotNull(date(3));
		assertTrue("at the rise, not the read", date(3).compareTo(before) >= 0 && date(3).compareTo(risen) < 0);
		assertNull("held before, never dated by a read", date(1));
		assertEquals("the log's last change is the find", date(3),
			cache.toClogResult("Tester", Collections.emptyMap()).getLastChanged());
	}

	@Test
	public void anItemTheCountDidNotSeeArriveStaysUndated()
	{
		// Another client got it: this login's count never moved for it.
		read(1, 2);
		read(1, 2, 3);
		assertNull(date(3));
	}

	@Test
	public void theLoginsFirstCountIsWhereItStarts()
	{
		read(1);
		StoreLogin.logout(cache);
		assertTrue(StoreLogin.activate(cache, "Tester", HASH));
		// Two came on another client while this one was away; the login's count already holds them.
		count(3);
		read(1, 2, 3);
		assertNull(date(2));
		assertNull(date(3));
	}

	@Test
	public void aLinesItemKeepsItsMomentAndIsNotCountedTwice()
	{
		read(1);
		count(2);
		line(2);
		String unlocked = date(2);
		line(3);
		count(3);
		count(4);
		read(1, 2, 3, 4);
		assertEquals(unlocked, date(2));
		assertNotNull(date(3));
		assertNotNull("one unnamed arrival, one item no line dated", date(4));
	}

	@Test
	public void aLineLeftPendingClaimsItsRiseSoAnotherClientsItemTakesNoDate()
	{
		read(1);
		count(2);
		// A line naming two items the log lacks waits for a read to say which.
		cache.rememberPendingUnlock("Tester", List.of(2, 3));
		read(1, 2, 4);
		assertNotNull("the line's own moment", date(2));
		assertNull("4 came on another client", date(4));
	}

	@Test
	public void aPendingLinesItemIsNotAFindBesideAnUnnamedOne()
	{
		read(1);
		count(2);
		cache.rememberPendingUnlock("Tester", List.of(2, 3));
		count(3);
		read(1, 2, 4);
		assertNotNull(date(2));
		assertNotNull("the one unnamed arrival", date(4));
	}

	@Test
	public void moreFoundThanArrivedDatesNone()
	{
		read(1);
		count(2);
		read(1, 2, 3);
		assertNull(date(2));
		assertNull(date(3));
	}

	@Test
	public void fourArrivalsAreDatedAndFiveAreACatchUp()
	{
		read(1);
		count(5);
		read(1, 2, 3, 4, 5);
		for (int id = 2; id <= 5; id++)
		{
			assertNotNull(date(id));
		}
		count(10);
		read(1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
		for (int id = 6; id <= 10; id++)
		{
			assertNull(date(id));
		}
	}

	@Test
	public void aReadThatLacksAHeldItemDatesNothing()
	{
		// A log saved before an item's forms folded holds the old id; the new read has the folded one in its place.
		read(1, 2);
		count(3);
		read(1, 3);
		assertNull(date(3));
	}

	@Test
	public void aReadSpendsWhatTheCountSawBeforeIt()
	{
		read(1);
		count(2);
		// The read missed it (it came mid-read); the next one can't tell it from another client's.
		read(1);
		read(1, 2);
		assertNull(date(2));
	}

	@Test
	public void aNewHardcoreRunStartsFromItsOwnCount()
	{
		read(1);
		assertFalse(LocalClogCacheTest.stood(cache, "Tester", 1000, -1));
		count(2);
		assertTrue(LocalClogCacheTest.stood(cache, "Tester", 10, -1));
		read(2);
		assertNull(date(2));
	}

	@Test
	public void aLineAndItsCountPairInEitherOrderWithinAFewSeconds()
	{
		SessionFinds finds = new SessionFinds();
		finds.counted(10, 0);
		finds.counted(11, 1000);
		finds.named(1500);
		finds.named(2000);
		finds.counted(12, 2400);
		assertNull("both named", finds.cameAt(1));
		finds.named(3000);
		finds.counted(13, 12000);
		assertNull("a line up to a settle's wait before is this rise's", finds.cameAt(1));
		finds.named(20000);
		finds.counted(14, 36000);
		assertEquals("a line long before isn't", Long.valueOf(36000), finds.cameAt(1));
		finds.counted(15, 37000);
		finds.named(53000);
		assertEquals("nor one long after", Long.valueOf(37000), finds.cameAt(2));
		// A read spends the lines waiting too: one before it is never the next rise's.
		finds.named(54000);
		finds.read(15);
		finds.counted(16, 55000);
		assertEquals(Long.valueOf(55000), finds.cameAt(1));
	}

	@Test
	public void aZeroCountIsNoStart()
	{
		// Before the game sends the log's count it reads 0; the start is the first real count.
		SessionFinds finds = new SessionFinds();
		finds.counted(0, 0);
		finds.counted(1, 1000);
		assertNull(finds.cameAt(1));
		assertNull(finds.cameAt(1));
	}
}
