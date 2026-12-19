package com.killclog;

import java.util.*;
import javax.annotation.Nullable;
import javax.inject.Singleton;
import lombok.AllArgsConstructor;
import net.runelite.api.*;
import net.runelite.api.gameval.*;

/**
 * Every Combat Achievement task as the running game lists it, read once from its own enums on the client thread: each
 * tier's list, Easy to Grandmaster, holds a struct per task, with its index (which bit of the completion varps it is),
 * name, description, type and monster. The tasks come grouped by monster, the bosses in the game's own Bosses order
 * and every other monster after them, so a new task, tier or boss shows the day the game adds it. Which are done is
 * the game's own answer too ({@link #read}), so a task past the varps RuneLite names reads right the same day.
 */
@Singleton
final class CaTasks
{
	// The varps the game keeps tasks done in, a bit each (task i is bit i % 32 of the (i / 32)th), as RuneLite names
	// them: a change to one asks for a read. The read itself asks the game's script, which knows every varp.
	static final int[] DONE_VARPS = {VarPlayerID.CA_TASK_COMPLETED_0, VarPlayerID.CA_TASK_COMPLETED_1,
		VarPlayerID.CA_TASK_COMPLETED_2, VarPlayerID.CA_TASK_COMPLETED_3, VarPlayerID.CA_TASK_COMPLETED_4,
		VarPlayerID.CA_TASK_COMPLETED_5, VarPlayerID.CA_TASK_COMPLETED_6, VarPlayerID.CA_TASK_COMPLETED_7,
		VarPlayerID.CA_TASK_COMPLETED_8, VarPlayerID.CA_TASK_COMPLETED_9, VarPlayerID.CA_TASK_COMPLETED_10,
		VarPlayerID.CA_TASK_COMPLETED_11, VarPlayerID.CA_TASK_COMPLETED_12, VarPlayerID.CA_TASK_COMPLETED_13,
		VarPlayerID.CA_TASK_COMPLETED_14, VarPlayerID.CA_TASK_COMPLETED_15, VarPlayerID.CA_TASK_COMPLETED_16,
		VarPlayerID.CA_TASK_COMPLETED_17, VarPlayerID.CA_TASK_COMPLETED_18, VarPlayerID.CA_TASK_COMPLETED_19,
		VarPlayerID.CA_TASK_COMPLETED_20};
	// Each tier's tasks, Easy first; the Bosses list in the game's order; every monster's name.
	private static final int[] TIER_ENUMS = {3981, 3982, 3983, 3984, 3985, 3986};
	private static final int ENUM_BOSSES = 3987;
	private static final int ENUM_MONSTER_NAMES = 3971;
	private static final int PARAM_INDEX = 1306;
	private static final int PARAM_NAME = 1308;
	private static final int PARAM_DESCRIPTION = 1309;
	private static final int PARAM_TYPE = 1311;
	private static final int PARAM_MONSTER = 1312;
	private static final int PARAM_BOSS_NAME = 1313;
	// The largest Group Ironman group a task is spared for.
	private static final int PARAM_GROUP_EXEMPT = 1425;
	// Whether a task is done, by its index: the game's own, which its Combat Achievements lists ask, and which reads
	// each completion varp the game has, a new one the day the game adds it.
	private static final int SCRIPT_TASK_DONE = 4834;
	// Past the 64 varps' worth (a task is a bit, 32 to a varp) the server keeps: a task beyond it is never read.
	static final int INDEX_LIMIT = 64 * 32;
	// The type a task's struct names, by its number.
	private static final String[] TYPES = {"", "Stamina", "Perfection", "Kill Count", "Mechanical", "Restriction",
		"Speed"};

	@AllArgsConstructor
	static final class Task
	{
		final int index;
		final CombatAchievementTier tier;
		final String type;
		final String name;
		final String description;
		final int exemptUpTo;
	}

	@AllArgsConstructor
	static final class Monster
	{
		final String name;
		final boolean boss;
		final List<Task> tasks;
	}

	@Nullable
	private volatile List<Monster> monsters;

