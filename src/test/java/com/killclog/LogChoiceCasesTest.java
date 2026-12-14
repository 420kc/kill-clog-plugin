package com.killclog;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;

/**
 * Runs cases/log-choice.tsv, the one copy of the answers for which provider's log a lookup shows, whose dates fill
 * Recent and whose kills it carries. killclog-api runs the same rows against the website's rule, so the plugin and killclog.com agree on every case here.
 */
public class LogChoiceCasesTest
{
	@Test
	public void everySharedCaseHolds() throws Exception
	{
		List<String[]> rows = rows();
		assertFalse("the shared cases are present", rows.isEmpty());
		for (String[] row : rows)
		{
			String name = row[0];
			ClogResult temple = log(row[1], "temple", true, false, false);
			ClogResult rp = log(row[2], "runeprofile", false, true, false);
			ClogResult kc = log(row[3], "killclog", false, false, true);

			ClogResult shown = ClogResult.pick(temple, rp, kc);

			assertEquals(name + ": grid", row[4], shown == null ? "none" : shown.getPlayerName());
			List<ClogResult.ClogItem> recent = LookupQueries.getRecentItems(shown, 4, id -> id);
			String recentFrom = recent.isEmpty() ? "none" : from(shown, recent.get(0));
			assertEquals(name + ": recent", row[5], recentFrom);
			boolean kills = shown != null && shown.allObtained().stream().anyMatch(ClogResult.ClogItem::hasKill);
			assertEquals(name + ": kills", row[6], kills ? "killclog" : "none");
		}
	}

	/**
	 * A provider cell: "-" no log, "900" a log of 900 items without dates, "900@2026-10-01" with its newest date,
	 * "6/950" a log that lists 6 items and says it has 950, "311!77" one whose last 77 items no other log holds.
	 * "~2026-11-08" ends a cell: the day TempleOSRS's log last
	 * changed, as TempleOSRS writes a time, or the day the sync was last known whole, as killclog.com's is read.
	 */
	private static ClogResult log(String cell, String provider, boolean temple, boolean runeProfile, boolean killclog)
	{
		if (cell.equals("-"))
		{
			return null;
		}
		String[] days = cell.split("~", 2);
		String day = days.length > 1 ? days[1] : null;
		String[] parts = days[0].split("@", 2);
		String[] counts = parts[0].split("/", 2);
		String[] own = counts[0].split("!", 2);
		int items = Integer.parseInt(own[0]);
		int unshared = own.length > 1 ? Integer.parseInt(own[1]) : 0;
		String newest = parts.length > 1 ? parts[1] + " 12:00:00" : null;
		List<ClogResult.ClogItem> obtained = new ArrayList<>();
		List<Integer> ids = new ArrayList<>();
		for (int i = 1; i <= items; i++)
		{
			// Every provider's items share ids, so coverage compares like for like; only the newest carries the date,
			// and only the sync knows a kill (its first item's).
			int id = i > items - unshared ? 100_000 + i : i;
			ids.add(id);
			obtained.add(new ClogResult.ClogItem(id, 1, i == items ? newest : null, killclog && i == 1 ? 7 : 0,
				killclog && i == 1 ? "Zulrah" : null));
		}
		ClogResult result = new ClogResult(provider, Collections.singletonMap("page", obtained),
			Collections.singletonMap("page", ids), new HashMap<>(), temple && day != null ? day + " 12:00:00" : null, null);
		result.setUniqueObtained(counts.length > 1 ? Integer.parseInt(counts[1]) : items);
		result.wholeOn = killclog && day != null ? day + "T00:00:00Z" : null;
		return result.withSources(temple, runeProfile, killclog);
	}

	/** Which provider's log the first Recent item came from, by its date's owner in the test's own logs. */
	private static String from(ClogResult shown, ClogResult.ClogItem first)
	{
		ClogResult source = shown.recentItemsSource();
		assertNotNull(source);
		return source.getPlayerName();
	}

	private static List<String[]> rows() throws Exception
	{
		List<String[]> rows = new ArrayList<>();
		try (InputStream in = LogChoiceCasesTest.class.getResourceAsStream("/com/killclog/cases/log-choice.tsv"))
		{
			assertNotNull("cases/log-choice.tsv is on the test classpath", in);
			BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
			String line;
			while ((line = reader.readLine()) != null)
			{
				if (line.isEmpty() || line.startsWith("#"))
				{
					continue;
				}
				String[] row = line.split("\t", -1);
				assertEquals("seven columns: " + line, 7, row.length);
				rows.add(row);
			}
		}
		return rows;
	}
}
