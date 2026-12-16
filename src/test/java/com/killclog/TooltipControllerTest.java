package com.killclog;

import java.awt.Component;
import java.awt.Dimension;
import java.awt.GraphicsConfiguration;
import java.awt.GraphicsDevice;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.AWTEventListener;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JToolTip;
import javax.swing.Popup;
import javax.swing.PopupFactory;
import javax.swing.SwingUtilities;
import javax.swing.ToolTipManager;
import org.junit.Test;
import static org.junit.Assert.*;

public class TooltipControllerTest
{
	private TooltipMode mode = TooltipMode.CLICK;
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
	};

	@Test
	public void tintLiftsTheCellsOwnBackgroundAndGivesItBack()
	{
		TooltipController controller = new TooltipController(new KillClogConfig()
		{
		});
		for (java.awt.Color rest : new java.awt.Color[]{net.runelite.client.ui.ColorScheme.DARKER_GRAY_COLOR,
			new java.awt.Color(13, 39, 18)})
		{
			javax.swing.JPanel cell = new javax.swing.JPanel();
			cell.setBackground(rest);
			javax.swing.JLabel label = new javax.swing.JLabel();
			cell.add(label);
			controller.addCellHoverEffect(cell, label);
			for (java.awt.event.MouseListener listener : label.getMouseListeners())
			{
				listener.mouseEntered(new MouseEvent(label, MouseEvent.MOUSE_ENTERED, 0, 0, 1, 1, 0, false));
			}
			// 5% toward white: RuneLite's grey 30 is the 41 Tint has always shown; a green is lifted, never greyed.
			java.awt.Color lifted = cell.getBackground();
			assertEquals(rest.getRed() + Math.round((255 - rest.getRed()) * 0.05f), lifted.getRed(), 1);
			assertEquals(rest.getGreen() + Math.round((255 - rest.getGreen()) * 0.05f), lifted.getGreen(), 1);
			controller.resetCellHover();
			assertEquals(rest, cell.getBackground());
		}
	}

	@Test
	public void modeLifecycleNeverChangesGlobalTooltipDelays()
	{
		ToolTipManager manager = ToolTipManager.sharedInstance();
		int originalInitial = manager.getInitialDelay();
		int originalDismiss = manager.getDismissDelay();
		try
		{
			manager.setInitialDelay(321);
			manager.setDismissDelay(4321);
			TooltipController controller = new TooltipController(config);

			controller.activate(new JPanel());
			assertEquals(321, manager.getInitialDelay());
			assertEquals(4321, manager.getDismissDelay());

			mode = TooltipMode.HOVER;
			controller.onTooltipModeChanged();
			mode = TooltipMode.CLICK;
			controller.onTooltipModeChanged();
			controller.deactivate();

			assertEquals(321, manager.getInitialDelay());
			assertEquals(4321, manager.getDismissDelay());
		}
		finally
		{
			manager.setInitialDelay(originalInitial);
			manager.setDismissDelay(originalDismiss);
		}
	}

	@Test
	public void clickModeUnregistersOnlyTrackedComponents() throws Exception
	{
		ToolTipManager manager = ToolTipManager.sharedInstance();
		TooltipController controller = new TooltipController(config);
		JLabel tracked = new JLabel();
		JLabel otherPlugin = new JLabel();
		tracked.setToolTipText("Kill Clog");
		otherPlugin.setToolTipText("Other plugin");

		try
		{
			controller.trackTooltipComponent(tracked);
			flushEdt();
			assertFalse(isRegistered(tracked, manager));
			assertTrue(isRegistered(otherPlugin, manager));
			assertEquals("Kill Clog", tracked.getToolTipText());

			mode = TooltipMode.HOVER;
			controller.onTooltipModeChanged();
			assertTrue(isRegistered(tracked, manager));
			assertTrue(isRegistered(otherPlugin, manager));

			mode = TooltipMode.CLICK;
			controller.onTooltipModeChanged();
			tracked.setToolTipText("Updated Kill Clog");
			flushEdt();
			assertFalse(isRegistered(tracked, manager));
			assertTrue(isRegistered(otherPlugin, manager));
		}
		finally
		{
			tracked.setToolTipText(null);
			otherPlugin.setToolTipText(null);
		}
	}

	@Test
	public void cellPressPinsTooltipInBothModes()
	{
		AtomicInteger pins = new AtomicInteger();
		AtomicInteger dismissedHoverPreviews = new AtomicInteger();
		TooltipController controller = new TooltipController(config)
		{
			@Override
			void dismissHoverPreview(MouseEvent event)
			{
				dismissedHoverPreviews.incrementAndGet();
			}

			@Override
			void showPinnedTooltip(JComponent source, JPanel cell)
			{
				pins.incrementAndGet();
			}
		};
		JPanel cell = new JPanel();
		JLabel label = new JLabel();
		label.setToolTipText("Kill Clog");

		try
		{
			controller.addCellHoverEffect(cell, label);
			pressWithoutToolTipManager(label);
			assertEquals(1, pins.get());
			assertEquals(0, dismissedHoverPreviews.get());

			mode = TooltipMode.HOVER;
			controller.onTooltipModeChanged();
			pressWithoutToolTipManager(label);
			assertEquals(2, pins.get());
			assertEquals(1, dismissedHoverPreviews.get());
		}
		finally
		{
			label.setToolTipText(null);
			controller.deactivate();
		}
	}

	@Test
	public void aModalOpensAnotherOnTheSamePressThatDismissedIt() throws Exception
	{
		List<Component> shown = new ArrayList<>();
		PopupFactory original = PopupFactory.getSharedInstance();
		PopupFactory.setSharedInstance(new PopupFactory()
		{
			@Override
			public Popup getPopup(Component owner, Component contents, int x, int y)
			{
				return new Popup()
				{
					@Override
					public void show()
					{
						shown.add(contents);
					}

					@Override
					public void hide()
					{
						shown.remove(contents);
					}
				};
			}
		});
		GraphicsConfiguration screen = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB)
			.createGraphics().getDeviceConfiguration();
		JPanel cell = new JPanel()
		{
			@Override
			public Point getLocationOnScreen()
			{
				return new Point(10, 10);
			}

			@Override
			public GraphicsConfiguration getGraphicsConfiguration()
			{
				return screen;
			}
		};
		JToolTip summary = new JToolTip();
		JToolTip rare = new JToolTip();
		AtomicBoolean showing = new AtomicBoolean(true);
		JLabel source = new JLabel()
		{
			@Override
			public boolean isShowing()
			{
				return showing.get();
			}

			@Override
			public Point getLocationOnScreen()
			{
				return new Point(10, 10);
			}

			@Override
			public JToolTip createToolTip()
			{
				return summary;
			}
		};
		source.setToolTipText("Clue Summary");
		TooltipController controller = new TooltipController(config);

		try
		{
			SwingUtilities.invokeAndWait(() ->
			{
				controller.showPinnedTooltip(source, cell);
				assertEquals(Collections.singletonList(summary), shown);

				// A press on a row inside the summary reaches the dismiss listener first.
				try
				{
					Field listener = TooltipController.class.getDeclaredField("pinDismissListener");
					listener.setAccessible(true);
					((AWTEventListener) listener.get(controller)).eventDispatched(new MouseEvent(
						summary, MouseEvent.MOUSE_PRESSED, 0L, 0, 5, 5, 1, false, MouseEvent.BUTTON1));
				}
				catch (ReflectiveOperationException e)
				{
					throw new AssertionError(e);
				}
				assertTrue(shown.isEmpty());

				// The row's own request still opens, where a plain re-press of the cell would toggle off.
				controller.pinTooltip(source, cell, rare);
				assertEquals(Collections.singletonList(rare), shown);

				controller.hidePinnedTooltip();
				assertTrue(shown.isEmpty());

				// Once the panel is off screen there is nowhere to open it.
				showing.set(false);
				controller.pinTooltip(source, cell, rare);
				assertTrue(shown.isEmpty());
			});
		}
		finally
		{
			source.setToolTipText(null);
			controller.deactivate();
			PopupFactory.setSharedInstance(original);
		}
	}

	@Test
	public void aPinnedCardsWholeLifeLeavesNothingBehind() throws Exception
	{
		List<Component> shown = new ArrayList<>();
		PopupFactory original = PopupFactory.getSharedInstance();
		PopupFactory.setSharedInstance(new PopupFactory()
		{
			@Override
			public Popup getPopup(Component owner, Component contents, int x, int y)
			{
				return new Popup()
				{
					@Override
					public void show()
					{
						shown.add(contents);
					}

					@Override
					public void hide()
					{
						shown.remove(contents);
					}
				};
			}
		});
		GraphicsConfiguration screen = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB)
			.createGraphics().getDeviceConfiguration();
		JPanel cell = new JPanel()
		{
			@Override
			public Point getLocationOnScreen()
			{
				return new Point(10, 10);
			}

			@Override
			public GraphicsConfiguration getGraphicsConfiguration()
			{
				return screen;
			}
		};
		JToolTip summary = new JToolTip();
		JLabel source = new JLabel()
		{
			@Override
			public boolean isShowing()
			{
				return true;
			}

			@Override
			public Point getLocationOnScreen()
			{
				return new Point(10, 10);
			}

			@Override
			public JToolTip createToolTip()
			{
				return summary;
			}
		};
		source.setToolTipText("Clog Summary");
		TooltipController controller = new TooltipController(config);
		int listeners = java.awt.Toolkit.getDefaultToolkit().getAWTEventListeners().length;

		try
		{
			SwingUtilities.invokeAndWait(() ->
			{
				controller.showPinnedTooltip(source, cell);
				assertEquals(Collections.singletonList(summary), shown);
				assertEquals(listeners + 1, java.awt.Toolkit.getDefaultToolkit().getAWTEventListeners().length);
				assertNull("the source's own tooltip waits while its card is pinned", source.getToolTipText());

				// Summary to tab, tab to page, page back to the summary: each press closes one card and opens
				// the next, and only one dismiss listener is ever installed.
				for (JToolTip next : new JToolTip[]{new JToolTip(), new JToolTip(), summary})
				{
					dismissListener(controller).eventDispatched(new MouseEvent(shown.get(0), MouseEvent.MOUSE_PRESSED,
						0L, 0, 5, 5, 1, false, MouseEvent.BUTTON1));
					assertTrue(shown.isEmpty());
					controller.pinTooltip(source, cell, next);
					assertEquals(Collections.singletonList(next), shown);
					assertEquals(listeners + 1, java.awt.Toolkit.getDefaultToolkit().getAWTEventListeners().length);
				}

				// Escape closes the last card and leaves nothing behind.
				dismissListener(controller).eventDispatched(new java.awt.event.KeyEvent(summary,
					java.awt.event.KeyEvent.KEY_PRESSED, 0L, 0, java.awt.event.KeyEvent.VK_ESCAPE,
					java.awt.event.KeyEvent.CHAR_UNDEFINED));
				assertTrue(shown.isEmpty());
				assertEquals(listeners, java.awt.Toolkit.getDefaultToolkit().getAWTEventListeners().length);
				assertEquals("Clog Summary", source.getToolTipText());
			});
		}
		finally
		{
			source.setToolTipText(null);
			controller.deactivate();
			PopupFactory.setSharedInstance(original);
		}
	}

	private static AWTEventListener dismissListener(TooltipController controller)
	{
		try
		{
			Field listener = TooltipController.class.getDeclaredField("pinDismissListener");
			listener.setAccessible(true);
			return (AWTEventListener) listener.get(controller);
		}
		catch (ReflectiveOperationException e)
		{
			throw new AssertionError(e);
		}
	}

	@Test
	public void aCardOpenedInPlaceOutlinesOnlyThePanelsOwnCells() throws Exception
	{
		PopupFactory original = PopupFactory.getSharedInstance();
		PopupFactory.setSharedInstance(new PopupFactory()
		{
			@Override
			public Popup getPopup(Component owner, Component contents, int x, int y)
			{
				return new Popup()
				{
					@Override
					public void show()
					{
					}

					@Override
					public void hide()
					{
					}
				};
			}
		});
		GraphicsConfiguration screen = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB)
			.createGraphics().getDeviceConfiguration();
		java.awt.Color chrome = net.runelite.client.ui.ColorScheme.DARK_GRAY_COLOR;
		JPanel infoRow = onScreen(screen);
		infoRow.setBackground(chrome);
		JPanel cell = onScreen(screen);
		JLabel name = showingLabel();
		JLabel boss = showingLabel();
		infoRow.add(name);
		cell.add(boss);
		TooltipController controller = new TooltipController(config);
		controller.addCellHoverEffect(cell, boss);

		try
		{
			SwingUtilities.invokeAndWait(() ->
			{
				// The Clog Summary opens a tab from the info row: the row keeps its chrome, with no outline.
				controller.pinTooltipFromPress(name, infoRow, press(name), new JToolTip());
				assertNull(infoRow.getBorder());
				controller.hidePinnedTooltip();
				controller.clearHoveredCell();
				assertEquals(chrome, infoRow.getBackground());
				assertNull(infoRow.getBorder());

				// A raid opened from a boss cell's summary still outlines that cell.
				controller.pinTooltipFromPress(boss, cell, press(boss), new JToolTip());
				assertTrue(cell.getBorder() instanceof javax.swing.border.MatteBorder);
				controller.hidePinnedTooltip();
			});
		}
		finally
		{
			controller.deactivate();
			PopupFactory.setSharedInstance(original);
		}
	}

	@Test
	public void aShiftPressOpensTheCardAndCopiesItAsDrawn() throws Exception
	{
		PopupFactory original = PopupFactory.getSharedInstance();
		PopupFactory.setSharedInstance(new PopupFactory()
		{
			@Override
			public Popup getPopup(Component owner, Component contents, int x, int y)
			{
				return new Popup()
				{
					@Override
					public void show()
					{
					}

					@Override
					public void hide()
					{
					}
				};
			}
		});
		GraphicsConfiguration screen = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB)
			.createGraphics().getDeviceConfiguration();
		JPanel cell = onScreen(screen);
		JLabel boss = showingLabel();
		cell.add(boss);
		TooltipController controller = new TooltipController(config);
		List<BufferedImage> copies = new java.util.concurrent.CopyOnWriteArrayList<>();
		List<Boolean> said = new java.util.concurrent.CopyOnWriteArrayList<>();
		controller.setClipboard(image -> copies.add(image));
		controller.setCardCopied(said::add);
		java.awt.Color drawn = new java.awt.Color(61, 51, 34);
		try
		{
			SwingUtilities.invokeAndWait(() ->
			{
				controller.pinTooltipFromPress(boss, cell, press(boss), card(drawn));
				controller.pinTooltipFromPress(boss, cell, new MouseEvent(boss, MouseEvent.MOUSE_PRESSED, 0L,
					java.awt.event.InputEvent.SHIFT_DOWN_MASK, 5, 5, 1, false, MouseEvent.BUTTON1), card(drawn));
			});
			// The copy waits until the card has finished drawing.
			waitFor(() -> copies.size() == 1);
			assertEquals("only the shift-press copies", 1, copies.size());
			assertEquals(List.of(true), said);
			BufferedImage copy = copies.get(0);
			assertEquals(30, copy.getWidth());
			assertEquals(20, copy.getHeight());
			assertEquals(drawn.getRGB(), copy.getRGB(15, 10));

			// A cell's own press, the way every panel cell opens its card, copies on shift too.
			JLabel cellLabel = new JLabel()
			{
				@Override
				public boolean isShowing()
				{
					return true;
				}

				@Override
				public Point getLocationOnScreen()
				{
					return new Point(10, 10);
				}

				@Override
				public JToolTip createToolTip()
				{
					return card(drawn);
				}
			};
			cellLabel.setToolTipText("card");
			cell.add(cellLabel);
			SwingUtilities.invokeAndWait(() -> controller.pinTooltipFromPress(cellLabel, cell,
				new MouseEvent(cellLabel, MouseEvent.MOUSE_PRESSED, 0L, java.awt.event.InputEvent.SHIFT_DOWN_MASK, 5, 5,
					1, false, MouseEvent.BUTTON1)));
			waitFor(() -> copies.size() == 2);
			assertEquals(2, copies.size());

			// A card closed before its turn is not copied.
			SwingUtilities.invokeAndWait(() ->
			{
				controller.pinTooltipFromPress(boss, cell, new MouseEvent(boss, MouseEvent.MOUSE_PRESSED, 0L,
					java.awt.event.InputEvent.SHIFT_DOWN_MASK, 5, 5, 1, false, MouseEvent.BUTTON1), card(drawn));
				controller.hidePinnedTooltip();
			});
			Thread.sleep(600);
			assertEquals(2, copies.size());

			// A card whose pictures arrive after it opens is copied with them.
			long opened = System.currentTimeMillis();
			java.awt.Color loaded = new java.awt.Color(200, 40, 40);
			SwingUtilities.invokeAndWait(() -> controller.pinTooltipFromPress(boss, cell, new MouseEvent(boss,
				MouseEvent.MOUSE_PRESSED, 0L, java.awt.event.InputEvent.SHIFT_DOWN_MASK, 5, 5, 1, false, MouseEvent.BUTTON1),
				new JToolTip()
				{
					@Override
					public java.awt.Dimension getPreferredSize()
					{
						return new java.awt.Dimension(30, 20);
					}

					@Override
					public void paint(java.awt.Graphics g)
					{
						g.setColor(System.currentTimeMillis() - opened < 300 ? drawn : loaded);
						g.fillRect(0, 0, getWidth(), getHeight());
					}
				}));
			waitFor(() -> copies.size() == 3);
			assertEquals(loaded.getRGB(), copies.get(2).getRGB(15, 10));

			// The right button's menu names both: Open opens, Copy opens and copies.
			javax.swing.JPopupMenu[] menu = new javax.swing.JPopupMenu[1];
			SwingUtilities.invokeAndWait(() ->
			{
				controller.hidePinnedTooltip();
				menu[0] = controller.cardMenu(cellLabel, cell, new MouseEvent(cellLabel, MouseEvent.MOUSE_PRESSED, 0L,
					java.awt.event.InputEvent.BUTTON3_DOWN_MASK, 5, 5, 1, true, MouseEvent.BUTTON3));
				assertEquals("Open", ((javax.swing.JMenuItem) menu[0].getComponent(0)).getText());
				assertEquals("Copy (Shift+Click)", ((javax.swing.JMenuItem) menu[0].getComponent(1)).getText());
				((javax.swing.JMenuItem) menu[0].getComponent(0)).doClick();
				assertTrue(controller.hasPinnedTooltip());
			});
			Thread.sleep(600);
			assertEquals("Open copies nothing", 3, copies.size());
			SwingUtilities.invokeAndWait(() ->
			{
				controller.hidePinnedTooltip();
				((javax.swing.JMenuItem) menu[0].getComponent(1)).doClick();
			});
			waitFor(() -> copies.size() == 4);
		}
		finally
		{
			controller.deactivate();
			PopupFactory.setSharedInstance(original);
		}
	}

	@Test
	public void theMiddleButtonNeverOpensACardItScrollsThePanel() throws Exception
	{
		PopupFactory original = PopupFactory.getSharedInstance();
		PopupFactory.setSharedInstance(new PopupFactory()
		{
			@Override
			public Popup getPopup(Component owner, Component contents, int x, int y)
			{
				return new Popup()
				{
					@Override
					public void show()
					{
					}

					@Override
					public void hide()
					{
					}
				};
			}
		});
		GraphicsConfiguration screen = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB)
			.createGraphics().getDeviceConfiguration();
		JPanel cell = onScreen(screen);
		JLabel boss = showingLabel();
		boss.setToolTipText("card");
		cell.add(boss);
		TooltipController controller = new TooltipController(config);
		controller.addCellHoverEffect(cell, boss);
		try
		{
			SwingUtilities.invokeAndWait(() ->
			{
				for (MouseListener listener : boss.getMouseListeners())
				{
					listener.mousePressed(new MouseEvent(boss, MouseEvent.MOUSE_PRESSED, 0L,
						java.awt.event.InputEvent.BUTTON2_DOWN_MASK, 5, 5, 1, false, MouseEvent.BUTTON2));
				}
				assertFalse(controller.hasPinnedTooltip());
				for (MouseListener listener : boss.getMouseListeners())
				{
					listener.mousePressed(press(boss));
				}
				assertTrue("the left button still opens it", controller.hasPinnedTooltip());
				controller.hidePinnedTooltip();
			});
		}
		finally
		{
			controller.deactivate();
			PopupFactory.setSharedInstance(original);
		}
	}

	private static void waitFor(java.util.function.BooleanSupplier done) throws InterruptedException
	{
		long until = System.currentTimeMillis() + 4000;
		while (!done.getAsBoolean() && System.currentTimeMillis() < until)
		{
			Thread.sleep(20);
		}
		assertTrue(done.getAsBoolean());
	}

	/** A card 30 by 20 that paints itself one colour. */
	private static JToolTip card(java.awt.Color color)
	{
		return new JToolTip()
		{
			@Override
			public java.awt.Dimension getPreferredSize()
			{
				return new java.awt.Dimension(30, 20);
			}

			@Override
			public void paint(java.awt.Graphics g)
			{
				g.setColor(color);
				g.fillRect(0, 0, getWidth(), getHeight());
			}
		};
	}

	@Test
	public void aCardOpenedInAnothersPlaceKeepsItsTopRightCornerUnderTheWayBackItsOpenerAdds() throws Exception
	{
		// The ways back sit at a card's top right, so the card that takes another's place keeps that corner where it was
		// (12/16: a boss's tasks, wider than its card, put their way back 64 to 115 px right of the book). A press in a
		// pinned card closes it before the card hears it, so the place comes from where the card was pinned.
		List<Point> at = new ArrayList<>();
		PopupFactory original = PopupFactory.getSharedInstance();
		PopupFactory.setSharedInstance(new PopupFactory()
		{
			@Override
			public Popup getPopup(Component owner, Component contents, int x, int y)
			{
				at.add(new Point(x, y));
				return new Popup()
				{
					@Override
					public void show()
					{
					}

					@Override
					public void hide()
					{
					}
				};
			}
		});
		GraphicsConfiguration screen = screen(1920, 1080);
		Point cellAt = new Point(1700, 300);
		JPanel cell = new JPanel()
		{
			@Override
			public boolean isShowing()
			{
				return true;
			}

			@Override
			public Point getLocationOnScreen()
			{
				return new Point(cellAt);
			}

			@Override
			public GraphicsConfiguration getGraphicsConfiguration()
			{
				return screen;
			}
		};
		cell.setSize(225, 24);
		JLabel owner = new JLabel()
		{
			@Override
			public boolean isShowing()
			{
				return true;
			}

			@Override
			public Point getLocationOnScreen()
			{
				return new Point(1200, 302);
			}
		};
		BufferedImage icon = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
		owner.setIcon(new javax.swing.ImageIcon(icon));
		cell.add(owner);
		TooltipController controller = new TooltipController(config);

		try
		{
			SwingUtilities.invokeAndWait(() ->
			{
				JToolTip boss = sized(198, 216);
				controller.pinTooltip(owner, cell, boss);
				assertEquals(new Point(1200, 324), at.get(at.size() - 1));
				JToolTip tasks = sized(306, 432);
				turn(controller, owner, cell, boss, tasks);
				assertEquals(new Point(1200 + 198 - 306, 324), at.get(at.size() - 1));
				turn(controller, owner, cell, tasks, sized(198, 216));
				assertEquals("back where it began", new Point(1200, 324), at.get(at.size() - 1));

				// Too tall to fit below where the card was: it rises only as far as it must, not above the cell; the way
				// back meets it as they met, so after that one move the pair toggles in one spot.
				controller.pinTooltip(owner, cell, boss);
				JToolTip tall = sized(306, 1000);
				turn(controller, owner, cell, boss, tall);
				assertEquals(new Point(1092, 1080 - 1000), at.get(at.size() - 1));
				for (int round = 0; round < 3; round++)
				{
					turn(controller, owner, cell, tall, boss);
					assertEquals("round " + round, new Point(1200, 80), at.get(at.size() - 1));
					turn(controller, owner, cell, boss, tall);
					assertEquals("round " + round, new Point(1092, 80), at.get(at.size() - 1));
				}

				// The card is measured where it is at the press: a window that carries it moves the next card with it,
				// and a panel that scrolls under it moves nothing.
				Point carried = new Point();
				JToolTip moving = new JToolTip()
				{
					@Override
					public boolean isShowing()
					{
						return true;
					}

					@Override
					public Point getLocationOnScreen()
					{
						return new Point(carried);
					}

					@Override
					public Dimension getPreferredSize()
					{
						return new Dimension(198, 216);
					}
				};
				moving.setSize(198, 216);
				controller.pinTooltip(owner, cell, moving);
				carried.setLocation(at.get(at.size() - 1));
				carried.translate(-300, -150);
				moving.dispatchEvent(press(moving));
				controller.pinTooltipFromPress(owner, cell, press(moving), tasks);
				assertEquals(new Point(1200 - 300 + 198 - 306, 324 - 150), at.get(at.size() - 1));
				controller.pinTooltip(owner, cell, moving);
				carried.setLocation(at.get(at.size() - 1));
				cellAt.translate(0, -96);
				moving.dispatchEvent(press(moving));
				controller.pinTooltipFromPress(owner, cell, press(moving), tasks);
				assertEquals("scrolled", new Point(1200 + 198 - 306, 324), at.get(at.size() - 1));
				cellAt.translate(0, 96);

				// A single card from one side of a pair takes that side's corner; a pair takes the pair's.
				ClogTabTooltip blue = new ClogTabTooltip();
				ClogTabTooltip red = new ClogTabTooltip();
				SideBySideTooltip pair = new SideBySideTooltip("Blue", blue, "Red", red);
				pair.setSize(pair.getPreferredSize());
				pair.doLayout();
				controller.pinTooltip(owner, cell, pair);
				Point pairAt = at.get(at.size() - 1);
				Point side = SwingUtilities.convertPoint(blue, 0, 0, pair);
				assertTrue("the blue side is laid out inside the pair", side.x > 0 && blue.getWidth() > 0
					&& blue.getWidth() < pair.getWidth());
				JToolTip sideTasks = sized(306, 432);
				turn(controller, owner, cell, blue, sideTasks);
				assertEquals(new Point(pairAt.x + side.x + blue.getWidth() - 306, pairAt.y + side.y), at.get(at.size() - 1));
				// And turned back, the pair is where it was, round after round, the same pair or one built again.
				for (int round = 0; round < 3; round++)
				{
					turn(controller, owner, cell, sideTasks, pair);
					assertEquals("round " + round, pairAt, at.get(at.size() - 1));
					turn(controller, owner, cell, blue, sideTasks);
				}
				turn(controller, owner, cell, sideTasks, new SideBySideTooltip("Blue", new ClogTabTooltip(), "Red",
					new ClogTabTooltip()));
				assertEquals("a pair built again", pairAt, at.get(at.size() - 1));
				// Three deep, as a player walks it: a side's book, a boss's tile there, its tasks, then back twice. Each way
				// back keeps the cards before it, so the pair comes home every round.
				controller.pinTooltip(owner, cell, pair);
				JToolTip tiles = sized(306, 432);
				JToolTip bossTasks = sized(306, 600);
				for (int round = 0; round < 3; round++)
				{
					turn(controller, owner, cell, blue, tiles);
					turn(controller, owner, cell, tiles, bossTasks);
					turn(controller, owner, cell, bossTasks, tiles);
					turn(controller, owner, cell, tiles, pair);
					assertEquals("three deep, round " + round, pairAt, at.get(at.size() - 1));
				}
				controller.pinTooltip(owner, cell, pair);
				SideBySideTooltip next = new SideBySideTooltip("Blue", sized(198, 216), "Red", sized(198, 216));
				turn(controller, owner, cell, red, next);
				assertEquals(new Point(pairAt.x + pair.getWidth() - next.getPreferredSize().width, pairAt.y),
					at.get(at.size() - 1));

				// A press outside any card opens under the cell, as before.
				controller.pinTooltipFromPress(owner, cell, press(owner), sized(306, 100));
				assertEquals(new Point(1200, 324), at.get(at.size() - 1));

				// The way back an opener adds sits left of the book a card already has, which keeps its place.
				ImgTooltip raid = new ImgTooltip();
				TitleTooltip.Corner book = new TitleTooltip.Corner(() -> icon, "Combat Achievements", false, MouseEvent::consume);
				raid.addCorner(book);
				controller.openInPlace(owner, press(owner), raid, "Combat Profile");
				List<TitleTooltip.Corner> raidCorners = TestViews.field(raid, "corners");
				assertSame(book, raidCorners.get(0));
				assertEquals("Combat Profile", raidCorners.get(1).getName());

				// openInPlace gives both sides of a pair the way back, under the owner's icon in the panel, named green.
				ClogTabTooltip left = new ClogTabTooltip();
				ClogTabTooltip right = new ClogTabTooltip();
				controller.openInPlace(owner, press(owner), new SideBySideTooltip("Blue", left, "Red", right), "Clue Summary");
				for (ClogTabTooltip card : new ClogTabTooltip[]{left, right})
				{
					List<TitleTooltip.Corner> corners = TestViews.field(card, "corners");
					assertEquals(1, corners.size());
					assertEquals("Clue Summary", corners.get(0).getName());
					assertSame(icon, corners.get(0).getIcon().get());
					assertTrue(corners.get(0).isDone());
				}
				controller.hidePinnedTooltip();
			});
		}
		finally
		{
			controller.deactivate();
			PopupFactory.setSharedInstance(original);
		}
		assertNull("a panel that stops forgets where it pinned", TestViews.field(controller, "placed"));
	}

	/** A press in a pinned card, as the client runs it: the press closes the card, then the card opens the next. */
	private static void turn(TooltipController controller, JLabel owner, JPanel cell, JComponent pressedIn, JToolTip next)
	{
		controller.hidePinnedTooltip();
		controller.pinTooltipFromPress(owner, cell, press(pressedIn), next);
	}

	private static JToolTip sized(int w, int h)
	{
		return new JToolTip()
		{
			@Override
			public Dimension getPreferredSize()
			{
				return new Dimension(w, h);
			}
		};
	}

	/** A monitor of that size, as the controller reads one in a headless test. */
	private static GraphicsConfiguration screen(int w, int h)
	{
		GraphicsConfiguration real = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB).createGraphics()
			.getDeviceConfiguration();
		return new GraphicsConfiguration()
		{
			@Override
			public GraphicsDevice getDevice()
			{
				return real.getDevice();
			}

			@Override
			public java.awt.image.ColorModel getColorModel()
			{
				return real.getColorModel();
			}

			@Override
			public java.awt.image.ColorModel getColorModel(int transparency)
			{
				return real.getColorModel(transparency);
			}

			@Override
			public java.awt.geom.AffineTransform getDefaultTransform()
			{
				return real.getDefaultTransform();
			}

			@Override
			public java.awt.geom.AffineTransform getNormalizingTransform()
			{
				return real.getNormalizingTransform();
			}

			@Override
			public Rectangle getBounds()
			{
				return new Rectangle(0, 0, w, h);
			}
		};
	}

	private static JPanel onScreen(GraphicsConfiguration screen)
	{
		return new JPanel()
		{
			@Override
			public Point getLocationOnScreen()
			{
				return new Point(10, 10);
			}

			@Override
			public GraphicsConfiguration getGraphicsConfiguration()
			{
				return screen;
			}
		};
	}

	private static JLabel showingLabel()
	{
		JLabel label = new JLabel()
		{
			@Override
			public boolean isShowing()
			{
				return true;
			}

			@Override
			public Point getLocationOnScreen()
			{
				return new Point(10, 10);
			}
		};
		label.setToolTipText("card");
		return label;
	}

	private static MouseEvent press(JComponent source)
	{
		return new MouseEvent(source, MouseEvent.MOUSE_PRESSED, 0L, 0, 5, 5, 1, false, MouseEvent.BUTTON1);
	}

	@Test
	public void pinnedSourceTooltipIsSuppressedAndRestored() throws Exception
	{
		mode = TooltipMode.HOVER;
		ToolTipManager manager = ToolTipManager.sharedInstance();
		TooltipController controller = new TooltipController(config);
		JLabel source = new JLabel();
		source.setToolTipText("Kill Clog");
		controller.trackTooltipComponent(source);

		try
		{
			controller.suppressPinnedSourceTooltip(source, source.getToolTipText());
			flushEdt();
			assertNull(source.getToolTipText());
			assertFalse(isRegistered(source, manager));

			controller.restorePinnedSourceTooltip();
			flushEdt();
			assertEquals("Kill Clog", source.getToolTipText());
			assertTrue(isRegistered(source, manager));
		}
		finally
		{
			source.setToolTipText(null);
			controller.deactivate();
		}
	}

	@Test
	public void tooltipTextChangesAreFencedSynchronouslyWhilePinned() throws Exception
	{
		mode = TooltipMode.HOVER;
		AtomicBoolean pinned = new AtomicBoolean();
		ToolTipManager manager = ToolTipManager.sharedInstance();
		TooltipController controller = new TooltipController(config)
		{
			@Override
			boolean hasPinnedTooltip()
			{
				return pinned.get();
			}
		};
		JLabel summary = new JLabel();
		summary.setToolTipText("Summary");

		try
		{
			controller.trackTooltipComponent(summary);
			assertTrue(isRegistered(summary, manager));
			controller.setTooltipText(summary, null);
			assertFalse(isRegistered(summary, manager));

			pinned.set(true);
			SwingUtilities.invokeAndWait(() ->
			{
				controller.setTooltipText(summary, "Updated summary");
				assertFalse(isRegistered(summary, manager));
			});

			pinned.set(false);
			SwingUtilities.invokeAndWait(() ->
			{
				controller.setTooltipText(summary, "Restored summary");
				assertTrue(isRegistered(summary, manager));
			});
		}
		finally
		{
			summary.setToolTipText(null);
			controller.deactivate();
		}
	}

	@Test
	public void aCellHoveredThenClickedCannotOpenACardOverAPinnedOne() throws Exception
	{
		mode = TooltipMode.HOVER;
		AtomicBoolean pinned = new AtomicBoolean();
		ToolTipManager manager = ToolTipManager.sharedInstance();
		TooltipController controller = new TooltipController(config)
		{
			@Override
			boolean hasPinnedTooltip()
			{
				return pinned.get();
			}
		};
		JLabel cell = new JLabel("870");
		cell.setSize(40, 20);
		cell.setToolTipText(" ");

		try
		{
			SwingUtilities.invokeAndWait(() ->
			{
				controller.trackTooltipComponent(cell);
				// Hovered, Swing listens to the cell's movement; a press then takes the preview down.
				manager.mouseEntered(new MouseEvent(cell, MouseEvent.MOUSE_ENTERED, 0, 0, 5, 5, 0, false));
				assertTrue(java.util.Arrays.asList(cell.getMouseMotionListeners()).contains(manager));
				controller.dismissHoverPreview(new MouseEvent(cell, MouseEvent.MOUSE_PRESSED, 0, 0, 5, 5, 1, false));

				// Another card is pinned: the cell's hover goes off, all of it, so crossing it later opens nothing.
				pinned.set(true);
				controller.trackTooltipComponent(cell);
				assertFalse(isRegistered(cell, manager));
				assertFalse("no listener left to restart the hover timer",
					java.util.Arrays.asList(cell.getMouseMotionListeners()).contains(manager));
			});
		}
		finally
		{
			cell.setToolTipText(null);
			controller.deactivate();
		}
	}

	@Test
	public void enteringPinnedTooltipClearsResidualHoverPreview()
	{
		AtomicInteger dismissedHoverPreviews = new AtomicInteger();
		TooltipController controller = new TooltipController(config)
		{
			@Override
			void dismissHoverPreview(MouseEvent event)
			{
				dismissedHoverPreviews.incrementAndGet();
			}
		};
		JToolTip tip = new JToolTip();
		controller.guardPinnedTooltip(tip);
		MouseEvent event = new MouseEvent(tip, MouseEvent.MOUSE_ENTERED,
			System.currentTimeMillis(), 0, 1, 1, 0, false);
		for (MouseListener listener : tip.getMouseListeners())
		{
			listener.mouseEntered(event);
		}

		assertEquals(1, dismissedHoverPreviews.get());
	}

	@Test
	public void scopedRefreshDismissesOnlyItsOwnPinnedSource() throws Exception
	{
		TooltipController controller = new TooltipController(config);
		JLabel boss = new JLabel();
		JLabel skill = new JLabel();
		Field activeSource = TooltipController.class.getDeclaredField("activePinnedComponent");
		activeSource.setAccessible(true);
		activeSource.set(controller, boss);

		controller.hidePinnedTooltipIfOwnedBy(skill);
		assertSame(boss, activeSource.get(controller));

		controller.hidePinnedTooltipIfOwnedBy(boss);
		assertNull(activeSource.get(controller));
	}

	private static boolean isRegistered(JLabel label, ToolTipManager manager)
	{
		for (MouseListener listener : label.getMouseListeners())
		{
			if (listener == manager)
			{
				return true;
			}
		}
		return false;
	}

	private static void flushEdt() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
		});
	}

	private static void pressWithoutToolTipManager(JLabel label)
	{
		ToolTipManager manager = ToolTipManager.sharedInstance();
		MouseEvent event = new MouseEvent(label, MouseEvent.MOUSE_PRESSED,
			System.currentTimeMillis(), 0, 1, 1, 1, false, MouseEvent.BUTTON1);
		for (MouseListener listener : label.getMouseListeners())
		{
			if (listener != manager)
			{
				listener.mousePressed(event);
			}
		}
	}

	@Test
	public void aCopyWaitsForAPictureStillOnItsWay() throws Exception
	{
		KillClogConfig config = org.mockito.Mockito.mock(KillClogConfig.class);
		org.mockito.Mockito.when(config.tooltipMode()).thenReturn(TooltipMode.CLICK);
		TooltipController controller = new TooltipController(config);
		List<BufferedImage> copies = new java.util.concurrent.CopyOnWriteArrayList<>();
		controller.setClipboard(copies::add);
		java.util.concurrent.atomic.AtomicBoolean drawn = new java.util.concurrent.atomic.AtomicBoolean();
		// The card draws its placeholder, unchanged, until its picture arrives 900 ms in: well past two quiet looks.
		JToolTip tip = new JToolTip()
		{
			@Override
			public java.awt.Dimension getPreferredSize()
			{
				return new java.awt.Dimension(30, 20);
			}

			@Override
			public void paint(java.awt.Graphics g)
			{
				g.setColor(drawn.get() ? java.awt.Color.GREEN : java.awt.Color.RED);
				g.fillRect(0, 0, getWidth(), getHeight());
			}
		};
		net.runelite.client.util.AsyncBufferedImage picture = org.mockito.Mockito.mock(net.runelite.client.util.AsyncBufferedImage.class);
		Runnable[] arrives = new Runnable[1];
		org.mockito.Mockito.doAnswer(invocation ->
		{
			arrives[0] = invocation.getArgument(0);
			return null;
		}).when(picture).onLoaded(org.mockito.ArgumentMatchers.any());
		JLabel source = new JLabel();
		javax.swing.Timer load = new javax.swing.Timer(900, e ->
		{
			drawn.set(true);
			arrives[0].run();
		});
		load.setRepeats(false);
		try
		{
			SwingUtilities.invokeAndWait(() ->
			{
				TooltipItemSprites.whenLoaded(picture, tip, tip::repaint);
				setField(controller, "activePinnedTip", tip);
				setField(controller, "activePinnedComponent", source);
				load.start();
				try
				{
					java.lang.reflect.Method copy = TooltipController.class.getDeclaredMethod("copyPinned", javax.swing.JComponent.class);
					copy.setAccessible(true);
					copy.invoke(controller, source);
				}
				catch (ReflectiveOperationException e)
				{
					throw new AssertionError(e);
				}
			});
			waitFor(() -> copies.size() == 1);
			assertEquals("the copy holds the picture, not the placeholder", java.awt.Color.GREEN.getRGB(),
				copies.get(0).getRGB(10, 10));
		}
		finally
		{
			SwingUtilities.invokeAndWait(() ->
			{
				load.stop();
				controller.deactivate();
			});
		}
	}

	private static void setField(Object target, String name, Object value)
	{
		try
		{
			java.lang.reflect.Field field = target.getClass().getDeclaredField(name);
			field.setAccessible(true);
			field.set(target, value);
		}
		catch (ReflectiveOperationException e)
		{
			throw new AssertionError(e);
		}
	}
}
