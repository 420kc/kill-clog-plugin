package com.killclog;

import java.awt.Color;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.SkillIconManager;
import net.runelite.client.game.SpriteManager;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentMatchers;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Exercise the real panel through its extracted status row; no network or game client is started. */
public class PanelStatusRowCharacterizationTest
{
	// The panel's own Collection Log index, as the plugin hands it over.
	private final ClogIndex index = new ClogIndex();
	private KillClogPanel panel;
	private PanelStatusRow statusRow;
	private JLabel status;
	private JLabel sync;
	private JLabel character;

	private SpriteManager sprites;

	@Test
	public void publishCharacterWearsTheWornEquipmentFigure()
	{
		// The game's Worn Equipment tab figure, so a resource pack reskins it with the tab.
		org.mockito.Mockito.verify(sprites).getSpriteAsync(org.mockito.ArgumentMatchers.eq(
			net.runelite.api.gameval.SpriteID.SideiconsNew.EQUIPMENT), org.mockito.ArgumentMatchers.eq(0),
			ArgumentMatchers.<Consumer<BufferedImage>>any());
	}

	@Before
	public void createPanel() throws Exception
	{
		ClogService catalog = mock(ClogService.class);
		// Keep catalog completion out of status-row tests.
		when(catalog.warmCatalog()).thenReturn(new CompletableFuture<>());
		sprites = mock(SpriteManager.class);
		doAnswer(invocation ->
		{
			Consumer<BufferedImage> callback = invocation.getArgument(2);
			callback.accept(new BufferedImage(14, 14, BufferedImage.TYPE_INT_ARGB));
			return null;
		}).when(sprites).getSpriteAsync(anyInt(), anyInt(), ArgumentMatchers.<Consumer<BufferedImage>>any());
		KillClogConfig config = new KillClogConfig()
		{
		};
		edt(() ->
		{
			panel = new KillClogPanel(mock(HiscoreService.class), catalog,
				mock(RuneProfileService.class), mock(KillclogService.class),
				config, mock(ConfigManager.class), sprites,
				mock(ItemManager.class), mock(ClientThread.class), new SkillIconManager(), mock(PlayerPortraits.class), index, new CaTasks());
			statusRow = field(panel, "statusRow", PanelStatusRow.class);
			status = field("searchStatus", JLabel.class);
			sync = label("sync");
			character = label("character");
		});
		drain();
	}

	@After
	public void stopPanelTimers() throws Exception
	{
		if (panel != null)
		{
			edt(panel::shutdown);
			drain();
		}
	}

	@Test
	public void controlsRequireLocalDataAndTheirOwnSetting() throws Exception
	{
		statusRow.setSyncArrowEnabled(true);
		statusRow.setCharacterPublishEnabled(true);
		drain();
		edt(() -> assertControls(false, false));
		statusRow.setControls(PanelStatusRow.Controls.READY);
		drain();
		edt(() -> assertControls(true, true));
		statusRow.setSyncArrowEnabled(false);
		drain();
		edt(() -> assertControls(false, true));
		statusRow.setSyncArrowEnabled(true);
		statusRow.setCharacterPublishEnabled(false);
		drain();
		edt(() -> assertControls(true, false));
		statusRow.setControls(PanelStatusRow.Controls.HIDDEN);
		drain();
		edt(() -> assertControls(false, false));
	}

