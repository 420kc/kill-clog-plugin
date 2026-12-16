package com.killclog;

import java.awt.Component;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JToolTip;
import javax.swing.SwingUtilities;
import javax.swing.border.MatteBorder;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.SkillIconManager;
import net.runelite.client.game.SpriteManager;
import net.runelite.client.hiscore.HiscoreSkill;
import net.runelite.client.util.AsyncBufferedImage;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentMatchers;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The real panel's summary cells hand their modals the right player's data. */
public class TraySummaryWiringTest
{
	// The panel's own Collection Log index, as the plugin hands it over.
	private final ClogIndex index = new ClogIndex();
	private SkillDisplay skillDisplay = SkillDisplay.FIXED;
	private TooltipMode mode = TooltipMode.CLICK;
	private int previewsDismissed;
	private final KillClogConfig config = new KillClogConfig()
	{
		// These check the outline; the default is now Tint.
		@Override
		public HoverStyle hoverStyle()
		{
			return HoverStyle.OUTLINE;
		}

		@Override
		public TooltipMode tooltipMode()
		{
			return mode;
		}

		@Override
		public SkillDisplay skillDisplay()
		{
			return skillDisplay;
		}
	};
	private final List<JToolTip> pinned = new ArrayList<>();
	private final List<JComponent> pinnedOn = new ArrayList<>();
	private KillClogPanel panel;
	private Cells cells;
	private JLabel clues;

	@Before
	public void createPanel() throws Exception
	{
		ClogService catalog = mock(ClogService.class);
		when(catalog.warmCatalog()).thenReturn(new CompletableFuture<>());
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
		edt(() ->
		{
			panel = new KillClogPanel(mock(HiscoreService.class), catalog,
				mock(RuneProfileService.class), mock(KillclogService.class),
				config, mock(ConfigManager.class), sprites,
				items, clientThread, new SkillIconManager(), mock(PlayerPortraits.class), index, new CaTasks());
			cells = field(panel, "cells", Cells.class);
			clues = cells.getActivityLabels().get(HiscoreSkill.CLUE_SCROLL_ALL);
			// Nothing here is on a screen, so the pin is recorded instead of shown.
			TooltipController controller = new TooltipController(config)
			{
				@Override
				void pinTooltip(JComponent source, JPanel cell, JToolTip tip, java.awt.Rectangle from)
				{
					pinnedOn.add(source);
					pinned.add(tip);
				}

				@Override
				void dismissHoverPreview(MouseEvent event)
				{
					previewsDismissed++;
				}
			};
			set(cells, "tooltipController", controller);
			// The panel registers its cells with the one controller it has; the stand-in takes the clue cell over.
			controller.addCellHoverEffect((JPanel) clues.getParent(), clues);
		});
	}

	@After
	public void stopPanel() throws Exception
	{
		edt(panel::shutdown);
	}

	@Test
	public void aClosedTraysToggleSitsUnderTheInfoBarAndAnOpenOnesUnderTheTray() throws Exception
	{
		ActivitiesTray[] tray = new ActivitiesTray[1];
		JPanel[] homes = new JPanel[2];
		edt(() ->
		{
			tray[0] = field(panel, "activitiesTray", ActivitiesTray.class);
			homes[0] = field(panel, "trayToggle", JPanel.class);
			homes[1] = field(panel, "anchoredTop", JPanel.class);
			assertSame("open, under the tray", homes[0], tray[0].getSeparator().getParent());
			tray[0].toggle();
			assertSame("it moves up only once the tray has slid shut", homes[0], tray[0].getSeparator().getParent());
		});
		Thread.sleep(400);
		edt(() ->
		{
			assertSame(homes[1], tray[0].getSeparator().getParent());
			tray[0].toggle();
			assertSame(homes[0], tray[0].getSeparator().getParent());
		});
	}

