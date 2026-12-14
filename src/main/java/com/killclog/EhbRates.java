package com.killclog;

import java.util.*;
import javax.annotation.Nullable;
import lombok.extern.slf4j.Slf4j;

/**
 * Efficient Hours Bossed: the hiscores' kill counts divided by TempleOSRS's kill rates (templeosrs.com), which ship
 * with the plugin and are refreshed each release. Temple rates four kinds of account, each its own column: a main, an
 * ironman, an ultimate ironman and a 1 Defence pure. A rate of zero means the boss gives no EHB to that kind; a boss
 * the hiscores don't rank gives none.
 */
@Slf4j
final class EhbRates
{
	private static final String RESOURCE = "ehb-rates.csv";

	// Boss name (hiscore form) -> its rate in each column: main, ironman, ultimate ironman, 1 Defence.
	private static final Map<String, double[]> RATES = load();
	private static final int MAIN = 0;
	private static final int IRONMAN = 1;
	private static final int ULTIMATE = 2;
	private static final int ONE_DEFENCE = 3;

	private EhbRates()
	{
	}

	/**
	 * The sum of kill count over rate for every rated boss, or -1 with no hiscore or no boss on it (a board's stand-in
	 * row). A Group Ironman is listed on the regular board only, so the account type the lookup settled on stands over
	 * the board's; every ironman mode but the ultimate uses the ironman rates, and a main the hiscores read as a 1
	 * Defence pure the pure's.
	 */
	static double compute(HiscoreResult result, AccountType resolvedType)
	{
		if (result == null || result.getBossKills().isEmpty())
		{
			return -1;
		}
		int column = column(resolvedType != null ? resolvedType : result.getAccountType(), result.getHiscoreTable());
		double hours = 0;
		for (Map.Entry<String, double[]> entry : RATES.entrySet())
		{
			double rate = entry.getValue()[column];
			if (rate <= 0)
			{
				continue;
			}
			int kc = result.getKc(entry.getKey());
			if (kc > 0)
			{
				hours += kc / rate;
			}
		}
		return hours;
	}

	/** Which of Temple's rates an account takes. */
	private static int column(@Nullable AccountType type, HiscoreTable table)
	{
		if (type == AccountType.ULTIMATE_IRONMAN)
		{
			return ULTIMATE;
		}
		if (type != null && type != AccountType.REGULAR)
		{
			return IRONMAN;
		}
		return table == HiscoreTable.ONE_DEFENCE ? ONE_DEFENCE : MAIN;
	}

	private static Map<String, double[]> load()
	{
		Map<String, double[]> rates = new LinkedHashMap<>();
		try
		{
			for (String line : CatalogTsv.lines(EhbRates.class, RESOURCE))
			{
				// Boss names hold no commas; the last four fields are rates.
				String[] fields = line.split(",");
				int first = fields.length - 4;
				double[] columns = new double[4];
				for (int i = 0; i < 4; i++)
				{
					columns[i] = Double.parseDouble(fields[first + i]);
				}
				rates.put(String.join(",", Arrays.copyOf(fields, first)), columns);
			}
		}
		catch (RuntimeException e)
		{
			log.warn("EHB rates failed to load", e);
		}
		return rates;
	}
}
