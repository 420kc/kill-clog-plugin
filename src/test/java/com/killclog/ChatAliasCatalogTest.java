package com.killclog;

import java.util.HashMap;
import java.util.Map;
import net.runelite.client.hiscore.HiscoreSkill;
import org.junit.Test;
import static org.junit.Assert.assertEquals;

/**
 * Pins the chat alias catalogs to the exact tables the plugin shipped through
 * 2.3.0, when they lived in KillClogChatCommand itself. The golden copies below
 * are verbatim; any drift in the bundled TSVs or their loaders fails here.
 *
 * These goldens are drift alarms, not invariants: a deliberate catalog edit
 * updates the golden alongside it in the same commit.
 */
public class ChatAliasCatalogTest
{
	@Test
	public void bossAliasesMatchGoldenTable()
	{
		Map<String, String> golden = new HashMap<>();
		String[] canon = {
			"Abyssal Sire", "Alchemical Hydra", "Amoxliatl", "Araxxor", "Artio",
			"Barrows Chests", "Brutus", "Bryophyta", "Callisto", "Cal'varion", "Cerberus",
			"Chambers of Xeric", "Chambers of Xeric: Challenge Mode", "Chaos Elemental",
			"Chaos Fanatic", "Commander Zilyana", "Corporeal Beast", "Crazy Archaeologist",
			"Dagannoth Prime", "Dagannoth Rex", "Dagannoth Supreme", "Deranged Archaeologist",
			"Doom of Mokhaiotl", "Duke Sucellus", "The Fractured Archive", "General Graardor", "Giant Mole",
			"Grotesque Guardians", "Hespori", "Kalphite Queen", "King Black Dragon", "Kraken",
			"Kree'Arra", "K'ril Tsutsaroth", "Lunar Chests", "Mad Angel", "Maggot King",
			"Mimic", "Nex", "Nightmare", "Phosani's Nightmare", "Obor", "Phantom Muspah",
			"Sarachnis", "Scorpia", "Scurrius", "Shellbane Gryphon", "Skotizo", "Sol Heredit",
			"Spindel", "Tempoross", "The Gauntlet", "The Corrupted Gauntlet", "The Hueycoatl",
			"The Leviathan", "The Royal Titans", "The Whisperer", "Theatre of Blood",
			"Theatre of Blood: Hard Mode", "Thermonuclear Smoke Devil", "Tombs of Amascut",
			"Tombs of Amascut: Expert Mode", "TzKal-Zuk", "TzTok-Jad", "Vardorvis",
			"Venenatis", "Vet'ion", "Vorkath", "Wintertodt", "Yama", "Zalcano", "Zulrah",
		};
		for (String c : canon)
		{
			golden.put(KillClogChatCommand.normalize(c), c);
		}
		golden.put("vork", "Vorkath");
		golden.put("bandos", "General Graardor");
		golden.put("graardor", "General Graardor");
		golden.put("sara", "Commander Zilyana");
		golden.put("zilyana", "Commander Zilyana");
		golden.put("zammy", "K'ril Tsutsaroth");
		golden.put("kril", "K'ril Tsutsaroth");
		golden.put("arma", "Kree'Arra");
		golden.put("kree", "Kree'Arra");
		golden.put("kreearra", "Kree'Arra");
		golden.put("corp", "Corporeal Beast");
		golden.put("kbd", "King Black Dragon");
		golden.put("kq", "Kalphite Queen");
		golden.put("mole", "Giant Mole");
		golden.put("thermy", "Thermonuclear Smoke Devil");
		golden.put("smoke devil", "Thermonuclear Smoke Devil");
		golden.put("cerb", "Cerberus");
		golden.put("vard", "Vardorvis");
		golden.put("duke", "Duke Sucellus");
		golden.put("whisp", "The Whisperer");
		golden.put("whisperer", "The Whisperer");
		golden.put("levi", "The Leviathan");
		golden.put("leviathan", "The Leviathan");
		golden.put("muspah", "Phantom Muspah");
		golden.put("phosani", "Phosani's Nightmare");
		golden.put("doom", "Doom of Mokhaiotl");
		golden.put("mokhaiotl", "Doom of Mokhaiotl");
		golden.put("amox", "Amoxliatl");
		golden.put("arax", "Araxxor");
		golden.put("huey", "The Hueycoatl");
		golden.put("hueycoatl", "The Hueycoatl");
		golden.put("titans", "The Royal Titans");
		golden.put("royal titans", "The Royal Titans");
		golden.put("gauntlet", "The Gauntlet");
		golden.put("cg", "The Corrupted Gauntlet");
		golden.put("corrupted gauntlet", "The Corrupted Gauntlet");
		golden.put("jad", "TzTok-Jad");
		golden.put("zuk", "TzKal-Zuk");
		golden.put("inferno", "TzKal-Zuk");
		golden.put("sire", "Abyssal Sire");
		golden.put("hydra", "Alchemical Hydra");
		golden.put("scur", "Scurrius");
		golden.put("scurrius", "Scurrius");
		golden.put("sara mage", "Sarachnis");
		golden.put("sarachnis", "Sarachnis");
		golden.put("cox", "Chambers of Xeric");
		golden.put("raids", "Chambers of Xeric");
		golden.put("cm", "Chambers of Xeric: Challenge Mode");
		golden.put("toa", "Tombs of Amascut");
		golden.put("tombs", "Tombs of Amascut");
		golden.put("expert", "Tombs of Amascut: Expert Mode");
		golden.put("toa expert", "Tombs of Amascut: Expert Mode");
		golden.put("tob", "Theatre of Blood");
		golden.put("hmt", "Theatre of Blood: Hard Mode");
		golden.put("tfa", "The Fractured Archive");
		golden.put("archive", "The Fractured Archive");
		golden.put("prime", "Dagannoth Prime");
		golden.put("rex", "Dagannoth Rex");
		golden.put("supreme", "Dagannoth Supreme");
		golden.put("vetion", "Vet'ion");
		golden.put("calvarion", "Cal'varion");
		golden.put("chaos ele", "Chaos Elemental");
		golden.put("chaos fan", "Chaos Fanatic");
		golden.put("crazy arch", "Crazy Archaeologist");
		golden.put("deranged arch", "Deranged Archaeologist");
		golden.put("grotesque", "Grotesque Guardians");
		golden.put("gg", "Grotesque Guardians");
		golden.put("shellbane", "Shellbane Gryphon");
		golden.put("sol", "Sol Heredit");
		golden.put("colosseum", "Sol Heredit");
		golden.put("barrows", "Barrows Chests");
		golden.put("lunar", "Lunar Chests");
		golden.put("moons", "Lunar Chests");
		golden.put("mad angel", "Mad Angel");
		golden.put("angel", "Mad Angel");
		golden.put("maggot", "Maggot King");
		golden.put("mk", "Maggot King");
		golden.put("perilous", "Lunar Chests");
		golden.put("perilous moons", "Lunar Chests");
		golden.put("nightmare", "Nightmare");
		golden.put("nm", "Nightmare");
		golden.put("pnm", "Phosani's Nightmare");
		golden.put("vorky", "Vorkath");
		golden.put("bryo", "Bryophyta");
		golden.put("hesp", "Hespori");
		golden.put("wt", "Wintertodt");
		golden.put("winter", "Wintertodt");
		golden.put("zal", "Zalcano");
		golden.put("tempo", "Tempoross");
		golden.put("krak", "Kraken");
		golden.put("abby", "Abyssal Sire");
		golden.put("ele", "Chaos Elemental");
		golden.put("fan", "Chaos Fanatic");
		golden.put("ven", "Venenatis");
		golden.put("venom", "Venenatis");
		golden.put("vet", "Vet'ion");
		golden.put("calv", "Cal'varion");
		golden.put("calli", "Callisto");
		golden.put("art", "Artio");
		golden.put("spin", "Spindel");

		// RuneLite's own shorthand (RuneLiteShorthandsTest walks its table).
		golden.put("tzhaar fight cave", "TzTok-Jad");
		golden.put("dusk", "Grotesque Guardians");
		golden.put("dawn", "Grotesque Guardians");
		golden.put("gargs", "Grotesque Guardians");
		golden.put("ggs", "Grotesque Guardians");
		golden.put("vene", "Venenatis");
		golden.put("saradomin", "Commander Zilyana");
		golden.put("zily", "Commander Zilyana");
		golden.put("zamorak", "K'ril Tsutsaroth");
		golden.put("armadyl", "Kree'Arra");
		golden.put("bando", "General Graardor");
		golden.put("xeric", "Chambers of Xeric");
		golden.put("chambers", "Chambers of Xeric");
		golden.put("olm", "Chambers of Xeric");
		golden.put("cox 1", "Chambers of Xeric");
		golden.put("cox solo", "Chambers of Xeric");
		golden.put("cox 2", "Chambers of Xeric");
		golden.put("cox duo", "Chambers of Xeric");
		golden.put("cox 3", "Chambers of Xeric");
		golden.put("cox 4", "Chambers of Xeric");
		golden.put("cox 5", "Chambers of Xeric");
		golden.put("cox 6", "Chambers of Xeric");
		golden.put("cox 7", "Chambers of Xeric");
		golden.put("cox 8", "Chambers of Xeric");
		golden.put("cox 9", "Chambers of Xeric");
		golden.put("cox 10", "Chambers of Xeric");
		golden.put("cox 11 15", "Chambers of Xeric");
		golden.put("cox 11", "Chambers of Xeric");
		golden.put("cox 12", "Chambers of Xeric");
		golden.put("cox 13", "Chambers of Xeric");
		golden.put("cox 14", "Chambers of Xeric");
		golden.put("cox 15", "Chambers of Xeric");
		golden.put("cox 16 23", "Chambers of Xeric");
		golden.put("cox 16", "Chambers of Xeric");
		golden.put("cox 17", "Chambers of Xeric");
		golden.put("cox 18", "Chambers of Xeric");
		golden.put("cox 19", "Chambers of Xeric");
		golden.put("cox 20", "Chambers of Xeric");
		golden.put("cox 21", "Chambers of Xeric");
		golden.put("cox 22", "Chambers of Xeric");
		golden.put("cox 23", "Chambers of Xeric");
		golden.put("cox 24", "Chambers of Xeric");
		golden.put("cox cm", "Chambers of Xeric: Challenge Mode");
		golden.put("xeric cm", "Chambers of Xeric: Challenge Mode");
		golden.put("chambers cm", "Chambers of Xeric: Challenge Mode");
		golden.put("olm cm", "Chambers of Xeric: Challenge Mode");
		golden.put("raids cm", "Chambers of Xeric: Challenge Mode");
		golden.put("cox cm 1", "Chambers of Xeric: Challenge Mode");
		golden.put("cox cm solo", "Chambers of Xeric: Challenge Mode");
		golden.put("cox cm 2", "Chambers of Xeric: Challenge Mode");
		golden.put("cox cm duo", "Chambers of Xeric: Challenge Mode");
		golden.put("cox cm 3", "Chambers of Xeric: Challenge Mode");
		golden.put("cox cm 4", "Chambers of Xeric: Challenge Mode");
		golden.put("cox cm 5", "Chambers of Xeric: Challenge Mode");
		golden.put("cox cm 6", "Chambers of Xeric: Challenge Mode");
		golden.put("cox cm 7", "Chambers of Xeric: Challenge Mode");
		golden.put("cox cm 8", "Chambers of Xeric: Challenge Mode");
		golden.put("cox cm 9", "Chambers of Xeric: Challenge Mode");
		golden.put("cox cm 10", "Chambers of Xeric: Challenge Mode");
		golden.put("cox cm 11 15", "Chambers of Xeric: Challenge Mode");
		golden.put("cox cm 11", "Chambers of Xeric: Challenge Mode");
		golden.put("cox cm 12", "Chambers of Xeric: Challenge Mode");
		golden.put("cox cm 13", "Chambers of Xeric: Challenge Mode");
		golden.put("cox cm 14", "Chambers of Xeric: Challenge Mode");
		golden.put("cox cm 15", "Chambers of Xeric: Challenge Mode");
		golden.put("cox cm 16 23", "Chambers of Xeric: Challenge Mode");
		golden.put("cox cm 16", "Chambers of Xeric: Challenge Mode");
		golden.put("cox cm 17", "Chambers of Xeric: Challenge Mode");
		golden.put("cox cm 18", "Chambers of Xeric: Challenge Mode");
		golden.put("cox cm 19", "Chambers of Xeric: Challenge Mode");
		golden.put("cox cm 20", "Chambers of Xeric: Challenge Mode");
		golden.put("cox cm 21", "Chambers of Xeric: Challenge Mode");
		golden.put("cox cm 22", "Chambers of Xeric: Challenge Mode");
		golden.put("cox cm 23", "Chambers of Xeric: Challenge Mode");
		golden.put("cox cm 24", "Chambers of Xeric: Challenge Mode");
		golden.put("theatre", "Theatre of Blood");
		golden.put("verzik", "Theatre of Blood");
		golden.put("verzik vitur", "Theatre of Blood");
		golden.put("raids 2", "Theatre of Blood");
		golden.put("tob 1", "Theatre of Blood");
		golden.put("tob solo", "Theatre of Blood");
		golden.put("tob 2", "Theatre of Blood");
		golden.put("tob duo", "Theatre of Blood");
		golden.put("tob 3", "Theatre of Blood");
		golden.put("tob 4", "Theatre of Blood");
		golden.put("tob 5", "Theatre of Blood");
		golden.put("tob cm", "Theatre of Blood: Hard Mode");
		golden.put("tob hm", "Theatre of Blood: Hard Mode");
		golden.put("tob hard mode", "Theatre of Blood: Hard Mode");
		golden.put("tob hard", "Theatre of Blood: Hard Mode");
		golden.put("hmt 1", "Theatre of Blood: Hard Mode");
		golden.put("hmt solo", "Theatre of Blood: Hard Mode");
		golden.put("hmt 2", "Theatre of Blood: Hard Mode");
		golden.put("hmt duo", "Theatre of Blood: Hard Mode");
		golden.put("hmt 3", "Theatre of Blood: Hard Mode");
		golden.put("hmt 4", "Theatre of Blood: Hard Mode");
		golden.put("hmt 5", "Theatre of Blood: Hard Mode");
		golden.put("amascut", "Tombs of Amascut");
		golden.put("warden", "Tombs of Amascut");
		golden.put("wardens", "Tombs of Amascut");
		golden.put("raids 3", "Tombs of Amascut");
		golden.put("toa 1", "Tombs of Amascut");
		golden.put("toa solo", "Tombs of Amascut");
		golden.put("toa 2", "Tombs of Amascut");
		golden.put("toa duo", "Tombs of Amascut");
		golden.put("toa 3", "Tombs of Amascut");
		golden.put("toa 4", "Tombs of Amascut");
		golden.put("toa 5", "Tombs of Amascut");
		golden.put("toa 6", "Tombs of Amascut");
		golden.put("toa 7", "Tombs of Amascut");
		golden.put("toa 8", "Tombs of Amascut");
		golden.put("tombs of amascut expert", "Tombs of Amascut: Expert Mode");
		golden.put("toa expert mode", "Tombs of Amascut: Expert Mode");
		golden.put("toa expert 1", "Tombs of Amascut: Expert Mode");
		golden.put("toa expert solo", "Tombs of Amascut: Expert Mode");
		golden.put("toa expert 2", "Tombs of Amascut: Expert Mode");
		golden.put("toa expert duo", "Tombs of Amascut: Expert Mode");
		golden.put("toa expert 3", "Tombs of Amascut: Expert Mode");
		golden.put("toa expert 4", "Tombs of Amascut: Expert Mode");
		golden.put("toa expert 5", "Tombs of Amascut: Expert Mode");
		golden.put("toa expert 6", "Tombs of Amascut: Expert Mode");
		golden.put("toa expert 7", "Tombs of Amascut: Expert Mode");
		golden.put("toa expert 8", "Tombs of Amascut: Expert Mode");
		golden.put("gaunt", "The Gauntlet");
		golden.put("cgaunt", "The Corrupted Gauntlet");
		golden.put("cgauntlet", "The Corrupted Gauntlet");
		golden.put("tnm", "Nightmare");
		golden.put("nmare", "Nightmare");
		golden.put("phosanis", "Phosani's Nightmare");
		golden.put("phosani nm", "Phosani's Nightmare");
		golden.put("phosani nightmare", "Phosani's Nightmare");
		golden.put("fishingtodt", "Tempoross");
		golden.put("fishtodt", "Tempoross");
		golden.put("phantom", "Phantom Muspah");
		golden.put("pm", "Phantom Muspah");
		golden.put("wisp", "The Whisperer");
		golden.put("leviathan awakened", "The Leviathan");
		golden.put("the leviathan awakened", "The Leviathan");
		golden.put("levi awakened", "The Leviathan");
		golden.put("duke sucellus awakened", "Duke Sucellus");
		golden.put("duke awakened", "Duke Sucellus");
		golden.put("whisperer awakened", "The Whisperer");
		golden.put("the whisperer awakened", "The Whisperer");
		golden.put("whisp awakened", "The Whisperer");
		golden.put("wisp awakened", "The Whisperer");
		golden.put("vardorvis awakened", "Vardorvis");
		golden.put("vard awakened", "Vardorvis");
		golden.put("perilous moon", "Lunar Chests");
		golden.put("colo", "Sol Heredit");
		golden.put("dom", "Doom of Mokhaiotl");
		golden.put("chambers of xeric solo", "Chambers of Xeric");
		golden.put("chambers of xeric 2 players", "Chambers of Xeric");
		golden.put("chambers of xeric 3 players", "Chambers of Xeric");
		golden.put("chambers of xeric 4 players", "Chambers of Xeric");
		golden.put("chambers of xeric 5 players", "Chambers of Xeric");
		golden.put("chambers of xeric 6 players", "Chambers of Xeric");
		golden.put("chambers of xeric 7 players", "Chambers of Xeric");
		golden.put("chambers of xeric 8 players", "Chambers of Xeric");
		golden.put("chambers of xeric 9 players", "Chambers of Xeric");
		golden.put("chambers of xeric 10 players", "Chambers of Xeric");
		golden.put("chambers of xeric 11 15 players", "Chambers of Xeric");
		golden.put("chambers of xeric 16 23 players", "Chambers of Xeric");
		golden.put("chambers of xeric 24 players", "Chambers of Xeric");
		golden.put("chambers of xeric challenge mode solo", "Chambers of Xeric: Challenge Mode");
		golden.put("chambers of xeric challenge mode 2 players", "Chambers of Xeric: Challenge Mode");
		golden.put("chambers of xeric challenge mode 3 players", "Chambers of Xeric: Challenge Mode");
		golden.put("chambers of xeric challenge mode 4 players", "Chambers of Xeric: Challenge Mode");
		golden.put("chambers of xeric challenge mode 5 players", "Chambers of Xeric: Challenge Mode");
		golden.put("chambers of xeric challenge mode 6 players", "Chambers of Xeric: Challenge Mode");
		golden.put("chambers of xeric challenge mode 7 players", "Chambers of Xeric: Challenge Mode");
		golden.put("chambers of xeric challenge mode 8 players", "Chambers of Xeric: Challenge Mode");
		golden.put("chambers of xeric challenge mode 9 players", "Chambers of Xeric: Challenge Mode");
		golden.put("chambers of xeric challenge mode 10 players", "Chambers of Xeric: Challenge Mode");
		golden.put("chambers of xeric challenge mode 11 15 players", "Chambers of Xeric: Challenge Mode");
		golden.put("chambers of xeric challenge mode 16 23 players", "Chambers of Xeric: Challenge Mode");
		golden.put("chambers of xeric challenge mode 24 players", "Chambers of Xeric: Challenge Mode");
		golden.put("theatre of blood solo", "Theatre of Blood");
		golden.put("theatre of blood 2 players", "Theatre of Blood");
		golden.put("theatre of blood 3 players", "Theatre of Blood");
		golden.put("theatre of blood 4 players", "Theatre of Blood");
		golden.put("theatre of blood 5 players", "Theatre of Blood");
		golden.put("theatre of blood hard mode solo", "Theatre of Blood: Hard Mode");
		golden.put("theatre of blood hard mode 2 players", "Theatre of Blood: Hard Mode");
		golden.put("theatre of blood hard mode 3 players", "Theatre of Blood: Hard Mode");
		golden.put("theatre of blood hard mode 4 players", "Theatre of Blood: Hard Mode");
		golden.put("theatre of blood hard mode 5 players", "Theatre of Blood: Hard Mode");
		golden.put("tombs of amascut solo", "Tombs of Amascut");
		golden.put("tombs of amascut 2 players", "Tombs of Amascut");
		golden.put("tombs of amascut 3 players", "Tombs of Amascut");
		golden.put("tombs of amascut 4 players", "Tombs of Amascut");
		golden.put("tombs of amascut 5 players", "Tombs of Amascut");
		golden.put("tombs of amascut 6 players", "Tombs of Amascut");
		golden.put("tombs of amascut 7 players", "Tombs of Amascut");
		golden.put("tombs of amascut 8 players", "Tombs of Amascut");
		golden.put("tombs of amascut expert mode solo", "Tombs of Amascut: Expert Mode");
		golden.put("tombs of amascut expert mode 2 players", "Tombs of Amascut: Expert Mode");
		golden.put("tombs of amascut expert mode 3 players", "Tombs of Amascut: Expert Mode");
		golden.put("tombs of amascut expert mode 4 players", "Tombs of Amascut: Expert Mode");
		golden.put("tombs of amascut expert mode 5 players", "Tombs of Amascut: Expert Mode");
		golden.put("tombs of amascut expert mode 6 players", "Tombs of Amascut: Expert Mode");
		golden.put("tombs of amascut expert mode 7 players", "Tombs of Amascut: Expert Mode");
		golden.put("tombs of amascut expert mode 8 players", "Tombs of Amascut: Expert Mode");
		golden.put("fractured archive", "The Fractured Archive");
		golden.put("lunar chest", "Lunar Chests");
		assertEquals(golden, KillClogChatCommand.aliases());
	}

