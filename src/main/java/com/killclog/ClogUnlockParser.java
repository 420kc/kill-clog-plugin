package com.killclog;

import java.util.Locale;
import java.util.regex.*;
import lombok.*;
import net.runelite.client.util.Text;

/**
 * Reads the chat lines a live unlock needs: the game's "New item added to your collection log", the clan broadcast
 * that stands in for a player whose notification is popup-only (carrying the game's obtained and total), and the kill-
 * count lines behind "obtained at N kc".
 */
final class ClogUnlockParser
{
	private static final String COLLECTION_LOG_UNLOCK_PREFIX =
		"New item added to your collection log:";

	// The clan broadcast: "<player> received a new collection log item: <item> (1186/1706)". A player whose
	// notification setting is the popup alone never gets the game message, so the broadcast is the only chat line their
	// own unlock makes. Its counts are the log's obtained and total as of the unlock, which the varp can lag behind.
	private static final Pattern CLAN_BROADCAST_UNLOCK = Pattern.compile(
		"^(.+?) received a new collection log item: (.+?)(?: \\((\\d+)/(\\d+)\\))?$");

	// The game's kill-count message, after RuneLite's own pattern: kills, harvests, laps, completions, successes and
	// "subdued", with their color tags or the lowercase color macros the game began writing in some lines
	// (@mes_hl_red@), before the boss's name too so none is left in it. Each boss's latest one says which kill an item
	// arrived on (LiveClogSync).
	private static final String MACRO = "@[a-z0-9_]+@";
	private static final Pattern KILLCOUNT_MESSAGE = Pattern.compile(
		"Your (?<pre>completion count for |subdued |completed )?(?:<col=[0-9a-f]{6}>|" + MACRO + ")?(?<boss>.+?)(?:</col>)? "
			+ "(?<post>(?:(?:kill|harvest|lap|completion|success|Total Ticket) )?(?:count )?)is: ?"
			+ "(?:<col=[0-9a-f]{6}>|" + MACRO + ")(?<kc>[0-9,]+)</col>");

	// The game's color macros, its names in lowercase, digits and underscores (@mes_hl_red@, @gr1@), which RuneLite's tag
	// stripping leaves in a line. KillLog strips them with this too.
	static final Pattern COLOR_MACRO = Pattern.compile(MACRO);

	@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
	static final class KillContext
	{
		final String boss;
		final int kc;

	}

	/**
	 * Whether a "Your ... is: N" line counts kills: none without a count word ("Your reward is: 1 x Kebab", a random
	 * event's, as RuneLite reads it too), and none for missed clues ("Your missed hard clue count is: 142"). KillLog's
	 * count lines are read by this too.
	 */
	static boolean countsKills(String pre, String post, String boss)
	{
		return (pre != null || !post.isEmpty()) && !boss.toLowerCase(Locale.ROOT).startsWith("missed ");
	}

	static KillContext parseKillCount(String message)
	{
		if (message == null)
		{
			return null;
		}
		Matcher m = KILLCOUNT_MESSAGE.matcher(message);
		if (!m.find())
		{
			return null;
		}
		String boss = plain(m.group("boss"));
		if (!countsKills(m.group("pre"), m.group("post"), boss))
		{
			return null;
		}
		try
		{
			int kc = Integer.parseInt(m.group("kc").replace(",", ""));
			return boss.isEmpty() || kc <= 0 ? null : new KillContext(boss, kc);
		}
		catch (NumberFormatException ignored)
		{
			return null;
		}
	}

	@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
	static final class BroadcastUnlock
	{
		final String playerName;
		final String itemName;
		final int obtained;
		final int total;

	}

	private ClogUnlockParser()
	{
	}

	static BroadcastUnlock parseClanBroadcast(String message)
	{
		if (message == null)
		{
			return null;
		}

		String cleaned = plain(message);
		Matcher m = CLAN_BROADCAST_UNLOCK.matcher(cleaned);
		if (!m.matches())
		{
			return null;
		}

		String itemName = withoutFullStops(m.group(2));
		if (itemName.isEmpty())
		{
			return null;
		}

		int obtained = -1;
		int total = -1;
		try
		{
			if (m.group(3) != null && m.group(4) != null)
			{
				obtained = Integer.parseInt(m.group(3));
				total = Integer.parseInt(m.group(4));
			}
		}
		catch (NumberFormatException ignored)
		{
		}

		return new BroadcastUnlock(m.group(1).trim(), itemName, obtained, total);
	}

	static String parseItemName(String message)
	{
		if (message == null)
		{
			return null;
		}

		String cleaned = plain(message);
		String lower = cleaned.toLowerCase(Locale.ROOT);
		String prefix = COLLECTION_LOG_UNLOCK_PREFIX.toLowerCase(Locale.ROOT);
		int prefixIndex = lower.indexOf(prefix);
		if (prefixIndex < 0)
		{
			return null;
		}

		String itemName = withoutFullStops(cleaned.substring(prefixIndex + COLLECTION_LOG_UNLOCK_PREFIX.length()));
		return itemName.isEmpty() ? null : itemName;
	}

	static String normalizeItemName(String itemName)
	{
		if (itemName == null)
		{
			return "";
		}
		return plain(itemName)
			.toLowerCase(Locale.ROOT)
			.replaceAll("\\s+", " ");
	}

	/**
	 * A chat line as read: no tags and none of the color macros the game writes in some lines (@mes_hl_red@), which
	 * RuneLite's tag stripping leaves; a non-breaking space as a space; trimmed.
	 */
	private static String plain(String text)
	{
		return COLOR_MACRO.matcher(Text.removeTags(text)).replaceAll("").replace((char) 160, ' ').trim();
	}

	private static String withoutFullStops(String itemName)
	{
		String name = itemName.trim();
		while (name.endsWith("."))
		{
			name = name.substring(0, name.length() - 1).trim();
		}
		return name;
	}
}
