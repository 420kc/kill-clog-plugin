package com.killclog;

import java.util.Locale;
import javax.annotation.Nullable;
import lombok.*;

/**
 * One variant-keyed PB, where this client saw it and, from a kill Kill Clog saw, what the game showed at that kill.
 * Which record wins for a key is decided here and nowhere else.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class PbRecord
{
	/** Where a time came from. RuneLite's file is the one that isn't the game's own record. */
	enum Source
	{
		STORE, ADVLOG, CLOG, LIVE;

		String wire()
		{
			return name().toLowerCase(Locale.ROOT);
		}
	}

	final double seconds;
	final Source source;
	Integer team;
	Integer scale;
	String timer;
	Integer kc;
	// When a Collection Log page's reading was taken, in seconds; null for one an earlier release kept.
	Long readAt;

	/** A kill's labels as KillLog keeps them beside its time. */
	static String tag(double seconds, String team, String scale, String timer, String kc)
	{
		return seconds + "|" + team + "|" + scale + "|" + timer + "|" + kc;
	}

	/** This live time with the labels a kept tag gives it, when the tag is for this same time and reads. */
	static PbRecord live(double seconds, @Nullable String tag)
	{
		PbRecord pb = new PbRecord(seconds, Source.LIVE);
		String[] parts = tag != null ? tag.split("\\|", -1) : new String[0];
		try
		{
			if (parts.length == 5 && Double.parseDouble(parts[0]) == seconds)
			{
				pb.team = number(parts[1]);
				pb.scale = number(parts[2]);
				pb.timer = parts[3];
				pb.kc = number(parts[4]);
			}
		}
		catch (NumberFormatException e)
		{
			// A label that doesn't read is skipped: the time still syncs, unlabeled.
			return new PbRecord(seconds, Source.LIVE);
		}
		return pb;
	}

	/**
	 * The record that wins a key. The Collection Log's line is the game's current record, read from the server
	 * exactly, so it wins whenever this client has read it: an older, faster time elsewhere can't outlast a record
	 * the game has since changed. RuneLite's file fills only what nothing has, the profile RuneLite chose first. A
	 * game record replaces the file's even when slower. Between game records, faster wins and the later takes a tie.
	 * A whole second the game stated and a time with tenths it rounds from are one record told two ways: it keeps the
	 * tenths and goes as the game's, so a kill or the adventure log with precise timing off still confirms the file's
	 * exact time; told by a kill and the adventure log, it goes as the kill, with its labels, whichever came first.
	 */
	static PbRecord pick(@Nullable PbRecord kept, PbRecord seen)
	{
		if (kept == null)
		{
			return seen;
		}
		if ((kept.source == Source.CLOG) != (seen.source == Source.CLOG))
		{
			return kept.source == Source.CLOG ? kept : seen;
		}
		if (seen.source == Source.STORE)
		{
			return sameTimeInTenths(seen.seconds, kept.seconds) ? kept.at(seen.seconds) : kept;
		}
		if (kept.source == Source.STORE)
		{
			return sameTimeInTenths(kept.seconds, seen.seconds) ? seen.at(kept.seconds) : seen;
		}
		if (sameTimeInTenths(kept.seconds, seen.seconds))
		{
			return teller(kept, seen).at(kept.seconds);
		}
		if (sameTimeInTenths(seen.seconds, kept.seconds))
		{
			return teller(kept, seen).at(seen.seconds);
		}
		return seen.seconds <= kept.seconds ? seen : kept;
	}

	/** Of two game records of one time, the one it goes as: a kill over the adventure log, else the later. */
	private static PbRecord teller(PbRecord kept, PbRecord seen)
	{
		return kept.source == Source.LIVE && seen.source != Source.LIVE ? kept : seen;
	}

	/**
	 * This record told with its tenths: the same source and labels, at the exact time. Never a page's reading, which
	 * is exact already, so no reading date comes along.
	 */
	private PbRecord at(double exact)
	{
		PbRecord pb = new PbRecord(exact, source);
		pb.team = team;
		pb.scale = scale;
		pb.timer = timer;
		pb.kc = kc;
		return pb;
	}

	/**
	 * Whether a stated time restates the kept record: the same, or the kept tenths time shown as a whole second (precise
	 * timing off). A tenths time stated for a whole second kept tells the record more exactly, so it doesn't.
	 */
	static boolean restates(double kept, double stated)
	{
		return kept == stated || sameTimeInTenths(kept, stated);
	}

	/** Whether two times are one record: the same, or one of them the other shown without its tenths. */
	static boolean sameRecord(double a, double b)
	{
		return restates(a, b) || restates(b, a);
	}

	/**
	 * Whether a whole second is this tenths time as the game shows it with precise timing off: rounded to the nearest
	 * second, half up (its formatter, client script 2410), so a time on the 0.6 s tick grid is never more than 0.4 s
	 * from what it shows. "0:32" is 31.8 or 32.4; 32.6 shows as "0:33".
	 */
	private static boolean sameTimeInTenths(double tenths, double whole)
	{
		return whole == Math.rint(whole) && tenths != Math.rint(tenths) && Math.abs(tenths - whole) < 0.45;
	}

	@Nullable
	private static Integer number(String text)
	{
		return text.isEmpty() ? null : Integer.valueOf(text);
	}
}
