# Paper 26.3 — HeadDrop 5.4.21

The main project targets Paper 26.3 and Java 25. The Paper API dependency is pinned to stable build 245, and plugin.yml declares api-version '26.3'. Build with JDK 25 and `mvn package`. Install `target/HeadDrop-Free-5.4.21-paper-26.3.jar`. Maven Shade 3.6.2 supports the Java 25 class format.

## Shared holiday drops (5.4.21)

A qualifying kill gets one normal head roll, with the existing chance, permissions, bonuses and force rules. After that roll succeeds, each active holiday can supply one eligible design for this mob. Fire Aspect takes precedence over swords and axes inside each pack. Invalid, disabled and duplicate designs do not dilute the odds. If no seasonal design qualifies, the usual head behavior stays in place.

Two different eligible designs get 50% each. For example, a mob with a 10% base chance gets 5% per design before bonuses. Three eligible designs each receive one third of the successful drops. The menu shows shared odds beside the items, including the weapon conditions where they differ. Opening the menu does not draw a design.

All in-range calendars participate. Overlay controls which collection appears first in the menu. Forcing a single event still isolates it. The bundled Christmas and New Year schedules overlap on December 31, but they share no mobs. Piglins and zombified piglins are distinct, as are ghasts and happy ghasts.

## Release checks (5.4.21)

The tested JAR and SHA-256 checksum are in `releases/26.3/`. With JDK 25, PowerShell and Python installed, run the following commands from the checkout to verify that JAR.

```powershell
$jar = 'releases/26.3/HeadDrop-Free-5.4.21-paper-26.3.jar'
./compatibility-tests/holiday-tests/Run-Tests.ps1 -PluginJar $jar
python compatibility-tests/halloween-2026/verify-pack.py $jar
```

The separate legacy `CompatibilityCheck.java` plugin writes a test database row and stops its server. Only use it on an isolated test server.

An isolated Paper 26.3 build 245 test recorded 4,764 credited kills and 2,031 physical heads. On an intentionally shared armadillo mapping with a 10% base chance, 3,000 kills yielded 144 Christmas and 143 New Year heads. A guaranteed drop test produced 504 Christmas and 496 New Year heads. The disabled case produced zero in 20 kills. An overlapping Halloween and New Year piglin test yielded 241 and 259 heads. The tests also covered an alternate calendar name, the December 30 to January 3 rollover and all three menu commands.

## New Year (5.4.20)

Every December 31 through January 2, the New Year collection appears first in the GUI. It ends at the start of January 3 in the configured timezone. Each mob keeps its own permissions, enabled setting and chance.

| Mob | Decoration |
| --- | --- |
| Piglin | Golden Countdown Clock |
| Ghast | Rainbow Firework Rocket |
| Breeze | Party Balloons |
| Armadillo | Disco Ball |
| Drowned | Midnight Toast |

The update backs up the installed calendar as `holidays.yml.before-newyear-pack.bak` before adding the schedule once. It extracts `holidays/newyear.yml` if missing. It preserves custom dates, existing mappings and the global holiday switch. New Year appears first on December 31 while Christmas remains active.

Players can open the menu with `/headdrop`, `/hd` or `/headdrop gui`. Each checks `headdrop.gui.view`. The event starts automatically. Admins can preview the collection alone with `/headdrop admin holiday force NewYear` and restore the calendar with `/headdrop admin holiday clear`.

Version 5.4.20 passed 194 holiday checks and two isolated Paper 26.3 build 245 runs with the exported settings. A non-op player collected all five matching head drops at normal chances in 76 credited melee kills. A separate simulated clock test verified all three menu commands and 27 physical drops across Dec 30 through Jan 3, including all five New Year designs on each event day and Christmas chicken drops on Dec 31. This second run used 100% chances in memory for individual test kills and checked the original rates afterward. Neither run forced a holiday or required a reload at midnight.

## Previous events

All approved Halloween and Thanksgiving heads remain included. Thanksgiving runs November 1 through December 5, ending when December 6 begins in the configured timezone. Chicken sword/axe rules and Fire Aspect priority remain enabled. Pigs require Fire Aspect for the roast variant. GUI names and lore distinguish the variants. Active seasonal heads appear first in the GUI.

On upgrading an old installation, the plugin adds the missing Thanksgiving event and missing fall mappings once, and extends the original November-only default schedule through December 5. Original files are saved beside the configs with the suffix `.before-fall-pack.bak`. Global disabled settings, custom mappings, custom dates, and later deliberate event removal are preserved. Revision markers prevent repeated upgrades. The five additional suggestions (cornucopia, bread rolls, stuffing, cranberry tea, and corn candle) are not included.

The Christmas pack has 55 mob mappings and runs December 6 through December 31 by default. With default drop settings, the six new decorations appear on the second page of `/headdrop`. Chicken and pig heads use their normal mob chances and drop with any weapon during Christmas. The plugin adds the new mobs when an earlier pack loads and preserves custom mappings and schedules. It recognizes previously migrated 5.4.15 configurations by their mappings or backup. It backs up the revision 6 mapping file as `christmas.yml.before-christmas-revision-7.bak`. The Creeper, Zombie, Skeleton, and Wither Skeleton heads appear in the GUI and can drop when their respective `Drop` options are enabled in `config.yml`.

A previous Christmas build passed 167 holiday checks and ran on Paper 26.3 build 245 and Folia 26.3 build 3. Both runtimes passed all 55 Christmas texture round trips, the GUI command and navigation handlers, nine drop-event checks, and SQLite point increments. On Paper, an embedded player opened the GUI and killed all six new decoration mobs in-world. Each kill dropped the expected head and earned one point. A desktop client rendering the textures was outside these tests.

Version 5.4.17 fixes lost point increments when several mobs die close together. It uses the shared Paper/Folia async scheduler for point writes and runs each read and increment as one synchronized operation.

Version 5.4.18 replaces the incorrectly bundled Snowy Pig player skin with the fixed Snowy Pig custom head from Minecraft-Heads. The existing Christmas mapping and drop settings are unchanged. Items collected before the update retain their old textures. Using the exported settings, Paper 26.3 build 245 and Folia 26.3 build 3 activated Christmas on schedule and showed the same corrected texture in the GUI and on an item physically dropped by a player melee kill. The pig chance was set to 100% in memory only for the test.
