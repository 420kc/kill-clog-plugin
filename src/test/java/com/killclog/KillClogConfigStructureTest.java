package com.killclog;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class KillClogConfigStructureTest
{
	private static final Set<String> PRE_220_KEYS = Set.of(
		"autoLookupOnLogin", "playerMenuLookup", "menuLabel",
		"menuOnPlayers", "menuOnFriendsList", "menuOnIgnoreList",
		"menuOnClanList", "menuOnGuestClanList", "menuOnChatChannels",
		"menuOnChat", "menuOnPrivateMessages", "menuOnGroupIronman",
		"tooltipMode", "hoverStyle", "virtualLevels", "cardLinks",
		"chatNewClogMessages", "showChatEmojis", "showTooltipKc",
		"showTooltipPb", "showTooltipRank", "completionistHighlighter",
		"infoBarColor", "completedClogColor", "missing1Color",
		"inProgressClogColor", "emptyClogColor", "activitiesExpanded",
		"bossListView", "seenSelfGreeting", "killclogSync", "characterModel");

	@Test
	public void reorganizationPreservesEveryExpectedSetting()
	{
		Set<String> keys = Arrays.stream(KillClogConfig.class.getDeclaredMethods())
			.map(method -> method.getAnnotation(ConfigItem.class))
			.filter(item -> item != null)
			.map(ConfigItem::keyName)
			.collect(Collectors.toSet());

		Set<String> expected = new java.util.HashSet<>(PRE_220_KEYS);
		expected.add("enableComparison");
		expected.add("skillDisplay");
		expected.add("skillLevelColor");
		expected.add("skillColorMode");
		expected.add("enableSkillClogs");
		expected.add("silentAutomaticSync");
		expected.add("automaticSync");
		expected.add("showLeaderboardSelector");
		expected.add("cardLabelColor");
		expected.add("cardValueColor");
		expected.add("cardDividerColor");
		expected.add("cardBackgroundColor");
		expected.add("cardBorderColor");
		expected.add("cardScrollbarColor");
		expected.add("shareClan");
		expected.add("sidebarPriority");
		expected.add("activityTrayToggle");
		assertEquals(expected, keys);
	}

	@Test
	public void theTrayDividerToggleIsOffByDefaultUnderGeneral() throws Exception
	{
		assertFalse("the tray stays open until a player opts into closing it", new KillClogConfig()
		{
		}.activityTrayToggle());
		ConfigItem item = KillClogConfig.class.getDeclaredMethod("activityTrayToggle")
			.getAnnotation(ConfigItem.class);
		assertEquals("Activity Tray Divider Toggle", item.name());
		assertEquals("Open/close the activity tray by clicking the divider. When disabled, the tray stays open.",
			item.description());
		assertEquals(Arrays.asList("autoLookupOnLogin", "enableComparison", "showLeaderboardSelector",
			"activityTrayToggle", "sidebarPriority", "chatNewClogMessages", "showChatEmojis"),
			keysInSection(KillClogConfig.generalSection));
	}

	@Test
	public void syncFeedbackDefaultsAreQuietAndLiveUnderKillclog() throws Exception
	{
		KillClogConfig defaults = new KillClogConfig()
		{
		};
		assertTrue(defaults.silentAutomaticSync());
		assertTrue(defaults.automaticSync());
		assertEquals(KillClogConfig.killclogSection,
			KillClogConfig.class.getDeclaredMethod("silentAutomaticSync")
				.getAnnotation(ConfigItem.class).section());
		assertEquals(Arrays.asList("killclogSync", "automaticSync", "silentAutomaticSync", "characterModel", "shareClan"),
			keysInSection(KillClogConfig.killclogSection));
		assertTrue("your clan is shared until you turn it off", defaults.shareClan());
	}

	@Test
	public void characterPublishLabelDescribesTheManualButton() throws Exception
	{
		ConfigItem item = KillClogConfig.class.getDeclaredMethod("characterModel")
			.getAnnotation(ConfigItem.class);
		assertEquals("characterModel", item.keyName());
		assertEquals("Publish Character Model", item.name());
		assertEquals("Needs Sync Collection Log. Adds a button beside the chalice that publishes "
			+ "your current look and follower when you click it. Main game only.", item.description());
		KillClogConfig defaults = new KillClogConfig()
		{
		};
		assertFalse(defaults.characterModel());
		assertFalse(defaults.killclogSync());
	}

	@Test
	public void comparisonSettingIsDefaultOnUnderGeneral() throws Exception
	{
		KillClogConfig defaults = new KillClogConfig()
		{
		};
		assertTrue(defaults.enableComparison());
		ConfigItem item = KillClogConfig.class.getDeclaredMethod("enableComparison")
			.getAnnotation(ConfigItem.class);
		assertEquals(KillClogConfig.generalSection, item.section());
	}

	@Test
	public void leaderboardSelectorIsOptionalAndUnderGeneral() throws Exception
	{
		assertFalse(new KillClogConfig()
		{
		}.showLeaderboardSelector());
		ConfigItem item = KillClogConfig.class.getDeclaredMethod("showLeaderboardSelector")
			.getAnnotation(ConfigItem.class);
		assertEquals(KillClogConfig.generalSection, item.section());
		assertEquals("Show Leaderboard Selector", item.name());
	}

	@Test
	public void sidebarPriorityKeepsTodaysPlaceUnderGeneral() throws Exception
	{
		assertEquals("the priority Kill Clog always had, so nobody's sidebar moves", 6, new KillClogConfig()
		{
		}.sidebarPriority());
		ConfigItem item = KillClogConfig.class.getDeclaredMethod("sidebarPriority")
			.getAnnotation(ConfigItem.class);
		assertEquals(KillClogConfig.generalSection, item.section());
		assertEquals("Sidebar Priority", item.name());
	}

	@Test
	public void chatEmojiDescriptionListsEverySupportedToken() throws Exception
	{
		ConfigItem item = KillClogConfig.class.getDeclaredMethod("showChatEmojis")
			.getAnnotation(ConfigItem.class);
		assertEquals("Show Kill Clog's emojis in chat: :killclog: :rune: :dragon: :gilded: :clog: :green:",
			item.description());
		assertEquals(KillClogConfig.generalSection, item.section());
	}

	@Test
	public void everyVisibleSettingLivesInACollapsibleSection()
	{
		for (Method method : KillClogConfig.class.getDeclaredMethods())
		{
			ConfigItem item = method.getAnnotation(ConfigItem.class);
			if (item != null && !item.hidden())
			{
				assertFalse(item.keyName() + " is loose in the settings pane",
					item.section().isEmpty());
			}
		}
	}

	@Test
	public void collapsedSectionsFollowProductOrder()
	{
		List<String> sectionNames = Arrays.stream(KillClogConfig.class.getDeclaredFields())
			.map(field -> field.getAnnotation(ConfigSection.class))
			.filter(section -> section != null)
			.sorted(Comparator.comparingInt(ConfigSection::position))
			.map(ConfigSection::name)
			.collect(Collectors.toList());

		assertEquals(Arrays.asList("Kill Clog Web Sync", "General", "Card Settings",
			"Right-Click Menu", "Skills", "Progress Highlighter"), sectionNames);
	}

	@Test
	public void allModalControlsShareOneSection() throws Exception
	{
		assertEquals(Arrays.asList("tooltipMode", "hoverStyle", "cardLinks",
			"showTooltipKc", "showTooltipPb", "showTooltipRank", "cardLabelColor", "cardValueColor", "cardDividerColor",
			"cardBackgroundColor", "cardBorderColor", "cardScrollbarColor"), keysInSection(KillClogConfig.modalAppearanceSection));
		assertEquals("Card Activation", KillClogConfig.class.getDeclaredMethod("tooltipMode")
			.getAnnotation(ConfigItem.class).name());

		KillClogConfig defaults = new KillClogConfig()
		{
		};
		assertEquals(TooltipMode.HOVER, defaults.tooltipMode());
		assertEquals(HoverStyle.TINT, defaults.hoverStyle());
		assertEquals(CardLinks.ON, defaults.cardLinks());
		assertTrue(defaults.showTooltipKc());
		assertTrue(defaults.showTooltipPb());
		assertTrue(defaults.showTooltipRank());
		// The cards' colors are the game's until a player picks their own.
		assertEquals(NativeTooltip.OSRS_ORANGE, defaults.cardLabelColor());
		assertEquals(java.awt.Color.WHITE, defaults.cardValueColor());
		assertEquals(NativeTooltip.DIVIDER, defaults.cardDividerColor());
		// The background and border at their defaults keep the sprites (CardColorsTest).
		assertEquals(NativeTooltip.FALLBACK_BG, defaults.cardBackgroundColor());
		assertEquals(NativeTooltip.BORDER_MID, defaults.cardBorderColor());
	}

	@Test
	public void theLookupOptionAndItsLabelLeadTheRightClickMenu()
	{
		// 2.8.0: the lookup option joined the menus it appears in.
		assertEquals(Arrays.asList("playerMenuLookup", "menuLabel"),
			keysInSection(KillClogConfig.menuLocationsSection).subList(0, 2));
	}

	private static List<String> keysInSection(String section)
	{
		return Arrays.stream(KillClogConfig.class.getDeclaredMethods())
			.map(method -> method.getAnnotation(ConfigItem.class))
			.filter(item -> item != null && section.equals(item.section()))
			.sorted(Comparator.comparingInt(ConfigItem::position))
			.map(ConfigItem::keyName)
			.collect(Collectors.toList());
	}

	@Test
	public void skillSettingsShareDedicatedSection() throws Exception
	{
		for (String methodName : Arrays.asList(
			"skillDisplay", "virtualLevels", "skillLevelColor", "skillColorMode"))
		{
			ConfigItem item = KillClogConfig.class.getDeclaredMethod(methodName)
				.getAnnotation(ConfigItem.class);
			assertEquals(KillClogConfig.skillsSection, item.section());
		}
	}

	@Test
	public void skillClogsToggleIsDefaultOnAndAboveWhatDependsOnIt() throws Exception
	{
		ConfigItem item = KillClogConfig.class.getDeclaredMethod("enableSkillClogs")
			.getAnnotation(ConfigItem.class);
		assertEquals("Enable Skill Clogs", item.name());
		assertEquals("Show Skill Clog items in skill cards. When off, skills show "
			+ "level, XP, rank, and XP to level only", item.description());
		assertEquals(Arrays.asList("skillDisplay", "enableSkillClogs", "virtualLevels",
			"skillColorMode", "skillLevelColor"), keysInSection(KillClogConfig.skillsSection));
		assertTrue(new KillClogConfig()
		{
		}.enableSkillClogs());
	}

	@Test
	public void skillLocationKeepsEstablishedConfigKeyAndClearLabels() throws Exception
	{
		ConfigItem item = KillClogConfig.class.getDeclaredMethod("skillDisplay")
			.getAnnotation(ConfigItem.class);
		assertEquals("skillDisplay", item.keyName());
		assertEquals("Skill Location", item.name());
		assertEquals(2, SkillDisplay.values().length);
		assertEquals("Main Grid", SkillDisplay.FIXED.toString());
		assertEquals("Activity Tray", SkillDisplay.TRAY.toString());
		KillClogConfig defaults = new KillClogConfig()
		{
		};
		assertEquals(SkillDisplay.FIXED, defaults.skillDisplay());
		assertEquals(SkillColorMode.CLOG_PROGRESSION, defaults.skillColorMode());
		assertEquals("Level Progression", SkillColorMode.LEVEL_COMPLETION.toString());
		assertEquals("Clog Progression", SkillColorMode.CLOG_PROGRESSION.toString());
		assertEquals("Skill Color", SkillColorMode.SKILL_COLOR.toString());
	}
}
