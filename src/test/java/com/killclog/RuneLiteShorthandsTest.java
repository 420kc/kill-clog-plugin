package com.killclog;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.*;

/**
 * Every shorthand RuneLite's own !kc and !pb lookups take (runelite-shorthands.tsv, its longBossName table) opens a
 * Collection Log page in !kclog and !missing, the same page RuneLite's name for it opens, unless that name has no page.
 */
public class RuneLiteShorthandsTest
{
	// RuneLite's names with no Collection Log page of their own: their shorthand stays unknown here.
	private static final Set<String> NO_PAGE = Set.of("Agility Pyramid", "Ape Atoll Agility", "Barbarian Outpost",
		"Bird's egg offerings", "Brimstone chest", "crystal chest", "Dorgesh-Kaan Agility", "Gnome Stronghold Agility",
		"Herbiboar", "Larran's big chest", "Larran's small chest", "Penguin Agility", "Prifddinas Agility Course",
		"Shayzien Advanced Agility Course", "Shayzien Basic Agility Course", "TzHaar-Ket-Rak's First Challenge",
		"TzHaar-Ket-Rak's Second Challenge", "TzHaar-Ket-Rak's Third Challenge", "TzHaar-Ket-Rak's Fourth Challenge",
		"TzHaar-Ket-Rak's Fifth Challenge", "TzHaar-Ket-Rak's Sixth Challenge", "Werewolf Agility", "Werewolf Skullball",
		"Wilderness Agility");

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
		List<String[]> rows = CatalogTsv.rows(RuneLiteShorthandsTest.class, "runelite-shorthands.tsv", 2);
		assertEquals(370, rows.size());
		Set<String> unknown = new HashSet<>();
		for (String[] row : rows)
		{
			KillClogChatCommand.ClogTarget target = KillClogChatCommand.resolvePage(row[0], pages);
			if (NO_PAGE.contains(row[1]))
			{
				assertNull(row[0], target);
				unknown.add(row[1]);
				continue;
			}
			assertNotNull(row[0] + " (" + row[1] + ")", target);
			KillClogChatCommand.ClogTarget named = KillClogChatCommand.resolvePage(row[1], pages);
			if (named != null)
			{
				assertEquals(row[0], named.categoryKey, target.categoryKey);
			}
		}
		assertEquals(NO_PAGE, unknown);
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
	}

	private static void assertTarget(Set<String> pages, String query, String page, String boss)
	{
		KillClogChatCommand.ClogTarget target = KillClogChatCommand.resolvePage(query, pages);
		assertNotNull(query, target);
		assertEquals(query, page, target.categoryKey);
		assertEquals(query, boss, target.boss);
	}
}
