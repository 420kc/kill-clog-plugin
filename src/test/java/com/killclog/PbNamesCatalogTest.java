package com.killclog;

import static org.junit.Assert.assertEquals;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.Test;

/**
 * pb-names.tsv holds exactly the spellings that reach another boss name: the scroll sections, Lunar Chests, the
 * hiscores' Cal'varion, the chat's Barrows chest and the NPCs an encounter's loot is credited to.
 */
public class PbNamesCatalogTest
{
	@Test
	public void everyRenameLandsOnVanillasStoreName()
	{
		Map<String, String> golden = new LinkedHashMap<>();
		golden.put("tzhaar fight cave", "tztok-jad");
		golden.put("inferno", "tzkal-zuk");
		golden.put("fortis colosseum", "sol heredit");
		golden.put("lunar chests", "lunar chest");
		golden.put("cal'varion", "calvar'ion");
		golden.put("barrows chest", "barrows chests");
		golden.put("doom", "doom of mokhaiotl");
		golden.put("chambers of xeric - challenge mode", "chambers of xeric challenge mode");
		golden.put("theatre of blood - hard mode", "theatre of blood hard mode");
		golden.put("theatre of blood - entry mode", "theatre of blood entry mode");
		golden.put("theatre of blood - story mode", "theatre of blood entry mode");
		golden.put("tombs of amascut - entry", "tombs of amascut entry mode");
		golden.put("tombs of amascut - expert", "tombs of amascut expert mode");
		golden.put("dusk", "grotesque guardians");
		golden.put("branda the fire queen", "royal titans");
		golden.put("eldric the ice king", "royal titans");

		Map<String, String> catalog = new LinkedHashMap<>();
		for (String[] row : CatalogTsv.rows(PersonalBests.class, "pb-names.tsv", 2))
		{
			catalog.put(row[0], row[1]);
		}
		assertEquals(golden, catalog);
		golden.forEach((section, store) -> assertEquals(store, AdvLogPbs.canonicalSection(section)));
	}
}
