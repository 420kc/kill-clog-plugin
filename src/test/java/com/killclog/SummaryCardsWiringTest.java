package com.killclog;

import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import net.runelite.api.Skill;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.SkillIconManager;
import net.runelite.client.game.SpriteManager;
import net.runelite.client.util.AsyncBufferedImage;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentMatchers;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The real panel hands the Player Summary the log's sites and the Combat Profile its cape and Dizana's gear (Dylan
 * 11/14): which gear shows is the rule in LookupQueries, which of it the card is given is the panel's, held here.
 */
public class SummaryCardsWiringTest
{
	// The panel's own Collection Log index, as the plugin hands it over.
	private final ClogIndex index = new ClogIndex();
	private static final String PLAYER = "Seeded Name";
	private final ClogService clogs = mock(ClogService.class);
	private final RuneProfileService runeProfile = mock(RuneProfileService.class);
	private final KillclogService killclog = mock(KillclogService.class);
	private final PlayerPortraits portraits = mock(PlayerPortraits.class);
	private final ConfigManager configManager = mock(ConfigManager.class);
	private KillClogPanel panel;

	@Before
	public void createPanel() throws Exception
	{
		when(clogs.warmCatalog()).thenReturn(new CompletableFuture<>());
		SpriteManager sprites = mock(SpriteManager.class);
		doAnswer(invocation ->
		{
			Consumer<BufferedImage> callback = invocation.getArgument(2);
			callback.accept(new BufferedImage(25, 25, BufferedImage.TYPE_INT_ARGB));
			return null;
		}).when(sprites).getSpriteAsync(anyInt(), anyInt(), ArgumentMatchers.<Consumer<BufferedImage>>any());
		ClientThread clientThread = mock(ClientThread.class);
		ItemManager items = mock(ItemManager.class);
		when(items.getImage(anyInt(), anyInt(), anyBoolean())).thenAnswer(invocation ->
			new AsyncBufferedImage(clientThread, 36, 32, BufferedImage.TYPE_INT_ARGB));
		when(items.getImage(anyInt())).thenAnswer(invocation ->
			new AsyncBufferedImage(clientThread, 36, 32, BufferedImage.TYPE_INT_ARGB));
		SwingUtilities.invokeAndWait(() ->
		{
			panel = new KillClogPanel(mock(HiscoreService.class), clogs, runeProfile, killclog,
				new KillClogConfig()
				{
				}, configManager, sprites, items, clientThread, new SkillIconManager(), portraits, index, new CaTasks());
			// The capes' sprites, as the client thread leaves them once loaded.
			PanelIconCache icons = TestViews.field(panel, "iconCache");
			TestViews.set(icons, "maxCapeTip", new BufferedImage(36, 32, BufferedImage.TYPE_INT_ARGB));
			TestViews.set(icons, "infernalCapeTip", new BufferedImage(36, 32, BufferedImage.TYPE_INT_ARGB));
			TestViews.set(icons, "infernalMaxCapeTip", new BufferedImage(36, 32, BufferedImage.TYPE_INT_ARGB));
		});
	}

	@After
	public void stopPanel() throws Exception
	{
		SwingUtilities.invokeAndWait(panel::shutdown);
	}

	@Test
	public void theCombatSummaryCarriesTheCapeAndDizanasGearByTheRule() throws Exception
	{
		// maxed, an Inferno, a Fortis Colosseum completion, the quiver in the log: what the level row carries.
		assertEquals(List.of(), gear(false, false, 0, false));
		assertEquals(List.of("Dizana's quiver"), gear(false, false, 1, false));
		assertEquals(List.of("Dizana's quiver"), gear(false, false, 0, true));
		assertEquals(List.of("Infernal Cape", "Dizana's quiver"), gear(false, true, 1, false));
		assertEquals(List.of("Maxed"), gear(true, false, 0, false));
		// Maxed, the quiver is Dizana's max cape in the plain max cape's place, beside an infernal max cape.
		assertEquals(List.of("Dizana's max cape"), gear(true, false, 1, false));
		assertEquals(List.of("Dizana's max cape"), gear(true, false, 0, true));
		assertEquals(List.of("Infernal Max Cape", "Dizana's max cape"), gear(true, true, 1, true));
	}

	@Test
	public void theCombatAchievementsRewardLeadsTheCapes() throws Exception
	{
		Map<CombatAchievementTier, Integer> done = new EnumMap<>(CombatAchievementTier.class);
		done.put(CombatAchievementTier.EASY, 41);
		done.put(CombatAchievementTier.MEDIUM, 64);
		done.put(CombatAchievementTier.HARD, 89);
		done.put(CombatAchievementTier.ELITE, 166);
		List<String> gear = combatGear(hiscore(true, true, 1), quiver(PLAYER), CombatAchievementResult.of(done, null));
		assertTrue(gear.get(0), gear.get(0).endsWith(" Combat Achievements"));
		assertEquals(List.of("Infernal Max Cape", "Dizana's max cape"), gear.subList(1, gear.size()));
	}

