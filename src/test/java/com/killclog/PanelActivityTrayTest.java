package com.killclog;

import java.awt.image.BufferedImage;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javax.swing.SwingUtilities;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.SkillIconManager;
import net.runelite.client.game.SpriteManager;
import org.junit.After;
import org.junit.Test;
import org.mockito.ArgumentMatchers;
import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

/** The real panel's activity tray under Activity Tray Divider Toggle, from a stored open or shut tray. */
public class PanelActivityTrayTest
{
	// The panel's own Collection Log index, as the plugin hands it over.
	private final ClogIndex index = new ClogIndex();
	private boolean storedOpen;
	private boolean toggle;
	private final KillClogConfig config = new KillClogConfig()
	{
		@Override
		public boolean activitiesExpanded()
		{
			return storedOpen;
		}

		@Override
		public boolean activityTrayToggle()
		{
			return toggle;
		}
	};
	private final ConfigManager configManager = mock(ConfigManager.class);
	private KillClogPanel panel;

	private void build() throws Exception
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
		SwingUtilities.invokeAndWait(() -> panel = new KillClogPanel(mock(HiscoreService.class), catalog,
			mock(RuneProfileService.class), mock(KillclogService.class), config, configManager, sprites,
			mock(ItemManager.class), mock(ClientThread.class), new SkillIconManager(), mock(PlayerPortraits.class), index, new CaTasks()));
	}

	@After
	public void stopPanel() throws Exception
	{
		if (panel != null)
		{
			SwingUtilities.invokeAndWait(panel::shutdown);
		}
	}

	private boolean open()
	{
		ActivitiesTray tray = TestViews.field(panel, "activitiesTray");
		return TestViews.<Boolean>field(tray, "expanded");
	}

	@Test
	public void aTrayStoredShutStartsOpenWithTheToggleOffAndIsStoredOpen() throws Exception
	{
		build();
		assertTrue(open());
		// Stored open, so turning the toggle on later never shuts it at the next start.
		verify(configManager).setConfiguration("killclog", "activitiesExpanded", true);
	}

	@Test
	public void withTheToggleOnAStoredShutTrayStartsShutAndTurningTheToggleOffOpensIt() throws Exception
	{
		toggle = true;
		build();
		assertFalse(open());
		verify(configManager, never()).setConfiguration("killclog", "activitiesExpanded", true);

		toggle = false;
		SwingUtilities.invokeAndWait(() -> panel.onConfigChanged("activityTrayToggle"));
		assertTrue("the setting applies at once, not at the next start", open());
		verify(configManager).setConfiguration("killclog", "activitiesExpanded", true);
	}
}
