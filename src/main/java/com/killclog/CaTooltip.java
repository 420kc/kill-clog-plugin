package com.killclog;

import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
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
	private static final String DESCRIPTION = "Description: ";
	private static final int PLUS = 8;
	private static final int SWORD_LEFT = 15;
	private static final int SWORD = 23;
	private static final int TEXT_LEFT = SWORD_LEFT + SWORD + 4;

	private List<CaTasks.Monster> monsters = Collections.emptyList();
	@Nullable
	private int[] varps;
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

	/** Every monster's tasks, and which are done (the game's completion varps; null, none known). */
	void setTasks(List<CaTasks.Monster> monsters, @Nullable int[] varps)
	{
		this.monsters = monsters;
		this.varps = varps;
		int done = 0;
		int total = 0;
		for (CaTasks.Monster m : monsters)
		{
			total += m.tasks.size();
			done += done(m);
		}
		setTitle("Combat Achievements");
		completed(varps != null ? done : -1, total);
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
		setSubtitle("Completed: ", progressCountText(done, total), progressColor(done, total));
	}

	/** This card lists one monster's tasks instead. */
	void showMonster(CaTasks.Monster monster)
	{
		this.monster = monster;
		setTitle(monster.name);
		completed(varps != null ? done(monster) : -1, monster.tasks.size());
	}

	/** Called with the monster's place in the list when the player presses its tile. */
	void setOnOpenMonster(@Nullable BiConsumer<MouseEvent, Integer> onOpenMonster)
	{
		this.onOpenMonster = onOpenMonster;
	}

	private int done(CaTasks.Monster m)
	{
		int done = 0;
		for (CaTasks.Task task : m.tasks)
		{
			done += CaTasks.done(varps, task.index) ? 1 : 0;
		}
		return done;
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
				tiles.add(new GameTile.Tile(m.name, null, varps != null ? done(m) : -1, m.tasks.size())
					.opens(onOpenMonster, i));
			}
			return new CardBody().add(CardBody.scroll(scroll, GameTile.named(tiles)));
		}
		CardBody tasks = new CardBody();
		for (int i = 0; i < monster.tasks.size(); i++)
		{
			tasks.add(taskRow(monster.tasks.get(i), i % 2 == 1));
		}
		return new CardBody().add(CardBody.scroll(scroll, tasks.asPart()));
	}

	/** Called with the press that opened or closed a task, once the card has grown or shrunk to show it. */
	void setOnResize(@Nullable Consumer<MouseEvent> onResize)
	{
		this.onResize = onResize;
	}

	/**
	 * A task as a row of the game's list: its tier's sword, its name, green once done and grey until then, and its
	 * type and points under it, on a shade that alternates with the next row's. A press opens its description under
	 * them, as the game's + does, and closes it again.
	 */
	private CardBody.Part taskRow(CaTasks.Task task, boolean lighter)
	{
		String type = "Type: ";
		int points = task.tier.ordinal() + 1;
		String value = (task.type.isEmpty() ? "" : task.type + " ") + "(+" + points + (points == 1 ? " point)" : " points)");
		String description = DESCRIPTION + task.description;
		boolean open = opened.get(task.index);
		BufferedImage sword = CardSprites.caSwords[task.tier.ordinal()];
		return CardBody.part(c -> GameTile.ROW, c -> ROW_PAD * 2 + LINE_HEIGHT * (2
			+ (open ? lines(c.fm, description, textWidth()).size() : 0)), (c, y) ->
		{
			Graphics2D g = c.g;
			int height = ROW_PAD * 2 + LINE_HEIGHT * (2 + (open ? lines(c.fm, description, textWidth()).size() : 0));
			Rectangle box = new Rectangle(c.inset(), y, c.w - 2 * c.inset(), height);
			boolean lit = c.card.tiles.opens(c, box, press -> toggle(press, task.index));
			g.setColor(NativeTooltip.tileFill(lighter));
			g.fillRect(box.x, box.y, box.width, box.height);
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
			g.setColor(varps == null ? MUTED_GRAY : CaTasks.done(varps, task.index) ? CLOG_GREEN : MUTED_GRAY);
			g.drawString(task.name, x, line);
			line += LINE_HEIGHT;
			labelled(c, type, value, x, line);
			if (open)
			{
				for (String text : lines(c.fm, description, textWidth()))
				{
					line += LINE_HEIGHT;
					// The first line starts with its label, which takes the label's color.
					if (text.startsWith(DESCRIPTION))
					{
						labelled(c, DESCRIPTION, text.substring(DESCRIPTION.length()), x, line);
					}
					else
					{
						g.setColor(NativeTooltip.valueColor);
						g.drawString(text, x, line);
					}
				}
			}
		});
	}

	private static void labelled(CardBody.Ctx c, String label, String value, int x, int baseline)
	{
		c.g.setColor(NativeTooltip.labelColor);
		c.g.drawString(label, x, baseline);
		c.g.setColor(NativeTooltip.valueColor);
		c.g.drawString(value, x + c.fm.stringWidth(label), baseline);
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

	private static List<String> lines(FontMetrics fm, String text, int width)
	{
		List<String> lines = new ArrayList<>();
		StringBuilder line = new StringBuilder();
		for (String word : text.split(" "))
		{
			String next = line.length() == 0 ? word : line + " " + word;
			if (line.length() > 0 && fm.stringWidth(next) > width)
			{
				lines.add(line.toString());
				line = new StringBuilder(word);
			}
			else
			{
				line = new StringBuilder(next);
			}
		}
		if (line.length() > 0)
		{
			lines.add(line.toString());
		}
		return lines;
	}
}
