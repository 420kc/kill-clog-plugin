package com.killclog;

import java.awt.Rectangle;
import java.awt.event.*;
import java.util.*;
import javax.annotation.Nullable;
import javax.swing.JComponent;
import lombok.*;
import net.runelite.client.util.LinkBrowser;

/**
 * What on a card is under the mouse (an item, a tier, a source): the card's hit boxes, the hovered name for its
 * tooltip, the hover again after a scroll, and a press on the scroll rail that scrolls rather than opens.
 */
final class TooltipItemHover
{
	private final JComponent component;
	private List<HitBox> hitBoxes = Collections.emptyList();
	private int hoveredItemId = -1;
	private int hoveredSection = -1;
	private boolean hoveredObtained;
	private String hoveredItemName;
	// Where the mouse last was over the card, so a scroll can hover what now sits under it.
	private int lastX = -1;
	private int lastY = -1;
	private boolean rehover;
	@Setter(AccessLevel.PACKAGE)
	private CardLinks links = CardLinks.ON;
	// Whether shift was down at the mouse's last move, for a link that opens on a shift-click only.
	private boolean shift;

	TooltipItemHover(JComponent component)
	{
		this.component = component;
		install();
	}

	void setHitBoxes(List<HitBox> hitBoxes)
	{
		this.hitBoxes = hitBoxes != null ? hitBoxes : Collections.emptyList();
		if (rehover)
		{
			rehover = false;
			updateHoveredItem(lastX, lastY);
		}
	}

	/** After a scroll the item now under the still mouse becomes the hovered one, once the card repaints. */
	void rehoverAfterPaint()
	{
		rehover = true;
	}

	void clear()
	{
		if (hoveredItemId != -1 || hoveredItemName != null || hoveredSection != -1)
		{
			hoveredItemId = -1;
			hoveredItemName = null;
			hoveredSection = -1;
			hoveredObtained = false;
			component.repaint();
		}
	}

	String hoveredItemName()
	{
		return hoveredItemName;
	}

	int hoveredItemId()
	{
		return hoveredItemId;
	}

	/** Whether the mouse is on the named box of this section. */
	boolean hovers(int section, String name)
	{
		return hoveredSection == section && name.equals(hoveredItemName);
	}

	/**
	 * Whether the mouse is on the named box of this section and a press there opens {@code url}, as a source's icon
	 * lights: never one with no page, nor with Card Links off, nor without shift when links open on a shift-click.
	 */
	boolean opens(int section, String name, @Nullable String url)
	{
		return url != null && hovers(section, name) && links.opens(shift);
	}

	/** Whether the hovered thing is held: an item the player has, a tier reached, a source that supplied the log. */
	boolean hoveredItemObtained()
	{
		return hoveredObtained;
	}

	private void install()
	{
		component.addMouseMotionListener(new MouseMotionAdapter()
		{
			@Override
			public void mouseMoved(MouseEvent e)
			{
				// Shift pressed or let go repaints: a link that opens on a shift-click only lights while it's held.
				if (shift != e.isShiftDown())
				{
					shift = e.isShiftDown();
					component.repaint();
				}
				updateHoveredItem(e.getX(), e.getY());
			}
		});
		component.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mousePressed(MouseEvent e)
			{
				// A press on the card's scroll rail scrolls it; it never opens an item too.
				if (CardBody.onRail(component, e.getPoint()))
				{
					return;
				}
				updateHoveredItem(e.getX(), e.getY());
				HitBox pressed = findHitBox(e.getX(), e.getY());
				if (e.getButton() == MouseEvent.BUTTON1 && pressed != null && pressed.url != null && links.opens(e))
				{
					LinkBrowser.browse(pressed.url);
					closeTooltip();
					e.consume();
				}
				else if (links.opens(e) && e.getButton() == MouseEvent.BUTTON1 && hoveredItemId > 0)
				{
					TooltipItemLink.openWiki(hoveredItemId);
					closeTooltip();
					e.consume();
				}
			}

			@Override
			public void mouseExited(MouseEvent e)
			{
				lastX = -1;
				lastY = -1;
				clear();
			}
		});
	}

	private void updateHoveredItem(int mx, int my)
	{
		lastX = mx;
		lastY = my;
		HitBox hitBox = findHitBox(mx, my);
		int nextId = hitBox != null ? hitBox.itemId : -1;
		int nextSection = hitBox != null ? hitBox.section : -1;
		boolean nextObtained = hitBox != null && hitBox.obtained;
		if (nextId == hoveredItemId && nextSection == hoveredSection
			&& nextObtained == hoveredObtained
			&& Objects.equals(hitBox != null ? hitBox.itemName : null, hoveredItemName))
		{
			return;
		}
		hoveredItemId = nextId;
		hoveredItemName = hitBox != null ? hitBox.itemName : null;
		hoveredSection = nextSection;
		hoveredObtained = nextObtained;
		component.repaint();
	}

	private void closeTooltip()
	{
		clear();
		NativeTooltip.hideTooltipTree(component);
	}

	private HitBox findHitBox(int mx, int my)
	{
		for (HitBox hitBox : hitBoxes)
		{
			if (hitBox.bounds.contains(mx, my))
			{
				return hitBox;
			}
		}
		return null;
	}

	/** The hover section of a name in a card's header (its title, badge, clan or corner image), apart from its body's. */
	static final int HEADER_SECTION = 9;

	static final class HitBox
	{
		private final int section;
		private final int itemId;
		private final String itemName;
		private final Rectangle bounds;
		private final boolean obtained;
		@Nullable
		private final String url;

		HitBox(int section, int itemId, String itemName, Rectangle bounds, boolean obtained)
		{
			this(section, itemId, itemName, bounds, obtained, null);
		}

		/** A named box that opens {@code url} when pressed. */
		HitBox(int section, int itemId, String itemName, Rectangle bounds, boolean obtained, @Nullable String url)
		{
			this.section = section;
			this.itemId = itemId;
			this.itemName = TooltipItemLink.displayName(itemId, itemName);
			this.bounds = bounds;
			this.obtained = obtained;
			this.url = url;
		}

		/** The part of this box a window shows, or null when it shows none of it; a source keeps its page. */
		@Nullable
		HitBox within(Rectangle window)
		{
			Rectangle shown = bounds.intersection(window);
			return shown.isEmpty() ? null : new HitBox(section, itemId, itemName, shown, obtained, url);
		}
	}
}
