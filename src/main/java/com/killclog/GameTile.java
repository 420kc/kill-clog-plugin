package com.killclog;

import java.awt.*;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.function.*;
import javax.annotation.Nullable;
import lombok.*;
import net.runelite.client.ui.FontManager;
import net.runelite.client.util.ImageUtil;

/**
 * The game's own tile, as its Collection Log overview draws a tab: a framed box with a bracket in each corner, its
 * name, a sprite, its count in the Collection Log's red, yellow and green, and a bar in four parts, each at the
 * overview's size and rows. Cards lay them out three across; a tab's pages, two across, wider and without a sprite,
 * their names on up to two lines. A tile opens what it names.
 */
final class GameTile
{
	// The overview's tile and the room between its tiles.
	static final int WIDTH = 90;
	static final int HEIGHT = 81;
	static final int GAP = 7;
	static final int COLS = 3;
	// Three tiles' row. Two wider tiles fill it too, so a card's rows end together: 138 wide, 8 apart.
	static final int ROW = COLS * WIDTH + (COLS - 1) * GAP;
	static final int PAGE_WIDTH = (ROW - GAP) / 2;
	static final int PAGE_HEIGHT = 62;
	private static final int PAGE_COUNT_TOP = 34;
	// A page's name, one line or two, centred over its count: the overview has no page tile, so its own top.
	private static final int PAGE_NAME_TOP = 3;
	private static final int NAME_LINE = 13;
	private static final int NAME_PAD = 4;
	// How much of the frame's corner a small tile keeps whole: its 3 px border, the diagonals left to the big tiles, where
	// a small tile's would crowd its icon.
	private static final int CORNER = 3;
	// The game's tile frame at each size a tile comes in, its corners and brackets as drawn and its edges stretched
	// between them, clear where the fill goes: the fill is painted under it (NativeTooltip.tileFill), a hovered tile's a
	// shade lighter. Each is baked from the one edge killclog.com stretches too (GameTileFramesTest).
	private static final BufferedImage FRAME = ImageUtil.loadImageResource(GameTile.class, "game-tile-frame.png");
	private static final BufferedImage WIDE_FRAME = ImageUtil.loadImageResource(GameTile.class, "game-tile-frame-wide.png");
	private static final BufferedImage PAGE_FRAME = ImageUtil.loadImageResource(GameTile.class, "game-tile-frame-page.png");
	// The name and the count both in the game's regular font.
	private static final Font FONT = FontManager.getRunescapeFont();
	// The overview hangs its name, item and count from a row 2 px above its frame. Drawn in the game's font from these
	// tops, measured from the frame's top, the count's slash lands on the overview's own row, from 50; the name sits 2
	// px under the overview's, a capital from 5, clear of the frame's top edge.
	private static final int NAME_TOP = 3;
	// A tile with no count or bar under its sprite (a raid before any lookup) spaces evenly, as much room above its name
	// as between the name and the sprite: the name this far down and the sprite's middle at BARE_MIDDLE, as
	// killclog.com spaces it.
	private static final int BARE_NAME_TOP = 10;
	private static final int BARE_MIDDLE = 50;
	private static final int SPRITE_TOP = 17;
	private static final int COUNT_TOP = 50;
	private static final int SPRITE_SLOT = 32;
	// The overview's bar: 15 under its count's top (65 down), 7 tall, 9 in from the left and 8 from the right, its four
	// parts sharing their borders.
	private static final int BAR_PARTS = 4;
	private static final int BAR_UNDER_COUNT = 15;
	private static final int BAR_HEIGHT = 7;
	private static final int BAR_PAD = 9;
	// The bar's empty track, as the game's Combat Achievements draw it.
	static final Color BAR_TRACK = new Color(40, 35, 28);

	private GameTile()
	{
	}

