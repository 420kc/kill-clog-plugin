package com.killclog;

import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.function.Consumer;
import javax.annotation.Nullable;
import lombok.Setter;
import net.runelite.client.game.ItemManager;

/**
 * The card of a Collection Log page: the header (title, counts, rank) from TitleTooltip, the band the hovered item is
 * named in, then the items at full size. A grid taller than the rows {@link CardBody#WINDOW} holds scrolls, a row a
 * notch.
 */
public class ImgTooltip extends TitleTooltip
{
	@Setter
	private String notice = "No Collection Log synced";

	private int totalItems;
	private List<Integer> allItemIds;
	private Set<Integer> obtainedIds;
	private Map<Integer, Integer> obtainedCounts;
	// The kill each item arrived on, named beside the hovered item.
	@Setter
	private Map<Integer, Integer> kills = Collections.emptyMap();
	private TooltipItemSprites itemSprites;
	// The boss's Combat Achievements, opened from the game's book at the title's right; null, no book.
	@Nullable
	private Consumer<MouseEvent> onOpenCa;
	private boolean caDone;
	private static final int BOOK_TILE = 24;
	// The window holds whole sprite rows and moves a row a notch, so a scrolled grid never shows half a sprite.
	ImgTooltip()
	{
		super(CardBody.GRID_WINDOW, CardBody.GRID_CELL);
	}

	@Override
	protected int getHeaderHoverKill()
	{
		return kills.getOrDefault(itemHover.hoveredItemId(), -1);
	}

	/**
	 * Set item grid data. Call after setTitle/setObtained/setRank.
	 * Holds strong references to sprites so they survive ItemManager cache eviction.
	 */
	public void setItems(int totalItems, List<Integer> allItemIds, Set<Integer> obtainedIds,
		Map<Integer, Integer> obtainedCounts, Map<Integer, String> itemNames,
		ItemManager itemManager)
	{
		this.totalItems = totalItems;
		this.allItemIds = allItemIds;
		this.obtainedIds = obtainedIds;
		this.obtainedCounts = obtainedCounts;

		if (allItemIds == null || itemManager == null)
		{
			itemSprites = null;
			itemHover.setHitBoxes(Collections.emptyList());
			itemHover.clear();
			return;
		}

		itemSprites = TooltipItemSprites.load(allItemIds, itemNames, itemManager,
			itemId -> obtainedIds != null && obtainedIds.contains(itemId) && obtainedCounts != null
				? obtainedCounts.getOrDefault(itemId, 1) : 1,
			this);
	}

	/** The game's Combat Achievements book on a small tile beside the title, its name green in the band once all done. */
	void setCaBook(boolean allDone, Consumer<MouseEvent> onOpen)
	{
		caDone = allDone;
		onOpenCa = onOpen;
	}

	@Override
	protected CardBody body()
	{
		CardBody body = new CardBody();
		if (getTitle() == null)
		{
			return body;
		}
		BufferedImage book = CardSprites.caBook;
		if (onOpenCa != null && book != null)
		{
			body.add(CardBody.row(0, c -> headerTextWidth() + HEADER_CORNER_GAP + BOOK_TILE, (c, y) ->
			{
				// On the title's line, where the line under it may carry the rank at its right.
				Rectangle title = titleArea();
				Rectangle box = new Rectangle(c.w - c.inset() - BOOK_TILE, title.y + (title.height - BOOK_TILE) / 2 - 1,
					BOOK_TILE, BOOK_TILE);
				GameTile.small(c.g, box, book, tiles.opens(c, box, onOpenCa));
				c.hits.add(new TooltipItemHover.HitBox(0, -1, "Combat Achievements", box, caDone));
			}));
		}
		if (allItemIds == null || allItemIds.isEmpty())
		{
			return body.add(notice());
		}
		return body.add(CardBody.headerHoverBand()).add(CardBody.scroll(scroll,
			CardBody.grid(CardBody.MIN_COLS, itemSprites, null, allItemIds, obtainedIds, obtainedCounts)));
	}

	/** No clog data: the notice centered where the grid would be. */
	private CardBody.Part notice()
	{
		int count = Math.max(totalItems, 1);
		int cols = CardBody.gridColumns(CardBody.MIN_COLS, count);
		int height = CardBody.span(CardBody.rows(count, cols));
		return CardBody.part(c -> Math.max(CardBody.span(cols), c.fm.stringWidth(notice)),
			c -> height, (c, y) ->
		{
			c.g.setColor(NOTICE_COLOR);
			c.g.drawString(notice, c.inset() + (c.w - 2 * c.inset() - c.fm.stringWidth(notice)) / 2,
				y + (height - c.fm.getHeight()) / 2 + c.fm.getAscent());
		});
	}
}