	@Test
	public void theClueSummaryReadsEachLineFromItsOwnPage() throws Exception
	{
		edt(() ->
		{
			seedSelf(clog("Seeded", 1, true));
			ClueSummaryTooltip tip = (ClueSummaryTooltip) clues.createToolTip();
			int[][] counts = field(tip, "counts", int[][].class);
			// Only the hard page is in this log: line 4, and nothing on its neighbours.
			assertArrayEquals(new int[]{2, PanelData.THIRD_AGE_ITEMS.length + 1}, counts[4]);
			assertEquals(null, counts[3]);
			assertEquals(null, counts[5]);
			// The Mimic's one slot is the 3rd age ring, which this player has.
			assertArrayEquals(new int[]{1, 1}, counts[7]);

			seedSelf(clog("Seeded", 1, false));
			tip = (ClueSummaryTooltip) clues.createToolTip();
			assertEquals(0, field(tip, "counts", int[][].class)[7][0]);
		});
	}

	@Test
	public void theClueSummarysHeaderReadsThePanelsCluesTabTheCluesDoneAndTheRankBesideThem() throws Exception
	{
		List<Integer> page = new ArrayList<>();
		for (int id : PanelData.THIRD_AGE_ITEMS)
		{
			page.add(id);
		}
		if (!page.contains(PanelData.THIRD_AGE_RING_ITEM_ID))
		{
			page.add(PanelData.THIRD_AGE_RING_ITEM_ID);
		}
		Map<String, List<String>> tabs = new HashMap<>();
		tabs.put("Clues", Collections.singletonList("hard_treasure_trails"));
		tabs.put("Bosses", Collections.singletonList("zulrah"));
		Map<String, List<Integer>> pages = new HashMap<>();
		pages.put("hard_treasure_trails", page);
		pages.put("zulrah", Arrays.asList(1, 2, 3));
		TestViews.publish(index, pages, Collections.emptyMap(), tabs, Collections.emptyMap());
		Map<String, Integer> activities = new HashMap<>();
		activities.put(HiscoreSkill.CLUE_SCROLL_ALL.getName(), 3);
		Map<String, Integer> ranks = new HashMap<>();
		ranks.put(HiscoreSkill.CLUE_SCROLL_ALL.getName(), 4_343);
		HiscoreResult ranked = TestViews.hiscore(AccountType.REGULAR, new HashMap<>(), Collections.emptyMap(),
			activities, ranks, Collections.emptyMap(), 0, 0L, 0, 100);
		edt(() ->
		{
			ClogResult clog = clog("Seeded", 1, true);
			field(panel, "lookupSession", LookupSession.class).adoptState(ranked, clog, null, "Seeded");
			cells.renderHiscore(ranked);
			cells.renderClog(clog);
			cells.rebuildPrimaryTooltips();
			ClueSummaryTooltip tip = (ClueSummaryTooltip) clues.createToolTip();
			try
			{
				// The Clues tab's page holds a 3rd age piece and the ring: 2 of its items, not the Bosses tab's.
				assertEquals("2/" + page.size(), TestViews.headerLine(tip, "subtitle", "value"));
				assertEquals("4,343", TestViews.headerLine(tip, "subtitleRight", "value"));
			}
			catch (ReflectiveOperationException e)
			{
				throw new AssertionError(e);
			}
			assertEquals(3, (int) field(tip, "completed", Integer.class));
		});
	}

	@Test
	public void everyRareRowOpensItsOwnCollectionOnTheCluesCell() throws Exception
	{
		edt(() ->
		{
			seedSelf(clog("Seeded", 1, true));
			for (int row = 0; row < PanelData.RARE_ROWS.size(); row++)
			{
				ClueSummaryTooltip tip = (ClueSummaryTooltip) clues.createToolTip();
				openRare(tip, row);
				assertEquals(row + 1, pinned.size());
				assertSame(clues, pinnedOn.get(row));
				assertEquals(PanelData.RARE_ROWS.get(row).getName(), ((TitleTooltip) pinned.get(row)).getTitle());
			}
			// A pinned summary was already closed by the press; there is no preview to take down.
			assertEquals(0, previewsDismissed);
		});
	}

	@Test
	public void aRareRowTakesTheHoverPreviewDownAndKeepsTheCellOutlined() throws Exception
	{
		edt(() ->
		{
			seedSelf(clog("Seeded", 1, true));
			JPanel cell = (JPanel) clues.getParent();
			assertTrue(!(cell.getBorder() instanceof MatteBorder));

			mode = TooltipMode.HOVER;
			openRare((ClueSummaryTooltip) clues.createToolTip(), 1);
			// The preview is a window of its own: it goes the way any press takes it down.
			assertEquals(1, previewsDismissed);
			assertEquals(1, pinned.size());
			// The summary's closing cleared the cell's outline; the new modal's cell has it back.
			assertTrue(cell.getBorder() instanceof MatteBorder);
		});
	}

