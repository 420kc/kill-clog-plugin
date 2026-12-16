package com.killclog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;

import java.util.*;
import java.util.stream.Collectors;
import net.runelite.client.hiscore.HiscoreSkill;
import net.runelite.client.hiscore.HiscoreSkillType;
import org.junit.Test;

public class CaCardsTest
{
	// The game's Combat Achievements bosses in its own order (enum 3987, read from the cache 12/13).
	private static final String[] GAME_BOSSES = {
		"Chambers of Xeric",
		"Theatre of Blood: Entry Mode",
		"Theatre of Blood",
		"Theatre of Blood: Hard Mode",
		"Chambers of Xeric: Challenge Mode",
		"Barrows",
		"Kree'arra",
		"General Graardor",
		"Commander Zilyana",
		"K'ril Tsutsaroth",
		"Dagannoth Prime",
		"Dagannoth Rex",
		"Dagannoth Supreme",
		"Callisto",
		"Venenatis",
		"Vet'ion",
		"Chaos Elemental",
		"King Black Dragon",
		"Giant Mole",
		"Kalphite Queen",
		"Corporeal Beast",
		"Zulrah",
		"Chaos Fanatic",
		"Scorpia",
		"Crazy Archaeologist",
		"TzTok-Jad",
		"Kraken",
		"Thermonuclear Smoke Devil",
		"Shellbane Gryphon",
		"Cerberus",
		"Abyssal Sire",
		"Skotizo",
		"Wintertodt",
		"Obor",
		"TzHaar-Ket-Rak's Challenges",
		"TzKal-Zuk",
		"Deranged Archaeologist",
		"Grotesque Guardians",
		"Vorkath",
		"Bryophyta",
		"Alchemical Hydra",
		"Hespori",
		"The Mimic",
		"Sarachnis",
		"Zalcano",
		"Crystalline Hunllef",
		"Corrupted Hunllef",
		"Tempoross",
		"The Nightmare",
		"Phosanis Nightmare",
		"Nex",
		"Tombs of Amascut: Entry Mode",
		"Tombs of Amascut",
		"Tombs of Amascut: Expert Mode",
		"Phantom Muspah",
		"Duke Sucellus",
		"Vardorvis",
		"The Whisperer",
		"The Leviathan",
		"Scurrius",
		"Moons of Peril",
		"Fortis Colosseum",
		"Araxxor",
		"The Hueycoatl",
		"Amoxliatl",
		"The Royal Titans",
		"Yama",
		"Doom of Mokhaiotl",
		"Brutus",
		"Maggot King",
		"The Mad Angel",
		"The Fractured Archive"};

	private static CaCards cards() throws ReflectiveOperationException
	{
		List<CaTasks.Monster> monsters = new ArrayList<>();
		List<CaTasks.Task> one = Collections.singletonList(
			new CaTasks.Task(0, CombatAchievementTier.EASY, "Kill Count", "A task", "Kill it once.", 0));
		for (String name : GAME_BOSSES)
		{
			// The Fractured Archive has no tasks yet: its card has no book to open.
			monsters.add(new CaTasks.Monster(name, true,
				name.equals("The Fractured Archive") ? Collections.emptyList() : one));
		}
		// A monster that isn't a boss is never a boss card's, whatever its name.
		monsters.add(new CaTasks.Monster("Vorkath", false, one));
		CaTasks tasks = new CaTasks();
		java.lang.reflect.Field field = CaTasks.class.getDeclaredField("monsters");
		field.setAccessible(true);
		field.set(tasks, monsters);
		CaCards cards = new CaCards(mock(TooltipController.class), tasks);
		return cards;
	}

	private static List<String> of(CaCards cards, String boss)
	{
		return cards.of(boss).stream().map(m -> m.name).collect(Collectors.toList());
	}

	@Test
	public void aBossCardFindsItsOwnNamesBossesAndItsModesButNoNeighbours() throws ReflectiveOperationException
	{
		CaCards cards = cards();
		assertEquals(Arrays.asList("Theatre of Blood: Entry Mode", "Theatre of Blood", "Theatre of Blood: Hard Mode"),
			of(cards, "Theatre of Blood"));
		assertEquals(Arrays.asList("Chambers of Xeric", "Chambers of Xeric: Challenge Mode"), of(cards, "Chambers of Xeric"));
		assertEquals(Collections.singletonList("The Nightmare"), of(cards, "Nightmare"));
		assertEquals(Collections.singletonList("Phosanis Nightmare"), of(cards, "Phosani's Nightmare"));
		assertEquals(Collections.singletonList("Barrows"), of(cards, "Barrows Chests"));
		assertEquals(Collections.singletonList("Crystalline Hunllef"), of(cards, "The Gauntlet"));
		assertEquals(Collections.singletonList("Corrupted Hunllef"), of(cards, "The Corrupted Gauntlet"));
		assertEquals(Collections.singletonList("Fortis Colosseum"), of(cards, "Sol Heredit"));
		assertEquals(Collections.singletonList("Moons of Peril"), of(cards, "Lunar Chests"));
		assertEquals(Collections.singletonList("Vorkath"), of(cards, "Vorkath"));
	}

