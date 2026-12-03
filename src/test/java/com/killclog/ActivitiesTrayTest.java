package com.killclog;

import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import javax.swing.*;
import org.junit.Test;
import static org.junit.Assert.*;

/** The tray opens and shuts from its divider only when the setting allows it, and a reversed slide never jumps. */
public class ActivitiesTrayTest
{
	private final List<Boolean> toggles = new ArrayList<>();
	private ActivitiesTray tray;

	private void build(boolean open) throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			JPanel content = new JPanel();
			content.setPreferredSize(new Dimension(100, 80));
			tray = new ActivitiesTray(content, open, toggles::add);
			// The slide revalidates the clip's parent, as the panel's layout does.
			new JPanel().add(tray.getClip());
		});
	}

	private void pressDivider() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			JPanel divider = tray.getSeparator();
			MouseEvent press = new MouseEvent(divider, MouseEvent.MOUSE_PRESSED, 0L, 0, 1, 1, 1, false, MouseEvent.BUTTON1);
			for (MouseListener listener : divider.getMouseListeners())
			{
				listener.mousePressed(press);
			}
		});
	}

	@Test
	public void withTheToggleOffTheDividerDoesNothingAndAShutTrayOpens() throws Exception
	{
		build(false);
		SwingUtilities.invokeAndWait(() -> tray.setClickable(false));
		assertEquals("a tray left shut opens when the toggle is off", Collections.singletonList(true), toggles);
		pressDivider();
		assertEquals("the divider is only a divider", 1, toggles.size());
	}

	@Test
	public void withTheToggleOnTheDividerOpensAndShutsAndTurningItOffOpens() throws Exception
	{
		build(true);
		SwingUtilities.invokeAndWait(() -> tray.setClickable(true));
		assertTrue("an open tray stays as it is", toggles.isEmpty());
		pressDivider();
		assertEquals(Collections.singletonList(false), toggles);
		SwingUtilities.invokeAndWait(() -> tray.setClickable(false));
		assertEquals(Arrays.asList(false, true), toggles);
	}

	@Test
	public void onlyAClickableDividerAnswersTheHoverAndTurningItOffDropsTheTint() throws Exception
	{
		build(true);
		Color rest = net.runelite.client.ui.ColorScheme.DARK_GRAY_COLOR;
		Color[] seen = new Color[3];
		SwingUtilities.invokeAndWait(() ->
		{
			JPanel divider = tray.getSeparator();
			MouseEvent enter = new MouseEvent(divider, MouseEvent.MOUSE_ENTERED, 0L, 0, 1, 1, 0, false);
			tray.setClickable(false);
			for (MouseListener listener : divider.getMouseListeners())
			{
				listener.mouseEntered(enter);
			}
			seen[0] = divider.getBackground();
			tray.setClickable(true);
			for (MouseListener listener : divider.getMouseListeners())
			{
				listener.mouseEntered(enter);
			}
			seen[1] = divider.getBackground();
			tray.setClickable(false);
			seen[2] = divider.getBackground();
		});
		assertEquals("a plain divider doesn't light up", rest, seen[0]);
		assertNotEquals("a clickable one does", rest, seen[1]);
		assertEquals("turned off under the pointer, it doesn't stay lit", rest, seen[2]);
	}

	@Test
	public void aSecondClickMidSlideReversesFromWhereTheTrayIs() throws Exception
	{
		build(true);
		SwingUtilities.invokeAndWait(() ->
		{
			tray.toggle();
			tray.toggle();
		});
		// Shut then straight back open: the tray never moved, so it stays at its full height the whole slide.
		Thread.sleep(60);
		int[] height = new int[1];
		SwingUtilities.invokeAndWait(() -> height[0] = tray.getClip().getPreferredSize().height);
		assertEquals(80, height[0]);
	}
}
