package com.killclog;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.*;

/**
 * EHB rates resource integrity and computation. Rate values are read from the
 * bundled TempleOSRS table rather than hardcoded, so a rates refresh cannot
 * silently break the suite.
 */
public class EhbRatesTest
{
	private static HiscoreResult result(AccountType type, Map<String, Integer> kcs)
	{
		return TestViews.hiscore(type, HiscoreTable.STANDARD, kcs, new HashMap<>(),
			new HashMap<>(), new HashMap<>(), new HashMap<>(), 0, 0, 0, -1);
	}

	/** A boss Temple rates 0 for mains but positive for ironmen, or null. */
	private static String mainZeroIronPositiveBoss()
	{
		for (Map.Entry<String, double[]> e : TestViews.<java.util.Map<String, double[]>>field(EhbRates.class, "RATES").entrySet())
		{
			if (e.getValue()[0] == 0 && e.getValue()[1] > 0)
			{
				return e.getKey();
			}
		}
		return null;
	}

	@Test
	public void testEveryHiscoreBossHasRates()
	{
		Map<String, double[]> rates = TestViews.<java.util.Map<String, double[]>>field(EhbRates.class, "RATES");
		for (String boss : HiscoreService.bossNames())
		{
			double[] columns = rates.get(boss);
			assertNotNull("No EHB rates entry for " + boss, columns);
			assertEquals("main, ironman, ultimate ironman and 1 Defence", 4, columns.length);
			for (double rate : columns)
			{
				assertTrue(boss + " has a negative rate", rate >= 0);
			}
		}
	}

	// Temple rates an ultimate ironman and a 1 Defence pure apart from an ironman and a main.
	@Test
	public void eachKindOfAccountTakesItsOwnOfTemplesRates()
	{
		Map<String, double[]> rates = TestViews.<java.util.Map<String, double[]>>field(EhbRates.class, "RATES");
		double[] sire = rates.get("Abyssal Sire");
		assertEquals("four different rates, so each column shows", 4, Arrays.stream(sire).distinct().count());
		Map<String, Integer> kcs = new HashMap<>();
		kcs.put("Abyssal Sire", 600);
		assertEquals(600 / sire[0], EhbRates.compute(result(AccountType.REGULAR, kcs), null), 1e-9);
		assertEquals("a skiller is a main", 600 / sire[0],
			EhbRates.compute(on(HiscoreTable.SKILLER, AccountType.REGULAR, kcs), null), 1e-9);
		assertEquals("a 1 Defence pure", 600 / sire[3],
			EhbRates.compute(on(HiscoreTable.ONE_DEFENCE, AccountType.REGULAR, kcs), null), 1e-9);
		for (AccountType iron : new AccountType[]{AccountType.IRONMAN, AccountType.HARDCORE_IRONMAN,
			AccountType.GROUP_IRONMAN, AccountType.HARDCORE_GROUP_IRONMAN, AccountType.UNRANKED_GROUP_IRONMAN})
		{
			assertEquals(iron + " takes the ironman's", 600 / sire[1], EhbRates.compute(result(iron, kcs), null), 1e-9);
		}
		assertEquals("an ultimate ironman", 600 / sire[2],
			EhbRates.compute(result(AccountType.ULTIMATE_IRONMAN, kcs), null), 1e-9);
		// A Group Ironman found on the regular board with a pure's stats is still an ironman: the settled type leads.
		assertEquals(600 / sire[1], EhbRates.compute(on(HiscoreTable.ONE_DEFENCE, AccountType.REGULAR, kcs),
			AccountType.GROUP_IRONMAN), 1e-9);
	}

	private static HiscoreResult on(HiscoreTable table, AccountType type, Map<String, Integer> kcs)
	{
		return TestViews.hiscore(type, table, kcs, new HashMap<>(),
			new HashMap<>(), new HashMap<>(), new HashMap<>(), 0, 0, 0, -1);
	}

	/** Temple rated both after they joined the hiscores (its table of 2026-10-28); a row left at 0 gives no hours. */
	@Test
	public void testTheFracturedArchiveAndMadAngelAwardHours()
	{
		for (String boss : new String[]{"The Fractured Archive", "Mad Angel"})
		{
			Map<String, Integer> kcs = new HashMap<>();
			kcs.put(boss, 100);
			assertTrue(boss + " gives a main no EHB", EhbRates.compute(result(AccountType.REGULAR, kcs), null) > 0);
			assertTrue(boss + " gives an ironman no EHB", EhbRates.compute(result(AccountType.IRONMAN, kcs), null) > 0);
		}
	}