	@Test
	public void clueAliasesMatchGoldenTable()
	{
		int golden = 0;
		golden += assertClueTier("Beginner Treasure Trails", HiscoreSkill.CLUE_SCROLL_BEGINNER,
			"beginner treasure trails", "begs", "beg clues", "beginners", "beginner clues",
			"beginner clue", "clues beg", "clues beginner", "clue beg", "clue beginner");
		golden += assertClueTier("Easy Treasure Trails", HiscoreSkill.CLUE_SCROLL_EASY,
			"easy treasure trails", "easy clues", "easy clue", "easies", "clues easy",
			"clue easy");
		golden += assertClueTier("Medium Treasure Trails", HiscoreSkill.CLUE_SCROLL_MEDIUM,
			"medium treasure trails", "meds", "med", "mediums", "medium clues", "medium clue",
			"clues med", "clues medium", "clue med", "clue medium");
		golden += assertClueTier("Hard Treasure Trails", HiscoreSkill.CLUE_SCROLL_HARD,
			"hard treasure trails", "hards", "hard clues", "hard clue", "clue hard",
			"clues hard");
		golden += assertClueTier("Elite Treasure Trails", HiscoreSkill.CLUE_SCROLL_ELITE,
			"elite treasure trails", "elites", "elite clues", "elite clue", "clue elite",
			"clues elite");
		golden += assertClueTier("Master Treasure Trails", HiscoreSkill.CLUE_SCROLL_MASTER,
			"master treasure trails", "masters", "master clues", "master clue", "clue master",
			"clues master");

		assertEquals(golden, TestViews.clueAliasCount());
	}

	private static int assertClueTier(String label, HiscoreSkill tier, String... aliases)
	{
		String categoryKey = PanelData.CLUE_CATEGORIES.get(tier);
		for (String alias : aliases)
		{
			assertEquals(alias, categoryKey, TestViews.clueCategory(alias));
			assertEquals(alias, label, TestViews.clueLabel(alias));
		}
		return aliases.length;
	}
}
