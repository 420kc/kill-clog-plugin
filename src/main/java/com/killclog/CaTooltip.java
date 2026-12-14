package com.killclog;

import java.awt.AlphaComposite;
import java.awt.Composite;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.function.*;
import javax.annotation.Nullable;

/**
 * Combat Achievements, opened from the Combat Profile's tile where it was: every boss in the game's own Bosses order,
 * as the game's tiles three across, each its tasks done and bar, and every task counted; a boss opens its tasks, as rows
 * of the game's own task list.
 */
class CaTooltip extends TitleTooltip
{
	// A task row: its padding above and below, the + and the sword's widths, and where its text starts.
	private static final int ROW_PAD = 3;
	private static final int PLUS = 8;
	private static final int SWORD_LEFT = 15;
	private static final int SWORD = 23;
	private static final int TEXT_LEFT = SWORD_LEFT + SWORD + 4;
	// How strongly a task the player's group is spared still shows.
	private static final float SPARED_ALPHA = 0.45f;

	private List<CaTasks.Monster> monsters = Collections.emptyList();
	// Whose tasks: which are done, and which their group is spared; null, none known.
	@Nullable
	private CombatAchievementResult player;
	// The one monster this card lists the tasks of; null, the card of every monster.
	@Nullable
	private CaTasks.Monster monster;
	@Nullable
	private BiConsumer<MouseEvent, Integer> onOpenMonster;
	// The tasks whose descriptions show, by index.
	private final BitSet opened = new BitSet();
	@Nullable
	private Consumer<MouseEvent> onResize;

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
		return new CardBody().add(CardBody.scroll(scroll, rows.asPart()));
	}

	/** Called with the press that opened or closed a task, once the card has grown or shrunk to show it. */
	void setOnResize(@Nullable Consumer<MouseEvent> onResize)
	{
		this.onResize = onResize;
	}

	/**
	 * A task as a row of the game's list: its tier's sword, its name, green once done and grey until then, and its
	 * points and type under it in the label's orange, "(+3) Mechanical", on a shade that alternates with the next
	 * row's. A press opens its description under them in white, the row's one value, as the game's + does, and closes
	 * it again. The game writes "Type:", "points" and "Description:" on every row; Kill Clog leaves the repeats out.
	 * A task the player's Group Ironman group is spared and hasn't done is greyed out, its type line saying so: the
	 * game leaves it off the list.
	 */
	private CardBody.Part taskRow(CaTasks.Task task, boolean lighter)
	{
		boolean spared = player != null && player.spared(task) && !player.done(task);
		String kind = "(+" + (task.tier.ordinal() + 1) + ") "
			+ (spared ? "Not needed in a group of " + player.getGroupSize() : task.type);
		String description = task.description;
		boolean open = opened.get(task.index);
		BufferedImage sword = CardSprites.caSwords[task.tier.ordinal()];
		ToIntFunction<CardBody.Ctx> height = c -> ROW_PAD * 2 + LINE_HEIGHT * (2
			+ (open ? GameTile.wrap(description, c.fm, textWidth()).length : 0));
		return CardBody.part(c -> GameTile.ROW, height, (c, y) ->
		{
			Graphics2D g = c.g;
			Rectangle box = new Rectangle(c.inset(), y, c.w - 2 * c.inset(), height.applyAsInt(c));
			boolean lit = c.card.tiles.opens(c, box, press -> toggle(press, task.index));
			g.setColor(NativeTooltip.tileFill(lighter));
			g.fillRect(box.x, box.y, box.width, box.height);
			Composite before = g.getComposite();
			if (spared)
			{
				g.setComposite(AlphaComposite.SrcOver.derive(SPARED_ALPHA));
			}
			// The + the game draws to open a task, a - while open; lit under the mouse.
			int middle = y + ROW_PAD + LINE_HEIGHT;
			g.setColor(lit ? NativeTooltip.valueColor : NativeTooltip.labelColor);
			g.fillRect(box.x + 3, middle - 1, PLUS, 2);
			if (!open)
			{
				g.fillRect(box.x + 3 + PLUS / 2 - 1, middle - PLUS / 2, 2, PLUS);
			}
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
			if (open)
			{
				g.setColor(NativeTooltip.valueColor);
				for (String text : GameTile.wrap(description, c.fm, textWidth()))
				{
					line += LINE_HEIGHT;
					g.drawString(text, x, line);
				}
			}
			g.setComposite(before);
		});
	}

	private static int textWidth()
	{
		return GameTile.ROW - TEXT_LEFT - ROW_PAD;
	}

	private void toggle(MouseEvent press, int index)
	{
		opened.flip(index);
		if (onResize != null)
		{
			onResize.accept(press);
		}
		repaint();
	}
}