	@Test
	public void anEmptyLogShowsBothControlsLockedAndAClickOnlyExplains() throws Exception
	{
		statusRow.setSyncArrowEnabled(true);
		statusRow.setCharacterPublishEnabled(true);
		statusRow.setControls(PanelStatusRow.Controls.LOCKED);
		drain();
		edt(() ->
		{
			assertControls(true, true);
			AtomicInteger syncs = new AtomicInteger();
			AtomicInteger publishes = new AtomicInteger();
			AtomicInteger deletes = new AtomicInteger();
			AtomicInteger explained = new AtomicInteger();
			statusRow.setKillclogSyncHandler(syncs::incrementAndGet);
			statusRow.setCharacterPublishHandler(publishes::incrementAndGet);
			statusRow.setCharacterDeleteHandler(deletes::incrementAndGet);
			statusRow.setLockedHandler(explained::incrementAndGet);
			for (JLabel control : new JLabel[]{sync, character})
			{
				mouse(control, MouseEvent.MOUSE_ENTERED, MouseEvent.NOBUTTON);
				assertEquals("Unavailable until setup", status.getText());
				assertEquals(KillClogColors.NOT_FOUND, status.getForeground());
				mouse(control, MouseEvent.MOUSE_PRESSED, MouseEvent.BUTTON1);
				mouse(control, MouseEvent.MOUSE_EXITED, MouseEvent.NOBUTTON);
			}
			shifted(character, MouseEvent.MOUSE_ENTERED, MouseEvent.NOBUTTON);
			assertEquals("Unavailable until setup", status.getText());
			shifted(character, MouseEvent.MOUSE_PRESSED, MouseEvent.BUTTON1);
			mouse(character, MouseEvent.MOUSE_EXITED, MouseEvent.NOBUTTON);
			assertEquals(3, explained.get());
			assertEquals(0, syncs.get() + publishes.get() + deletes.get());
		});
		// Its first item unlocks both.
		statusRow.setControls(PanelStatusRow.Controls.READY);
		drain();
		edt(() ->
		{
			mouse(sync, MouseEvent.MOUSE_ENTERED, MouseEvent.NOBUTTON);
			assertEquals("sync Collection Log", status.getText());
			assertEquals(new Color(78, 240, 21), status.getForeground());
			mouse(sync, MouseEvent.MOUSE_EXITED, MouseEvent.NOBUTTON);
		});
	}

	@Test
	public void lookupFeedbackSurvivesSyncAndCharacterResults() throws Exception
	{
		enableControls();
		edt(() ->
		{
			panel.onCompareStatus("Looking up player", Color.RED);
			statusRow.showSyncProgress(true, "syncing...", false);
			statusRow.showSyncResult(true, false, "HTTP 503");
			statusRow.showCharacterPublishStatus(CharacterStatus.FAILED, true, "Render failed");
			statusRow.showSyncResult(true, true, null);
			statusRow.showCharacterPublishStatus(CharacterStatus.PUBLISHED, true, null);
			assertEquals("Looking up player", status.getText());
			assertEquals(Color.RED, status.getForeground());
			assertControls(false, false);
			assertNull(expiry());
			assertNull(glowTimer("sync"));
			assertNull(glowTimer("character"));
		});
	}

	@Test
	public void activeSyncAndPublishDoNotReplaceEachOther() throws Exception
	{
		enableControls();
		edt(() ->
		{
			statusRow.showSyncProgress(true, "syncing...", false);
			statusRow.showCharacterPublishStatus(CharacterStatus.RENDERING, false, null);
			assertEquals("syncing...", status.getText());
			statusRow.showSyncResult(true, true, null);
			assertEquals(" ", status.getText());
			statusRow.showCharacterPublishStatus(CharacterStatus.RENDERING, false, null);
			statusRow.showSyncProgress(true, "retrying...", false);
			statusRow.showSyncResult(true, true, null);
			assertEquals(CharacterStatus.RENDERING.text, status.getText());
			assertControls(false, false);
		});
	}

	@Test
	public void expiredFailureDoesNotEraseNewLookupFeedback() throws Exception
	{
		enableControls();
		edt(() ->
		{
			statusRow.showSyncResult(true, false, "HTTP 503");
			Timer expiry = expiry();
			assertNotNull(expiry);
			panel.onCompareStatus("Player not found", Color.RED);
			fire(expiry);
			assertEquals("Player not found", status.getText());
			assertControls(false, false);
		});
	}

	@Test
	public void silentFailureIsAvailableOnHoverAndSuccessClearsIt() throws Exception
	{
		enableControls();
		edt(() ->
		{
			statusRow.showSyncResult(false, false, "HTTP 503");
			assertEquals(" ", status.getText());
			assertNull(expiry());
			mouse(sync, MouseEvent.MOUSE_ENTERED, MouseEvent.NOBUTTON);
			assertEquals("sync failed - click to retry", status.getText());
			assertEquals("HTTP 503", sync.getToolTipText());
			mouse(sync, MouseEvent.MOUSE_EXITED, MouseEvent.NOBUTTON);
			assertEquals(" ", status.getText());
			statusRow.showSyncResult(false, true, null);
			assertNull(glowTimer("sync"));
			mouse(sync, MouseEvent.MOUSE_ENTERED, MouseEvent.NOBUTTON);
			assertEquals("sync Collection Log", status.getText());
			assertNull(sync.getToolTipText());
		});
	}

