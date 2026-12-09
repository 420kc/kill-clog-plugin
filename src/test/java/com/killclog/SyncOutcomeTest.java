package com.killclog;

import com.google.gson.Gson;
import java.util.TreeSet;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SyncOutcomeTest
{
	private final SyncService service = new SyncService(null, new Gson());

	@Test
	public void aRestartingServerIsWorthOneSpreadOutRetry()
	{
		for (int code : new int[]{502, 503, 504})
		{
			TreeSet<Integer> delays = new TreeSet<>();
			for (int attempt = 0; attempt < 200; attempt++)
			{
				SyncService.SyncResult result = outcome(code, null);
				assertFalse(result.ok);
				assertTrue(result.retryAdvised);
				assertTrue(result.retryAfterSeconds >= 15 && result.retryAfterSeconds <= 30);
				delays.add(result.retryAfterSeconds);
				// Still the honest message, for when the retry fails too.
				assertEquals("Collection Log sync failed. Try again later.", result.message);
			}
			// Spread across the window, so the clients a restart turned away do not return together.
			assertTrue(delays.toString(), delays.size() >= 8);
			assertTrue(delays.toString(), delays.first() <= 17);
			assertTrue(delays.toString(), delays.last() >= 28);
		}
	}

	@Test
	public void otherFailuresAreReportedAsTheyAre()
	{
		for (int code : new int[]{-1, 400, 401, 429, 500, 501, 505})
		{
			SyncService.SyncResult result = outcome(code, "{}");
			assertFalse(result.ok);
			assertFalse(String.valueOf(code), result.retryAdvised);
			assertEquals("a second at least, so automatic syncs rest on it", 1, result.retryAfterSeconds);
		}
		// The server's own Retry-After is the wait.
		assertEquals(90, service.outcome(new HttpUtil.HttpResult(429, "{}", 90), "Probe", 12, 3).retryAfterSeconds);
		assertFalse(outcome(451, null).retryAdvised);
		assertFalse(outcome(409, "{\"error\":\"account_hash_mismatch\"}").retryAdvised);
	}

	@Test
	public void aRefusedVersionAsksForAnUpdate()
	{
		SyncService.SyncResult result = outcome(426, "{\"error\":\"update_required\"}");
		assertFalse(result.ok);
		assertFalse("retrying cannot help", result.retryAdvised);
		assertEquals(ControlFeedback.UPDATE_REQUIRED, result.message);
	}

	@Test
	public void contentionKeepsTheServersOwnDelay()
	{
		SyncService.SyncResult result = outcome(409, "{\"error\":\"sync_in_flight\",\"retry_after_seconds\":4}");
		assertTrue(result.retryAdvised);
		assertEquals(4, result.retryAfterSeconds);
		// Shown only when the one retry is already spent, so it promises none.
		assertEquals("Another sync for this account is in flight. Try again in a moment.", result.message);
	}

	@Test
	public void aPublishedLogSaysWhatWent()
	{
		SyncService.SyncResult result = outcome(200, "{}");
		assertTrue(result.ok);
		assertFalse(result.retryAdvised);
		assertEquals("Collection Log synced! (12 items, 3 pbs).", result.message);
	}

	private SyncService.SyncResult outcome(int code, String body)
	{
		return service.outcome(new HttpUtil.HttpResult(code, body), "Probe", 12, 3);
	}
}
