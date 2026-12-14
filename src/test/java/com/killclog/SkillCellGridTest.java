package com.killclog;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionListener;
import java.awt.image.BufferedImage;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import javax.swing.JLabel;
import net.runelite.api.Experience;
import net.runelite.api.Skill;
import net.runelite.client.game.SkillIconManager;
import net.runelite.client.ui.ColorScheme;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class SkillCellGridTest
{
	@Test
	public void buildsTwentyFourIndependentCellsInGameOrder()
	{
		SkillCellGrid cells = grid();
		assertEquals(24, cells.grid().getComponentCount());
		assertEquals(24, cells.labels().size());
		assertEquals(Skill.ATTACK, new ArrayList<>(cells.labels().keySet()).get(0));
		assertEquals(Skill.HITPOINTS, new ArrayList<>(cells.labels().keySet()).get(1));
		assertEquals(Skill.MINING, new ArrayList<>(cells.labels().keySet()).get(2));
		assertEquals(Skill.SAILING, new ArrayList<>(cells.labels().keySet()).get(23));
		boolean foundIcon = false;
		for (JLabel label : cells.labels().values())
		{
			assertEquals(" ", label.getToolTipText());
			if (label.getIcon() != null)
			{
				foundIcon = true;
				assertEquals(SkillCellGrid.SKILL_ICON_SIZE,
					label.getIcon().getIconWidth());
				assertEquals(SkillCellGrid.SKILL_ICON_SIZE,
					label.getIcon().getIconHeight());
			}
		}
		assertTrue(foundIcon);
	}

	@Test
	public void showProgressBarReachesEverySkillCard()
	{
		for (boolean shown : new boolean[]{true, false})
		{
			SkillCellGrid cells = grid(new KillClogConfig()
			{
				@Override
				public boolean skillProgressBar()
				{
					return shown;
				}
			});
			cells.render(hiscores(Map.of(Skill.ATTACK, 99)), null, false);
			for (Skill skill : new Skill[]{Skill.ATTACK, Skill.SAILING})
			{
				assertEquals(shown, TestViews.field(cells.labels().get(skill).createToolTip(), "showBar"));
			}
		}
	}

	@Test
	public void clearRetainsBlankCellsForDormantLayouts()
	{
		SkillCellGrid cells = grid();
		cells.render(hiscores(Map.of(Skill.ATTACK, 99)), null, false);
		cells.clear();

		assertEquals(24, cells.grid().getComponentCount());
		for (JLabel label : cells.labels().values())
		{
			assertEquals(ClogHelper.pad("--"), label.getText());
			assertEquals(ColorScheme.LIGHT_GRAY_COLOR, label.getForeground());
			assertEquals(JLabel.LEADING, label.getHorizontalAlignment());
		}
		// Before any lookup a card's level reads "--" in its cell's grey.
		SkillTooltip card = (SkillTooltip) cells.labels().get(Skill.ATTACK).createToolTip();
		assertEquals("--", TestViews.stats(card).levelText());
		assertEquals(ColorScheme.LIGHT_GRAY_COLOR, TestViews.field(card, "levelColor"));
	}

	@Test
	public void dormantCellsRetainTheCatalogForFullTooltipPreviews()
	{
		SkillCellGrid cells = grid();
		ClogResult catalog = new ClogResult("Catalog", Collections.emptyMap(),
			Collections.singletonMap("giants_foundry", java.util.List.of(1, 2)),
			Map.of(1, "Smiths tunic", 2, "Smiths trousers"), null, null);

		cells.clear(catalog);

		SkillTooltip smithing = (SkillTooltip) cells.labels().get(Skill.SMITHING).createToolTip();
		assertEquals("--/2", TestViews.subtitle(smithing));
		assertEquals(1, TestViews.sections(smithing).size());
		SkillClogSection section = TestViews.sections(smithing).get(0);
		assertEquals("--/2", TitleTooltip.progressCountText(section.primary().obtainedCount(), section.itemIds().size()));
		assertTrue(section.primary().obtainedIds().isEmpty());
	}

	@Test
	public void aPlayerLookedUpWithNoLogSeesTheSkillsLogDimmedAsABossCardShowsIt()
	{
		// Dylan 11/14, replacing 11/7's stats alone: a stranger's skill card keeps its Obtained line and its log, dimmed, as
		// a boss card and a page show theirs. Beside a player with a log, the two cards line up section for section.
		SkillCellGrid cells = grid();
		ClogResult catalog = new ClogResult("Catalog", Collections.emptyMap(),
			Collections.singletonMap("giants_foundry", java.util.List.of(1, 2)),
			Map.of(1, "Smiths tunic", 2, "Smiths trousers"), null, null);
		HiscoreResult stranger = hiscores(Map.of(Skill.SMITHING, 70));
		cells.render(stranger, null, false, null, null, catalog);
		SkillTooltip card = (SkillTooltip) cells.labels().get(Skill.SMITHING).createToolTip();
		assertEquals("--/2", TestViews.subtitle(card));
		assertEquals(1, TestViews.sections(card).size());
		assertTrue(TestViews.sections(card).get(0).primary().obtainedIds().isEmpty());

		ClogResult synced = emptyClog();
		cells.render(stranger, hiscores(Map.of(Skill.SMITHING, 80)), false, null, synced, catalog);
		SideBySideTooltip pair = (SideBySideTooltip) cells.labels().get(Skill.SMITHING).createToolTip();
		assertEquals(TestViews.sections((SkillTooltip) pair.sides()[1]).size(),
			TestViews.sections((SkillTooltip) pair.sides()[0]).size());
		assertFalse(TestViews.sections((SkillTooltip) pair.sides()[0]).isEmpty());
	}

	@Test
	public void soloCellsUseSkillColorsAndNativeTooltips()
	{
		SkillCellGrid cells = grid();
		HiscoreResult result = hiscores(Map.of(
			Skill.ATTACK, 49,
			Skill.HITPOINTS, 50,
			Skill.MINING, 93,
			Skill.DEFENCE, 99));
		ClogResult clog = emptyClog();
		cells.render(result, null, false, clog, null, clog);

		// Level Progression: in progress below 92, one tier below at 92 to 98, completed at 99.
		assertEquals(config().inProgressClogColor(),
			cells.labels().get(Skill.ATTACK).getForeground());
		assertEquals(config().inProgressClogColor(),
			cells.labels().get(Skill.HITPOINTS).getForeground());
		assertEquals(config().missing1Color(),
			cells.labels().get(Skill.MINING).getForeground());
		assertEquals(config().completedClogColor(),
			cells.labels().get(Skill.DEFENCE).getForeground());

		SkillTooltip attack = (SkillTooltip) cells.labels().get(Skill.ATTACK).createToolTip();
		// Dylan 11/14: the card's level at its header's right repeats its cell, the cell's icon and its color.
		assertEquals(config().inProgressClogColor(), TestViews.field(attack, "levelColor"));
		Object icon = TestViews.field(attack, "skillIcon");
		assertTrue(icon != null && icon == Cells.icon(cells.labels().get(Skill.ATTACK)));
		long attackXp = Experience.getXpForLevel(49) + 10L;
		assertEquals("49", TestViews.stats(attack).levelText());
		assertEquals(format(attackXp), TestViews.stats(attack).xpText());
		assertEquals("2,049", TestViews.stats(attack).rankText());
		assertEquals(Experience.getXpForLevel(50) - attackXp, TestViews.xpToLevel(attack));

		SkillTooltip defence = (SkillTooltip) cells.labels().get(Skill.DEFENCE).createToolTip();
		assertEquals("maxed", -1, TestViews.xpToLevel(defence));
	}

	@Test
	public void unsyncedSoloCellsKeepNormalWhiteNumbers()
	{
		SkillCellGrid cells = grid();
		HiscoreResult result = hiscores(Map.of(
			Skill.ATTACK, 50,
			Skill.DEFENCE, 99));
		cells.render(result, null, false, null, null, emptyClog());

		assertEquals(KillClogColors.KC_COLOR,
			cells.labels().get(Skill.ATTACK).getForeground());
		assertEquals(KillClogColors.KC_COLOR,
			cells.labels().get(Skill.DEFENCE).getForeground());
	}

	@Test
	public void clogProgressionColorsUseTheCombinedSkillTitleTotal()
	{
		KillClogConfig progressionConfig = new KillClogConfig()
		{
			@Override
			public SkillColorMode skillColorMode()
			{
				return SkillColorMode.CLOG_PROGRESSION;
			}
		};
		SkillCellGrid cells = grid(progressionConfig);
		java.util.List<Integer> allItems = java.util.List.of(101, 102, 103, 104);
		java.util.List<ClogResult.ClogItem> obtained = java.util.List.of(
			new ClogResult.ClogItem(101, 1, null),
			new ClogResult.ClogItem(102, 1, null),
			new ClogResult.ClogItem(103, 1, null));
		ClogResult clog = new ClogResult("Tester",
			Collections.singletonMap("giants_foundry", obtained),
			Collections.singletonMap("giants_foundry", allItems),
			Collections.emptyMap(), null, null);

		cells.render(hiscores(Map.of(Skill.SMITHING, 99)), null, false,
			clog, null, clog);

		assertEquals(progressionConfig.missing1Color(),
			cells.labels().get(Skill.SMITHING).getForeground());
		SkillTooltip tooltip = (SkillTooltip) cells.labels().get(Skill.SMITHING).createToolTip();
		assertEquals("3/4", TestViews.subtitle(tooltip));
	}

	@Test
	public void skillClogsOffLeavesStatsOnlyModalsAndLevelColors()
	{
		KillClogConfig statsOnly = new KillClogConfig()
		{
			@Override
			public boolean enableSkillClogs()
			{
				return false;
			}

			@Override
			public SkillColorMode skillColorMode()
			{
				return SkillColorMode.CLOG_PROGRESSION;
			}
		};
		SkillCellGrid cells = grid(statsOnly);
		ClogResult clog = new ClogResult("Tester",
			Collections.singletonMap("barbarian_assault", java.util.List.of(
				new ClogResult.ClogItem(101, 1, null))),
			Map.of("barbarian_assault", java.util.List.of(101, 102),
				PanelData.GOTR_CATEGORY, Collections.singletonList(1)),
			Collections.emptyMap(), null, null);
		HiscoreResult hiscore = hiscores(Map.of(Skill.ATTACK, 99, Skill.RUNECRAFT, 93),
			Collections.singletonMap(PanelData.RIFTS_CLOSED_ACTIVITY, 34));

		cells.render(hiscore, null, false, clog, null, clog);

		// Clog Progression has nothing to show, so it reads as Level Progression: 99 completed, 93 one tier below.
		assertEquals(statsOnly.completedClogColor(),
			cells.labels().get(Skill.ATTACK).getForeground());
		assertEquals(statsOnly.missing1Color(),
			cells.labels().get(Skill.RUNECRAFT).getForeground());

		for (Skill skill : Arrays.asList(Skill.ATTACK, Skill.RUNECRAFT))
		{
			SkillTooltip modal = (SkillTooltip) cells.labels().get(skill).createToolTip();
			SkillTooltip plain = new SkillTooltip();
			plain.setData(skill, hiscore, false, Collections.emptyList(), null);
			plain.setSkillIcon(Cells.icon(cells.labels().get(skill)));
			assertTrue(TestViews.sections(modal).isEmpty());
			assertEquals(TestViews.subtitle(plain), TestViews.subtitle(modal));
			assertEquals(plain.getPreferredSize(), modal.getPreferredSize());
		}

		cells.render(hiscore, hiscore, false, clog, clog, clog);
		SideBySideTooltip pair = (SideBySideTooltip) cells.labels().get(Skill.ATTACK).createToolTip();
		assertTrue(TestViews.sections((SkillTooltip) pair.sides()[0]).isEmpty());
		assertTrue(TestViews.sections((SkillTooltip) pair.sides()[1]).isEmpty());
	}

	@Test
	public void comparisonCellsKeepBlueAndRedIdentity()
	{
		SkillCellGrid cells = grid();
		cells.render(hiscores(Map.of(Skill.ATTACK, 99)),
			hiscores(Map.of(Skill.ATTACK, 98)), false);

		JLabel attack = cells.labels().get(Skill.ATTACK);
		assertTrue(attack.getText().contains("#5ba4cf"));
		assertTrue(attack.getText().contains("#e05656"));
		assertTrue(attack.getText().contains("99"));
		assertTrue(attack.getText().contains("98"));
		// Routed through the shared compare-cell renderer: blue and red spans.
		assertTrue(attack.getText().contains(ComparisonController.COMPARE_BLUE_HEX));
		assertTrue(attack.getText().contains(ComparisonController.COMPARE_RED_HEX));

		SideBySideTooltip tooltip = (SideBySideTooltip) attack.createToolTip();
		SkillTooltip blueSide = (SkillTooltip) tooltip.sides()[0];
		SkillTooltip redSide = (SkillTooltip) tooltip.sides()[1];
		assertEquals("99", TestViews.stats(blueSide).levelText());
		assertEquals("98", TestViews.stats(redSide).levelText());
		// Each side's level wears its own player's skill color, never the comparison's blue or red; neither has a log.
		assertEquals(KillClogColors.KC_COLOR, TestViews.field(blueSide, "levelColor"));
		assertEquals(KillClogColors.KC_COLOR, TestViews.field(redSide, "levelColor"));
		assertEquals("maxed", -1, TestViews.xpToLevel(blueSide));
		assertEquals(Experience.getXpForLevel(99) - Experience.getXpForLevel(98) - 10L, TestViews.xpToLevel(redSide));
	}

	@Test
	public void runecraftTooltipOwnsTheRiftsClosedReadout()
	{
		SkillCellGrid cells = grid();
		HiscoreResult blue = hiscores(Map.of(Skill.RUNECRAFT, 93),
			Collections.singletonMap(PanelData.RIFTS_CLOSED_ACTIVITY, 34));
		HiscoreResult red = hiscores(Map.of(Skill.RUNECRAFT, 91),
			Collections.singletonMap(PanelData.RIFTS_CLOSED_ACTIVITY, 1_234));
		String petName = "Rift guardian";
		String gotrName = "Abyssal needle";
		ClogResult clog = new ClogResult("Tester", Collections.emptyMap(),
			Collections.singletonMap(PanelData.GOTR_CATEGORY, Collections.singletonList(1)),
			Map.of(1, gotrName, 20665, petName), null, null);

		cells.render(blue, null, false, clog, null, clog);
		SkillTooltip runecraft = (SkillTooltip) cells.labels().get(Skill.RUNECRAFT).createToolTip();
		SkillTooltip herblore = (SkillTooltip) cells.labels().get(Skill.HERBLORE).createToolTip();
		assertEquals(SkillTooltip.RIFTS_CLOSED_LABEL, TestViews.field(runecraft, "countLabel"));
		assertEquals(34, runecraft.count);
		assertEquals("0/3", TestViews.subtitle(runecraft));
		assertNull(TestViews.field(herblore, "countLabel"));
		SkillTooltip withoutRifts = new SkillTooltip();
		withoutRifts.setData(Skill.RUNECRAFT, blue, false, TestViews.sections(runecraft), null);
		paint(withoutRifts);
		paint(runecraft);
		assertEquals(hoverItemY(withoutRifts, petName), hoverItemY(runecraft, petName));
		assertTrue(hoverItemY(runecraft, gotrName) > hoverItemY(withoutRifts, gotrName));

		cells.render(blue, red, false, clog, clog, clog);
		SideBySideTooltip comparison = (SideBySideTooltip) cells.labels()
			.get(Skill.RUNECRAFT).createToolTip();
		SkillTooltip blueSide = (SkillTooltip) comparison.sides()[0];
		SkillTooltip redSide = (SkillTooltip) comparison.sides()[1];
		assertEquals(SkillTooltip.RIFTS_CLOSED_LABEL, TestViews.field(blueSide, "countLabel"));
		assertEquals(34, blueSide.count);
		assertEquals(1234, redSide.count);
	}

	@Test
	public void hunterTooltipCarriesTheRumoursInTheHunterGuild()
	{
		// Dylan 11/7: the Hunter Guild's own count rides its section in the Hunter Skill Clog, as the gambles ride Attack's.
		SkillCellGrid cells = grid();
		HiscoreResult blue = hiscores(Map.of(Skill.HUNTER, 99));
		ClogResult read = new ClogResult("420 kc", Collections.emptyMap(),
			Collections.singletonMap(PageCounts.HUNTER_GUILD, Collections.singletonList(1)), Map.of(1, "Guild hunter headwear"),
			null, null);
		read.getPageCounts().put("Rumours Completed", 78);
		cells.render(blue, null, false, read, null, read);
		SkillTooltip hunter = (SkillTooltip) cells.labels().get(Skill.HUNTER).createToolTip();
		assertEquals("Rumours Completed: ", TestViews.field(hunter, "countLabel"));
		assertEquals(78, hunter.count);

		ClogResult unread = new ClogResult("420 kc", Collections.emptyMap(),
			Collections.singletonMap(PageCounts.HUNTER_GUILD, Collections.singletonList(1)), Map.of(1, "Guild hunter headwear"),
			null, null);
		cells.render(blue, null, false, unread, null, unread);
		assertNull("never read: no line", TestViews.field(cells.labels().get(Skill.HUNTER).createToolTip(), "countLabel"));
	}

	@Test
	public void slayerCellAddsTheReusableClogSectionOnlyToSlayer()
	{
		SkillCellGrid cells = grid();
		HiscoreResult result = hiscores(Map.of(Skill.SLAYER, 99));
		String longItemName = "Abyssal orphaned helmet of excessive naming";
		ArrayList<Integer> slayerItems = new ArrayList<>();
		for (int itemId = 1; itemId <= 30; itemId++)
		{
			slayerItems.add(itemId);
		}
		ClogResult clog = new ClogResult("Tester",
			Collections.singletonMap(PanelData.SLAYER_CATEGORY,
				Collections.singletonList(new ClogResult.ClogItem(2, 4, null))),
			Collections.singletonMap(PanelData.SLAYER_CATEGORY,
				slayerItems),
			Collections.singletonMap(2, longItemName), null, null);
		cells.render(result, null, false, clog, null, clog);

		SkillTooltip slayer = (SkillTooltip) cells.labels().get(Skill.SLAYER).createToolTip();
		SkillTooltip smithing = (SkillTooltip) cells.labels().get(Skill.SMITHING).createToolTip();

		// Superiors lead (2.8.0), then the rest of the Slayer page, headingless.
		assertEquals(2, TestViews.sections(slayer).size());
		assertEquals("Superiors", TestViews.sections(slayer).get(0).heading());
		assertEquals(30, TestViews.sections(slayer).get(1).itemIds().size());
		assertFalse(TestViews.sections(slayer).get(1).hasHeading());
		assertEquals("Slayer", slayer.getTitle());
		assertEquals("1/34", TestViews.subtitle(slayer)); // the page's 30 and the four superiors' drops it lacks
		assertEquals(TitleTooltip.CLOG_YELLOW, TestViews.subtitleColor(slayer));
		// Its log's Obtained count reads under the title (Dylan 11/14); Smithing, with no log, keeps the line bare but for
		// the XP at its right, so the two headers stand as tall.
		assertEquals("", TestViews.subtitle(smithing));
		assertEquals(smithing.getHeaderHeight(), slayer.getHeaderHeight());
		assertFalse(TestViews.sections(smithing).iterator().hasNext());
		assertTrue(slayer.getPreferredSize().height > smithing.getPreferredSize().height);

		paint(slayer);
		assertTrue(hoverItem(slayer, longItemName));
		assertEquals(longItemName, slayer.getHeaderHoverLineText());
	}

	@Test
	public void sparseSkillClogsNameTheHoveredItem()
	{
		SkillCellGrid cells = grid();
		HiscoreResult result = hiscores(Map.of(Skill.SMITHING, 99));
		String itemName = "Smiths tunic";
		ClogResult clog = new ClogResult("Tester",
			Collections.singletonMap("giants_foundry",
				Collections.singletonList(new ClogResult.ClogItem(2, 4, null))),
			Collections.singletonMap("giants_foundry",
				Collections.singletonList(2)),
			Collections.singletonMap(2, itemName), null, null);
		cells.render(result, null, false, clog, null, clog);

		SkillTooltip smithing = (SkillTooltip) cells.labels().get(Skill.SMITHING).createToolTip();
		paint(smithing);
		assertTrue(hoverItem(smithing, itemName));
		assertEquals(itemName, smithing.getHeaderHoverLineText());
	}

	@Test
	public void everySectionStartsAtTheLeftGridEdge()
	{
		SkillCellGrid cells = grid();
		String petName = "Rift guardian";
		String pickpocketName = "Enhanced crystal teleport seed";
		Map<Integer, String> names = new HashMap<>();
		names.put(20665, petName);
		names.put(23959, pickpocketName);
		ClogResult clog = new ClogResult("Tester", Collections.emptyMap(),
			Collections.singletonMap(PanelData.GOTR_CATEGORY,
				Collections.singletonList(1)), names, null, null);
		cells.render(hiscores(Collections.emptyMap()), null, false, clog, null, clog);

		SkillTooltip runecraft = (SkillTooltip) cells.labels().get(Skill.RUNECRAFT).createToolTip();
		paint(runecraft);
		assertEquals(TitleTooltip.getInset(), hoverItemX(runecraft, petName));
		SkillTooltip thieving = (SkillTooltip) cells.labels().get(Skill.THIEVING).createToolTip();
		paint(thieving);
		assertEquals(TitleTooltip.getInset(), hoverItemX(thieving, pickpocketName));

		SkillTooltip left = new SkillTooltip();
		left.setData(Skill.RUNECRAFT, null, false,
			SkillClogSection.forSkill(Skill.RUNECRAFT, clog, clog, clog), null);
		SkillTooltip right = new SkillTooltip();
		right.setData(Skill.RUNECRAFT, null, false,
			SkillClogSection.forSkill(Skill.RUNECRAFT, clog, clog, clog), null);
		SideBySideTooltip comparison = new SideBySideTooltip("Blue", left, "Red", right);
		comparison.setSize(comparison.getPreferredSize());
		comparison.doLayout();
		// Each side is the ordinary solo tooltip, so the grid keeps its inset
		// alignment inside its own card.
		assertEquals(NativeTooltip.getInset(), left.getX());
		paint(left);
		assertEquals(TitleTooltip.getInset(), hoverItemX(left, petName));
	}

	@Test
	public void xpToLevelFollowsRealAndVirtualLevelCaps()
	{
		SkillTooltip fresh = new SkillTooltip();
		fresh.setData(Skill.HERBLORE, skillHiscores(Skill.HERBLORE, 1, 0, -1), false, Collections.emptyList(), null);
		assertEquals("0", TestViews.stats(fresh).xpText());
		assertEquals("Unranked", TestViews.stats(fresh).rankText());
		assertEquals(Experience.getXpForLevel(2), TestViews.xpToLevel(fresh));
		// The card writes that count in white over its bar.
		java.awt.Font small = net.runelite.client.ui.FontManager.getRunescapeSmallFont();
		assertTrue(TestViews.textAt(TestViews.paint(fresh), format(Experience.getXpForLevel(2)), small,
			NativeTooltip.valueColor) != null);

		long virtualXp = 32_643_866L;
		int virtualLevel = Experience.getLevelForXp((int) virtualXp);
		SkillTooltip virtual = new SkillTooltip();
		virtual.setData(Skill.HERBLORE,
			skillHiscores(Skill.HERBLORE, 99, virtualXp, 1_075), true, Collections.emptyList(), null);
		assertEquals(String.valueOf(virtualLevel), TestViews.stats(virtual).levelText());
		assertEquals(Experience.getXpForLevel(virtualLevel + 1) - virtualXp, TestViews.xpToLevel(virtual));

		SkillTooltip capped = new SkillTooltip();
		capped.setData(Skill.HERBLORE,
			skillHiscores(Skill.HERBLORE, 99, Experience.MAX_SKILL_XP, 1), true, Collections.emptyList(), null);
		assertEquals(String.valueOf(Experience.MAX_VIRT_LEVEL), TestViews.stats(capped).levelText());
		assertEquals("maxed", -1, TestViews.xpToLevel(capped));
		// And once there is none left, a green "Maxed".
		assertTrue(TestViews.textAt(TestViews.paint(capped), "Maxed", small, new java.awt.Color(0, 255, 0)) != null);
	}

	private static SkillCellGrid grid()
	{
		return grid(config());
	}

	private static SkillCellGrid grid(KillClogConfig config)
	{
		return new SkillCellGrid(new SkillIconManager(),
			new TooltipController(config), bareComparison(config), config, null, new ClogIndex());
	}

	private static ComparisonController bareComparison(KillClogConfig config)
	{
		// A panel with no badges on its header, its blue player named Blue.
		return new ComparisonController(null, null, null, null, null,
			config, new TooltipController(config), null, new UnsyncedClogCatalog(null, new ClogIndex()),
			(ComparisonController.Listener) Proxy.newProxyInstance(
				SkillCellGridTest.class.getClassLoader(), new Class<?>[]{ComparisonController.Listener.class},
				(proxy, method, args) -> method.getName().equals("comparisonBlueName") ? "Blue"
					: method.getReturnType() == JLabel.class ? new JLabel() : null), new ClogIndex());
	}

	private static void paint(TitleTooltip tooltip)
	{
		Dimension size = tooltip.getPreferredSize();
		tooltip.setSize(size);
		BufferedImage image = new BufferedImage(
			size.width, size.height, BufferedImage.TYPE_INT_ARGB);
		Graphics2D graphics = image.createGraphics();
		tooltip.paint(graphics);
		graphics.dispose();
	}

	private static boolean hoverItem(TitleTooltip tooltip, String itemName)
	{
		return hoverItemX(tooltip, itemName) >= 0;
	}

	private static int hoverItemX(TitleTooltip tooltip, String itemName)
	{
		for (int y = 0; y < tooltip.getHeight(); y++)
		{
			for (int x = 0; x < tooltip.getWidth(); x++)
			{
				MouseEvent event = new MouseEvent(tooltip, MouseEvent.MOUSE_MOVED,
					System.currentTimeMillis(), 0, x, y, 0, false);
				for (MouseMotionListener listener : tooltip.getMouseMotionListeners())
				{
					listener.mouseMoved(event);
				}
				if (itemName.equals(tooltip.getHeaderHoverLineText()))
				{
					return x;
				}
			}
		}
		return -1;
	}

	private static int hoverItemY(TitleTooltip tooltip, String itemName)
	{
		for (int y = 0; y < tooltip.getHeight(); y++)
		{
			for (int x = 0; x < tooltip.getWidth(); x++)
			{
				MouseEvent event = new MouseEvent(tooltip, MouseEvent.MOUSE_MOVED,
					System.currentTimeMillis(), 0, x, y, 0, false);
				for (MouseMotionListener listener : tooltip.getMouseMotionListeners())
				{
					listener.mouseMoved(event);
				}
				if (itemName.equals(tooltip.getHeaderHoverLineText()))
				{
					return y;
				}
			}
		}
		return -1;
	}

	private static HiscoreResult hiscores(Map<Skill, Integer> sampleLevels)
	{
		return hiscores(sampleLevels, Collections.emptyMap());
	}

	private static HiscoreResult hiscores(Map<Skill, Integer> sampleLevels,
		Map<String, Integer> activityScores)
	{
		Map<String, Integer> levels = new HashMap<>();
		Map<String, Integer> ranks = new HashMap<>();
		Map<String, Long> xps = new HashMap<>();
		for (Skill skill : SkillGridOrder.skills())
		{
			int level = sampleLevels.getOrDefault(skill, 1);
			String key = skill.getName().toLowerCase(Locale.ROOT);
			levels.put(key, level);
			ranks.put(key, 2_000 + level);
			xps.put(key, Experience.getXpForLevel(level) + 10L);
		}
		return TestViews.hiscore(AccountType.REGULAR, HiscoreTable.STANDARD,
			Collections.emptyMap(), Collections.emptyMap(), activityScores,
			Collections.emptyMap(), levels, ranks, xps, 1_200, 24_000_000L, 85, 10_000);
	}

	private static KillClogConfig config()
	{
		return new KillClogConfig()
		{
			// These cells check Level Progression; the default is Clog Progression.
			@Override
			public SkillColorMode skillColorMode()
			{
				return SkillColorMode.LEVEL_COMPLETION;
			}

			@Override
			public Color skillLevelColor()
			{
				return new Color(255, 87, 0);
			}

			@Override
			public Color completedClogColor()
			{
				return new Color(78, 240, 21);
			}
		};
	}

	private static ClogResult emptyClog()
	{
		return new ClogResult("Tester", Collections.emptyMap(),
			Collections.emptyMap(), Collections.emptyMap(), null, null);
	}

	private static HiscoreResult skillHiscores(Skill skill, int level, long xp, int rank)
	{
		String key = skill.getName().toLowerCase(Locale.ROOT);
		return TestViews.hiscore(AccountType.REGULAR, HiscoreTable.STANDARD,
			Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(),
			Collections.emptyMap(), Map.of(key, level), Map.of(key, rank), Map.of(key, xp),
			level, xp, 3, 100);
	}

	private static String format(long value)
	{
		return String.format(Locale.US, "%,d", value);
	}
}