	/** One tile: its name, sprite and count (a negative count is unknown), and what a press on it does. */
	@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
	static final class Tile
	{
		final String name;
		@Nullable
		final Image sprite;
		final int obtained;
		final int total;
		// What a press does (null, nothing).
		@Nullable
		Consumer<MouseEvent> opens;
		// The sprite drawn faint, as an item not yet held is.
		boolean faint;
		// How far under the slot's middle a small sprite sits.
		int lower;
		// A name that wraps over the sprite's place, laid out by named().
		private boolean wraps;
		// What the sprite is, named in the card's hover band while the tile is under the pointer: a name only, never a
		// wiki link, since a press on a tile opens its card.
		@Nullable
		String itemName;
		// A known count's color in place of the log's red, yellow and green, its name wearing it too: a page's
		// progression color while the highlighter is on, as the boss list's rows do (null, the log's).
		@Nullable
		Color wear;

		/** A tile over a log's obtained and total, as the log gives them; none, unknown. */
		Tile(String name, @Nullable Image sprite, @Nullable int[] counts)
		{
			this(name, sprite, counts != null ? counts[0] : -1, counts != null ? counts[1] : 0);
		}

		Tile faint(boolean faint)
		{
			this.faint = faint;
			return this;
		}

		// The hiscores' count for what the tile stands for (completions, kills), shown in white while its log
		// progress is unknown, so a lookup with no synced log still reads; 0 or less, none.
		int score;
		// Its own count line in white, the bar still the log's: Most Killed's kills over that boss's log.
		@Nullable
		String countText;

		Tile lower(int px)
		{
			lower = px;
			return this;
		}

		Tile wear(@Nullable Color wear)
		{
			this.wear = wear;
			return this;
		}

		Tile score(int score)
		{
			this.score = score;
			return this;
		}

		Tile count(String text)
		{
			countText = text;
			return this;
		}

		Tile named(String name)
		{
			itemName = name;
			return this;
		}

		Tile opens(@Nullable Consumer<MouseEvent> open)
		{
			opens = open == null ? null : e ->
			{
				open.accept(e);
				e.consume();
			};
			return this;
		}

		/** A press hands {@code what} to the card's handler; with either missing the tile only reads. */
		<T> Tile opens(@Nullable BiConsumer<MouseEvent, T> to, @Nullable T what)
		{
			return opens(to == null || what == null ? null : e -> to.accept(e, what));
		}
	}

	/** The tiles three across, or two or four two across and wider so none sits alone. */
	static CardBody.Part grid(List<Tile> tiles)
	{
		return tiles.size() == 2 || tiles.size() == 4 ? grid(tiles, 2, PAGE_WIDTH, HEIGHT)
			: grid(tiles, COLS, WIDTH, HEIGHT);
	}

	/** A tab's pages, two across. */
	static CardBody.Part pages(List<Tile> tiles)
	{
		return grid(tiles, 2, PAGE_WIDTH, PAGE_HEIGHT);
	}

	/**
	 * Tiles three across with no sprite, as the game's Combat Achievements tiles its bosses: the name wraps over the
	 * sprite's place, centred above the count.
	 */
	static CardBody.Part named(List<Tile> tiles)
	{
		tiles.forEach(tile -> tile.wraps = true);
		return grid(tiles, COLS, WIDTH, HEIGHT);
	}

	private static CardBody.Part grid(List<Tile> tiles, int cols, int w, int h)
	{
		int rows = CardBody.rows(tiles.size(), cols);
		int step = (ROW - w) / (cols - 1);
		int width = (Math.min(tiles.size(), cols) - 1) * step + w;
		return CardBody.part(c -> width, c -> rows * (h + GAP) - GAP, (c, y) ->
		{
			int left = (c.w - width) / 2;
			for (int i = 0; i < tiles.size(); i++)
			{
				Tile tile = tiles.get(i);
				Rectangle box = new Rectangle(left + i % cols * step, y + i / cols * (h + GAP), w, h);
				paint(c, box, tile, tile.opens != null && c.card.tiles.opens(c, box, tile.opens));
				if (tile.itemName != null)
				{
					// Green while held, red while faint, as the card's other items read in the band.
					c.hits.add(new TooltipItemHover.HitBox(1, -1, tile.itemName, box, !tile.faint));
				}
			}
		});
	}

	/**
	 * A small tile of any size around one icon, as a card's header carries one: the tile's fill, a shade lighter under
	 * the mouse, in the big tile's frame's border, its sides drawn out to fit.
	 */
	static void small(Graphics2D g, Rectangle box, Image icon, boolean hovered)
	{
		g.setColor(NativeTooltip.tileFill(hovered));
		g.fillRect(box.x, box.y, box.width, box.height);
		frame(g, box);
		g.drawImage(icon, box.x + (box.width - icon.getWidth(null)) / 2, box.y + (box.height - icon.getHeight(null)) / 2,
			null);
	}

