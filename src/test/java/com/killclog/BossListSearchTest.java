package com.killclog;

import java.awt.Cursor;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import javax.swing.JLabel;
import net.runelite.client.hiscore.HiscoreSkill;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import javax.swing.JPanel;
import javax.swing.JTextField;
import net.runelite.client.ui.ColorScheme;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The boss list's search row behaves like the panel's search bar (2.6.3): a text cursor, and it lightens on hover. */
public class BossListSearchTest
{
	@Test
	public void theSearchRowShowsTheTextCursorAndLightensUnderTheMouse()
	{
		BossListView list = new BossListView(mock(TooltipController.class), mock(Cells.class), mock(ClogPages.class), mock(KillClogConfig.class), () -> false);
		JTextField field = TestViews.field(list, "search");
		JPanel row = (JPanel) field.getParent();
		assertEquals(Cursor.TEXT_CURSOR, field.getCursor().getType());
		// Selected text reads as it does in the panel's search bar: white on the brand orange.
		assertEquals(java.awt.Color.WHITE, field.getSelectedTextColor());
		assertEquals(ColorScheme.BRAND_ORANGE_TRANSPARENT, field.getSelectionColor());
		assertEquals(ColorScheme.DARKER_GRAY_COLOR, row.getBackground());

		for (MouseListener listener : field.getMouseListeners())
		{
			listener.mouseEntered(new MouseEvent(field, MouseEvent.MOUSE_ENTERED, 0, 0, 1, 1, 0, false));
		}
		assertEquals(ColorScheme.DARK_GRAY_HOVER_COLOR, row.getBackground());
		for (MouseListener listener : field.getMouseListeners())
		{
			listener.mouseExited(new MouseEvent(field, MouseEvent.MOUSE_EXITED, 0, 0, 1, 1, 0, false));
		}
		assertEquals(ColorScheme.DARKER_GRAY_COLOR, row.getBackground());
	}

	@Test
	public void theSearchRowAndItsDividerMatchThePanelsSearchBarAndSeparator()
	{
		BossListView list = new BossListView(mock(TooltipController.class), mock(Cells.class), mock(ClogPages.class), mock(KillClogConfig.class), () -> false);
		JTextField field = TestViews.field(list, "search");
		JPanel row = (JPanel) field.getParent();
		assertEquals(30, row.getPreferredSize().height);
		assertEquals(30, row.getMaximumSize().height);
		java.awt.Container root = row.getParent();
		java.awt.Component divider = root.getComponent(1);
		assertEquals(7, divider.getPreferredSize().height);
		assertEquals(7, divider.getMaximumSize().height);
	}

	@Test
	public void theSearchTextIsGreyscaleLikeThePanelsLabels()
	{
		// Without the panel's text hint Swing takes the desktop's ClearType, colour fringes on the typed text.
		BossListView list = new BossListView(mock(TooltipController.class), mock(Cells.class), mock(ClogPages.class), mock(KillClogConfig.class), () -> false);
		JTextField field = TestViews.field(list, "search");
		assertEquals(java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON,
			field.getClientProperty(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING));
	}

	@Test
	public void aSearchKeepsTheListsHeightSoAShorterListNeverMovesTheScroll()
	{
		BossListView list = new BossListView(mock(TooltipController.class), mock(Cells.class), mock(ClogPages.class), mock(KillClogConfig.class), () -> false);
		javax.swing.JPanel root = list.component();
		root.setSize(root.getPreferredSize());
		int full = root.getHeight();

		// The hidden rows leave empty space at the bottom while the search is typed.
		list.filter("vork");
		assertEquals(full, root.getPreferredSize().height);
		list.filter("vorkath");
		assertEquals(full, root.getPreferredSize().height);

		// Cleared, the list is its own height again.
		list.filter("");
		assertEquals(full, root.getPreferredSize().height);
		list.filter("zzzz");
		root.setSize(root.getPreferredSize());
		list.filter("");
		root.setSize(root.getPreferredSize());
		list.filter("vork");
		assertEquals("a new search starts from the list's full height", full, root.getPreferredSize().height);
	}

