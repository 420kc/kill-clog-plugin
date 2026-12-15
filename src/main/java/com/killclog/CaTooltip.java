package com.killclog;

import java.awt.AlphaComposite;
import java.awt.Composite;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.function.*;
import javax.annotation.Nullable;
import net.runelite.client.util.ColorUtil;

/**
 * Combat Achievements, opened from the Combat Profile's tile where it was: every boss in the game's own Bosses order,
 * as the game's tiles three across, each its tasks done and bar, and every task counted; a boss opens its tasks, as rows
 * of the game's own task list, and the task under the mouse its description, in a box over them.
 */
class CaTooltip extends TitleTooltip
{
	// A task row: its padding above and below, the sword's place and width, and where its text starts.
	private static final int ROW_PAD = 3;
	private static final int SWORD_LEFT = 3;
	private static final int SWORD = 23;
	private static final int TEXT_LEFT = SWORD_LEFT + SWORD + 4;
	// The description box's text: a row's width, the box as wide as the rows.
	private static final int TEXT_WIDTH = GameTile.ROW - 2 * ROW_PAD;
	// How strongly a task the player's group is spared still shows.
	private static final float SPARED_ALPHA = 0.45f;
	// The row whose description the box shows: its shade this far toward white, on any theme.
	private static final double READING = 0.15;

	private List<CaTasks.Monster> monsters = Collections.emptyList();
	// Whose tasks: which are done, and which their group is spared; null, none known.
	@Nullable
	private CombatAchievementResult player;
	// The one monster this card lists the tasks of; null, the card of every monster.
	@Nullable
	private CaTasks.Monster monster;
	@Nullable
	private BiConsumer<MouseEvent, Integer> onOpenMonster;
	// The task under the mouse, whose description shows; and the one this paint found there.
	@Nullable
	private CaTasks.Task hovered;
	@Nullable
	private CaTasks.Task seen;

	CaTooltip()
	{
		super(CardBody.WINDOW, GameTile.HEIGHT + GameTile.GAP);
	}

	/** Every monster's tasks, and which are done and which the player's group is spared (null, none known). */
	void setTasks(List<CaTasks.Monster> monsters, @Nullable CombatAchievementResult player)
	{
		this.monsters = monsters;
		this.player = player;
		int done = 0;
		int total = 0;
		for (CaTasks.Monster m : monsters)
		{
			total += tasks(m).size();
			done += player != null ? done(m) : 0;
		}
		setTitle("Combat Achievements");
		completed(player != null ? done : -1, total);
	}

	/** Tasks done and every task this card counts: {done, total}, done -1 while unknown. */
	int[] counts()
	{
		return counts.clone();
	}

	private int[] counts = {-1, 0};

	// The game's own word for a task done, where a log's card says Obtained.
	private void completed(int done, int total)
	{
		counts = new int[]{done, total};
		// A boss with no tasks has nothing to be done: its 0/0 in the plain value white, never as some done.
		setSubtitle("Completed: ", progressCountText(done, total),
			total > 0 || done < 0 ? progressColor(done, total) : NativeTooltip.valueColor);
	}

	/** This card lists one monster's tasks instead. */
	void showMonster(CaTasks.Monster monster)
	{
		this.monster = monster;
		setTitle(monster.name);
		completed(player != null ? done(monster) : -1, tasks(monster).size());
	}

	/** Called with the monster's place in the list when the player presses its tile. */
	void setOnOpenMonster(@Nullable BiConsumer<MouseEvent, Integer> onOpenMonster)
	{
		this.onOpenMonster = onOpenMonster;
	}

	private int done(CaTasks.Monster m)
	{
		int done = 0;
		for (CaTasks.Task task : tasks(m))
		{
			done += player.done(task) ? 1 : 0;
		}
		return done;
	}

	// A monster's tasks that count: every one while nobody's are known.
	private List<CaTasks.Task> tasks(CaTasks.Monster m)
	{
		return player != null ? player.counted(m) : m.tasks;
	}

	@Override
	protected CardBody body()
	{
		if (monster == null)
		{
			List<GameTile.Tile> tiles = new ArrayList<>();
			for (int i = 0; i < monsters.size(); i++)
			{
				CaTasks.Monster m = monsters.get(i);
				// The game's Bosses list, which ends at Zulrah: a monster that isn't a boss counts, but has no tile.
				if (!m.boss)
				{
					continue;
				}
				tiles.add(new GameTile.Tile(m.name, null, player != null ? done(m) : -1, tasks(m).size())
					.opens(onOpenMonster, i));
			}
			return new CardBody().add(CardBody.scroll(scroll, GameTile.named(tiles)));
		}
		CardBody rows = new CardBody();
		for (int i = 0; i < monster.tasks.size(); i++)
		{
			rows.add(taskRow(monster.tasks.get(i), i % 2 == 1));
		}
		return new CardBody().add(description()).add(CardBody.scroll(scroll, rows.asPart()));
	}

