package com.killclog;

import javax.annotation.Nullable;
import lombok.*;

/**
 * Which Jagex hiscore table supplied the rank data.
 *
 * This is separate from AccountType. A player can be a regular, ironman, or UIM
 * account type, while pure/skiller and Hardcore Main hiscores are separate specialty tables.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
enum HiscoreTable
{
	STANDARD(null),
	ONE_DEFENCE(RankLeaderboard.PURE),
	SKILLER(RankLeaderboard.SKILLER),
	// Hardcore Worlds' characters, a main account's mode (RuneLite 1.13.6's HiscoreEndpoint.HARDCORE_MAIN).
	HARDCORE_MAIN(RankLeaderboard.HARDCORE_MAIN);

	/** The specialty board this table is, its endpoint, badge and name; null for the account type's own boards. */
	@Nullable
	final RankLeaderboard board;

	boolean isSpecial()
	{
		return board != null;
	}
}