	// Dylan 12/14: sanguine torva, the ancient blood ornament kit's, shows once each awakened Desert Treasure II boss's
	// kill task is done, beside the Combat Achievements reward and before the capes (Dylan 12/21); a task short, or tasks
	// not known, shows nothing.
	@Test
	public void sanguineTorvaFollowsTheCombatAchievementsRewardOnceEachAwakenedKillTaskIsDone() throws Exception
	{
		Map<CombatAchievementTier, Integer> done = new EnumMap<>(CombatAchievementTier.class);
		done.put(CombatAchievementTier.EASY, 41);
		int[] all = new int[CaTasks.DONE_VARPS.length];
		for (int task : PanelData.AWAKENED_KILL_TASKS)
		{
			all[task / 32] |= 1 << (task % 32);
		}
		int[] threeOfFour = all.clone();
		threeOfFour[517 / 32] &= ~(1 << (517 % 32));
		CombatAchievementResult ca = CombatAchievementResult.of(done, null);
		List<String> gear = combatGear(hiscore(true, true, 1), quiver(PLAYER), ca.withTasks(all, 0));
		assertEquals(List.of("Ancient blood ornament kit", "Infernal Max Cape", "Dizana's max cape"), gear.subList(1, gear.size()));
		assertEquals(List.of("Ancient blood ornament kit"), combatGear(hiscore(false, false, 0), null, ca.withTasks(all, 0))
			.subList(1, 2));
		assertFalse(combatGear(hiscore(false, false, 0), null, ca.withTasks(threeOfFour, 0)).contains("Ancient blood ornament kit"));
		assertFalse("tasks not known", combatGear(hiscore(false, false, 0), null, ca).contains("Ancient blood ornament kit"));

		// The tasks the Tasks tile reads: a sync from before the list, tied with RuneProfile's, takes RuneProfile's; a
		// fuller sync's own list, three of four, over RuneProfile's older four.
		ClogResult synced = quiver(PLAYER);
		synced.setSyncedCa(ca);
		assertTrue(combatGear(hiscore(false, false, 0), synced, ca.withTasks(all, 0)).contains("Ancient blood ornament kit"));
		Map<CombatAchievementTier, Integer> more = new EnumMap<>(done);
		more.put(CombatAchievementTier.MEDIUM, 64);
		synced.setSyncedCa(CombatAchievementResult.of(more, null).withTasks(threeOfFour, 0));
		assertFalse(combatGear(hiscore(false, false, 0), synced, ca.withTasks(all, 0)).contains("Ancient blood ornament kit"));
		// A syncer RuneProfile doesn't hold.
		synced.setSyncedCa(ca.withTasks(all, 0));
		assertTrue(combatGear(hiscore(false, false, 0), synced, null).contains("Ancient blood ornament kit"));
	}

	@Test
	public void theCombatProfilesBossesTileReadsTheLogsBossesTabAndNoOtherTab() throws Exception
	{
		Map<String, List<String>> tabs = new LinkedHashMap<>();
		tabs.put("Bosses", List.of("fortis_colosseum"));
		tabs.put("Other", List.of("all_pets"));
		TestViews.publish(index, Map.of("fortis_colosseum", List.of(PanelData.DIZANAS_QUIVER_ITEM_ID, 12921),
			"all_pets", List.of(13247, 13248, 13249)), Collections.emptyMap(), tabs, Collections.emptyMap());
		AtomicReference<int[]> log = new AtomicReference<>();
		SwingUtilities.invokeAndWait(() ->
		{
			seed(hiscore(false, false, 1), quiver(PLAYER));
			log.set(TestViews.field(panel.combatCell().createToolTip(), "bossesLog"));
		});
		assertArrayEquals("the quiver of the Bosses tab's two, not the Other tab's three", new int[]{1, 2}, log.get());
	}

	@Test
	public void experienceAndEfficiencyShowsTheTotalLevelTheCellShowsVirtualWhenVirtualLevelsSaysSo() throws Exception
	{
		HiscoreResult hiscore = hiscore(true, false, 0, 200_000_000L);
		assertEquals(PanelData.MAX_TOTAL_LEVEL, (int) TestViews.field(skills(hiscore), "totalLevel"));
		// The Virtual Levels plugin on, its virtual total with it: 200m XP is level 126 in every skill.
		when(configManager.getConfiguration("runelite", "virtuallevelsplugin")).thenReturn("true");
		int virtual = SkillCellGrid.displayTotalLevel(hiscore, true);
		assertTrue(virtual > PanelData.MAX_TOTAL_LEVEL);
		assertEquals(virtual, (int) TestViews.field(skills(hiscore), "totalLevel"));
	}