	@Test
	public void aRefusedVersionAsksForAnUpdateOnBothControls() throws Exception
	{
		enableControls();
		edt(() ->
		{
			statusRow.showSyncResult(true, false, ControlFeedback.UPDATE_REQUIRED);
			assertEquals("update needed", status.getText());
			fire(expiry());
			mouse(sync, MouseEvent.MOUSE_ENTERED, MouseEvent.NOBUTTON);
			assertEquals("update needed - restart RuneLite", status.getText());
			assertEquals(ControlFeedback.UPDATE_REQUIRED, sync.getToolTipText());
			mouse(sync, MouseEvent.MOUSE_EXITED, MouseEvent.NOBUTTON);

			statusRow.showCharacterPublishStatus(CharacterStatus.FAILED, true, ControlFeedback.UPDATE_REQUIRED);
			assertEquals("update needed", status.getText());
			fire(expiry());
			mouse(character, MouseEvent.MOUSE_ENTERED, MouseEvent.NOBUTTON);
			assertEquals("update needed - restart RuneLite", status.getText());
		});
	}

	@Test
	public void characterFailureExpiresIntoEscapedHoverDetails() throws Exception
	{
		enableControls();
		edt(() ->
		{
			statusRow.showCharacterPublishStatus(CharacterStatus.FAILED, true, "Bad <model> & retry");
			assertEquals(CharacterStatus.FAILED.text, status.getText());
			assertControls(false, false);
			fire(expiry());
			assertEquals(" ", status.getText());
			assertControls(true, true);
			mouse(character, MouseEvent.MOUSE_ENTERED, MouseEvent.NOBUTTON);
			assertEquals("character failed - click to retry", status.getText());
			assertEquals("<html><div style='width:220px'>Bad &lt;model&gt; &amp; retry</div></html>", character.getToolTipText());
			panel.onCompareStatus("Looking up player", Color.RED);
			mouse(character, MouseEvent.MOUSE_EXITED, MouseEvent.NOBUTTON);
			assertEquals("Looking up player", status.getText());
		});
	}

	@Test
	public void disablingAndReenablingControlsClearsTheirFailureHistory() throws Exception
	{
		enableControls();
		edt(() ->
		{
			statusRow.showSyncResult(false, false, "Old sync failure");
			statusRow.showCharacterPublishStatus(CharacterStatus.FAILED, true, "Old publish failure");
			fire(expiry());
		});
		statusRow.setSyncArrowEnabled(false);
		statusRow.setCharacterPublishEnabled(false);
		drain();
		enableControls();
		edt(() ->
		{
			mouse(sync, MouseEvent.MOUSE_ENTERED, MouseEvent.NOBUTTON);
			assertEquals("sync Collection Log", status.getText());
			assertNull(sync.getToolTipText());
			mouse(sync, MouseEvent.MOUSE_EXITED, MouseEvent.NOBUTTON);
			mouse(character, MouseEvent.MOUSE_ENTERED, MouseEvent.NOBUTTON);
			assertEquals("publish character", status.getText());
			assertNull(character.getToolTipText());
		});
	}

	@Test
	public void visibleControlsDispatchOnlyLeftClicksWithoutChangingRowHeight() throws Exception
	{
		enableControls();
		edt(() ->
		{
			AtomicInteger syncClicks = new AtomicInteger();
			AtomicInteger characterClicks = new AtomicInteger();
			statusRow.setKillclogSyncHandler(syncClicks::incrementAndGet);
			statusRow.setCharacterPublishHandler(characterClicks::incrementAndGet);
			int height = status.getParent().getPreferredSize().height;
			mouse(sync, MouseEvent.MOUSE_PRESSED, MouseEvent.BUTTON3);
			mouse(character, MouseEvent.MOUSE_PRESSED, MouseEvent.BUTTON3);
			assertEquals(0, syncClicks.get());
			assertEquals(0, characterClicks.get());
			mouse(sync, MouseEvent.MOUSE_PRESSED, MouseEvent.BUTTON1);
			mouse(character, MouseEvent.MOUSE_PRESSED, MouseEvent.BUTTON1);
			assertEquals(1, syncClicks.get());
			assertEquals(1, characterClicks.get());
			statusRow.showSyncProgress(true, "syncing...", false);
			mouse(sync, MouseEvent.MOUSE_PRESSED, MouseEvent.BUTTON1);
			mouse(character, MouseEvent.MOUSE_PRESSED, MouseEvent.BUTTON1);
			assertEquals(1, syncClicks.get());
			assertEquals(1, characterClicks.get());
			assertEquals(height, status.getParent().getPreferredSize().height);
		});
	}