	/** The big tile's frame around a box of another size: its corners whole, its sides drawn out between them. */
	private static void frame(Graphics2D g, Rectangle box)
	{
		int fw = FRAME.getWidth();
		int fh = FRAME.getHeight();
		int k = CORNER;
		int[][] cols = {{0, k, box.x, k}, {k, fw - k, box.x + k, box.width - 2 * k}, {fw - k, fw, box.x + box.width - k, k}};
		int[][] rows = {{0, k, box.y, k}, {k, fh - k, box.y + k, box.height - 2 * k}, {fh - k, fh, box.y + box.height - k, k}};
		for (int[] col : cols)
		{
			for (int[] row : rows)
			{
				g.drawImage(FRAME, col[2], row[2], col[2] + col[3], row[2] + row[3], col[0], row[0], col[1], row[1], null);
			}
		}
	}

	private static void paint(CardBody.Ctx c, Rectangle box, Tile tile, boolean hovered)
	{
		Graphics2D g = c.g;
		g.setColor(NativeTooltip.tileFill(hovered));
		g.fillRect(box.x, box.y, box.width, box.height);
		// A grid's tiles come in the three sizes baked.
		g.drawImage(box.height == PAGE_HEIGHT ? PAGE_FRAME : box.width == WIDTH ? FRAME : WIDE_FRAME, box.x, box.y, null);
		boolean known = tile.obtained >= 0;
		// Nothing to hold is nothing done: a boss with no tasks reads plain and draws no bar, as the game's list.
		boolean complete = known && tile.total > 0 && tile.obtained >= tile.total;
		Color color = known && tile.wear != null ? tile.wear : TitleTooltip.progressColor(tile.obtained, tile.total);
		int center = box.x + box.width / 2;
		boolean page = box.height == PAGE_HEIGHT;
		Font font = g.getFont();
		boolean scored = tile.countText != null || !known && tile.score > 0;
		String count = tile.countText != null ? tile.countText : scored ? TitleTooltip.grouped(tile.score)
			: tile.total <= 0 ? "" : TitleTooltip.progressCountText(tile.obtained, tile.total);
		boolean bare = count.isEmpty() && !known;

		// The name, as the overview's, in the regular font. A page's, with no sprite under it, breaks at a space onto two
		// lines where it must; a sprite's tile keeps its short name on one line.
		g.setFont(FONT);
		FontMetrics nfm = g.getFontMetrics();
		boolean named = tile.wraps && !bare;
		String[] lines = named ? nameLines(tile.name, nfm, box.width - 2 * NAME_PAD)
			: !page || nfm.stringWidth(tile.name) <= box.width - 2 * NAME_PAD ? new String[]{tile.name}
			: split(tile.name, nfm);
		g.setColor(complete || known && tile.wear != null ? color : NativeTooltip.labelColor);
		int nameY = box.y + (named ? (COUNT_TOP - lines.length * NAME_LINE) / 2
			: bare ? BARE_NAME_TOP : page ? PAGE_NAME_TOP : NAME_TOP) + nfm.getAscent()
			+ (page && lines.length == 1 ? NAME_LINE / 2 : 0);
		for (String line : lines)
		{
			g.drawString(line, centered(box, nfm, line), nameY);
			nameY += NAME_LINE;
		}
		if (tile.sprite != null)
		{
			Composite solid = g.getComposite();
			g.setComposite(tile.faint ? KillClogColors.DIM : solid);
			// A small icon (a boss's) sits in the middle of the item sprites' slot, a bare tile's sprite at its middle.
			int height = tile.sprite.getHeight(null);
			g.drawImage(tile.sprite, center - tile.sprite.getWidth(null) / 2,
				box.y + tile.lower + (bare ? BARE_MIDDLE - height / 2 : SPRITE_TOP + Math.max(0, SPRITE_SLOT - height) / 2),
				null);
			g.setComposite(solid);
		}
		g.setColor(scored ? TitleTooltip.ink(count) : color);
		int countTop = box.y + (page ? PAGE_COUNT_TOP : COUNT_TOP);
		g.drawString(count, centered(box, nfm, count), countTop + nfm.getAscent());
		g.setFont(font);

		// No bar while the log is unknown: an empty one would read as nothing held.
		if (!known || tile.total <= 0)
		{
			return;
		}
		int x = box.x + BAR_PAD;
		int barY = countTop + BAR_UNDER_COUNT;
		int width = box.width - 2 * BAR_PAD;
		// As the overview lights it: one more than its share of the bar less a pixel, each part's border taking one.
		int lit = tile.total > 0 ? 1 + (width - 1) * Math.min(tile.obtained, tile.total) / tile.total : 0;
		for (int part = 0; part < BAR_PARTS; part++)
		{
			int from = x + width * part / BAR_PARTS;
			int to = x + width * (part + 1) / BAR_PARTS;
			g.setColor(Color.BLACK);
			g.drawRect(from, barY, to - from, BAR_HEIGHT - 1);
			g.setColor(NativeTooltip.railTrack(BAR_TRACK));
			g.fillRect(from + 1, barY + 1, to - from - 1, BAR_HEIGHT - 2);
			int filled = Math.min(x + lit, to) - from - 1;
			if (filled > 0)
			{
				g.setColor(color);
				g.fillRect(from + 1, barY + 1, filled, BAR_HEIGHT - 2);
			}
		}
	}

