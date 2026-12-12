package com.killclog;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.*;

/**
 * Every shorthand RuneLite's own !kc and !pb lookups take, and the name it reads each one as (runelite-shorthands.tsv,
 * its longBossName table), opens the Collection Log page the table names for it in !kclog and !missing, or none for
 * a name with no page of its own.
 */
public class RuneLiteShorthandsTest
{
	private static Set<String> pages()
	{
		Set<String> pages = new HashSet<>();
		for (String[] row : CatalogTsv.rows(RuneLiteShorthandsTest.class, "chat-pages.tsv", 2))
		{
			pages.add(row[1]);
		}
		return pages;
	}

	@Test
	public void everyShorthandRuneLiteTakesOpensItsPage()
	{
		Set<String> pages = pages();
		List<String[]> rows = CatalogTsv.rows(RuneLiteShorthandsTest.class, "runelite-shorthands.tsv", 3);
		assertEquals(370, rows.size());
		Set<String> unknown = new HashSet<>();
		for (String[] row : rows)
		{
			String page = row[2].equals("-") ? null : row[2];
			for (String query : new String[]{row[0], row[1]})
			{
				KillClogChatCommand.ClogTarget target = KillClogChatCommand.resolvePage(query, pages);
				assertEquals(query, page, target == null ? null : target.categoryKey);
			}
			if (page == null)
			{
				unknown.add(row[1]);
			}
		}
		// The names RuneLite takes with no Collection Log page of their own: other agility courses, chests, Ket-Rak's
		// challenges.
		assertEquals(24, unknown.size());
	}

	@Test
	public void aTeamSizeModeOrAwakenedFightOpensItsEncounter()
	{
		Set<String> pages = pages();
		assertTarget(pages, "tob 3", "theatre_of_blood", "Theatre of Blood");
		assertTarget(pages, "hmt duo", "theatre_of_blood", "Theatre of Blood: Hard Mode");
		assertTarget(pages, "cox cm 11-15", "chambers_of_xeric", "Chambers of Xeric: Challenge Mode");
		assertTarget(pages, "toa expert solo", "tombs_of_amascut", "Tombs of Amascut: Expert Mode");
		assertTarget(pages, "wisp awakened", "the_whisperer", "The Whisperer");
		assertTarget(pages, "perilous moon", "moons_of_peril", "Lunar Chests");
		assertTarget(pages, "dawn", "grotesque_guardians", "Grotesque Guardians");
		// An entry mode has no count of its own on the hiscores: its raid's page alone.
		assertTarget(pages, "toa entry 4", "tombs_of_amascut", null);
		assertTarget(pages, "tob story", "theatre_of_blood", null);
		assertTarget(pages, "hs3", "hallowed_sepulchre", null);
		assertTarget(pages, "Seers' Village Agility", "rooftop_agility", null);
		assertTarget(pages, "wyrm advanced", "colossal_wyrm_agility", null);
		assertTarget(pages, "glory", "fortis_colosseum", null);
		// The names RuneLite's kill count replies write in full.
		assertTarget(pages, "Lunar Chest", "moons_of_peril", "Lunar Chests");
		assertTarget(pages, "Fractured Archive", "the_fractured_archive", "The Fractured Archive");
		assertTarget(pages, "Colosseum Glory", "fortis_colosseum", null);
		assertTarget(pages, "Draynor Village Rooftop", "rooftop_agility", null);
	}

	private static void assertTarget(Set<String> pages, String query, String page, String boss)
	{
		KillClogChatCommand.ClogTarget target = KillClogChatCommand.resolvePage(query, pages);
		assertNotNull(query, target);
		assertEquals(query, page, target.categoryKey);
		assertEquals(query, boss, target.boss);
	}
}
