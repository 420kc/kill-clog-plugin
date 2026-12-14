package com.killclog;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.*;
import javax.annotation.Nullable;
import javax.swing.*;
import net.runelite.api.*;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.game.*;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.util.ImageUtil;

/**
 * The 3x8 grid of skill cells, which the setting moves between the main grid and the activity tray. A skill's card
 * shows its stats, then the Collection Log sections that belong to the skill, where it has any.
 */
final class SkillCellGrid
{
	static final int SKILL_ICON_SIZE = 22;
	private static final int SKILL_ICON_CANVAS_SIZE = 25;

	private final JPanel component = new JPanel();
	private final JPanel grid = new JPanel(
		new GridLayout(SkillGridOrder.ROWS, SkillGridOrder.COLUMNS));
	private final Map<Skill, JLabel> labels = new LinkedHashMap<>();
	private final ComparisonController comparison;
	private final TooltipController tooltipController;
	private final KillClogConfig config;
	@Nullable
	private final ItemManager itemManager;
	@Nullable
	private HiscoreResult primary;
	@Nullable
	private HiscoreResult compared;
	@Nullable
	private ClogResult primaryClog;
	@Nullable
	private ClogResult comparedClog;
	@Nullable
	private ClogResult catalog;
	// The game's own Collection Log, the one the plugin reads; empty until the client has read it.
	private final ClogIndex clogIndex;
	private boolean virtualLevels;

	SkillCellGrid(SkillIconManager skillIconManager,
		TooltipController tooltipController, ComparisonController comparison,
		KillClogConfig config, @Nullable ItemManager itemManager, ClogIndex clogIndex)
	{
		this.clogIndex = clogIndex;
		this.comparison = comparison;
		this.tooltipController = tooltipController;
		this.config = config;
		this.itemManager = itemManager;

		component.setLayout(new BoxLayout(component, BoxLayout.Y_AXIS));
		component.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		component.setAlignmentX(0f);

		grid.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		grid.setAlignmentX(0f);
		for (Skill skill : SkillGridOrder.skills())
		{
			grid.add(buildCell(skill, skillIconManager));
		}
		component.add(grid);
		component.add(buildDivider());
	}

	private JPanel buildCell(Skill skill, SkillIconManager skillIconManager)
	{
		JLabel label = Cells.opening(owner -> buildTooltip(owner, skill));
		Cells.styleLabel(label, " ");
		try
		{
			BufferedImage image = skillIconManager.getSkillImage(skill, true);
			if (image != null)
			{
				label.setIcon(new ImageIcon(ImageUtil.resizeImage(
					ImageUtil.resizeCanvas(image, SKILL_ICON_CANVAS_SIZE,
						SKILL_ICON_CANVAS_SIZE), SKILL_ICON_SIZE, SKILL_ICON_SIZE)));
			}
		}
		catch (Exception ignored)
		{
			// A missing icon must not suppress the skill's level.
		}

		labels.put(skill, label);
		return Cells.cell(label, tooltipController, comparison);
	}

	private static JPanel buildDivider()
	{
		JPanel divider = new JPanel();
		divider.setBackground(ColorScheme.DARK_GRAY_COLOR);
		divider.setPreferredSize(new Dimension(0, 7));
		divider.setMaximumSize(new Dimension(Integer.MAX_VALUE, 7));
		divider.setAlignmentX(0f);
		return divider;
	}

	void render(HiscoreResult primary, @Nullable HiscoreResult compared,
		boolean virtualLevels)
	{
		render(primary, compared, virtualLevels, null, null, null);
	}

	void render(HiscoreResult primary, @Nullable HiscoreResult compared,
		boolean virtualLevels, @Nullable ClogResult primaryClog,
		@Nullable ClogResult comparedClog, @Nullable ClogResult catalog)
	{
		this.primary = primary;
		this.compared = compared;
		this.virtualLevels = virtualLevels;
		this.primaryClog = primaryClog;
		this.comparedClog = comparedClog;
		this.catalog = catalog;
		for (Map.Entry<Skill, JLabel> entry : labels.entrySet())
		{
			Skill skill = entry.getKey();
			JLabel label = entry.getValue();
			int primaryLevel = level(primary, skill, virtualLevels);
			if (compared != null)
			{
				int comparedLevel = level(compared, skill, virtualLevels);
				renderComparison(label, skill, primaryLevel, comparedLevel);
			}
			else
			{
				renderSolo(label, skill, primaryLevel);
			}
		}
	}

