package com.killclog;

import com.google.gson.Gson;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import okhttp3.*;
import org.junit.Test;
import static org.junit.Assert.*;

/**
 * What a lookup does when a source is down, slow, or says there is nothing, and how long it rests one. No request
 * leaves the JVM: the interceptor answers every call.
 */
public class LookupOutageTest
{
	private final Map<String, AtomicInteger> hits = new ConcurrentHashMap<>();

	private int hits(String part)
	{
		return hits.entrySet().stream().filter(e -> e.getKey().contains(part)).mapToInt(e -> e.getValue().get()).sum();
	}

	/** A client answered here: route gives {code, body} for a URL, or null for a 404. */
	private OkHttpClient client(Function<String, Object[]> route)
	{
		return new OkHttpClient.Builder().addInterceptor(chain ->
		{
			String url = chain.request().url().toString();
			hits.computeIfAbsent(url, k -> new AtomicInteger()).incrementAndGet();
			Object[] answer = route.apply(url);
			int code = answer != null ? (int) answer[0] : 404;
			String body = answer != null ? (String) answer[1] : "";
			return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x")
				.body(ResponseBody.create(MediaType.parse("application/json"), body)).build();
		}).build();
	}

	private static <T> T get(CompletableFuture<T> future) throws Exception
	{
		return future.get(5, TimeUnit.SECONDS);
	}

	@Test
	public void killclogIsAskedOnceTheGamesOwnPagesAreReadWhateverTempleSays() throws Exception
	{
		OkHttpClient client = client(url ->
		{
			if (url.contains("templeosrs.com"))
			{
				return new Object[]{503, ""};
			}
			if (url.contains("/player/sync-index"))
			{
				return new Object[]{200, "{\"names\":[\"marni\"]}"};
			}
			return url.contains("/proof-view") ? new Object[]{200, "{\"rsn\":\"Marni\",\"unique_obtained\":2,"
				+ "\"unique_total\":1700,\"pbs\":{\"Zulrah\":61.2},\"clog\":{\"items_by_category\":{\"zulrah\":["
				+ "{\"item_id\":1,\"quantity\":1},{\"item_id\":2,\"quantity\":1}]}}}"} : null;
		});
		ClogService temple = new ClogService(client, new Gson(), LocalClogCacheTest.ready());
		KillclogService killclog = new KillclogService(client, new Gson(), temple);
		get(temple.warmCatalog());
		// No page list at all, a moment at startup: killclog.com isn't asked yet.
		assertNull(get(killclog.lookupClog("Marni")));
		assertEquals(0, hits("/player/"));
		// The client has read the log: the pages are the game's, and TempleOSRS's list is not waited for.
		ClogIndex index = new ClogIndex();
		TestViews.publish(index, Collections.singletonMap("zulrah", Arrays.asList(1, 2, 3)), new HashMap<>());
		TestViews.set(killclog, "clogIndex", index);
		ClogResult log = get(killclog.lookupClog("Marni"));
		assertNotNull("a synced player's log, with TempleOSRS still down", log);
		assertEquals(2, ClogResult.coverageCount(log));
		assertEquals("1:01.20", killclog.pbText("Marni", "Zulrah"));
		// TempleOSRS's list alone is a page list too, before the client has read the log.
		TestViews.set(temple, "cachedCategories", Collections.singletonMap("zulrah", Arrays.asList(1, 2, 3)));
		assertNotNull(get(new KillclogService(client, new Gson(), temple).lookupClog("Marni")));
	}
}
