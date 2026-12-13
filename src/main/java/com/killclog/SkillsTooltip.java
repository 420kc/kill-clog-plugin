package com.killclog;

import java.awt.*;
import java.awt.event.*;
import javax.annotation.Nullable;
import lombok.*;
import net.runelite.api.Experience;
import net.runelite.client.util.LinkBrowser;

/**
 * Experience &amp; Efficiency on the total level cell, shaped as a skill's card: the total level at the title's right
 * with the overall rank under it, then total XP and the XP left to max with a bar of the way there, then Efficient
 * Hours: Played and Clogged, TempleOSRS's EHP and EHC, when Temple tracks the player, and Bossed, the Combat
 * Profile's EHB, for anyone. Each skill's own numbers live in its cell, in the grid or the activity tray.
 */
public class SkillsTooltip extends TitleTooltip
{
	static final String TITLE = "Experience & Efficiency";
	private static final long MAX_SKILL_XP = Experience.getXpForLevel(Experience.MAX_REAL_LEVEL);

	private HiscoreResult result;
	private double ehp = -1;
	private double ehc = -1;
	private double ehb = -1;
	// The player's TempleOSRS page, which the Efficient Hours lines open (null when the name isn't known).
	@Nullable
	private String temple;
	private boolean templeRows;
	// The total level as its cell shows it, at the title's right after the cell's icon, as a skill's card shows its
	// level (-1 reads "--").
	@Setter
	private int totalLevel = -1;
	@Setter
	@Nullable
	private Image levelIcon;

	/** {@code templeRows}: show Temple's rows, "--" where this player has none, so a comparison pair lines up. */
	public void setData(HiscoreResult result, ClogResult clog, boolean templeRows)
	{
		this.result = result;
		ehp = clog != null ? clog.getTempleEhp() : -1;
		ehc = clog != null ? clog.getTempleEhc() : -1;
		ehb = LookupQueries.ehb(result, clog);
		temple = clog != null && clog.getPlayerName() != null ? TooltipItemLink.templeUrl(clog.getPlayerName()) : null;
		this.templeRows = templeRows;
		setTitle(TITLE);
		// The overall rank at the subtitle line's right, under the total level, as a skill's rank sits under its level.
		setSubtitle("", "", NativeTooltip.valueColor);
		setSubtitleRight(SkillTooltip.RANK_LABEL, rankText(displayedRank(), result != null && result.isRankDataAvailable()));
	}

	static boolean onTemple(ClogResult clog)
	{
		return clog != null && (clog.getTempleEhp() >= 0 || clog.getTempleEhc() >= 0);
	}

	@Override
	protected CardBody body()
	{
		long toMax = xpToMax(result);
		CardBody card = new CardBody()
			.add(headerWord(ClogHelper.countText(totalLevel), levelIcon, getTitleFont(), valueColor))
			.add(CardBody.line(SkillTooltip.XP_LABEL, displayedXpText()))
			.add(CardBody.toGo("To max: ", toMax, toMax == 0, maxShare(toMax)));
		card.titled("Efficient Hours");
		if (templeRows)
		{
			card.add(hours("Played: ", ehp)).add(hours("Clogged: ", ehc));
		}
		return card.add(hours("Bossed: ", ehb));
	}

	/** An Efficient Hours line: it opens the player's TempleOSRS page, lit white while hovered, as the card's tiles do. */
	private CardBody.Part hours(String label, double value)
	{
		String text = ehbText(value);
		return CardBody.row(NativeTooltip.LINE_HEIGHT, c -> c.fm.stringWidth(label + text), (c, y) ->
		{
			boolean hovered = tiles.opens(c, new Rectangle(0, y, Integer.MAX_VALUE, NativeTooltip.LINE_HEIGHT), this::openTemple);
			drawLabelValue(c.g, c.fm, c.inset(), y + c.fm.getAscent(), label, text,
				hovered && temple != null && linkLit(tiles) ? NativeTooltip.valueColor : labelColor, ink(text));
		});
	}

	private void openTemple(MouseEvent e)
	{
		if (temple != null && linkOpens(e))
		{
			LinkBrowser.browse(temple);
			hideTooltipTree(this);
			e.consume();
		}
	}

	/** XP left until every skill is 99: 0 once maxed, -1 when a skill isn't on the hiscores. */
	static long xpToMax(HiscoreResult result)
	{
		if (result == null)
		{
			return -1;
		}
		long left = 0;
		for (String skill : HiscoreService.skillNames())
		{
			long xp = result.getSkillXp(skill);
			if (xp < 0)
			{
				return -1;
			}
			left += Math.max(0, MAX_SKILL_XP - xp);
		}
		return left;
	}

	/**
	 * The share of max's XP held, each skill counted to 99 as To max counts it, never by total level: a
	 * 2114 total can be 89% of the levels and 54% of the XP. None while To max is unknown.
	 */
	static double maxShare(long toMax)
	{
		return toMax < 0 ? 0 : 1 - (double) toMax / (HiscoreService.skillNames().length * MAX_SKILL_XP);
	}

	String displayedXpText()
	{
		long xp = result != null ? result.getTotalXp() : -1;
		return xp >= 0 ? grouped(xp) : MISSING;
	}

	int displayedRank()
	{
		return result != null ? result.getOverallRank() : -1;
	}
}
