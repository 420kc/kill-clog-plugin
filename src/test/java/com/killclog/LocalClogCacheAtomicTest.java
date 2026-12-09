package com.killclog;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class LocalClogCacheAtomicTest
{
	@Rule
	public TemporaryFolder temporaryFolder = new TemporaryFolder();

	private final AtomicBoolean fail = new AtomicBoolean();
	/** Run once, in the middle of the next write that fails. */
	private Runnable duringFailure;

	/** A Gson whose write of a log dies halfway while {@code fail} is set. */
	private Gson failing()
	{
		TypeAdapter<PlayerClogData> delegate = new Gson().getAdapter(PlayerClogData.class);
		return new GsonBuilder().registerTypeAdapter(PlayerClogData.class,
			new TypeAdapter<PlayerClogData>()
			{
				@Override
				public void write(JsonWriter out, PlayerClogData value) throws IOException
				{
					if (fail.get())
					{
						out.beginObject().name("partial").value(true);
						out.flush();
						Runnable during = duringFailure;
						duringFailure = null;
						if (during != null)
						{
							during.run();
						}
						throw new IOException("injected serialization failure");
					}
					delegate.write(out, value);
				}

				@Override
				public PlayerClogData read(JsonReader in) throws IOException
				{
					return delegate.read(in);
				}
			}).create();
	}

	@Test
	public void aFailedSaveLeavesTheLastValidFileAndIsTriedAgain() throws Exception
	{
		File directory = temporaryFolder.newFolder();
		CapturingScheduledDebounceService writer = new CapturingScheduledDebounceService();
		LocalClogCache cache = new LocalClogCache(failing(), writer);
		cache.open(() -> TestFolders.folder(directory));
		assertTrue(StoreLogin.activate(cache, "Tester", 77L));
		cache.cacheOwnLog(result(1));
		writer.runQueued();
		File file = LocalClogCacheTest.ownFile(directory, 77L);
		byte[] valid = Files.readAllBytes(file.toPath());
		fail.set(true);
		cache.cacheOwnLog(result(2));
		writer.runQueued();
		assertArrayEquals(valid, Files.readAllBytes(file.toPath()));
		assertEquals(1, reload(directory).getId());
		writer.runQueued();
		assertEquals("still failing, still the old log", 1, reload(directory).getId());
		fail.set(false);
		writer.runQueued();
		assertEquals("the failed save is tried again by itself: no new capture asks", 2, reload(directory).getId());
		writer.runQueued();
		int[] changes = {0};
		cache.setOwnLogChangedListener(() -> changes[0]++);
		cache.cacheOwnLog(result(2));
		assertEquals(0, changes[0]);
		assertEquals("no temporary file outlives its write", 0,
			directory.listFiles((dir, name) -> name.endsWith(".tmp")).length);
	}

	@Test
	public void aFailedSaveStillWaitingIsWrittenAsThePluginStops() throws Exception
	{
		File directory = temporaryFolder.newFolder();
		CapturingScheduledDebounceService writer = new CapturingScheduledDebounceService();
		LocalClogCache cache = new LocalClogCache(failing(), writer);
		cache.open(() -> TestFolders.folder(directory));
		assertTrue(StoreLogin.activate(cache, "Tester", 77L));
		fail.set(true);
		cache.cacheOwnLog(result(2));
		writer.runQueued();
		assertFalse(LocalClogCacheTest.ownFile(directory, 77L).exists());
		fail.set(false);
		cache.shutdown();
		assertEquals(2, reload(directory).getId());
	}

	// A file that can never be written was tried every five seconds for good, and each plugin stop added a second
	// round of tries beside the first.
	@Test
	public void aSaveThatKeepsFailingWaitsLongerEachTimeUntilOneLands() throws Exception
	{
		File directory = temporaryFolder.newFolder();
		CapturingScheduledDebounceService writer = new CapturingScheduledDebounceService();
		LocalClogCache cache = new LocalClogCache(failing(), writer);
		cache.open(() -> TestFolders.folder(directory));
		assertTrue(StoreLogin.activate(cache, "Tester", 77L));
		ch.qos.logback.classic.Logger log = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(LocalClogCache.class);
		ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> warnings = new ch.qos.logback.core.read.ListAppender<>();
		warnings.start();
		log.addAppender(warnings);
		fail.set(true);
		cache.cacheOwnLog(result(2));
		for (int attempt = 0; attempt < 7; attempt++)
		{
			writer.runQueued();
		}
		assertEquals(List.of(500L, 5_000L, 10_000L, 20_000L, 40_000L, 80_000L, 80_000L, 80_000L), writer.waits);
		assertEquals("seven failures warn once", 1, warnings.list.size());
		fail.set(false);
		writer.runQueued();
		assertEquals(2, reload(directory).getId());
		assertEquals("a save that landed leaves nothing waiting", 0, writer.waiting());

		fail.set(true);
		cache.cacheOwnLog(result(3));
		writer.runQueued();
		assertEquals("and the next failure starts from the short wait", 5_000L, (long) writer.waits.get(writer.waits.size() - 1));
		assertEquals("and warns again, as a new trouble", 2, warnings.list.size());
		log.detachAppender(warnings);
	}

	// A stop that died partway (out of memory, say) left the store stopping for good: no save that failed after it
	// was tried again.
	@Test
	public void aStopThatDiesPartwayLeavesLaterSavesTheirTries() throws Exception
	{
		File directory = temporaryFolder.newFolder();
		CapturingScheduledDebounceService writer = new CapturingScheduledDebounceService();
		LocalClogCache cache = new LocalClogCache(failing(), writer);
		cache.open(() -> TestFolders.folder(directory));
		assertTrue(StoreLogin.activate(cache, "Tester", 77L));
		cache.cacheOwnLog(result(1));
		fail.set(true);
		duringFailure = () ->
		{
			throw new Error("injected");
		};
		String died = null;
		try
		{
			cache.shutdown();
		}
		catch (Error e)
		{
			died = e.getMessage();
		}
		assertEquals("injected", died);

		cache.cacheOwnLog(result(2));
		writer.runQueued();
		assertTrue("a save that fails now waits for its next try", writer.waiting() > 0);
		fail.set(false);
		writer.runQueued();
		assertEquals(2, reload(directory).getId());
	}

	// The XP rises every tick of play: the reading that stood is written once, never each higher one after it.
	@Test
	public void aRiseAfterTheReadingThatStoodWritesNothing() throws Exception
	{
		File directory = temporaryFolder.newFolder();
		CapturingScheduledDebounceService writer = new CapturingScheduledDebounceService();
		LocalClogCache cache = new LocalClogCache(failing(), writer);
		cache.open(() -> TestFolders.folder(directory));
		assertTrue(StoreLogin.activate(cache, "Tester", 77L));
		cache.cacheOwnLog(result(2));
		writer.runQueued();
		assertEquals(0, writer.waiting());
		assertFalse(LocalClogCacheTest.stood(cache, "Tester", 5_000_000, 1));
		assertEquals("the reading that stood is kept", 1, writer.waiting());
		writer.runQueued();
		for (int tick = 1; tick <= 20; tick++)
		{
			assertFalse(cache.startOverOnReset("Tester", 5_000_000 + tick, 1));
		}
		assertEquals(0, writer.waiting());
	}

	@Test
	public void aPluginStopTriesAFailedSaveOnceMoreAndStartsNoSecondRoundOfTries() throws Exception
	{
		File directory = temporaryFolder.newFolder();
		CapturingScheduledDebounceService writer = new CapturingScheduledDebounceService();
		LocalClogCache cache = new LocalClogCache(failing(), writer);
		cache.open(() -> TestFolders.folder(directory));
		assertTrue(StoreLogin.activate(cache, "Tester", 77L));
		fail.set(true);
		cache.cacheOwnLog(result(2));
		writer.runQueued();
		assertEquals(1, writer.waiting());
		for (int stop = 0; stop < 3; stop++)
		{
			cache.shutdown();
			assertEquals("the try already waiting takes it", 1, writer.waiting());
		}
		writer.runQueued();
		assertEquals(1, writer.waiting());
		fail.set(false);
		writer.runQueued();
		assertEquals(2, reload(directory).getId());
		assertEquals(0, writer.waiting());
	}

	@Test
	public void aFailedSaveGivesWayToANewerOneQueuedWhileItWasWriting() throws Exception
	{
		File directory = temporaryFolder.newFolder();
		CapturingScheduledDebounceService writer = new CapturingScheduledDebounceService();
		LocalClogCache cache = new LocalClogCache(failing(), writer);
		cache.open(() -> TestFolders.folder(directory));
		assertTrue(StoreLogin.activate(cache, "Tester", 77L));
		fail.set(true);
		cache.cacheOwnLog(result(2));
		duringFailure = () -> cache.cacheOwnLog(result(3));
		writer.runQueued();
		fail.set(false);
		writer.runQueued();
		writer.runQueued();
		assertEquals("the newer log is the one written", 3, reload(directory).getId());
	}

	private static ClogResult.ClogItem reload(File directory)
	{
		LocalClogCache cache = LocalClogCacheTest.onDisk(directory);
		assertTrue(StoreLogin.activate(cache, "Tester", 77L));
		assertTrue(cache.hasDataFor("Tester"));
		return cache.toClogResult("Tester", Map.of()).getObtainedItems().get("zulrah").get(0);
	}

	private static ClogResult result(int id)
	{
		return new ClogResult("Tester", Map.of("zulrah", List.of(new ClogResult.ClogItem(id, 1, null))),
			Map.of("zulrah", List.of(1, 2, 3)), Map.of(), null, null);
	}
}
