package com.killclog;

import java.util.*;
import lombok.Builder;

/** Immutable data holder for sprite tooltip content. */
@Builder(toBuilder = true)
final class TooltipData
{
	final String name;
	@Builder.Default
	final int rank = -1;
	/** -1 means unsynced; the default keeps an omission from faking a synced state. */
	@Builder.Default
	final int obtainedCount = -1;
	final int totalItems;
	@Builder.Default
	final boolean rankTracked = true;
	final List<Integer> allItemIds;
	final Set<Integer> obtainedIds;
	final Map<Integer, Integer> obtainedCounts;
	@Builder.Default
	final Map<Integer, String> itemNames = Collections.emptyMap();
	/** The kill each item arrived on, where the player's log or profile holds one (ClogItem.obtainedAtKc); most have none. */
	@Builder.Default
	final Map<Integer, Integer> kills = Collections.emptyMap();
	/** The card's lead count for its KC/PB line, synced log or not (a boss's kills), -1 when unknown. */
	@Builder.Default
	final int kc = -1;
	/** That line's label where it is not "KC: ", as a clue card's "Master clues completed: ". */
	final String kcLabel;
	/** The local player's recorded personal best for the KC/PB header line, null when none. */
	final String pb;
	/** A raid's hard mode on the raid's card, a second KC/PB line and a second rank: its name, KC, PB and rank. */
	final String hardLabel;
	@Builder.Default
	final int hardKc = -1;
	final String hardPb;
	@Builder.Default
	final int hardRank = -1;
	/** A page count on its own line under the card's lead (a raid's Entry, Wintertodt's rewards), from the player's
	 *  log (PageCounts). */
	final String entryLabel;
	@Builder.Default
	final int entryKc = -1;

	static List<Integer> itemList(int[] itemIds)
	{
		List<Integer> items = new ArrayList<>(itemIds.length);
		for (int itemId : itemIds)
		{
			items.add(itemId);
		}
		return items;
	}
}