	@Test
	public void aComparisonPairShowsEachPlayersOwnClueProgress() throws Exception
	{
		edt(() ->
		{
			seedSelf(clog("Seeded", 1, false));
			seedRival(clog("Rival", 3, true));
			List<ClueSummaryTooltip> cards = new ArrayList<>();
			JToolTip pair = clues.createToolTip();
			for (Component child : pair.getComponents())
			{
				if (child instanceof ClueSummaryTooltip)
				{
					cards.add((ClueSummaryTooltip) child);
				}
			}
			assertEquals(2, cards.size());
			ClueSummaryTooltip blue = cards.get(0);
			ClueSummaryTooltip red = cards.get(1);
			assertEquals(1, field(blue, "counts", int[][].class)[4][0]);
			assertEquals(4, field(red, "counts", int[][].class)[4][0]);
			assertEquals(0, field(blue, "counts", int[][].class)[7][0]);
			assertEquals(1, field(red, "counts", int[][].class)[7][0]);
			// 3rd Age is the first rare row, and the Mimic's ring is not part of that set.
			assertEquals(1, field(blue, "rareCounts", int[][].class)[0][0]);
			assertEquals(3, field(red, "rareCounts", int[][].class)[0][0]);

			// Either side's row opens the pair, not one player's modal.
			openRare(red, 0);
			assertTrue(pinned.get(0) instanceof SideBySideTooltip);
		});
	}

	@Test
	public void aPairedCellCardsRivalSideIsTheRivalsOwn() throws Exception
	{
		edt(() ->
		{
			seedSelf(clog("Seeded", 1, false));
			seedRival(clog("Rival", 3, true));
			// The blue player's hiscores are gone; the rival's are in.
			set(field(panel, "lookupSession", LookupSession.class), "hiscoreResult", null);
			JPanel cell = new JPanel();
			JLabel owner = new JLabel();
			cell.add(owner);
			List<ImgTooltip> sides = new ArrayList<>();
			for (Component child : cells.buildCellTooltipFor(owner, HiscoreSkill.ZULRAH).getComponents())
			{
				if (child instanceof ImgTooltip)
				{
					sides.add((ImgTooltip) child);
				}
			}
			assertEquals(2, sides.size());
			// Neither log has Zulrah's page: each side's notice goes by its own player's hiscores.
			assertEquals("Rival hasn't synced a Collection Log", field(sides.get(1), "notice", String.class));
			assertEquals("Loading catalog...", field(sides.get(0), "notice", String.class));
			// And both titles open the boss's wiki page.
			String wiki = PanelData.bossWikiPage(HiscoreSkill.ZULRAH);
			assertEquals(wiki, field(sides.get(0), "titleWikiPage", String.class));
			assertEquals(wiki, field(sides.get(1), "titleWikiPage", String.class));
		});
	}

	@Test
	public void theCombatSummaryCarriesThePlayersPvpScores() throws Exception
	{
		edt(() ->
		{
			seedSelf(clog("Seeded", 1, false));
			PvmSummaryTooltip tip = (PvmSummaryTooltip) panel.combatCell().createToolTip();
			// An unranked activity's -1 reads "--" on its tile.
			assertArrayEquals(new int[]{-1, 1_234_567, -1, 42, -1}, field(tip, "pvpScores", int[].class));
		});
	}

	// Dylan 11/16: 2.8.2's Soul Wars tile closed the Combat Profile, as the panel never gave the card a way to open a
	// page. Its LMS and Soul Wars tiles open their log pages where the summary was.
	@Test
	@SuppressWarnings("unchecked")
	public void theCombatSummarysPvpTilesOpenTheirLogPagesInPlace() throws Exception
	{
		edt(() ->
		{
			seedSelf(clog("Seeded", 1, false));
			// The panel's cards pin through the same stand-in as the cells.
			set(field(panel, "summaryCards", SummaryCards.class), "tooltipController",
				field(cells, "tooltipController", TooltipController.class));
			JLabel combat = panel.combatCell();
			PvmSummaryTooltip tip = (PvmSummaryTooltip) combat.createToolTip();
			java.util.function.BiConsumer<MouseEvent, String> open =
				field(tip, "onOpenPage", java.util.function.BiConsumer.class);
			assertTrue("the panel gives the card a way to open a page", open != null);
			open.accept(new MouseEvent(tip, MouseEvent.MOUSE_PRESSED, 0L, 0, 5, 5, 1, false, MouseEvent.BUTTON1), "soul_wars");
			assertEquals(1, pinned.size());
			assertSame(combat, pinnedOn.get(0));
		});
	}