	@Test
	public void aCompletionCountsWhenTheLogHoldsNoQuiver() throws Exception
	{
		// A synced log without the quiver (bought back from Minimus later, or a page the sync missed) and a completion.
		assertEquals(List.of("Dizana's quiver"), combatGear(hiscore(false, false, 1), pets(PLAYER)));
	}

	@Test
	public void thePlayerSummaryLinksTheLogsSitesAndLeavesPrestigeToACharacterlessCard() throws Exception
	{
		when(clogs.onTemple(PLAYER)).thenReturn(true);
		when(runeProfile.hasProfile(PLAYER)).thenReturn(true);
		HiscoreResult hiscore = hiscore(true, true, 0);
		ClogResult clog = pets(PLAYER).withSources(false, false, true);

		SummaryTooltip cape = player(hiscore, clog);
		assertEquals(List.of("View on Kill Clog", "View on TempleOSRS", "View on RuneProfile"), sites(cape));
		assertEquals("Infernal Max Cape", TestViews.field(cape, "prestige"));

		// With a published character the cape and its name live on the Combat Profile instead.
		BufferedImage character = new BufferedImage(60, 120, BufferedImage.TYPE_INT_ARGB);
		character.setRGB(30, 0, 0xff302020);
		when(portraits.forSummary(any())).thenReturn(character);
		SummaryTooltip withCharacter = player(hiscore, clog);
		assertNull(TestViews.field(withCharacter, "prestige"));
		assertEquals(sites(cape), sites(withCharacter));

		// A lookup with no log has no sites to link.
		when(portraits.forSummary(any())).thenReturn(null);
		assertEquals(List.of(), sites(player(hiscore, null)));
	}

	@Test
	public void eachSiteIsAskedAboutThisPlayerAndLinksThisPlayersPage() throws Exception
	{
		// 11/15 reviews: TempleOSRS's and RuneProfile's answers swapped, the sync list asked about another name, or every
		// link pointed at another player each passed every test.
		HiscoreResult hiscore = hiscore(false, false, 0);
		when(clogs.onTemple(PLAYER)).thenReturn(true);
		SummaryTooltip temple = player(hiscore, pets(PLAYER));
		assertEquals(List.of("View on TempleOSRS"), sites(temple));
		assertEquals(List.of(TooltipItemLink.templeUrl(PLAYER)), urls(temple));

		when(clogs.onTemple(PLAYER)).thenReturn(false);
		when(runeProfile.hasProfile(PLAYER)).thenReturn(true);
		SummaryTooltip runeProfileCard = player(hiscore, pets(PLAYER));
		assertEquals(List.of("View on RuneProfile"), sites(runeProfileCard));
		assertEquals(List.of(TooltipItemLink.runeProfileUrl(PLAYER)), urls(runeProfileCard));

		// The other side of a comparison is asked about by its own name, and links its own pages.
		when(runeProfile.hasProfile(PLAYER)).thenReturn(false);
		when(killclog.isSynced("Red Rival")).thenReturn(true);
		SummaryTooltip[] red = new SummaryTooltip[1];
		SwingUtilities.invokeAndWait(() ->
		{
			seed(hiscore, pets(PLAYER));
			SummaryCards cards = TestViews.field(panel, "summaryCards");
			red[0] = cards.playerCard(new JLabel(), hiscore, pets("Red Rival"), "Red Rival", null);
		});
		assertEquals(List.of("View on Kill Clog"), sites(red[0]));
		assertEquals(List.of(TooltipItemLink.killclogUrl("Red Rival")), urls(red[0]));
	}

	@Test
	public void aPageWithNoLogPreviewsItsItemsFromTheGamesCatalog() throws Exception
	{
		// 11/15 review: Cells.pageData returning no preview, 2.8.1's notice, passed every test (ClogPagesTest mocks Cells).
		TestViews.publish(index, Map.of("castle_wars", Arrays.asList(4509, 4510)), Collections.emptyMap(),
			Map.of("Minigames", List.of("castle_wars")), Collections.emptyMap(), Map.of("castle_wars", "Castle Wars"));
		TooltipData[] preview = new TooltipData[1];
		SwingUtilities.invokeAndWait(() ->
		{
			Cells cells = TestViews.field(panel, "cells");
			preview[0] = cells.pageData("Castle Wars", Arrays.asList(4509, 4510), null);
		});
		assertEquals(Arrays.asList(4509, 4510), preview[0].allItemIds);
		assertEquals("no log, so no count: the muted --/2", -1, preview[0].obtainedCount);
	}