	@Test
	public void testNoUnknownBossesInRates()
	{
		Set<String> known = new HashSet<>(Arrays.asList(HiscoreService.bossNames()));
		for (String boss : TestViews.<java.util.Map<String, double[]>>field(EhbRates.class, "RATES").keySet())
		{
			assertTrue("Rates entry is not a hiscore boss: " + boss, known.contains(boss));
		}
	}

	@Test
	public void testComputeSumsKcOverRate()
	{
		double vorkRate = TestViews.<java.util.Map<String, double[]>>field(EhbRates.class, "RATES").get("Vorkath")[0];
		double zulrahRate = TestViews.<java.util.Map<String, double[]>>field(EhbRates.class, "RATES").get("Zulrah")[0];
		assertTrue(vorkRate > 0 && zulrahRate > 0);

		Map<String, Integer> kcs = new HashMap<>();
		kcs.put("Vorkath", 340);
		kcs.put("Zulrah", 92);
		double expected = 340 / vorkRate + 92 / zulrahRate;
		assertEquals(expected,
			EhbRates.compute(result(AccountType.REGULAR, kcs), null), 1e-9);
	}

	@Test
	public void testZeroRateBossAwardsNothingOnMainButCountsForIronman()
	{
		String split = mainZeroIronPositiveBoss();
		if (split == null)
		{
			return;
		}
		Map<String, Integer> kcs = new HashMap<>();
		kcs.put(split, 1000);
		assertEquals(0, EhbRates.compute(result(AccountType.REGULAR, kcs), null), 1e-9);
		double imRate = TestViews.<java.util.Map<String, double[]>>field(EhbRates.class, "RATES").get(split)[1];
		assertEquals(1000 / imRate,
			EhbRates.compute(result(AccountType.IRONMAN, kcs), null), 1e-9);
	}

	@Test
	public void testResolvedGroupIronmanOutranksRegularHiscoreTag()
	{
		// GIMs only appear on the regular hiscores: the result arrives tagged
		// REGULAR and the provider-resolved type must still pick the ironman
		// column, or a GIM's Barrows-shaped hours silently vanish.
		String split = mainZeroIronPositiveBoss();
		if (split == null)
		{
			return;
		}
		Map<String, Integer> kcs = new HashMap<>();
		kcs.put(split, 1000);
		HiscoreResult regularTagged = result(AccountType.REGULAR, kcs);
		double imRate = TestViews.<java.util.Map<String, double[]>>field(EhbRates.class, "RATES").get(split)[1];
		assertEquals(1000 / imRate,
			EhbRates.compute(regularTagged, AccountType.GROUP_IRONMAN), 1e-9);
	}

	@Test
	public void testEveryIronmanModeButTheUltimateUsesIronmanRates()
	{
		Map<String, Integer> kcs = new HashMap<>();
		kcs.put("Vorkath", 340);
		HiscoreResult regularTagged = result(AccountType.REGULAR, kcs);
		double im = EhbRates.compute(regularTagged, AccountType.IRONMAN);
		for (AccountType type : AccountType.values())
		{
			// An ultimate ironman has Temple's own rates.
			if (type == AccountType.REGULAR || type == AccountType.ULTIMATE_IRONMAN)
			{
				continue;
			}
			assertEquals("Ironman mode " + type + " diverged from ironman rates",
				im, EhbRates.compute(regularTagged, type), 1e-9);
		}
	}

	@Test
	public void testUnrankedKcAwardsNothing()
	{
		Map<String, Integer> kcs = new HashMap<>();
		kcs.put("Vorkath", -1);
		assertEquals(0, EhbRates.compute(result(AccountType.REGULAR, kcs), null), 1e-9);
	}

	@Test
	public void aRowWithNoBossesAtAllHasNoHours()
	{
		// A leaderboard that has no row for the player, or has not answered: nothing to rate, which is not 0 hours.
		assertEquals(-1, EhbRates.compute(result(AccountType.REGULAR, new HashMap<>()), null), 1e-9);
	}

	@Test
	public void testNullResultIsAbsent()
	{
		assertEquals(-1, EhbRates.compute(null, null), 1e-9);
	}
}