	@Test
	public void theSkillGridSitsWhereTheSettingSaysItDoes() throws Exception
	{
		edt(() ->
		{
			JPanel fixed = field(panel, "fixedSkillsHost", JPanel.class);
			JPanel tray = field(panel, "traySkillsHost", JPanel.class);
			assertEquals(1, fixed.getComponentCount());
			assertEquals(0, tray.getComponentCount());

			skillDisplay = SkillDisplay.TRAY;
			panel.onConfigChanged("skillDisplay");
			assertEquals(0, fixed.getComponentCount());
			assertEquals(1, tray.getComponentCount());
		});
	}

	@Test
	public void aRareRowWhoseTierTheClientLacksIsSkippedNotFatal()
	{
		List<RareRow> rows = PanelData.rareRows(Arrays.asList(
			new String[]{"gilded", "Gilded", "Gilded", "-", "Gilded equipment", "-", "gilded_items", "3481"},
			new String[]{"new_rare", "New (Rare)", "New Rare", "CLUE_SCROLL_NOT_YET", "Page", "page", "gilded_items", "1"},
			new String[]{"hard_rare", "Hard", "Hard Rare", "CLUE_SCROLL_HARD", "Page", "page", "hard_rare_items", "20544"}));
		assertEquals(Arrays.asList("gilded", "hard_rare"), rows.stream().map(RareRow::getKey).collect(Collectors.toList()));
		assertEquals(HiscoreSkill.CLUE_SCROLL_HARD, rows.get(1).getTier());
	}

	@Test
	public void theRareRowsAreClueRareRowsTsvRowForRow()
	{
		List<RareRow> rows = PanelData.RARE_ROWS;
		assertEquals(Arrays.asList(PanelData.CLOG_THIRD_AGE, PanelData.CLOG_GILDED, "hard_rare",
			"elite_rare", "master_rare"), rows.stream().map(RareRow::getKey).collect(Collectors.toList()));
		assertEquals(Arrays.asList("3rd Age", "Gilded", "Hard Treasure Trails (Rare)", "Elite Treasure Trails (Rare)",
			"Master Treasure Trails (Rare)"), rows.stream().map(RareRow::getName).collect(Collectors.toList()));
		assertArrayEquals(new String[]{"3rd Age", "Gilded", "Hard", "Elite", "Master"},
			ClueSummaryTooltip.RARE_LABELS);
		assertEquals(Arrays.asList(null, null, HiscoreSkill.CLUE_SCROLL_HARD, HiscoreSkill.CLUE_SCROLL_ELITE,
			HiscoreSkill.CLUE_SCROLL_MASTER), rows.stream().map(RareRow::getTier).collect(Collectors.toList()));
		assertEquals(Arrays.asList("3rd Age equipment", "Gilded equipment",
			"Collection log#Hard Treasure Trail Rewards (Rare)", "Collection log#Elite Treasure Trail Rewards (Rare)",
			"Collection log#Master Treasure Trail Rewards (Rare)"), rows.stream().map(RareRow::getWikiPage)
			.collect(Collectors.toList()));
		assertEquals(Arrays.asList(null, null, "hard_treasure_trails_rare", "elite_treasure_trails_rare",
			"master_treasure_trails_rare"), rows.stream().map(RareRow::getPage).collect(Collectors.toList()));
		assertArrayEquals(PanelData.THIRD_AGE_ITEMS, rows.get(0).getItems());
		assertArrayEquals(PanelData.GILDED_ITEMS, rows.get(1).getItems());
		assertArrayEquals(PanelData.RARE_ROWS.get(2).getItems(), rows.get(2).getItems());
		assertArrayEquals(PanelData.RARE_ROWS.get(3).getItems(), rows.get(3).getItems());
		assertArrayEquals(PanelData.RARE_ROWS.get(4).getItems(), rows.get(4).getItems());
		assertArrayEquals(new int[]{10348, 3481, 20544, 20543, 19836},
			rows.stream().mapToInt(RareRow::getIconItemId).toArray());
	}

