package com.killclog;

import org.junit.Test;
import static org.junit.Assert.*;

/** Each site a card names wears its own bundled icon: a misspelt file would leave a blank slot. */
public class CardSourcesIconsTest
{
	@Test
	public void everySiteACardNamesHasItsIcon()
	{
		for (CardSources.Source source : CardSources.of(true, true, true, false, "Tester", ""))
		{
			assertNotNull(source.name, source.icon);
		}
		assertEquals(3, CardSources.of(true, true, true, false, "Tester", "").size());
		assertNotNull(CardSources.of(false, false, false, true, null, "").get(0).icon);
	}
}