	/** Where text starts to sit centred in a tile, as the game centres it: the odd pixel to its right. */
	private static int centered(Rectangle box, FontMetrics fm, String text)
	{
		return box.x + (box.width - fm.stringWidth(text)) / 2;
	}

	/**
	 * A tile's name as {@link #wrap} breaks it; one with more lines than fit over the count shortens its mode after the
	 * colon to its initials, as the raid tile's "CM" (Chambers of Xeric: Challenge Mode reads Chambers of Xeric: CM).
	 */
	static String[] nameLines(String name, FontMetrics fm, int width)
	{
		String[] lines = wrap(name, fm, width);
		int colon = name.indexOf(": ");
		if (lines.length * NAME_LINE <= COUNT_TOP || colon < 0)
		{
			return lines;
		}
		StringBuilder mode = new StringBuilder(name.substring(0, colon + 2));
		for (String word : name.substring(colon + 2).split(" "))
		{
			mode.append(word.isEmpty() ? "" : word.substring(0, 1));
		}
		return wrap(mode.toString(), fm, width);
	}

	/**
	 * Text broken at its spaces into as few lines as fit the width, its ends trimmed (the game starts a task's
	 * description with a tab now and then). A word too long for it keeps what comes before its first hyphen
	 * (TzHaar-Ket-Rak's Challenges reads TzHaar Challenges), else is cut short with "...".
	 */
	static String[] wrap(String name, FontMetrics fm, int width)
	{
		List<String> lines = new java.util.ArrayList<>();
		String line = "";
		for (String whole : name.trim().split(" "))
		{
			String kept = fm.stringWidth(whole) > width && whole.indexOf('-') > 0
				? whole.substring(0, whole.indexOf('-')) : whole;
			String word = kept;
			for (int end = kept.length() - 1; fm.stringWidth(word) > width && end > 0; end--)
			{
				word = kept.substring(0, end) + "...";
			}
			String next = line.isEmpty() ? word : line + " " + word;
			if (!line.isEmpty() && fm.stringWidth(next) > width)
			{
				lines.add(line);
				next = word;
			}
			line = next;
		}
		lines.add(line);
		return lines.toArray(new String[0]);
	}

	/** A name broken at the space that leaves its longer half shortest. */
	private static String[] split(String name, FontMetrics fm)
	{
		String[] best = {name};
		int widest = Integer.MAX_VALUE;
		for (int at = name.indexOf(' '); at > 0; at = name.indexOf(' ', at + 1))
		{
			String[] halves = {name.substring(0, at), name.substring(at + 1)};
			int width = Math.max(fm.stringWidth(halves[0]), fm.stringWidth(halves[1]));
			if (width < widest)
			{
				widest = width;
				best = halves;
			}
		}
		return best;
	}
}
