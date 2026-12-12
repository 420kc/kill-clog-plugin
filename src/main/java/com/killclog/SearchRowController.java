package com.killclog;

import java.awt.*;
import java.awt.event.*;
import java.util.function.BooleanSupplier;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import lombok.*;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.components.IconTextField;

/**
 * The search row's behaviour: Enter looks a name up, the compare icon switches the row into entering a second player
 * and back out, and the search glass looks you up. It holds no lookup state of its own: it calls the panel's lookups
 * and asks whether a comparison runs.
 */
final class SearchRowController
{
	private static final int SEARCH_ICON_HIT_X = 32;
	private static final int COMPARE_ICON_WIDTH = 22;

	private final JPanel searchRow;
	private final IconTextField searchBar;
	private final JLabel compareLabel;
	private final JTextField searchTextField;
	private final BooleanSupplier comparisonMode;
	private final BooleanSupplier compareLookupInFlight;
	private final Runnable normalLookup;
	private final Runnable compareLookup;
	private final Runnable comparisonExit;
	private final Runnable clearSearchStatus;
	private final Runnable lookupSelf;
	private final Runnable panelRevalidate;
	private final ImageIcon compareIconDim;
	private final ImageIcon compareIconBright;
	private final ImageIcon searchIconDim;
	private final ImageIcon searchIconBright;
	private final KeyListener compareEntryKeyListener;

	@Getter(AccessLevel.PACKAGE)
	private boolean compareEntryMode;
	private boolean compareIconHover;
	private boolean searchRowHover;
	private boolean compareAvailable;
	private boolean comparisonEnabled = true;

	SearchRowController(
		JPanel searchRow,
		IconTextField searchBar,
		JLabel compareLabel,
		JTextField searchTextField,
		Color textDim,
		BooleanSupplier comparisonMode,
		BooleanSupplier compareLookupInFlight,
		Runnable normalLookup,
		Runnable compareLookup,
		Runnable comparisonExit,
		Runnable clearSearchStatus,
		Runnable lookupSelf,
		Runnable panelRevalidate)
	{
		this.searchRow = searchRow;
		this.searchBar = searchBar;
		this.compareLabel = compareLabel;
		this.searchTextField = searchTextField;
		this.comparisonMode = comparisonMode;
		this.compareLookupInFlight = compareLookupInFlight;
		this.normalLookup = normalLookup;
		this.compareLookup = compareLookup;
		this.comparisonExit = comparisonExit;
		this.clearSearchStatus = clearSearchStatus;
		this.lookupSelf = lookupSelf;
		this.panelRevalidate = panelRevalidate;
		compareIconDim = new ImageIcon(KillClogIcons.makeCompareIcon(
			KillClogColors.COMPARE_BLUE, KillClogColors.COMPARE_RED, 0.55f));
		compareIconBright = new ImageIcon(KillClogIcons.makeCompareIcon(
			KillClogColors.COMPARE_BLUE, KillClogColors.COMPARE_RED, 1.0f));
		searchIconDim = new ImageIcon(KillClogIcons.makeSearchIcon(textDim, 0.70f));
		searchIconBright = new ImageIcon(KillClogIcons.makeSearchIcon(textDim, 1.0f));
		compareEntryKeyListener = new KeyAdapter()
		{
			@Override
			public void keyPressed(KeyEvent e)
			{
				if (e.getKeyCode() == KeyEvent.VK_ESCAPE)
				{
					exitEntry();
				}
			}
		};
	}

