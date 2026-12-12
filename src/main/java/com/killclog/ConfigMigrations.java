package com.killclog;

import java.util.function.*;
import net.runelite.client.config.ConfigManager;

/** One-time moves of saved settings whose shape changed between releases. */
final class ConfigMigrations
{
	private static final String GROUP = "killclog";

	private ConfigMigrations()
	{
	}

	static void run(ConfigManager configManager)
	{
		moveKey(configManager, "skillCompletionColor", "skillColorMode", SkillColorMode::fromLegacyCompletionColor);
		skillLocation(configManager);
		// "Wiki Links" became "Card Links", with a shift-click choice: a player who turned links off keeps them off.
		moveKey(configManager, "wikiItemLinks", "cardLinks", legacy -> "false".equals(legacy) ? CardLinks.OFF : null);
		characterCredentials(configManager);
	}

	/** A character request proves its account by its hash since 2.7.0, so the installation credentials kept go. */
	private static void characterCredentials(ConfigManager configManager)
	{
		String group = "killclog-profile-appearance";
		for (String key : configManager.getConfigurationKeys(group + "."))
		{
			configManager.unsetConfiguration(group, key.substring(group.length() + 1));
		}
	}

	/**
	 * A renamed setting: the legacy key's value, mapped, fills the new key unless the player set it already (null
	 * maps to nothing), and the legacy key goes.
	 */
	private static void moveKey(ConfigManager configManager, String legacyKey, String key, Function<String, Object> value)
	{
		String legacy = configManager.getConfiguration(GROUP, legacyKey);
		if (legacy == null)
		{
			return;
		}
		Object moved = value.apply(legacy);
		if (moved != null && configManager.getConfiguration(GROUP, key) == null)
		{
			configManager.setConfiguration(GROUP, key, moved);
		}
		configManager.unsetConfiguration(GROUP, legacyKey);
	}

	/**
	 * "Skill Summary only" hid the skill cells because the summary carried its
	 * own skill grid. The summary is two totals since 2.4.0, so those players
	 * move to the activity tray: still a compact panel, still every skill. A
	 * saved value RuneLite can no longer read would otherwise fall silently to
	 * the main grid.
	 */
	private static void skillLocation(ConfigManager configManager)
	{
		if ("TOOLTIP".equals(configManager.getConfiguration(GROUP, "skillDisplay")))
		{
			configManager.setConfiguration(GROUP, "skillDisplay", SkillDisplay.TRAY);
		}
	}
}
