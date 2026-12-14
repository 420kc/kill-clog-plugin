package com.killclog;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.MessageNode;
import net.runelite.api.events.ChatMessage;
import net.runelite.client.game.ChatIconManager;
import net.runelite.client.game.ItemManager;
import net.runelite.client.util.AsyncBufferedImage;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class KillClogChatEmojiTest
{
	@Test
	public void testRewriteBothEmoji()
	{
		Map<String, Integer> icons = new LinkedHashMap<>();
		icons.put(KillClogChatEmoji.KILLCLOG_TRIGGER, 7);
		icons.put(KillClogChatEmoji.CLOG_TRIGGER, 8);

		assertEquals("<img=7> <img=8>",
			KillClogChatEmoji.rewriteText(":killclog: :clog:", icons));
	}

	@Test
	public void testRewriteRepeatedEmoji()
	{
		Map<String, Integer> icons = new LinkedHashMap<>();
		icons.put(KillClogChatEmoji.CLOG_TRIGGER, 8);

		assertEquals("<img=8> <img=8>",
			KillClogChatEmoji.rewriteText(":clog: :clog:", icons));
	}

	@Test
	public void testRewriteLeavesUnknownText()
	{
		Map<String, Integer> icons = new LinkedHashMap<>();
		icons.put(KillClogChatEmoji.KILLCLOG_TRIGGER, 7);
		icons.put(KillClogChatEmoji.CLOG_TRIGGER, 8);

		assertNull(KillClogChatEmoji.rewriteText(":other:", icons));
	}

	@Test
	public void testRewriteTierEmoji()
	{
		Map<String, Integer> icons = new LinkedHashMap<>();
		icons.put(KillClogChatEmoji.RUNE_TRIGGER, 9);
		icons.put(KillClogChatEmoji.DRAGON_TRIGGER, 10);
		icons.put(KillClogChatEmoji.GILDED_TRIGGER, 11);
		icons.put(KillClogChatEmoji.GREEN_TRIGGER, 12);

		assertEquals("<img=9> <img=10> <img=11> <img=12>",
			KillClogChatEmoji.rewriteText(":rune: :dragon: :gilded: :green:", icons));
	}

	@Test
	public void anEmojiReservesRuneLitesChatIconOnceAndFillsItWhenTheItemLoads()
	{
		KillClogChatEmoji emoji = new KillClogChatEmoji();
		ItemManager items = mock(ItemManager.class);
		AsyncBufferedImage clog = new AsyncBufferedImage(null, 36, 32, BufferedImage.TYPE_INT_ARGB);
		when(items.getImage(PanelData.COLLECTION_LOG_ITEM_ID, 1, false)).thenReturn(clog);
		ChatIconManager chatIcons = mock(ChatIconManager.class);
		when(chatIcons.reserveChatIcon()).thenReturn(4);
		when(chatIcons.chatIconIndex(4)).thenReturn(57);
		TestViews.set(emoji, "client", withIcons());
		TestViews.set(emoji, "itemManager", items);
		TestViews.set(emoji, "chatIconManager", chatIcons);
		MessageNode node = mock(MessageNode.class);
		when(node.getValue()).thenReturn("gz :clog:");
		ChatMessage line = new ChatMessage(node, ChatMessageType.PUBLICCHAT, "Other player", "gz :clog:", "", 0);

		emoji.rewrite(line);
		emoji.rewrite(line);

		verify(node, times(2)).setValue("gz <img=57>");
		verify(chatIcons).reserveChatIcon();
		verify(chatIcons, never()).updateChatIcon(anyInt(), any());
		clog.loaded();
		verify(chatIcons).updateChatIcon(eq(4), argThat(icon -> icon.getHeight() == 14));
	}

	@Test
	public void anEmojiStaysTextWhileRuneLiteHasNoPlaceForItsIcon()
	{
		KillClogChatEmoji emoji = new KillClogChatEmoji();
		ItemManager items = mock(ItemManager.class);
		when(items.getImage(PanelData.COLLECTION_LOG_ITEM_ID, 1, false))
			.thenReturn(new AsyncBufferedImage(null, 36, 32, BufferedImage.TYPE_INT_ARGB));
		ChatIconManager chatIcons = mock(ChatIconManager.class);
		when(chatIcons.chatIconIndex(anyInt())).thenReturn(-1);
		TestViews.set(emoji, "client", withIcons());
		TestViews.set(emoji, "itemManager", items);
		TestViews.set(emoji, "chatIconManager", chatIcons);
		MessageNode node = mock(MessageNode.class);
		when(node.getValue()).thenReturn("gz :clog:");

		emoji.rewrite(new ChatMessage(node, ChatMessageType.PUBLICCHAT, "Other player", "gz :clog:", "", 0));

		verify(node, never()).setValue(any());
	}

	@Test
	public void anEmojiStaysTextBeforeTheClientHasItsIcons()
	{
		KillClogChatEmoji emoji = new KillClogChatEmoji();
		ChatIconManager chatIcons = mock(ChatIconManager.class);
		TestViews.set(emoji, "client", mock(Client.class));
		TestViews.set(emoji, "chatIconManager", chatIcons);
		MessageNode node = mock(MessageNode.class);
		when(node.getValue()).thenReturn("gz :clog:");

		emoji.rewrite(new ChatMessage(node, ChatMessageType.PUBLICCHAT, "Other player", "gz :clog:", "", 0));

		verify(node, never()).setValue(any());
		verify(chatIcons, never()).reserveChatIcon();
	}

	private static Client withIcons()
	{
		Client client = mock(Client.class);
		when(client.getModIcons()).thenReturn(new net.runelite.api.IndexedSprite[0]);
		return client;
	}

	@Test
	public void testResizeInlineIconPreservesAspectRatio()
	{
		BufferedImage wide = new BufferedImage(28, 14, BufferedImage.TYPE_INT_ARGB);
		BufferedImage resizedWide = KillClogChatEmoji.resizeInlineIcon(wide);
		assertEquals(28, resizedWide.getWidth());
		assertEquals(14, resizedWide.getHeight());

		BufferedImage tall = new BufferedImage(14, 28, BufferedImage.TYPE_INT_ARGB);
		BufferedImage resizedTall = KillClogChatEmoji.resizeInlineIcon(tall);
		assertEquals(7, resizedTall.getWidth());
		assertEquals(14, resizedTall.getHeight());
	}

	@Test
	public void testPluginIconResourceLoads()
	{
		assertNotNull(KillClogIcons.pluginIcon());
	}

	@Test
	public void testProviderSourceIconsLoadOnTheSharedCanvas()
	{
		BufferedImage killClog = KillClogIcons.sourceIcon(KillClogIcons.ICON_RESOURCE, 13);
		BufferedImage temple = KillClogIcons.sourceIcon("temple-source.png", 13);
		BufferedImage runeProfile = KillClogIcons.sourceIcon("runeprofile-source.png", 13);

		for (BufferedImage icon : new BufferedImage[]{killClog, temple, runeProfile})
		{
			assertNotNull(icon);
			assertEquals(13, icon.getWidth());
			assertEquals(13, icon.getHeight());
		}
		assertNotNull(KillClogIcons.class.getResourceAsStream(
			"/com/killclog/THIRD_PARTY_NOTICES.txt"));
	}

	@Test
	public void testKillClogIconUsesSmallerInlineCanvas()
	{
		BufferedImage icon = new BufferedImage(17, 16, BufferedImage.TYPE_INT_ARGB);
		icon.setRGB(8, 8, 0xFFFFFFFF);

		BufferedImage resized = KillClogChatEmoji.resizeKillClogIcon(icon);

		assertEquals(14, resized.getWidth());
		assertEquals(14, resized.getHeight());
		assertEquals(0, (resized.getRGB(0, 0) >>> 24) & 0xFF);
	}

	@Test
	public void theGreenLogIsTheBookOfBalanceAsTheGameDrawsIt()
	{
		KillClogChatEmoji emoji = new KillClogChatEmoji();
		ItemManager items = mock(ItemManager.class);
		AsyncBufferedImage book = new AsyncBufferedImage(null, 36, 32, BufferedImage.TYPE_INT_ARGB);
		// Item 3844, the OSRS Wiki's Book of Balance.
		when(items.getImage(3844, 1, false)).thenReturn(book);
		ChatIconManager chatIcons = mock(ChatIconManager.class);
		when(chatIcons.reserveChatIcon()).thenReturn(5);
		when(chatIcons.chatIconIndex(5)).thenReturn(58);
		TestViews.set(emoji, "client", withIcons());
		TestViews.set(emoji, "itemManager", items);
		TestViews.set(emoji, "chatIconManager", chatIcons);
		MessageNode node = mock(MessageNode.class);
		when(node.getValue()).thenReturn("gz :green:");

		emoji.rewrite(new ChatMessage(node, ChatMessageType.PUBLICCHAT, "Other player", "gz :green:", "", 0));

		verify(node).setValue("gz <img=58>");
		verify(items, never()).getImage(PanelData.COLLECTION_LOG_ITEM_ID, 1, false);
		book.loaded();
		verify(chatIcons).updateChatIcon(eq(5), argThat(icon -> icon.getHeight() == 14));
	}

	@Test
	@SuppressWarnings("unchecked")
	public void eachTriggerShowsItsOwnItem() throws Exception
	{
		java.lang.reflect.Field field = KillClogChatEmoji.class.getDeclaredField("TRIGGER_ITEMS");
		field.setAccessible(true);
		Map<String, Integer> items = (Map<String, Integer>) field.get(null);
		Map<String, Integer> expected = new LinkedHashMap<>();
		expected.put(KillClogChatEmoji.KILLCLOG_TRIGGER, PanelData.COLLECTION_LOG_ITEM_ID);
		expected.put(KillClogChatEmoji.CLOG_TRIGGER, PanelData.COLLECTION_LOG_ITEM_ID);
		expected.put(KillClogChatEmoji.GREEN_TRIGGER, net.runelite.api.gameval.ItemID.GUTHIXBOOK_COMPLETE);
		expected.put(KillClogChatEmoji.RUNE_TRIGGER, 30591);
		expected.put(KillClogChatEmoji.DRAGON_TRIGGER, 30593);
		expected.put(KillClogChatEmoji.GILDED_TRIGGER, 30595);
		assertEquals(new ArrayList<>(expected.entrySet()), new ArrayList<>(items.entrySet()));
	}
}