	/**
	 * The description of the task under the mouse in white, in a box as tall as the monster's longest so the card never
	 * moves, a tile's gap over the list so a scroll keeps it in view; until then, how to read one.
	 */
	private CardBody.Part description()
	{
		ToIntFunction<CardBody.Ctx> height = c ->
		{
			int lines = 1;
			for (CaTasks.Task task : monster.tasks)
			{
				lines = Math.max(lines, GameTile.wrap(task.description, c.fm, TEXT_WIDTH).length);
			}
			return ROW_PAD * 2 + LINE_HEIGHT * lines + GameTile.GAP;
		};
		return CardBody.part(c -> GameTile.ROW, height, (c, y) ->
		{
			Graphics2D g = c.g;
			g.setColor(NativeTooltip.tileFill(false));
			g.fillRect(c.inset(), y, GameTile.ROW, height.applyAsInt(c) - GameTile.GAP);
			g.setColor(hovered != null ? NativeTooltip.valueColor : NativeTooltip.labelColor);
			int line = y + ROW_PAD + c.fm.getAscent();
			for (String text : hovered != null ? GameTile.wrap(hovered.description, c.fm, TEXT_WIDTH)
				: new String[]{"Hover a task to read its description"})
			{
				g.drawString(text, c.inset() + ROW_PAD, line);
				line += LINE_HEIGHT;
			}
		});
	}

	/** Paints the card; once the mouse has moved to another task, or off them, again with its description. */
	@Override
	public void paint(Graphics g)
	{
		seen = null;
		super.paint(g);
		if (seen != hovered)
		{
			hovered = seen;
			repaint();
		}
	}

	/**
	 * A task as a row of the game's list: its tier's sword, its name, green once done and grey until then, and its
	 * points and type under it in the label's orange, "(+3) Mechanical", on a shade that alternates with the next
	 * row's; its description shows over the list while the mouse is on it. The game writes "Type:", "points" and
	 * "Description:" on every row; Kill Clog leaves the repeats out.
	 * A task the player's Group Ironman group is spared and hasn't done is greyed out, its type line saying so: the
	 * game leaves it off the list.
	 */
	private CardBody.Part taskRow(CaTasks.Task task, boolean lighter)
	{
		boolean spared = player != null && player.spared(task) && !player.done(task);
		String kind = "(+" + (task.tier.ordinal() + 1) + ") "
			+ (spared ? "Not needed in a group of " + player.getGroupSize() : task.type);
		BufferedImage sword = CardSprites.caSwords[task.tier.ordinal()];
		int height = ROW_PAD * 2 + LINE_HEIGHT * 2;
		return CardBody.part(c -> GameTile.ROW, c -> height, (c, y) ->
		{
			Graphics2D g = c.g;
			Rectangle box = new Rectangle(c.inset(), y, c.w - 2 * c.inset(), height);
			boolean reading = c.card.tiles.opens(c, box, MouseEvent::consume);
			if (reading)
			{
				seen = task;
			}
			g.setColor(reading ? ColorUtil.colorLerp(NativeTooltip.tileFill(lighter), java.awt.Color.WHITE, READING)
				: NativeTooltip.tileFill(lighter));
			g.fillRect(box.x, box.y, box.width, box.height);
			Composite before = g.getComposite();
			if (spared)
			{
				g.setComposite(AlphaComposite.SrcOver.derive(SPARED_ALPHA));
			}
			int middle = y + ROW_PAD + LINE_HEIGHT;
			if (sword != null)
			{
				g.drawImage(sword, box.x + SWORD_LEFT + (SWORD - sword.getWidth()) / 2, middle - sword.getHeight() / 2, null);
			}
			int x = box.x + TEXT_LEFT;
			int line = y + ROW_PAD + c.fm.getAscent();
			g.setColor(player != null && player.done(task) ? CLOG_GREEN : MUTED_GRAY);
			g.drawString(task.name, x, line);
			line += LINE_HEIGHT;
			g.setColor(NativeTooltip.labelColor);
			g.drawString(kind, x, line);
			g.setComposite(before);
		});
	}
}
