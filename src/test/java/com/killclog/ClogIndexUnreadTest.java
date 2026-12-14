package com.killclog;

import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

/** Every index shares one unread reading until it reads, so no one can write into it through an index. */
public class ClogIndexUnreadTest
{
	@Test
	public void anUnreadIndexHandsOutItsPagesReadOnly()
	{
		ClogIndex index = new ClogIndex();
		assertThrows(UnsupportedOperationException.class, () -> index.categoryItems().put("ghost", List.of(42)));
		assertThrows(UnsupportedOperationException.class, () -> index.categoryKeys().add("ghost"));
		assertTrue(new ClogIndex().categoryKeys().isEmpty());
	}
}
