package com.killclog;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import javax.annotation.Nullable;
import javax.swing.ImageIcon;
import net.runelite.client.plugins.hiscore.HiscorePanel;
import net.runelite.client.util.ImageUtil;

/**
 * Account badges for names. GIM badges come from the game's mod icons, which
 * the client thread loads at login; this never reads game state itself, since
 * it runs on the panel's thread.
 */
final class AccountBadgeResolver
{
	private AccountBadgeResolver()
	{
	}

	@Nullable
	static ImageIcon labelIcon(@Nullable AccountDisplay display)
	{
		BufferedImage badge = nameBadge(display);
		return badge != null ? new ImageIcon(badge) : null;
	}

	/** The badge a name wears beside it, the panel's name row's: the two always show together. */
	@Nullable
	static BufferedImage nameBadge(@Nullable AccountDisplay display)
	{
		BufferedImage badge = badge(display);
		if (badge == null)
		{
			return null;
		}
		AccountType type = display.accountType;
		// The game's own chat badges keep their size; RuneLite's hiscore icons come down to it.
		boolean game = type != null && type.isGroupIronman() || badge == GimBadgeLoader.getHardcoreMainBadge();
		return game ? badge : resize(badge, 15);
	}

	@Nullable
	static BufferedImage badge(@Nullable AccountDisplay display)
	{
		if (display == null)
		{
			return null;
		}
		if (display.former != null)
		{
			return formerBadge(display.former);
		}
		HiscoreTable table = display.hiscoreTable;
		if (table.isSpecial())
		{
			// A Hardcore Main wears the game's badge once the client has it; RuneLite's tombstone before.
			BufferedImage game = table == HiscoreTable.HARDCORE_MAIN ? GimBadgeLoader.getHardcoreMainBadge() : null;
			return game != null ? game : staticBadge(table.board);
		}
		AccountType type = display.accountType;
		if (type == null)
		{
			return null;
		}
		return type.isGroupIronman() ? GimBadgeLoader.getGimBadge(type) : staticBadge(RankLeaderboard.of(type));
	}

	@Nullable
	static String label(@Nullable AccountDisplay display)
	{
		return display != null ? display.label() : null;
	}

	/** A board's icon, a specialty table's or a solo Ironman's; none for the normal board (GIM badges are the game's). */
	@Nullable
	private static BufferedImage staticBadge(RankLeaderboard board)
	{
		return board != RankLeaderboard.NORMAL ? loadHiscoreResource(board.icon) : null;
	}

	/** RuneLite's own helm with the mark of the mode left drawn over it. */
	@Nullable
	private static BufferedImage formerBadge(AccountDisplay.Former former)
	{
		BufferedImage helm = loadHiscoreResource(former.helm);
		BufferedImage overlay = loadResource(AccountBadgeResolver.class, former.overlay);
		if (helm == null || overlay == null)
		{
			return helm;
		}
		BufferedImage badge = new BufferedImage(helm.getWidth(), helm.getHeight(), BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = badge.createGraphics();
		g.drawImage(helm, 0, 0, null);
		g.drawImage(overlay, 0, 0, null);
		g.dispose();
		return badge;
	}

	@Nullable
	private static BufferedImage loadHiscoreResource(@Nullable String resource)
	{
		return loadResource(HiscorePanel.class, resource);
	}

	/** A core Hiscore plugin icon, blank if core renames it: another plugin's files never stop Kill Clog starting. */
	static BufferedImage hiscoreIcon(String resource)
	{
		BufferedImage image = loadHiscoreResource(resource);
		return image != null ? image : new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
	}

	@Nullable
	private static BufferedImage loadResource(Class<?> owner, @Nullable String resource)
	{
		if (resource == null)
		{
			return null;
		}
		try
		{
			return ImageUtil.loadImageResource(owner, resource);
		}
		catch (Exception e)
		{
			// A badge picture that will not load is no badge; the name still shows.
			return null;
		}
	}

	private static BufferedImage resize(BufferedImage badge, int height)
	{
		int width = (int) Math.round((double) badge.getWidth() / badge.getHeight() * height);
		return ImageUtil.resizeImage(badge, width, height);
	}
}
