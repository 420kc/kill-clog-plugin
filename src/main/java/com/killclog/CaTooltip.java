package com.killclog;

import java.awt.Color;
import java.awt.FontMetrics;
import java.awt.event.MouseEvent;
import java.util.*;
import java.util.function.BiConsumer;
import javax.annotation.Nullable;

/**
 * Combat Achievements, opened from the Combat Profile's tile where it was: every boss in the game's own Bosses order,
 * then every other monster with tasks, as the game's tiles two across, each its tasks done and bar; a boss opens its
 * tasks. A task reads as the game's list reads it: its name, green once done and red until then, its tier at the right,
 * and what it asks under it.
 */
class CaTooltip extends TitleTooltip
{
	private static final Color DESCRIPTION = KillClogColors.TEXT_DIM;
	private static final int TASK_GAP = 4;

	private List<CaTasks.Monster> monsters = Collections.emptyList();
	@Nullable
	private int[] varps;
	// The one monster this card lists the tasks of; null, the card of every monster.
	@Nullable
	private CaTasks.Monster monster;
	@Nullable
	private BiConsumer<MouseEvent, Integer> onOpenMonster;

	CaTooltip()
	{
		super(CardBody.WINDOW, GameTile.PAGE_HEIGHT + GameTile.GAP);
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
				tiles.add(new GameTile.Tile(m.name, null, varps != null ? done(m) : -1, m.tasks.size())
					.opens(onOpenMonster, i));
			}
			return new CardBody().add(CardBody.scroll(scroll, GameTile.pages(tiles)));
		}
		CardBody tasks = new CardBody().add(CardBody.minWidth(c -> GameTile.ROW));
		for (CaTasks.Task task : monster.tasks)
		{
			boolean done = CaTasks.done(varps, task.index);
			tasks.add(taskLine(task.name, task.tier.name().charAt(0) + task.tier.name().substring(1).toLowerCase(), varps == null ? MUTED_GRAY : done ? CLOG_GREEN : CLOG_RED))
				.add(wrapped(task.description + (task.type.isEmpty() ? "" : " (" + task.type + ")")))
				.add(CardBody.gap(TASK_GAP));
		}
		return new CardBody().add(CardBody.scroll(scroll, tasks.asPart()));
	}

	/** A task's name at the left in its color, its tier at the right. */
	private static CardBody.Part taskLine(String name, String tier, Color color)
	{
		return CardBody.row(LINE_HEIGHT, c -> c.fm.stringWidth(name + "  " + tier), (c, y) ->
		{
			c.g.setColor(color);
			c.g.drawString(name, c.inset(), y + c.fm.getAscent());
			c.g.setColor(MUTED_GRAY);
			c.g.drawString(tier, c.w - c.inset() - c.fm.stringWidth(tier), y + c.fm.getAscent());
		});
	}

	/** Text wrapped to the card's width, dim. */
	private static CardBody.Part wrapped(String text)
	{
		// Wrapped to the tiles' row, the width the card keeps, as its height is asked before its width is known.
		return CardBody.part(c -> 0, c -> lines(c.fm, text, GameTile.ROW).size() * LINE_HEIGHT, (c, y) ->
		{
			c.g.setColor(DESCRIPTION);
			int row = y;
			for (String line : lines(c.fm, text, GameTile.ROW))
			{
				c.g.drawString(line, c.inset(), row + c.fm.getAscent());
				row += LINE_HEIGHT;
			}
		});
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