	private static List<String> urls(SummaryTooltip card)
	{
		List<CardSources.Source> sources = TestViews.field(card, "sources");
		return sources.stream().map(source -> source.url).collect(Collectors.toList());
	}

	private List<String> gear(boolean maxed, boolean infernal, int completions, boolean logQuiver) throws Exception
	{
		return combatGear(hiscore(maxed, infernal, completions), logQuiver ? quiver(PLAYER) : null);
	}

	private List<String> combatGear(HiscoreResult hiscore, ClogResult clog) throws Exception
	{
		return combatGear(hiscore, clog, null);
	}

	private List<String> combatGear(HiscoreResult hiscore, ClogResult clog, CombatAchievementResult ca) throws Exception
	{
		AtomicReference<List<String>> names = new AtomicReference<>();
		SwingUtilities.invokeAndWait(() ->
		{
			seed(hiscore, clog, ca);
			PvmSummaryTooltip card = (PvmSummaryTooltip) panel.combatCell().createToolTip();
			names.set(TestViews.field(card, "gearNames"));
		});
		return names.get();
	}

	private SkillsTooltip skills(HiscoreResult hiscore) throws Exception
	{
		AtomicReference<SkillsTooltip> card = new AtomicReference<>();
		SwingUtilities.invokeAndWait(() ->
		{
			seed(hiscore, null);
			card.set((SkillsTooltip) panel.totalLvlCell().createToolTip());
		});
		return card.get();
	}

	private SummaryTooltip player(HiscoreResult hiscore, ClogResult clog) throws Exception
	{
		SummaryTooltip[] card = new SummaryTooltip[1];
		SwingUtilities.invokeAndWait(() ->
		{
			seed(hiscore, clog);
			JLabel name = TestViews.field(panel, "playerName");
			card[0] = (SummaryTooltip) name.createToolTip();
		});
		return card[0];
	}

	private void seed(HiscoreResult hiscore, ClogResult clog)
	{
		seed(hiscore, clog, null);
	}

	private void seed(HiscoreResult hiscore, ClogResult clog, CombatAchievementResult ca)
	{
		LookupSession session = TestViews.field(panel, "lookupSession");
		session.adoptState(hiscore, clog, ca, PLAYER);
		Cells cells = TestViews.field(panel, "cells");
		cells.renderHiscore(hiscore);
		cells.renderClog(clog);
		cells.rebuildPrimaryTooltips();
		JLabel name = TestViews.field(panel, "playerName");
		name.setText(PLAYER);
	}

	private static List<String> sites(SummaryTooltip card)
	{
		List<CardSources.Source> sources = TestViews.field(card, "sources");
		return sources.stream().map(source -> source.name).collect(Collectors.toList());
	}

	private static HiscoreResult hiscore(boolean maxed, boolean infernal, int completions)
	{
		return hiscore(maxed, infernal, completions, 14_000_000L);
	}

	private static HiscoreResult hiscore(boolean maxed, boolean infernal, int completions, long xp)
	{
		Map<String, Integer> kills = new HashMap<>();
		kills.put("TzKal-Zuk", infernal ? 3 : 0);
		kills.put(ColosseumGlory.BOSS_NAME, completions);
		Map<String, Long> xps = new LinkedHashMap<>();
		Map<String, Integer> levels = new LinkedHashMap<>();
		for (Skill skill : Skill.values())
		{
			xps.put(skill.getName().toLowerCase(), xp);
			levels.put(skill.getName().toLowerCase(), 99);
		}
		return TestViews.hiscore(AccountType.REGULAR, HiscoreTable.STANDARD, kills, Map.of(), Map.of(), Map.of(),
			levels, Map.of(), xps, maxed ? PanelData.MAX_TOTAL_LEVEL : 2000, 1000L, 126.1, 886);
	}

	private static ClogResult quiver(String player)
	{
		return log(player, "fortis_colosseum", PanelData.DIZANAS_QUIVER_ITEM_ID);
	}

	private static ClogResult pets(String player)
	{
		return log(player, "all_pets", 13247);
	}

	private static ClogResult log(String player, String page, int held)
	{
		Map<String, List<ClogResult.ClogItem>> obtained = new HashMap<>();
		obtained.put(page, Collections.singletonList(new ClogResult.ClogItem(held, 1, null)));
		Map<String, List<Integer>> pages = new HashMap<>();
		pages.put(page, Arrays.asList(held, 12921));
		return new ClogResult(player, obtained, pages, new HashMap<>(), null, null);
	}
}
