package com.killclog;

import java.util.*;
import javax.annotation.Nullable;
import lombok.AllArgsConstructor;
import net.runelite.api.Client;
import net.runelite.api.EnumComposition;
import net.runelite.api.StructComposition;
import net.runelite.api.gameval.VarPlayerID;

/**
 * Every Combat Achievement task as the running game lists it, read once from its own enums on the client thread: each
 * tier's list, Easy to Grandmaster, holds a struct per task, with its index (which bit of the completion varps it is),
 * name, description, type and monster. The tasks come grouped by monster, the bosses in the game's own Bosses order
 * and every other monster after them, so a new task, tier or boss shows the day the game adds it.
 */
final class CaTasks
{
	// The tasks done, a bit each: task i is bit i % 32 of the (i / 32)th varp.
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

	/** Reads the tasks once; false when the game wouldn't give them, tried again at the next login. */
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
						s.getStringValue(PARAM_NAME), s.getStringValue(PARAM_DESCRIPTION)));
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
			// A monster the game gives no name (the Giant Cave's three giants) reads as Other, its tasks together.
			Map<String, List<Task>> others = new LinkedHashMap<>();
			new TreeMap<>(byMonster).forEach((key, tasks) -> others.computeIfAbsent(
				Optional.ofNullable(names.getStringValue(key)).filter(n -> !n.isEmpty()).orElse("Other"),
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

	/** The completion varps as the game holds them now (client thread). */
	static int[] read(Client client)
	{
		int[] varps = new int[DONE_VARPS.length];
		for (int i = 0; i < varps.length; i++)
		{
			varps[i] = client.getVarpValue(DONE_VARPS[i]);
		}
		return varps;
	}
}