	void clear()
	{
		clear(null);
	}

	void clear(@Nullable ClogResult catalog)
	{
		primary = null;
		compared = null;
		primaryClog = null;
		comparedClog = null;
		this.catalog = catalog;
		for (JLabel label : labels.values())
		{
			comparison.clearCompareCell(label);
			label.setText(ClogHelper.pad("--"));
			label.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
			label.setHorizontalAlignment(JLabel.LEADING);
		}
	}

	private JToolTip buildTooltip(JLabel owner, Skill skill)
	{
		// In a comparison each side is the player's own card, with its sections laid out for both players' logs, so the
		// two cards list the same slots.
		JToolTip tooltip = compared != null
			? comparison.wrapSideBySide(owner,
				soloTooltip(skill, primary, primaryClog, comparedClog),
				soloTooltip(skill, compared, comparedClog, primaryClog))
			: soloTooltip(skill, primary, primaryClog, comparedClog);
		tooltip.setComponent(owner);
		tooltipController.keepTooltipOnHover(tooltip, (JPanel) owner.getParent());
		return tooltip;
	}

	private SkillTooltip soloTooltip(Skill skill, @Nullable HiscoreResult result,
		@Nullable ClogResult clog, @Nullable ClogResult otherClog)
	{
		SkillTooltip solo = new SkillTooltip();
		// With Skill Clogs off the modal is the stats rows alone; on, every skill card shows its log, dimmed under its
		// Obtained line where none is synced, as a boss card shows a stranger theirs.
		solo.setData(skill, result, virtualLevels, config.enableSkillClogs()
			? SkillClogSection.forSkill(skill, clog, otherClog, catalog, clogIndex)
			: Collections.emptyList(), itemManager);
		// The card's level beside the cell's own icon, in the color that player's cell wears.
		solo.setSkillIcon(Cells.icon(labels.get(skill)));
		solo.setShowBar(config.skillProgressBar());
		solo.setLevelColor(levelColor(skill, result != null ? level(result, skill, virtualLevels) : -1, clog));
		// A section's own count rides under its Obtained line, as the game's page for it shows.
		if (skill == Skill.RUNECRAFT)
		{
			solo.setSectionCount(PanelData.GOTR_CATEGORY, SkillTooltip.RIFTS_CLOSED_LABEL, riftsClosed(result));
		}
		// The Hunter Guild's rumours the same way, from the player's own sync (PageCounts).
		else if (skill == Skill.HUNTER)
		{
			PageCounts.Line rumours = PageCounts.ownLine(PageCounts.HUNTER_GUILD);
			Integer count = rumours != null && clog != null ? clog.getPageCounts().get(rumours.label) : null;
			if (count != null)
			{
				solo.setSectionCount(rumours.page, rumours.label + ": ", count);
			}
		}
		solo.setLinks(config.cardLinks());
		return solo;
	}

	private static int riftsClosed(@Nullable HiscoreResult result)
	{
		return result != null
			? result.getActivityScore(PanelData.RIFTS_CLOSED_ACTIVITY) : -1;
	}

	private void renderSolo(JLabel label, Skill skill, int level)
	{
		comparison.clearCompareCell(label);
		label.setText(ClogHelper.pad(levelText(level)));
		label.setForeground(levelColor(skill, level, primaryClog));
		label.setHorizontalAlignment(JLabel.LEADING);
	}

	private void renderComparison(JLabel label, Skill skill, int primaryLevel, int comparedLevel)
	{
		// Same machinery as the boss cells: shared blue-over-red state plus
		// hover swapping to each player's configured skill colors.
		comparison.setCompareCell(label, primaryLevel, comparedLevel,
			hoverColor(skill, primaryLevel, primaryClog),
			hoverColor(skill, comparedLevel, comparedClog));
	}