	void install()
	{
		searchBar.addActionListener(e ->
		{
			if (compareEntryMode)
			{
				compareLookup.run();
			}
			else
			{
				normalLookup.run();
			}
		});

		compareLabel.setIcon(compareIconDim);
		compareLabel.setHorizontalAlignment(JLabel.CENTER);
		compareLabel.setVerticalAlignment(JLabel.CENTER);
		compareLabel.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		compareLabel.setOpaque(true);
		// Mirror the search glass's left inset: glyph sits 8 px from the right edge.
		compareLabel.setBorder(new EmptyBorder(0, 0, 0, 7));
		compareLabel.setVisible(false);
		compareLabel.setPreferredSize(new Dimension(COMPARE_ICON_WIDTH, 30));

		MouseAdapter searchRowHoverSync = new MouseAdapter()
		{
			@Override
			public void mouseEntered(MouseEvent e)
			{
				setSearchRowHover(true);
			}

			@Override
			public void mouseExited(MouseEvent e)
			{
				SwingUtilities.invokeLater(() ->
				{
					if (!isMouseInsideSearchRow())
					{
						setSearchRowHover(false);
					}
				});
			}
		};
		installMouseListenerDeep(searchRow, searchRowHoverSync);

		installMouseListenerDeep(searchBar, new MouseAdapter()
		{
			@Override
			public void mouseClicked(MouseEvent e)
			{
				if (!SwingUtilities.isLeftMouseButton(e) || e.getClickCount() != 2)
				{
					return;
				}
				Point p = SwingUtilities.convertPoint(e.getComponent(), e.getPoint(), searchBar);
				if (p.x <= SEARCH_ICON_HIT_X)
				{
					lookupSelf.run();
				}
			}
		});

		// The row's hover comes from the listener installed through the whole row above, this label included.
		compareLabel.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mousePressed(MouseEvent e)
			{
				toggleEntry();
			}

			@Override
			public void mouseEntered(MouseEvent e)
			{
				compareIconHover = true;
				refreshIcon();
			}

			@Override
			public void mouseExited(MouseEvent e)
			{
				compareIconHover = false;
				refreshIcon();
			}
		});
	}

	int compareIconWidth()
	{
		return compareLabel.isVisible() ? COMPARE_ICON_WIDTH : 0;
	}

	void setCompareVisible(boolean visible)
	{
		compareAvailable = visible;
		applyCompareVisibility();
	}

	void setComparisonEnabled(boolean enabled)
	{
		comparisonEnabled = enabled;
		if (!enabled)
		{
			compareIconHover = false;
			exitIfActive();
		}
		applyCompareVisibility();
	}

	private void applyCompareVisibility()
	{
		compareLabel.setVisible(comparisonEnabled && compareAvailable);
		refreshIcon();
		searchRow.revalidate();
	}

	void toggleEntry()
	{
		if (!comparisonEnabled)
		{
			return;
		}
		if (busy())
		{
			exitEntry();
		}
		else
		{
			enterEntry();
		}
	}

	void exitIfActive()
	{
		if (busy())
		{
			exitEntry();
		}
	}

	/** Comparing in any way: typing a rival's name, a comparison on screen, or one being looked up. */
	private boolean busy()
	{
		return compareEntryMode || comparisonMode.getAsBoolean() || compareLookupInFlight.getAsBoolean();
	}

	void onComparisonExit()
	{
		searchBar.setText("");
		searchBar.setIcon(IconTextField.Icon.SEARCH);
		resetTextField();
		compareEntryMode = false;
		refreshIcon();
	}

	void onComparisonEnter()
	{
		searchBar.setIcon(IconTextField.Icon.SEARCH);
		searchBar.setText("");
		refreshIcon();
	}

	void refreshIcon()
	{
		boolean active = compareIconHover || compareEntryMode || comparisonMode.getAsBoolean();
		boolean comparing = compareEntryMode || comparisonMode.getAsBoolean();
		compareLabel.setIcon(comparing
			? (compareIconHover ? searchIconBright : searchIconDim)
			: (active ? compareIconBright : compareIconDim));
		compareLabel.setBackground(searchRowHover
			? ColorScheme.DARK_GRAY_HOVER_COLOR
			: ColorScheme.DARKER_GRAY_COLOR);
		if (!compareLookupInFlight.getAsBoolean())
		{
			if (comparing)
			{
				searchBar.setIcon(compareIconBright);
			}
			else
			{
				searchBar.setIcon(IconTextField.Icon.SEARCH);
			}
		}
	}

	private void enterEntry()
	{
		if (!comparisonEnabled)
		{
			return;
		}
		compareEntryMode = true;
		refreshIcon();

		if (searchTextField != null)
		{
			searchTextField.setText("");
			searchTextField.setForeground(KillClogColors.COMPARE_RED);
			searchTextField.setCaretColor(KillClogColors.COMPARE_RED);
			searchTextField.addKeyListener(compareEntryKeyListener);
			searchTextField.requestFocusInWindow();
		}

		clearSearchStatus.run();
		panelRevalidate.run();
	}

	private void exitEntry()
	{
		compareEntryMode = false;
		if (comparisonMode.getAsBoolean() || compareLookupInFlight.getAsBoolean())
		{
			comparisonExit.run();
			return;
		}
		resetTextField();
		searchBar.setText("");
		refreshIcon();
		clearSearchStatus.run();
		panelRevalidate.run();
	}

	private void resetTextField()
	{
		if (searchTextField != null)
		{
			searchTextField.removeKeyListener(compareEntryKeyListener);
			searchTextField.setForeground(Color.WHITE);
			searchTextField.setCaretColor(Color.WHITE);
		}
	}

	private void installMouseListenerDeep(Component component, MouseAdapter adapter)
	{
		component.addMouseListener(adapter);
		if (component instanceof Container)
		{
			for (Component child : ((Container) component).getComponents())
			{
				installMouseListenerDeep(child, adapter);
			}
		}
	}

	private boolean isMouseInsideSearchRow()
	{
		return searchRow.getMousePosition(true) != null;
	}

	private void setSearchRowHover(boolean hover)
	{
		searchRowHover = hover;
		Color background = hover ? ColorScheme.DARK_GRAY_HOVER_COLOR : ColorScheme.DARKER_GRAY_COLOR;
		for (Component part : searchRow.getComponents())
		{
			part.setBackground(background);
		}
	}
}
