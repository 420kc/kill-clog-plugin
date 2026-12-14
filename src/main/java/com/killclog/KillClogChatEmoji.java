package com.killclog;

import java.awt.image.BufferedImage;
import java.util.*;
import javax.inject.*;
import net.runelite.api.*;
import net.runelite.api.events.ChatMessage;
import net.runelite.client.game.*;
import net.runelite.client.util.*;

/**
 * Chat emoji: :killclog:, :clog:, :green:, :rune:, :dragon: and :gilded: in a chat line become their icons while the
 * setting is on. Each icon is reserved from RuneLite's chat icon manager once and kept for the life of the client, as
 * RuneLite's emoji plugin keeps its own.
 */
@Singleton
class KillClogChatEmoji
{
	static final String KILLCLOG_TRIGGER = ":killclog:";
	static final String CLOG_TRIGGER = ":clog:";
	static final String GREEN_TRIGGER = ":green:";
	static final String RUNE_TRIGGER = ":rune:";
	static final String DRAGON_TRIGGER = ":dragon:";
	static final String GILDED_TRIGGER = ":gilded:";

	private static final int INLINE_ICON_H = 14;
	private static final int KILLCLOG_ICON_H = 12;
	// Each trigger and the item it shows (:killclog: draws the plugin's own icon instead): the Collection Log book, the
	// green log as the Book of Balance, already green in the game, and the tiers' trophies.
	private static final Map<String, Integer> TRIGGER_ITEMS = new LinkedHashMap<>();
	static
	{
		TRIGGER_ITEMS.put(KILLCLOG_TRIGGER, PanelData.COLLECTION_LOG_ITEM_ID);
		TRIGGER_ITEMS.put(CLOG_TRIGGER, PanelData.COLLECTION_LOG_ITEM_ID);
		TRIGGER_ITEMS.put(GREEN_TRIGGER, net.runelite.api.gameval.ItemID.GUTHIXBOOK_COMPLETE);
		TRIGGER_ITEMS.put(RUNE_TRIGGER, tierItemId("rune"));
		TRIGGER_ITEMS.put(DRAGON_TRIGGER, tierItemId("dragon"));
		TRIGGER_ITEMS.put(GILDED_TRIGGER, tierItemId("gilded"));
	}

	@Inject private Client client;
	@Inject private ItemManager itemManager;
	@Inject private ChatIconManager chatIconManager;

	// trigger -> RuneLite's chat icon id; like the chat command's item icons, kept across a disable/enable.
	private final Map<String, Integer> iconIdByTrigger = new LinkedHashMap<>();

	void rewrite(ChatMessage chatMessage)
	{
		// Before the client has its icons (a reset, until the login screen) an emoji stays text.
		if (!KillClogChatCommand.PLAYER_CHAT_TYPES.contains(chatMessage.getType()) || client.getModIcons() == null)
		{
			return;
		}

		MessageNode messageNode = chatMessage.getMessageNode();
		String message = messageNode.getValue();
		if (!containsTrigger(message))
		{
			return;
		}

		Map<String, Integer> icons = new LinkedHashMap<>();
		for (String trigger : TRIGGER_ITEMS.keySet())
		{
			if (message.contains(trigger))
			{
				int iconIdx = iconIndex(trigger);
				if (iconIdx >= 0)
				{
					icons.put(trigger, iconIdx);
				}
			}
		}
		String updatedMessage = rewriteText(message, icons);
		if (updatedMessage == null)
		{
			return;
		}

		messageNode.setValue(updatedMessage);
		client.refreshChat();
	}

	static String rewriteText(String message, Map<String, Integer> icons)
	{
		String updated = message;
		for (Map.Entry<String, Integer> entry : icons.entrySet())
		{
			updated = updated.replace(entry.getKey(), iconTag(entry.getValue()));
		}
		return updated.equals(message) ? null : updated;
	}

	private static boolean containsTrigger(String message)
	{
		for (String trigger : TRIGGER_ITEMS.keySet())
		{
			if (message.contains(trigger))
			{
				return true;
			}
		}
		return false;
	}

	private static String iconTag(int iconIdx)
	{
		return "<img=" + iconIdx + ">";
	}

	/** The trigger's index in the chat's icons, reserving its icon the first time; -1 when it has no image. */
	private int iconIndex(String trigger)
	{
		Integer iconId = iconIdByTrigger.get(trigger);
		if (iconId == null)
		{
			BufferedImage plugin = KILLCLOG_TRIGGER.equals(trigger) ? KillClogIcons.pluginIcon() : null;
			int itemId = TRIGGER_ITEMS.get(trigger);
			if (plugin == null && itemId <= 0)
			{
				return -1;
			}
			// Usable at once (client thread only); the image fills it when ready, as RuneLite's emoji plugin does.
			int reserved = chatIconManager.reserveChatIcon();
			iconId = reserved;
			iconIdByTrigger.put(trigger, reserved);
			if (plugin != null)
			{
				show(reserved, resizeKillClogIcon(plugin));
			}
			else
			{
				AsyncBufferedImage image = itemManager.getImage(itemId, 1, false);
				image.onLoaded(() -> show(reserved, resizeInlineIcon(image)));
			}
		}
		return chatIconManager.chatIconIndex(iconId);
	}

	private void show(int iconId, BufferedImage image)
	{
		chatIconManager.updateChatIcon(iconId, image);
		client.refreshChat();
	}

	private static int tierItemId(String tier)
	{
		int index = Arrays.asList(ClogHelper.CLOG_TIERS).indexOf(tier);
		return index >= 0 ? ClogHelper.CLOG_TIER_ITEM_IDS[index] : -1;
	}

	static BufferedImage resizeInlineIcon(BufferedImage image)
	{
		return KillClogIcons.toHeight(image, INLINE_ICON_H);
	}

	static BufferedImage resizeKillClogIcon(BufferedImage image)
	{
		return KillClogIcons.centered(KillClogIcons.toHeight(image, KILLCLOG_ICON_H), INLINE_ICON_H);
	}

}