	/**
	 * The color one player's value takes while hovered, from the same skill color settings a single cell uses. Null (no
	 * change) when that player has no log, as boss cells change only for a player with one.
	 */
	@Nullable
	private Color hoverColor(Skill skill, int level, @Nullable ClogResult clog)
	{
		return level <= 0 || clog == null ? null : cellColor(skill, level, clog);
	}

	/** One player's cell color under the skill color configs; solo and hover share it. */
	private Color cellColor(Skill skill, int level, @Nullable ClogResult clog)
	{
		int obtained = -1;
		int total = -1;
		if (SkillLevelColor.usesClogProgress(config))
		{
			SkillClogSection.Progress progress = SkillClogSection.combinedProgress(
				SkillClogSection.forSkill(skill, clog, null, catalog, clogIndex));
			obtained = progress.obtained();
			total = progress.total();
		}
		return SkillLevelColor.forCell(level, virtualLevels, clog != null, obtained, total, config);
	}

	/** One player's level as their cell shows it alone, and their skill's card too: its color, or grey with none. */
	private Color levelColor(Skill skill, int level, @Nullable ClogResult clog)
	{
		return level > 0 ? cellColor(skill, level, clog) : ColorScheme.LIGHT_GRAY_COLOR;
	}

	private static int level(HiscoreResult result, Skill skill, boolean virtualLevels)
	{
		String key = skill.getName().toLowerCase(Locale.ROOT);
		return displayLevel(result.getSkillLevel(key),
			result.getSkillXp(key), virtualLevels);
	}

	private static String levelText(int level)
	{
		return level > 0 ? String.valueOf(level) : "--";
	}

	JPanel component()
	{
		return component;
	}

	JPanel grid()
	{
		return grid;
	}

	Map<Skill, JLabel> labels()
	{
		return Collections.unmodifiableMap(labels);
	}

	/** Whether RuneLite's own Virtual Levels plugin is on. */
	private static boolean virtualLevelsPluginEnabled(ConfigManager configManager)
	{
		return Boolean.parseBoolean(
			configManager.getConfiguration("runelite", "virtuallevelsplugin"));
	}

	/**
	 * The level a skill cell shows: the hiscores' normally, or the virtual level its XP gives (up to 126) when Kill
	 * Clog's setting is on. A skill the hiscores don't rank (no XP) keeps the hiscores' value either way.
	 */
	static int displayLevel(int hiscoreLevel, long xp, boolean virtualLevels)
	{
		if (!virtualLevels || xp <= 0)
		{
			return hiscoreLevel;
		}
		return Experience.getLevelForXp((int) xp);
	}

	/**
	 * Whether the Virtual Levels plugin is on and its "virtual total level" setting with it (on unless they turned it
	 * off). The total then matches the one that plugin puts on the skill tab.
	 */
	static boolean virtualTotalLevelEnabled(ConfigManager configManager)
	{
		if (!virtualLevelsPluginEnabled(configManager))
		{
			return false;
		}
		String v = configManager.getConfiguration("virtuallevels", "virtualTotalLevel");
		return v == null || Boolean.parseBoolean(v);
	}

	/**
	 * The total level shown: the hiscores' normally, or the sum of the virtual levels XP gives when Virtual Levels'
	 * virtual total setting is on. A skill the hiscores don't rank counts at its hiscores' level, and the total is
	 * never less than the hiscores' own, so an account ranked in only some skills never shows a virtual total below its
	 * real one. Never used to tell a maxed account: that goes by real levels.
	 */
	static int displayTotalLevel(HiscoreResult result, boolean virtualTotal)
	{
		int real = result.getTotalLevel();
		if (!virtualTotal)
		{
			return real;
		}
		int total = 0;
		for (Skill skill : Skill.values())
		{
			String key = skill.getName().toLowerCase();
			int level = result.getSkillLevel(key);
			if (level <= 0)
			{
				continue;
			}
			total += displayLevel(level, result.getSkillXp(key), true);
		}
		return Math.max(total, real);
	}
}
