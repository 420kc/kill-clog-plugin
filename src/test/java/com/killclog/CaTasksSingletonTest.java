package com.killclog;

import com.google.inject.AbstractModule;
import com.google.inject.Guice;
import com.google.inject.Injector;
import javax.inject.Inject;
import org.junit.Test;
import static org.junit.Assert.assertSame;

/** The plugin and its panel are handed one task list, as they are one log index: a plugin's own child injector too. */
public class CaTasksSingletonTest
{
	static class Holder
	{
		@Inject
		private CaTasks tasks;
		@Inject
		private ClogIndex index;
	}

	static class Built
	{
		final CaTasks tasks;
		final ClogIndex index;

		@Inject
		Built(ClogIndex index, CaTasks tasks)
		{
			this.index = index;
			this.tasks = tasks;
		}
	}

	@Test
	public void aFieldAndAConstructorGetTheSameTaskList()
	{
		Injector plugin = Guice.createInjector().createChildInjector(new AbstractModule()
		{
			@Override
			protected void configure()
			{
			}
		});
		Holder held = plugin.getInstance(Holder.class);
		Built built = plugin.getInstance(Built.class);
		assertSame(held.index, built.index);
		assertSame(held.tasks, built.tasks);
	}
}
