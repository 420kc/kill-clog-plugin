# Chat command reference

[Back to the README](../README.md#chat-commands)

## Quick rule

Use `!kclog [page]` for collected items and duplicate quantities. Use `!missing [page]` for missing items. Any Collection Log page in the available catalog can be used, whether or not it has a cell in Kill Clog's panel.

```text
!kclog pets
!missing pets
!kclog mixology
!kclog random events
!kclog gotr
!kclog medium clues
!missing hard
```

Full page names work. Matching ignores case, apostrophes, and extra spaces; underscores and hyphens can be typed as spaces. Shortcuts are explicit, not guessed from fragments: `ven` means Venenatis, but the letters “ven” inside “events” do not.

`pets`, `all pets`, and `allpets` all select **All Pets**. The header counts unique pets; `x2`, `x3`, etc. beside a sprite show that pet's recorded quantity. Pet quantities come from All Pets, not a sum of overlapping boss pages.

## Which plugin handles it?

| Command | Handler | Result |
| --- | --- | --- |
| `!kclog [page]` | Kill Clog | Collected items and duplicate quantities |
| `!missing [page]` | Kill Clog | Missing items |
| `!3a` / `!gilded` | Kill Clog | Third-age / gilded items and duplicate quantities |
| `!log [page]` / `!log missing [page]` | RuneProfile when enabled; Kill Clog fallback otherwise | The owning plugin's Collection Log page output |
| `!pets` | RuneLite Chat Commands | Unique pet count and icons, without duplicate quantities |
| `!clues medium` | RuneLite Chat Commands | Completed medium clue count, not Collection Log items |
| `!kc [boss]` / `!pb [boss]` | RuneLite Chat Commands | Kill count / personal best |
| `!clog` / `!ca` | RuneLite Chat Commands | Collection Log / Combat Achievement progress |
| `!lvl [skill]`, `!total`, `!cmb`, `!price [item]`, `!qp` | RuneLite Chat Commands | Skill, total level, combat level, item price, or quest points |

Keep **Chat Commands** and the relevant command settings enabled. Turning off **HiScore** does not disable Chat Commands. Other RuneLite commands include `!bh`, `!bhrogue`, `!lms`, `!lp`, `!gc`, `!duels`, and `!sw`. [RuneLite command source](https://github.com/runelite/runelite/blob/master/runelite-client/src/main/java/net/runelite/client/plugins/chatcommands/ChatCommandsPlugin.java).

Kill Clog does not take over `!pets` or `!clues`. For RuneLite's separate `!pets` list, open **All Pets** in your in-game Collection Log to update the pets RuneLite knows about. [RuneLite pet command](https://runelite.net/blog/show/2021-07-21-1.7.17-Release/).

## Page names and shorthand

Use either column after `!kclog` or `!missing`. For example, `!kclog mixology` and `!kclog mastering mixology` select the same page.

Boss-specific names can also show that encounter's KC. `!kclog rex`, `!kclog prime`, and `!kclog dks` share the Dagannoth Kings items; only the individual boss names select a specific KC. The same applies to shared wilderness, raid-mode, and Nightmare pages.

This chart lists the 127 catalog pages. Newly added game pages also resolve by full name once the catalog loads. “Full name” means no additional shorthand is defined.

<!-- BEGIN GENERATED PAGE TABLE -->
| Page name | Also accepts |
| --- | --- |
| `abyssal sire` | `abby`, `abyssal`, `sire` |
| `aerial fishing` | `aerial` |
| `alchemical hydra` | `hydra` |
| `all pets` | `allpets`, `pets` |
| `amoxliatl` | `amox` |
| `araxxor` | `arax` |
| `barbarian assault` | `ba` |
| `barracuda trials` | `barracuda` |
| `barrows chests` | `barrows` |
| `beginner treasure trails` | `beg clues`, `beginner`, `beginner clue`, `beginner clues`, `beginners`, `begs`, `clue beg`, `clue beginner`, `clues beg`, `clues beginner` |
| `boat paints` | `paints` |
| `brimhaven agility arena` | `agility arena`, `brimhaven`, `brimhaven agility` |
| `brutus` | Full name |
| `bryophyta` | `bryo` |
| `callisto and artio` | `art`, `artio`, `calli`, `callisto` |
| `camdozaal` | Full name |
| `castle wars` | `cw` |
| `cerberus` | `cerb` |
| `chambers of xeric` | `chambers`, `chambers cm`, `chambers of xeric 10 players`, `chambers of xeric 11 15 players`, `chambers of xeric 16 23 players`, `chambers of xeric 2 players`, `chambers of xeric 24 players`, `chambers of xeric 3 players`, `chambers of xeric 4 players`, `chambers of xeric 5 players`, `chambers of xeric 6 players`, `chambers of xeric 7 players`, `chambers of xeric 8 players`, `chambers of xeric 9 players`, `chambers of xeric challenge mode`, `chambers of xeric challenge mode 10 players`, `chambers of xeric challenge mode 11 15 players`, `chambers of xeric challenge mode 16 23 players`, `chambers of xeric challenge mode 2 players`, `chambers of xeric challenge mode 24 players`, `chambers of xeric challenge mode 3 players`, `chambers of xeric challenge mode 4 players`, `chambers of xeric challenge mode 5 players`, `chambers of xeric challenge mode 6 players`, `chambers of xeric challenge mode 7 players`, `chambers of xeric challenge mode 8 players`, `chambers of xeric challenge mode 9 players`, `chambers of xeric challenge mode solo`, `chambers of xeric solo`, `cm`, `cox`, `cox 1`, `cox 10`, `cox 11`, `cox 11 15`, `cox 12`, `cox 13`, `cox 14`, `cox 15`, `cox 16`, `cox 16 23`, `cox 17`, `cox 18`, `cox 19`, `cox 2`, `cox 20`, `cox 21`, `cox 22`, `cox 23`, `cox 24`, `cox 3`, `cox 4`, `cox 5`, `cox 6`, `cox 7`, `cox 8`, `cox 9`, `cox cm`, `cox cm 1`, `cox cm 10`, `cox cm 11`, `cox cm 11 15`, `cox cm 12`, `cox cm 13`, `cox cm 14`, `cox cm 15`, `cox cm 16`, `cox cm 16 23`, `cox cm 17`, `cox cm 18`, `cox cm 19`, `cox cm 2`, `cox cm 20`, `cox cm 21`, `cox cm 22`, `cox cm 23`, `cox cm 24`, `cox cm 3`, `cox cm 4`, `cox cm 5`, `cox cm 6`, `cox cm 7`, `cox cm 8`, `cox cm 9`, `cox cm duo`, `cox cm solo`, `cox duo`, `cox solo`, `olm`, `olm cm`, `raids`, `raids cm`, `xeric`, `xeric cm` |
| `champions challenge` | `champion's challenge`, `champions` |
| `chaos druids` | Full name |
| `chaos elemental` | `chaos ele`, `ele` |
| `chaos fanatic` | `chaos fan`, `fan` |
| `chompy bird hunting` | `chompies`, `chompy` |
| `colossal wyrm agility` | `colossal advanced`, `colossal basic`, `colossal wyrm advanced`, `colossal wyrm agility course (advanced)`, `colossal wyrm agility course (basic)`, `colossal wyrm basic`, `cwaac`, `cwbac`, `waac`, `wbac`, `wyrm advanced`, `wyrm agility`, `wyrm basic`, `wyrma`, `wyrmadvanced`, `wyrmb`, `wyrmbasic` |
| `commander zilyana` | `sara`, `saradomin`, `zily`, `zilyana` |
| `corporeal beast` | `corp` |
| `crazy archaeologist` | `crazy arch` |
| `creature creation` | Full name |
| `cyclopes` | `defenders` |
| `dagannoth kings` | `dag kings`, `dagannoth prime`, `dagannoth rex`, `dagannoth supreme`, `dks`, `prime`, `rex`, `supreme` |
| `deranged archaeologist` | `deranged arch` |
| `doom of mokhaiotl` | `dom`, `doom`, `mokhaiotl` |
| `duke sucellus` | `duke`, `duke awakened`, `duke sucellus awakened` |
| `easy treasure trails` | `clue easy`, `clues easy`, `easies`, `easy`, `easy clue`, `easy clues` |
| `elite treasure trails` | `clue elite`, `clues elite`, `elite`, `elite clue`, `elite clues`, `elites` |
| `fishing trawler` | `trawler` |
| `forestry` | Full name |
| `fortis colosseum` | `colo`, `colo glory`, `colosseum`, `colosseum glory`, `glory`, `sol`, `sol heredit` |
| `fossil island notes` | `fossil notes` |
| `general graardor` | `bando`, `bandos`, `graardor` |
| `giant mole` | `mole` |
| `giants foundry` | `foundry`, `giant's foundry` |
| `gilded` | Full name |
| `gloughs experiments` | `demonic gorillas`, `demonics`, `glough` |
| `gnome restaurant` | `gnome delivery`, `gnome delivery service` |
| `grotesque guardians` | `dawn`, `dusk`, `gargs`, `gg`, `ggs`, `grotesque` |
| `guardians of the rift` | `gotr`, `rift`, `rifts closed`, `runetodt` |
| `hallowed sepulchre` | `ghc`, `hallowed sepulchre floor 1`, `hallowed sepulchre floor 2`, `hallowed sepulchre floor 3`, `hallowed sepulchre floor 4`, `hallowed sepulchre floor 5`, `hs`, `hs 1`, `hs 2`, `hs 3`, `hs 4`, `hs 5`, `hs1`, `hs2`, `hs3`, `hs4`, `hs5`, `sepulchre` |
| `hard treasure trails` | `clue hard`, `clues hard`, `hard`, `hard clue`, `hard clues`, `hards` |
| `hespori` | `hesp` |
| `hueycoatl` | `huey`, `the hueycoatl` |
| `hunter guild` | `hunter contract`, `hunter contracts`, `hunter rumours`, `hunter task`, `hunter tasks`, `hunterrumour`, `rumors`, `rumour`, `rumours` |
| `kalphite queen` | `kq` |
| `king black dragon` | `kbd` |
| `kraken` | `krak` |
| `kree arra` | `arma`, `armadyl`, `kree`, `kreearra` |
| `kril tsutsaroth` | `kril`, `zammy`, `zamorak` |
| `last man standing` | `lms` |
| `lost schematics` | `schematics` |
| `maggot king` | `maggot`, `mk` |
| `magic training arena` | `mage training arena`, `mta` |
| `mahogany homes` | `mh` |
| `master treasure trails` | `clue master`, `clues master`, `master`, `master clue`, `master clues`, `masters` |
| `mastering mixology` | `mix`, `mixology` |
| `medium treasure trails` | `clue med`, `clue medium`, `clues med`, `clues medium`, `med`, `medium`, `medium clue`, `medium clues`, `mediums`, `meds` |
| `mimic` | Full name |
| `miscellaneous` | `misc` |
| `monkey backpacks` | `monkeys` |
| `moons of peril` | `lunar`, `lunar chest`, `lunar chests`, `moons`, `perilous`, `perilous moon`, `perilous moons` |
| `motherlode mine` | `mlm` |
| `my notes` | Full name |
| `nex` | Full name |
| `obor` | Full name |
| `ocean encounters` | `ocean` |
| `pest control` | `pc` |
| `phantom muspah` | `muspah`, `phantom`, `pm` |
| `prison of r un` | `prison`, `prison of raeun`, `raeun` |
| `random events` | `events`, `random` |
| `revenants` | `revs` |
| `rogues den` | `rogues` |
| `rooftop agility` | `al kharid`, `al kharid agility`, `al kharid rooftop`, `alkharid`, `alkharid agility`, `ardougne`, `ardougne agility`, `ardougne rooftop`, `ardy`, `ardy agility`, `ardy rooftop`, `canifis`, `canifis agility`, `canifis rooftop`, `draynor`, `draynor agility`, `draynor village rooftop`, `falador`, `falador agility`, `falador rooftop`, `fally`, `fally agility`, `pollnivneach`, `pollnivneach agility`, `pollnivneach rooftop`, `rellekka`, `rellekka agility`, `rellekka rooftop`, `rooftops`, `seers`, `seers agility`, `seers village`, `seers village agility`, `seers' village rooftop`, `varrock`, `varrock agility`, `varrock rooftop` |
| `royal titans` | `the royal titans`, `titans` |
| `sailing miscellaneous` | `sailing misc` |
| `sarachnis` | `sara mage` |
| `scorpia` | Full name |
| `scroll cases` | `scrolls` |
| `scurrius` | `scur` |
| `sea treasures` | `treasures` |
| `shades of mortton` | `mortton`, `shades` |
| `shared treasure trail rewards` | `shared clues`, `shared rewards` |
| `shayzien armour` | `shayzien`, `shayzien armor` |
| `shellbane gryphon` | `shellbane` |
| `shooting stars` | `stars` |
| `skilling pets` | `skill pets` |
| `skotizo` | Full name |
| `slayer` | Full name |
| `soul wars` | `sw` |
| `temple trekking` | `trekking` |
| `tempoross` | `fishingtodt`, `fishtodt`, `tempo` |
| `the fight caves` | `fight caves`, `jad`, `tzhaar fight cave`, `tztok jad` |
| `the fractured archive` | `archive`, `fractured archive`, `tfa` |
| `the gauntlet` | `cg`, `cgaunt`, `cgauntlet`, `corrupted gauntlet`, `gaunt`, `gauntlet`, `the corrupted gauntlet` |
| `the inferno` | `inferno`, `tzkal zuk`, `zuk` |
| `the leviathan` | `levi`, `levi awakened`, `leviathan`, `leviathan awakened`, `the leviathan awakened` |
| `the mad angel` | `angel`, `mad angel` |
| `the nightmare` | `nightmare`, `nm`, `nmare`, `phosani`, `phosani nightmare`, `phosani nm`, `phosanis`, `phosanis nightmare`, `pnm`, `tnm` |
| `the whisperer` | `the whisperer awakened`, `whisp`, `whisp awakened`, `whisperer`, `whisperer awakened`, `wisp`, `wisp awakened` |
| `theatre of blood` | `hmt`, `hmt 1`, `hmt 2`, `hmt 3`, `hmt 4`, `hmt 5`, `hmt duo`, `hmt solo`, `raids 2`, `theatre`, `theatre of blood 2 players`, `theatre of blood 3 players`, `theatre of blood 4 players`, `theatre of blood 5 players`, `theatre of blood hard mode`, `theatre of blood hard mode 2 players`, `theatre of blood hard mode 3 players`, `theatre of blood hard mode 4 players`, `theatre of blood hard mode 5 players`, `theatre of blood hard mode solo`, `theatre of blood solo`, `theatre of blood: entry mode`, `theatre of blood: story mode`, `tob`, `tob 1`, `tob 2`, `tob 3`, `tob 4`, `tob 5`, `tob cm`, `tob duo`, `tob em`, `tob entry`, `tob entry mode`, `tob hard`, `tob hard mode`, `tob hm`, `tob sm`, `tob solo`, `tob story`, `tob story mode`, `verzik`, `verzik vitur` |
| `thermonuclear smoke devil` | `smoke devil`, `thermy` |
| `third age` | `3a`, `3rd age` |
| `tithe farm` | `tithe` |
| `tombs of amascut` | `amascut`, `expert`, `raids 3`, `toa`, `toa 1`, `toa 2`, `toa 3`, `toa 4`, `toa 5`, `toa 6`, `toa 7`, `toa 8`, `toa duo`, `toa entry`, `toa entry 1`, `toa entry 2`, `toa entry 3`, `toa entry 4`, `toa entry 5`, `toa entry 6`, `toa entry 7`, `toa entry 8`, `toa entry duo`, `toa entry mode`, `toa entry solo`, `toa expert`, `toa expert 1`, `toa expert 2`, `toa expert 3`, `toa expert 4`, `toa expert 5`, `toa expert 6`, `toa expert 7`, `toa expert 8`, `toa expert duo`, `toa expert mode`, `toa expert solo`, `toa solo`, `tombs`, `tombs of amascut - entry`, `tombs of amascut 2 players`, `tombs of amascut 3 players`, `tombs of amascut 4 players`, `tombs of amascut 5 players`, `tombs of amascut 6 players`, `tombs of amascut 7 players`, `tombs of amascut 8 players`, `tombs of amascut entry mode`, `tombs of amascut entry mode 2 players`, `tombs of amascut entry mode 3 players`, `tombs of amascut entry mode 4 players`, `tombs of amascut entry mode 5 players`, `tombs of amascut entry mode 6 players`, `tombs of amascut entry mode 7 players`, `tombs of amascut entry mode 8 players`, `tombs of amascut entry mode solo`, `tombs of amascut expert`, `tombs of amascut expert mode`, `tombs of amascut expert mode 2 players`, `tombs of amascut expert mode 3 players`, `tombs of amascut expert mode 4 players`, `tombs of amascut expert mode 5 players`, `tombs of amascut expert mode 6 players`, `tombs of amascut expert mode 7 players`, `tombs of amascut expert mode 8 players`, `tombs of amascut expert mode solo`, `tombs of amascut solo`, `warden`, `wardens` |
| `tormented demons` | `tds` |
| `trouble brewing` | `trouble` |
| `tzhaar` | `tzhaar city` |
| `vale totems` | `totems` |
| `vardorvis` | `vard`, `vard awakened`, `vardorvis awakened` |
| `venators` | Full name |
| `venenatis and spindel` | `spin`, `spindel`, `ven`, `vene`, `venenatis`, `venom` |
| `vetion and calvarion` | `calv`, `calvarion`, `vet`, `vetion` |
| `volcanic mine` | `vm` |
| `vorkath` | `vork`, `vorky` |
| `wintertodt` | `winter`, `wt` |
| `yama` | Full name |
| `zalcano` | `zal` |
| `zulrah` | Full name |

<!-- END GENERATED PAGE TABLE -->

The chart is generated from the [page census](../src/test/resources/com/killclog/chat-pages.tsv), [boss aliases](../src/main/resources/com/killclog/chat-boss-aliases.tsv), [clue aliases](../src/main/resources/com/killclog/chat-clue-aliases.tsv), and [page aliases](../src/main/resources/com/killclog/chat-page-aliases.tsv). Run `./gradlew -q chatCommandReference` to print an updated table. Tests require this chart to match the runtime aliases.

## Compatibility and data

With RuneProfile enabled, it keeps `!log` and `!log missing`; use its [page names and aliases](https://runeprofile.com/info/alias). If RuneProfile is enabled but its log-command setting is off, Kill Clog still stands aside. With RuneProfile disabled, those commands use the same pages, shortcuts, and renderer as `!kclog` / `!missing`. No other RuneProfile commands are claimed.

Kill Clog's own outputs require Kill Clog on the client displaying the chat. A recipient without it sees the typed command, not Kill Clog's replacement sprites. The sender's Collection Log data must be available: self commands use the local cache; other-player commands use the same TempleOSRS, RuneProfile, and Killclog.com selection rules as the panel.

The six clue tiers and Shared Treasure Trail Rewards are separate pages. There is no new “all clues” aggregate. Skill Clog aggregates are not chat pages; a native page such as Slayer is its native Collection Log page, not the larger curated Skill Clog.

## If a command cannot show a page

- **Collection Log page not recognized:** use the full page name or an alias in the chart; arbitrary fragments are not matched.
- **no clog data:** no Collection Log data was available for the sender.
- **page not synced:** the page is known, but the available snapshot has not captured it. This is not treated as zero progress.
- **no clog items found:** no item definition was available for the resolved page.
- **lookup failed:** the lookup could not complete.

Report an incorrect result with the exact command, RSN, and screenshot.