	@Test
	public void syncResetPreservesCharacterTextAndClearsItsOwnFailure() throws Exception
	{
		enableControls();
		edt(() ->
		{
			statusRow.showSyncResult(false, false, "Old account failure");
			statusRow.showCharacterPublishStatus(CharacterStatus.RENDERING, false, null);
		});
		statusRow.resetSyncFeedback();
		drain();
		edt(() ->
		{
			assertEquals(CharacterStatus.RENDERING.text, status.getText());
			statusRow.showCharacterPublishStatus(CharacterStatus.CLEAR, false, null);
			mouse(sync, MouseEvent.MOUSE_ENTERED, MouseEvent.NOBUTTON);
			assertEquals("sync Collection Log", status.getText());
			assertNull(sync.getToolTipText());
		});
	}

	@Test
	public void shutdownStopsFeedbackTimersAndAllowsCleanControlReuse() throws Exception
	{
		enableControls();
		edt(() ->
		{
			statusRow.showSyncResult(true, true, null);
			statusRow.showCharacterPublishStatus(CharacterStatus.PUBLISHED, false, null);
			Timer syncGlow = glowTimer("sync");
			Timer characterGlow = glowTimer("character");
			assertTrue(syncGlow.isRunning());
			assertTrue(characterGlow.isRunning());
			panel.shutdown();
			assertFalse(syncGlow.isRunning());
			assertFalse(characterGlow.isRunning());
			assertNull(glowTimer("sync"));
			assertNull(glowTimer("character"));
			assertControls(false, false);
		});
		enableControls();
		edt(() ->
		{
			assertSame(sync, label("sync"));
			assertControls(true, true);
			statusRow.showSyncResult(true, false, "Failure after restart");
			Timer failure = expiry();
			assertTrue(failure.isRunning());
			panel.shutdown();
			assertFalse(failure.isRunning());
			assertNull(expiry());
		});
	}

	@Test
	public void aSecondRefusalOutlivesTheFirstOnesTimer() throws Exception
	{
		edt(() ->
		{
			statusRow.flashSearchStatus("exit compare to switch views", Color.GRAY, 2500);
			Timer first = expiry();
			statusRow.flashSearchStatus("exit compare to switch views", Color.GRAY, 2500);
			Timer second = expiry();
			fire(first);
			assertEquals("exit compare to switch views", status.getText());
			fire(second);
			assertEquals(" ", status.getText());
		});
	}

	@Test
	public void theBoardClearsOnlyItsOwnNoticeAndSettingsLeaveIt() throws Exception
	{
		edt(() ->
		{
			statusRow.setBoardStatus("Not on this leaderboard");
			statusRow.refreshSyncFeedbackSettings();
			assertEquals("Not on this leaderboard", status.getText());
			panel.onCompareStatus("Player not found", Color.RED);
			statusRow.clearBoardStatus();
			assertEquals("Player not found", status.getText());
			statusRow.setBoardStatus("Not on this leaderboard");
			statusRow.clearBoardStatus();
			assertEquals(" ", status.getText());
		});
	}

	@Test
	public void shiftOnTheCharacterSaysDeleteAndAShiftClickDeletes() throws Exception
	{
		enableControls();
		edt(() ->
		{
			AtomicInteger publishes = new AtomicInteger();
			AtomicInteger deletes = new AtomicInteger();
			statusRow.setCharacterPublishHandler(publishes::incrementAndGet);
			statusRow.setCharacterDeleteHandler(deletes::incrementAndGet);
			shifted(character, MouseEvent.MOUSE_ENTERED, MouseEvent.NOBUTTON);
			assertEquals("delete character model", status.getText());
			shifted(character, MouseEvent.MOUSE_PRESSED, MouseEvent.BUTTON1);
			assertEquals(1, deletes.get());
			assertEquals(0, publishes.get());
			// Shift let go while still on it: the line says publish as the pointer moves, and a click publishes.
			mouse(character, MouseEvent.MOUSE_MOVED, MouseEvent.NOBUTTON);
			assertEquals("publish character", status.getText());
			mouse(character, MouseEvent.MOUSE_PRESSED, MouseEvent.BUTTON1);
			assertEquals(1, publishes.get());
			// And held again.
			shifted(character, MouseEvent.MOUSE_MOVED, MouseEvent.NOBUTTON);
			assertEquals("delete character model", status.getText());
			mouse(character, MouseEvent.MOUSE_EXITED, MouseEvent.NOBUTTON);
			assertEquals(" ", status.getText());
			assertEquals(1, deletes.get());
		});
	}

