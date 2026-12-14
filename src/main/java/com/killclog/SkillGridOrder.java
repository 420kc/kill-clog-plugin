package com.killclog;

import java.util.*;
import net.runelite.api.Skill;

/** The skills in the game's own skill-tab order, three across and eight down, for every skill grid. */
final class SkillGridOrder
{
	static final int ROWS = 8;
	static final int COLUMNS = 3;

	private static final List<Skill> SKILLS = List.of(
		Skill.ATTACK, Skill.HITPOINTS, Skill.MINING,
		Skill.STRENGTH, Skill.AGILITY, Skill.SMITHING,
		Skill.DEFENCE, Skill.HERBLORE, Skill.FISHING,
		Skill.RANGED, Skill.THIEVING, Skill.COOKING,
		Skill.PRAYER, Skill.CRAFTING, Skill.FIREMAKING,
		Skill.MAGIC, Skill.FLETCHING, Skill.WOODCUTTING,
		Skill.RUNECRAFT, Skill.SLAYER, Skill.FARMING,
		Skill.CONSTRUCTION, Skill.HUNTER, Skill.SAILING);

	private SkillGridOrder()
	{
	}

	static List<Skill> skills()
	{
		return SKILLS;
	}
}