	@Test
	public void everyGameBossWithTasksButTheInfernosChallengesHasABossCardThatOpensIt() throws ReflectiveOperationException
	{
		CaCards cards = cards();
		Set<String> reached = new HashSet<>();
		for (HiscoreSkill skill : HiscoreSkill.values())
		{
			if (skill.getType() == HiscoreSkillType.BOSS)
			{
				reached.addAll(of(cards, PanelData.card(skill).getName()));
			}
		}
		Set<String> missed = new TreeSet<>(Arrays.asList(GAME_BOSSES));
		missed.removeAll(reached);
		assertEquals(new TreeSet<>(Arrays.asList("The Fractured Archive", "TzHaar-Ket-Rak's Challenges")), missed);
	}

	@Test
	public void theLogInATasksCornerTurnsBackTheWholeCardItsBookWasOn()
	{
		// A raid opened from the Combat Profile, or a pair while comparing: the tasks turn back to that card, never the
		// owner's own (12/16: the log reopened the Combat Profile).
		TooltipController controller = mock(TooltipController.class);
		CaCards cards = new CaCards(controller, new CaTasks());
		javax.swing.JLabel owner = new javax.swing.JLabel();
		new javax.swing.JPanel().add(owner);
		javax.swing.JToolTip pair = new javax.swing.JToolTip();
		ImgTooltip side = new ImgTooltip();
		pair.add(side);
		java.awt.event.MouseEvent press = new java.awt.event.MouseEvent(side, java.awt.event.MouseEvent.MOUSE_PRESSED,
			0, 0, 1, 1, 1, false, java.awt.event.MouseEvent.BUTTON1);
		List<CaTasks.Monster> kings = new ArrayList<>();
		for (String king : new String[]{"Dagannoth Prime", "Dagannoth Rex"})
		{
			kings.add(new CaTasks.Monster(king, true, Collections.singletonList(
				new CaTasks.Task(0, CombatAchievementTier.EASY, "Kill Count", "Task", "Do it.", 0))));
		}
		CombatAchievementResult player = CombatAchievementResult.of(new EnumMap<>(CombatAchievementTier.class), null)
			.withTasks(new int[CaTasks.DONE_VARPS.length], 0);
		org.mockito.ArgumentCaptor<javax.swing.JToolTip> pinned = org.mockito.ArgumentCaptor.forClass(javax.swing.JToolTip.class);
		java.awt.image.BufferedImage caBook = CardSprites.caBook;
		java.awt.image.BufferedImage clogBook = CardSprites.clogBook;
		CardSprites.caBook = new java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_ARGB);
		CardSprites.clogBook = new java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_ARGB);
		try
		{
			cards.open(owner, press, kings, player, null);
			org.mockito.Mockito.verify(controller).pinTooltipFromPress(any(), any(), any(), pinned.capture());
			CaTooltip tiles = (CaTooltip) pinned.getValue();
			TitleTooltip.Corner log = corner(tiles);
			assertEquals("Collection Log", log.getName());
			assertSame(CardSprites.clogBook, log.getIcon().get());

			// A king's tasks lead back to the kings' tiles under the book, and those tiles keep the same way back.
			java.util.function.BiConsumer<java.awt.event.MouseEvent, Integer> openKing = TestViews.field(tiles, "onOpenMonster");
			openKing.accept(press, 1);
			org.mockito.Mockito.verify(controller, org.mockito.Mockito.times(2)).pinTooltipFromPress(any(), any(), any(), pinned.capture());
			TitleTooltip.Corner book = corner(pinned.getValue());
			assertEquals("Combat Achievements", book.getName());
			assertSame(CardSprites.caBook, book.getIcon().get());
			book.getOnPress().accept(press);
			org.mockito.Mockito.verify(controller, org.mockito.Mockito.times(3)).pinTooltipFromPress(any(), any(), any(), pinned.capture());
			assertSame(log, corner(pinned.getValue()));

			log.getOnPress().accept(press);
			org.mockito.Mockito.verify(controller, org.mockito.Mockito.times(4)).pinTooltipFromPress(any(), any(), any(), pinned.capture());
			assertSame(pair, pinned.getValue());
		}
		finally
		{
			CardSprites.caBook = caBook;
			CardSprites.clogBook = clogBook;
		}
	}

	private static TitleTooltip.Corner corner(javax.swing.JToolTip card)
	{
		List<TitleTooltip.Corner> corners = TestViews.field(card, "corners");
		assertEquals(1, corners.size());
		return corners.get(0);
	}
}