	@Test
	public void shiftHeldOnlyOnTheWayInLeavesAPlainClickAPublish() throws Exception
	{
		enableControls();
		edt(() ->
		{
			AtomicInteger publishes = new AtomicInteger();
			AtomicInteger deletes = new AtomicInteger();
			statusRow.setCharacterPublishHandler(publishes::incrementAndGet);
			statusRow.setCharacterDeleteHandler(deletes::incrementAndGet);
			// Shift let go before the click, with the pointer still: the press reads its own event, so it publishes.
			shifted(character, MouseEvent.MOUSE_ENTERED, MouseEvent.NOBUTTON);
			mouse(character, MouseEvent.MOUSE_PRESSED, MouseEvent.BUTTON1);
			assertEquals(1, publishes.get());
			assertEquals(0, deletes.get());
		});
	}

	@Test
	public void aFailedDeleteIsOfferedBackOnShiftAndAPlainClickStillSaysPublish() throws Exception
	{
		enableControls();
		edt(() ->
		{
			AtomicInteger publishes = new AtomicInteger();
			AtomicInteger deletes = new AtomicInteger();
			statusRow.setCharacterPublishHandler(publishes::incrementAndGet);
			statusRow.setCharacterDeleteHandler(deletes::incrementAndGet);
			statusRow.showCharacterPublishStatus(CharacterStatus.DELETING, false, null);
			statusRow.showCharacterPublishStatus(CharacterStatus.FAILED, true, "Too many requests. Try again shortly.");
			fire(expiry());
			mouse(character, MouseEvent.MOUSE_ENTERED, MouseEvent.NOBUTTON);
			assertEquals("publish character", status.getText());
			shifted(character, MouseEvent.MOUSE_MOVED, MouseEvent.NOBUTTON);
			assertEquals("delete failed - click to retry", status.getText());
			shifted(character, MouseEvent.MOUSE_PRESSED, MouseEvent.BUTTON1);
			assertEquals(1, deletes.get());
			assertEquals(0, publishes.get());
			mouse(character, MouseEvent.MOUSE_EXITED, MouseEvent.NOBUTTON);
		});
	}

	@Test
	public void sameTextReplacementKeepsItsOwnExpiry() throws Exception
	{
		enableControls();
		edt(() ->
		{
			statusRow.showSyncResult(true, false, "HTTP 503");
			Timer first = expiry();
			statusRow.showSyncResult(true, false, "HTTP 503 again");
			Timer second = expiry();
			assertNotSame(first, second);
			assertFalse(first.isRunning());
			assertTrue(second.isRunning());
			fire(first);
			assertEquals("sync failed", status.getText());
			assertSame(second, expiry());
			assertTrue(second.isRunning());
			fire(second);
			assertEquals(" ", status.getText());
			assertNull(expiry());
			assertControls(true, true);
		});
	}

	@Test
	public void hoverOverNoticeOutlivesTheNoticeExpiry() throws Exception
	{
		enableControls();
		edt(() ->
		{
			statusRow.showCharacterPublishStatus(CharacterStatus.APPEARANCE, true, "Cosmetic override");
			assertEquals(CharacterStatus.APPEARANCE.text, status.getText());
			assertControls(true, true);
			Timer notice = expiry();
			assertTrue(notice.isRunning());
			mouse(character, MouseEvent.MOUSE_ENTERED, MouseEvent.NOBUTTON);
			assertEquals(CharacterStatus.APPEARANCE.text, status.getText());
			assertEquals(new Color(78, 240, 21), status.getForeground());
			assertFalse(notice.isRunning());
			assertNull(expiry());
			fire(notice);
			assertEquals(CharacterStatus.APPEARANCE.text, status.getText());
			assertEquals("<html><div style='width:220px'>Cosmetic override</div></html>", character.getToolTipText());
			mouse(character, MouseEvent.MOUSE_EXITED, MouseEvent.NOBUTTON);
			assertEquals(" ", status.getText());
			assertControls(true, true);
		});
	}

