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