	@SuppressWarnings("unchecked")
	private static void openRare(ClueSummaryTooltip tip, int row)
	{
		MouseEvent press = new MouseEvent(tip, MouseEvent.MOUSE_PRESSED, 0L, 0, 5, 5, 1, false, MouseEvent.BUTTON1);
		((BiConsumer<MouseEvent, Integer>) field(tip, "onOpenRare", BiConsumer.class)).accept(press, row);
	}

	private void seedSelf(ClogResult clog)
	{
		HiscoreResult hiscore = hiscore();
		field(panel, "lookupSession", LookupSession.class).adoptState(hiscore, clog, null, "Seeded");
		cells.renderHiscore(hiscore);
		cells.renderClog(clog);
		cells.rebuildPrimaryTooltips();
	}

	private void seedRival(ClogResult clog)
	{
		try
		{
			ComparisonController comparison = field(panel, "comparison", ComparisonController.class);
			Constructor<?> ctor = Class.forName("com.killclog.ComparisonController$ComparedPlayer")
				.getDeclaredConstructors()[0];
			ctor.setAccessible(true);
			set(comparison, "compared", ctor.newInstance(1, hiscore(), clog, null, "Rival", null));
			set(comparison, "comparisonMode", true);
		}
		catch (ReflectiveOperationException e)
		{
			throw new AssertionError(e);
		}
	}

	private static HiscoreResult hiscore()
	{
		Map<String, Integer> activities = new HashMap<>();
		activities.put(HiscoreSkill.CLUE_SCROLL_HARD.getName(), 3);
		activities.put(HiscoreSkill.CLUE_SCROLL_ALL.getName(), 3);
		activities.put("Soul Wars Zeal", 1_234_567);
		activities.put("Bounty Hunter - Hunter", 42);
		return TestViews.hiscore(AccountType.REGULAR, new HashMap<>(), Collections.emptyMap(),
			activities, Collections.emptyMap(), Collections.emptyMap(), 0, 0L, 0, 0);
	}

	/** A hard clue page of the 3rd age set plus its ring; the player owns some pieces and maybe the ring. */
	private static ClogResult clog(String name, int thirdAge, boolean ring)
	{
		List<Integer> page = new ArrayList<>();
		List<ClogResult.ClogItem> owned = new ArrayList<>();
		for (int id : PanelData.THIRD_AGE_ITEMS)
		{
			if (id != PanelData.THIRD_AGE_RING_ITEM_ID)
			{
				page.add(id);
				if (owned.size() < thirdAge)
				{
					owned.add(new ClogResult.ClogItem(id, 1, null));
				}
			}
		}
		page.add(PanelData.THIRD_AGE_RING_ITEM_ID);
		if (ring)
		{
			owned.add(new ClogResult.ClogItem(PanelData.THIRD_AGE_RING_ITEM_ID, 1, null));
		}
		Map<String, List<ClogResult.ClogItem>> obtained = new HashMap<>();
		obtained.put("hard_treasure_trails", owned);
		Map<String, List<Integer>> categories = new HashMap<>();
		categories.put("hard_treasure_trails", page);
		return new ClogResult(name, obtained, categories, new HashMap<>(), null, null);
	}

	private static <T> T field(Object target, String name, Class<T> type)
	{
		try
		{
			return type.cast(declared(target, name).get(target));
		}
		catch (ReflectiveOperationException e)
		{
			throw new AssertionError(e);
		}
	}

	private static void set(Object target, String name, Object value)
	{
		try
		{
			declared(target, name).set(target, value);
		}
		catch (ReflectiveOperationException e)
		{
			throw new AssertionError(e);
		}
	}

	private static Field declared(Object target, String name) throws NoSuchFieldException
	{
		for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass())
		{
			try
			{
				Field field = type.getDeclaredField(name);
				field.setAccessible(true);
				return field;
			}
			catch (NoSuchFieldException e)
			{
				// Keep climbing: the field may belong to a parent.
			}
		}
		throw new NoSuchFieldException(name);
	}

	private static void edt(Runnable action) throws Exception
	{
		SwingUtilities.invokeAndWait(action);
	}
}