	@Test
	public void syncSuccessFlashesOnlyOverBlankOrSyncOwnedText() throws Exception
	{
		enableControls();
		edt(() ->
		{
			statusRow.showSyncResult(true, true, null);
			assertNotNull(glowTimer("sync"));
			fire(glowTimer("sync"));
			assertNull(glowTimer("sync"));

			statusRow.showSyncProgress(true, "syncing...", false);
			statusRow.showSyncResult(true, true, null);
			assertEquals(" ", status.getText());
			assertNotNull(glowTimer("sync"));
			fire(glowTimer("sync"));

			mouse(sync, MouseEvent.MOUSE_ENTERED, MouseEvent.NOBUTTON);
			statusRow.showSyncResult(true, true, null);
			assertEquals(" ", status.getText());
			assertNotNull(glowTimer("sync"));
			mouse(sync, MouseEvent.MOUSE_EXITED, MouseEvent.NOBUTTON);
			fire(glowTimer("sync"));

			mouse(character, MouseEvent.MOUSE_ENTERED, MouseEvent.NOBUTTON);
			statusRow.showSyncResult(true, true, null);
			assertEquals("publish character", status.getText());
			assertNull(glowTimer("sync"));
			mouse(character, MouseEvent.MOUSE_EXITED, MouseEvent.NOBUTTON);

			statusRow.showCharacterPublishStatus(CharacterStatus.RENDERING, false, null);
			statusRow.showSyncResult(true, true, null);
			assertEquals(CharacterStatus.RENDERING.text, status.getText());
			assertNull(glowTimer("sync"));
			statusRow.showCharacterPublishStatus(CharacterStatus.CLEAR, false, null);

			panel.onCompareStatus("Player not found", Color.RED);
			statusRow.showSyncResult(true, true, null);
			assertEquals("Player not found", status.getText());
			assertNull(glowTimer("sync"));
		});
	}

	@Test
	public void syncResetLeavesCharacterExpiryRunning() throws Exception
	{
		enableControls();
		edt(() -> statusRow.showCharacterPublishStatus(CharacterStatus.FAILED, true, "Render failed"));
		statusRow.resetSyncFeedback();
		drain();
		edt(() ->
		{
			assertEquals(CharacterStatus.FAILED.text, status.getText());
			Timer expiry = expiry();
			assertNotNull("character result keeps its expiry through a sync reset", expiry);
			assertTrue(expiry.isRunning());
			fire(expiry);
			assertEquals(" ", status.getText());
			assertControls(true, true);
		});
	}

	private Timer expiry()
	{
		StatusMessage current = field("current", StatusMessage.class);
		return current == null ? null : field(current, "expiry", Timer.class);
	}

	private void enableControls() throws Exception
	{
		statusRow.setSyncArrowEnabled(true);
		statusRow.setControls(PanelStatusRow.Controls.READY);
		statusRow.setCharacterPublishEnabled(true);
		drain();
	}

	private void assertControls(boolean syncVisible, boolean characterVisible)
	{
		assertEquals(syncVisible, sync.isVisible());
		assertEquals(characterVisible, character.isVisible());
	}

	private static void mouse(JLabel label, int type, int button)
	{
		label.dispatchEvent(new MouseEvent(label, type, 0, 0, 1, 1, 1, false, button));
	}

	private static void shifted(JLabel label, int type, int button)
	{
		label.dispatchEvent(new MouseEvent(label, type, 0, java.awt.event.InputEvent.SHIFT_DOWN_MASK, 1, 1, 1, false, button));
	}

	private static void fire(Timer timer)
	{
		// Deliver the real expiry callback on the EDT without a wall-clock wait.
		timer.stop();
		for (ActionListener listener : timer.getActionListeners())
		{
			listener.actionPerformed(new ActionEvent(timer, ActionEvent.ACTION_PERFORMED, "test expiry"));
		}
	}

	private <T> T field(String name, Class<T> type)
	{
		return field(statusRow, name, type);
	}

	/** A control's success glow's running timer, or null when it is out. */
	private Timer glowTimer(String control)
	{
		return field(field(field(control, Object.class), "glow", Object.class), "timer", Timer.class);
	}

	/** A control's label: the chalice's ("sync") or the character's. */
	private JLabel label(String control)
	{
		return field(field(control, Object.class), "label", JLabel.class);
	}

	private static <T> T field(Object owner, String name, Class<T> type)
	{
		try
		{
			Field field = owner.getClass().getDeclaredField(name);
			field.setAccessible(true);
			return type.cast(field.get(owner));
		}
		catch (ReflectiveOperationException exception)
		{
			throw new AssertionError(exception);
		}
	}

	private static void drain() throws Exception
	{
		edt(() ->
		{
		});
	}

	private static void edt(Runnable action) throws Exception
	{
		SwingUtilities.invokeAndWait(action);
	}
}