	/** Reads the tasks once; false when the game wouldn't give them, tried again at the next read or login. */
	boolean ensureParsed(Client client)
	{
		if (monsters != null)
		{
			return true;
		}
		try
		{
			Map<Integer, List<Task>> byMonster = new HashMap<>();
			CombatAchievementTier[] tiers = CombatAchievementTier.values();
			for (int t = 0; t < TIER_ENUMS.length; t++)
			{
				EnumComposition tier = client.getEnum(TIER_ENUMS[t]);
				for (int key : tier.getKeys())
				{
					StructComposition s = client.getStructComposition(tier.getIntValue(key));
					int type = s.getIntValue(PARAM_TYPE);
					byMonster.computeIfAbsent(s.getIntValue(PARAM_MONSTER), k -> new ArrayList<>()).add(new Task(
						s.getIntValue(PARAM_INDEX), tiers[t], type > 0 && type < TYPES.length ? TYPES[type] : "",
						s.getStringValue(PARAM_NAME), s.getStringValue(PARAM_DESCRIPTION), s.getIntValue(PARAM_GROUP_EXEMPT)));
				}
			}
			List<Monster> next = new ArrayList<>();
			EnumComposition bosses = client.getEnum(ENUM_BOSSES);
			// In the order the game's Bosses list shows them, its bosses' own: near enough alphabetical, by when each
			// came, where the enum keeps its raids first.
			int[] keys = bosses.getKeys().clone();
			Arrays.sort(keys);
			for (int key : keys)
			{
				// A boss with no tasks yet (a new raid's, until the game adds them) keeps its place, as the game's does.
				List<Task> tasks = byMonster.remove(key);
				next.add(new Monster(client.getStructComposition(bosses.getIntValue(key)).getStringValue(PARAM_BOSS_NAME),
					true, tasks != null ? tasks : Collections.emptyList()));
			}
			EnumComposition names = client.getEnum(ENUM_MONSTER_NAMES);
			// Each under the game's name for it: one the names enum lacks reads as its default, None, as the game's own
			// Monster line does (the Giant Cave's three giants), their tasks together.
			Map<String, List<Task>> others = new LinkedHashMap<>();
			new TreeMap<>(byMonster).forEach((key, tasks) -> others.computeIfAbsent(names.getStringValue(key),
				k -> new ArrayList<>()).addAll(tasks));
			others.forEach((name, tasks) -> next.add(new Monster(name, false, tasks)));
			monsters = Collections.unmodifiableList(next);
			return true;
		}
		catch (RuntimeException e)
		{
			return false;
		}
	}

	/** The tasks by monster, the bosses first in the game's order; empty until read. */
	List<Monster> monsters()
	{
		List<Monster> read = monsters;
		return read != null ? read : Collections.emptyList();
	}

	/**
	 * Whether a Group Ironman group this size is spared the task, as the game decides (its script 5243): a group of two
	 * to five no larger than the task's own limit, such as a 5-scale Nightmare for a group of four. The game neither
	 * lists nor counts such a task. Anyone not in a group, size 0 or 1, is spared none.
	 */
	static boolean exempt(Task task, int groupSize)
	{
		return groupSize >= 2 && groupSize <= 5 && groupSize <= task.exemptUpTo;
	}

	/**
	 * The logged-in player's Group Ironman group size, or 0 outside one: the game lowers its tier counts only for a
	 * Group Ironman of any kind (its script 5242, by way of 5262), so a size left over from an old group counts for
	 * nothing here, though its lists (5243) read the size alone.
	 */
	static int groupSize(Client client)
	{
		int type = client.getVarbitValue(VarbitID.IRONMAN);
		return type >= 4 && type <= 6 ? client.getVarbitValue(VarbitID.GIM_GROUPSIZE) : 0;
	}

	/** Each tier's tasks, every one (size 0) or those a group this size is spared; empty until the tasks are read. */
	Map<CombatAchievementTier, Integer> counts(int groupSize)
	{
		Map<CombatAchievementTier, Integer> counts = new EnumMap<>(CombatAchievementTier.class);
		for (Monster monster : monsters())
		{
			for (Task task : monster.tasks)
			{
				if (groupSize == 0 || exempt(task, groupSize))
				{
					counts.merge(task.tier, 1, Integer::sum);
				}
			}
		}
		return counts;
	}

	/** Whether a task's bit is set in the completion varps; false where the varps don't reach it. */
	static boolean done(@Nullable int[] varps, int index)
	{
		return varps != null && index >= 0 && index / 32 < varps.length && (varps[index / 32] & (1 << (index % 32))) != 0;
	}

	/** Whether this varp holds tasks done: a change to it is a task done, to read again. */
	static boolean isDoneVarp(int varpId)
	{
		for (int varp : DONE_VARPS)
		{
			if (varp == varpId)
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Each task done as the game says now, a bit each as its varps hold them (client thread, outside a script): asked
	 * of the game's own script, task by task, so a varp the game adds is read the day it comes. The script is trusted
	 * only while it agrees with every varp RuneLite names; until then, or before the game lists its tasks, those varps
	 * are read as they hold them.
	 */
	int[] read(Client client)
	{
		int[] varps = Arrays.stream(DONE_VARPS).map(client::getVarpValue).toArray();
		if (!ensureParsed(client))
		{
			return varps;
		}
		int[] done = new int[DONE_VARPS.length];
		for (Monster m : monsters())
		{
			for (Task task : m.tasks)
			{
				if (task.index < 0 || task.index >= INDEX_LIMIT)
				{
					continue;
				}
				client.runScript(SCRIPT_TASK_DONE, task.index);
				boolean answer = client.getIntStackSize() > 0 && client.getIntStack()[client.getIntStackSize() - 1] != 0;
				if (task.index / 32 < varps.length && answer != done(varps, task.index))
				{
					return varps;
				}
				if (answer)
				{
					done = task.index / 32 < done.length ? done : Arrays.copyOf(done, task.index / 32 + 1);
					done[task.index / 32] |= 1 << (task.index % 32);
				}
			}
		}
		return done;
	}
}
