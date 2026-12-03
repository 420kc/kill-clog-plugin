/*
 * Copyright (c) 2026, 420 kc <dyl@420kc.dev>
 */
package com.killclog;

import java.awt.*;
import java.awt.event.*;
import javax.swing.*;
import lombok.*;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.util.ColorUtil;

/**
 * The tray that slides open and shut under the panel. The panel gives it what to show and is told each toggle; the tray
 * keeps whether it is open, the clip that hides what hasn't slid out yet, the separator that is its one toggle, and the
 * timer that slides it. The clip and the separator are plain components, so the panel places them in its own layout.
 */
public class ActivitiesTray
{
	// The toggle lifts its bar toward white while hovered, so it reads on any theme: RuneLite's grey 40 becomes 46.
	private static final double HOVER_TINT = 6 / 215.0;
	/** The separator's height, which the boss list's divider under its search matches. */
	static final int SEPARATOR_HEIGHT = 7;
	private static final long SLIDE_MS = 150;
	private static final int SLIDE_TICK_MS = 12;

	private final JPanel content;
	@Getter
	private final JPanel clip;
	@Getter
	private final JPanel separator;
	private final Runnable onToggle;
	private boolean expanded;
	// Activity Tray Divider Toggle: off, the separator is a plain divider and the tray stays open.
	private boolean clickable;
	private Timer slideTimer;
	// Told when a close has finished sliding: the panel moves the toggle up under its top then.
	@Setter(AccessLevel.PACKAGE)
	private Runnable onClosed = () ->
	{
	};

	/**
	 * @param content the JPanel to show / hide inside the tray
	 * @param initiallyExpanded whether the tray starts expanded
	 * @param onToggle invoked after each toggle with the new expanded state (panel persists to config)
	 */
	public ActivitiesTray(JPanel content, boolean initiallyExpanded, OnToggle onToggle)
	{
		this.content = content;
		this.expanded = initiallyExpanded;
		this.onToggle = () -> onToggle.toggled(expanded);

		this.clip = new JPanel(new BorderLayout())
		{
			@Override
			public Dimension getPreferredSize()
			{
				int h;
				if (slideTimer != null && slideTimer.isRunning())
				{
					h = super.getPreferredSize().height;
				}
				else if (expanded)
				{
					h = content.getPreferredSize().height;
				}
				else
				{
					h = 0;
				}
				return new Dimension(content.getPreferredSize().width, h);
			}
		};
		clip.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		clip.add(content, BorderLayout.NORTH);
		clip.setPreferredSize(new Dimension(0, expanded ? content.getPreferredSize().height : 0));
		clip.setVisible(expanded);

		// The separator is the tray's only toggle, so it shows open or shut: hidden while shut, one close could never
		// be undone.
		this.separator = new JPanel();
		separator.setBackground(ColorScheme.DARK_GRAY_COLOR);
		separator.setPreferredSize(new Dimension(0, SEPARATOR_HEIGHT));
		// Its colors are read as the mouse comes and goes, so they follow the panel's background whatever it is now.
		separator.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mousePressed(MouseEvent e)
			{
				if (clickable)
				{
					toggle();
				}
			}

			@Override
			public void mouseEntered(MouseEvent e)
			{
				if (clickable)
				{
					separator.setBackground(ColorUtil.colorLerp(ColorScheme.DARK_GRAY_COLOR, Color.WHITE, HOVER_TINT));
				}
			}

			@Override
			public void mouseExited(MouseEvent e)
			{
				separator.setBackground(ColorScheme.DARK_GRAY_COLOR);
			}
		});
	}

	/** Whether a click on the separator opens and shuts the tray. Turned off, a shut tray opens and stays open. */
	void setClickable(boolean clickable)
	{
		this.clickable = clickable;
		separator.setBackground(ColorScheme.DARK_GRAY_COLOR);
		if (!clickable && !expanded)
		{
			toggle();
		}
	}

	/** Run the slide animation, flip {@link #expanded}, and notify the onToggle hook. */
	public void toggle()
	{
		// Read before the stop: a running slide's clip is where it is now, a stopped one jumps to its end.
		int startHeight = clip.getPreferredSize().height;
		if (slideTimer != null && slideTimer.isRunning())
		{
			slideTimer.stop();
		}
		expanded = !expanded;
		onToggle.run();

		int targetHeight = expanded ? content.getPreferredSize().height : 0;
		if (expanded)
		{
			clip.setVisible(true);
		}

		long startTime = System.currentTimeMillis();
		slideTimer = new Timer(SLIDE_TICK_MS, null);
		slideTimer.addActionListener(e ->
		{
			long elapsed = System.currentTimeMillis() - startTime;
			float progress = Math.min(1f, (float) elapsed / SLIDE_MS);
			// Ease-out: 1 - (1-t)^2
			float eased = 1f - (1f - progress) * (1f - progress);
			int height = startHeight + Math.round((targetHeight - startHeight) * eased);
			clip.setPreferredSize(new Dimension(0, height));
			clip.getParent().revalidate();

			if (progress >= 1f)
			{
				slideTimer.stop();
				if (!expanded)
				{
					clip.setVisible(false);
					onClosed.run();
				}
			}
		});
		slideTimer.start();
	}

	/** Toggle callback the panel implements (typically: persist the new state to config). */
	public interface OnToggle
	{
		void toggled(boolean expanded);
	}
}