	@Test
	public void aSearchWithADigitAlsoFindsBossesByTheirCountAsTheRowShowsIt()
	{
		// Dylan 10/13: "147k" finds Marni's Callisto; "420" on 420 kc's board finds every count with 420 in it.
		Map<HiscoreSkill, JLabel> grid = new EnumMap<>(HiscoreSkill.class);
		Cells cells = mock(Cells.class);
		for (HiscoreSkill boss : PanelData.BOSSES)
		{
			JLabel label = new JLabel("--");
			grid.put(boss, label);
			when(cells.getBossLabel(boss)).thenReturn(label);
		}
		BossListView list = new BossListView(mock(TooltipController.class), cells, mock(ClogPages.class), mock(KillClogConfig.class), () -> true);
		grid.get(HiscoreSkill.CALLISTO).setText("147k");
		grid.get(HiscoreSkill.ARTIO).setText("1420");
		grid.get(HiscoreSkill.VORKATH).setText("420");
		grid.get(HiscoreSkill.ZULRAH).setText("4200");
		list.resyncAll();

		list.filter("147k");
		assertEquals(List.of("Callisto"), shown(list));
		list.filter("420");
		assertEquals(List.of("Artio", "Vorkath", "Zulrah"), shown(list));
		list.filter("142");
		assertEquals(List.of("Artio"), shown(list));
		// Letters alone keep to names, so "k" never brings every "147k".
		list.filter("k");
		assertEquals(false, shown(list).contains("Callisto"));
		// A count landing under a typed search joins it once the panel refreshes the search, after every count has
		// landed: once a lookup, never once a label.
		JTextField field = TestViews.field(list, "search");
		field.setText("420");
		grid.get(HiscoreSkill.CALLISTO).setText("420");
		assertEquals("the row holds the count", "420", ((JLabel) TestViews.field(
			((Map<?, ?>) TestViews.field(list, "rows")).get(HiscoreSkill.CALLISTO), "kc")).getText());
		list.refresh();
		assertEquals(List.of("Artio", "Callisto", "Vorkath", "Zulrah"), shown(list));
	}

	@Test
	public void aSearchReachesEveryCollectionLogPageWithItsCountInTheListsColors()
	{
		// Dylan 10/24: 'mix' lists Mastering Mixology, a page with no hiscore row, its count where a kill count goes.
		ClogPages pages = mock(ClogPages.class);
		when(pages.searchPages()).thenReturn(List.of("mastering_mixology", "barbarian_assault"));
		when(pages.name("mastering_mixology")).thenReturn("Mastering Mixology");
		when(pages.name("barbarian_assault")).thenReturn("Barbarian Assault");
		when(pages.firstItem(org.mockito.ArgumentMatchers.anyString())).thenReturn(-1);
		when(pages.count("mastering_mixology")).thenReturn(new int[]{12, 31});
		KillClogConfig config = mock(KillClogConfig.class);
		BossListView list = new BossListView(mock(TooltipController.class), mock(Cells.class), pages, config, () -> false);
		Map<String, Object> rows = TestViews.field(list, "pageRows");
		assertEquals("the unfiltered list has no page rows", 0, rows.size());

		JTextField field = TestViews.field(list, "search");
		field.setText("mix");
		assertEquals(List.of("Mastering Mixology"), shownPages(list));
		JLabel count = TestViews.field(rows.get("mastering_mixology"), "kc");
		assertEquals("12/31", count.getText());
		assertEquals("without the highlighter, the count color", KillClogColors.KC_COLOR, count.getForeground());

		when(config.completionistHighlighter()).thenReturn(true);
		when(config.inProgressClogColor()).thenReturn(java.awt.Color.ORANGE);
		list.refresh();
		assertEquals("under it, the progression colors", java.awt.Color.ORANGE, count.getForeground());

		field.setText("vorkath");
		assertEquals(List.of(), shownPages(list));
		field.setText("");
		assertEquals(List.of(), shownPages(list));
	}

	private static List<String> shownPages(BossListView list)
	{
		List<String> names = new ArrayList<>();
		Map<String, Object> rows = TestViews.field(list, "pageRows");
		rows.forEach((key, row) ->
		{
			JPanel panel = TestViews.field(row, "panel");
			if (panel.isVisible())
			{
				names.add(((JLabel) TestViews.field(row, "name")).getText());
			}
		});
		return names;
	}

	// Dylan 11/9: a boss is found by what it drops.
	@Test
	public void anItemsNameFindsTheBossesWhoseLogHoldsIt()
	{
		Cells cells = mock(Cells.class);
		for (HiscoreSkill boss : PanelData.BOSSES)
		{
			when(cells.getBossLabel(boss)).thenReturn(new JLabel("--"));
		}
		ClogPages pages = mock(ClogPages.class);
		when(pages.pagesWithItem("twisted bow")).thenReturn(java.util.Set.of("chambers_of_xeric"));
		BossListView list = new BossListView(mock(TooltipController.class), cells, pages, mock(KillClogConfig.class), () -> true);
		list.resyncAll();

		list.filter("Twisted bow");
		assertEquals(List.of("Chambers of Xeric", "Chambers of Xeric: Challenge Mode"), shown(list));

		// A number is a count, never an item's name (the review of 11/10: "100" brought Last Man Standing's row).
		org.mockito.Mockito.clearInvocations(pages);
		list.filter("100");
		org.mockito.Mockito.verify(pages, org.mockito.Mockito.never()).pagesWithItem(org.mockito.ArgumentMatchers.anyString());
	}

	private static List<String> shown(BossListView list)
	{
		List<String> names = new ArrayList<>();
		Map<HiscoreSkill, Object> rows = TestViews.field(list, "rows");
		rows.forEach((boss, row) ->
		{
			JPanel panel = TestViews.field(row, "panel");
			if (panel.isVisible())
			{
				names.add(boss.getName());
			}
		});
		names.sort(String::compareTo);
		return names;
	}
}
