package me.rrs.headdrop.util;

import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.*;
import dev.dejvokep.boostedyaml.YamlDocument;
import me.rrs.headdrop.HeadDrop;
import me.rrs.headdrop.database.EntityHead;
import org.bukkit.entity.EntityType;

/** Runs the real HolidayManager with file-backed YAML, a controlled clock, and minimal Bukkit fixtures. */
public class HolidayManagerTest {
    private static int passed;
    private static void verify(boolean result, String name) {
        if (!result) throw new AssertionError(name);
        passed++;
        System.out.println("PASS " + name);
    }

    private static class TestClock extends Clock {
        private final AtomicReference<Instant> now = new AtomicReference<>();
        void date(String date) { now.set(LocalDate.parse(date).atTime(12, 0).toInstant(ZoneOffset.UTC)); }
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
        public Instant instant() { return now.get(); }
    }

    private static void schedule(Path folder, String start, String end, boolean enabled, String zone) throws Exception {
        Files.writeString(folder.resolve("holidays.yml"), "Holidays:\n  Enable: " + enabled
                + "\n  Fall-Pack-Revision: 1\n  Christmas-Pack-Revision: 1\n  NewYear-Pack-Revision: 1\n  Timezone: \"" + zone + "\"\n  List: [Halloween]\n  Halloween:\n    Start-Date: \""
                + start + "\"\n    End-Date: \"" + end + "\"\n");
    }

    // Visit every possible index, rather than asserting a noisy distribution from random trials.
    private static List<EntityHead> outcomes(HolidayManager manager, EntityType type,
                                             String weapon, int fire, int expected) {
        List<EntityHead> result = new ArrayList<>();
        int[] calls = {0};
        for (int i = 0; i < Math.max(1, expected); i++) {
            int index = i;
            EntityHead chosen = manager.rollHolidayHead(type, weapon, fire, bound -> {
                if (bound != expected) throw new AssertionError("Expected " + expected + " choices, got " + bound);
                calls[0]++;
                return index;
            });
            if (chosen != null) result.add(chosen);
        }
        int needed = expected > 1 ? expected : 0;
        if (calls[0] != needed || result.size() != expected || new HashSet<>(result).size() != expected) {
            throw new AssertionError("Wrong number of independent holiday choices: " + calls[0] + ", " + result);
        }
        return result;
    }

    private static void sharedDrops(Path folder, TestClock clock) throws Exception {
        Files.createDirectories(folder.resolve("holidays"));
        Files.writeString(folder.resolve("config.yml"), """
                VEX:
                  Drop: true
                  Chance: 6.25
                CHICKEN:
                  Drop: true
                  Chance: 10.0
                """);
        String calendar = """
                Holidays:
                  Fall-Pack-Revision: 1
                  Christmas-Pack-Revision: 1
                  NewYear-Pack-Revision: 1
                  Enable: true
                  Timezone: America/Chicago
                  List: [Halloween, Christmas, Bonus, Extra, Bonus]
                  Halloween:
                    Start-Date: "12/30"
                    End-Date: "12/31"
                  Christmas:
                    Start-Date: "12/31"
                    End-Date: "01/02"
                  Bonus:
                    Start-Date: "12/31"
                    End-Date: "01/01"
                    Overlay: true
                  Extra:
                    Start-Date: "12/31"
                    End-Date: "12/31"
                """;
        Path schedule = folder.resolve("holidays.yml");
        Files.writeString(schedule, calendar);
        Files.writeString(folder.resolve("holidays/halloween.yml"), """
                Mobs:
                  VEX: VEX_HALLOWEEN
                  CHICKEN: CHICKEN_CHRISTMAS
                """);
        Files.writeString(folder.resolve("holidays/christmas.yml"), """
                Christmas-Pack-Revision: 7
                Mobs:
                  VEX: VEX_CHRISTMAS
                  CHICKEN: CHICKEN_CHRISTMAS
                """);
        Path bonus = folder.resolve("holidays/bonus.yml");
        String weaponMappings = """
                Weapon-Mobs:
                  CHICKEN:
                    Sword: CHICKEN_TURKEY_THANKSGIVING
                    Axe: CHICKEN_PATRIOTIC_THANKSGIVING
                    Fire-Aspect: CHICKEN_ROAST_THANKSGIVING
                """;
        Files.writeString(bonus, weaponMappings + "Mobs:\n  VEX: INVALID\n");
        Files.writeString(folder.resolve("holidays/extra.yml"), "Mobs:\n  VEX: VEX_CHRISTMAS\n");
        clock.now.set(Instant.parse("2026-12-31T05:59:59Z"));
        HolidayManager manager = new HolidayManager(new HeadDrop(folder.toFile()), clock);
        verify(outcomes(manager, EntityType.VEX, null, 0, 1).equals(List.of(EntityHead.VEX_HALLOWEEN)),
                "Single holiday needs no design roll");
        clock.now.set(Instant.parse("2026-12-31T06:00:00Z"));
        verify(manager.getActiveHolidays().equals(List.of("Bonus", "Halloween", "Christmas", "Extra")),
                "All ordinary and overlay calendars coexist without duplicate entries");
        verify(outcomes(manager, EntityType.VEX, null, 0, 2)
                .equals(List.of(EntityHead.VEX_HALLOWEEN, EntityHead.VEX_CHRISTMAS)),
                "Two base calendars yield 50/50 despite an invalid mapping and a duplicate");
        var preview = manager.getSharedChances();
        verify(preview.equals(manager.getSharedChances())
                && preview.get(EntityHead.VEX_HALLOWEEN).equals(List.of(new HolidayManager.SharedChance(EntityType.VEX, "", 2)))
                && manager.getHolidayHead(EntityType.VEX, null) == EntityHead.VEX_HALLOWEEN,
                "Stable preview lists the matching 50/50 split without drawing");
        verify(outcomes(manager, EntityType.CHICKEN, "AIR", 0, 1).equals(List.of(EntityHead.CHICKEN_CHRISTMAS)),
                "Unmatched weapons preserve the only valid design");
        verify(outcomes(manager, EntityType.CHICKEN, "IRON_SWORD", 0, 2)
                .equals(List.of(EntityHead.CHICKEN_TURKEY_THANKSGIVING, EntityHead.CHICKEN_CHRISTMAS)),
                "Eligible sword mapping shares with the unconditional design");
        verify(outcomes(manager, EntityType.CHICKEN, "DIAMOND_AXE", 0, 2)
                .equals(List.of(EntityHead.CHICKEN_PATRIOTIC_THANKSGIVING, EntityHead.CHICKEN_CHRISTMAS)),
                "Eligible axe mapping shares with the unconditional design");
        verify(outcomes(manager, EntityType.CHICKEN, "DIAMOND_AXE", 1, 2)
                .equals(List.of(EntityHead.CHICKEN_ROAST_THANKSGIVING, EntityHead.CHICKEN_CHRISTMAS)),
                "Fire Aspect wins within one pack before the 50/50 selection");
        verify(preview.get(EntityHead.CHICKEN_CHRISTMAS).size() == 3
                && preview.get(EntityHead.CHICKEN_ROAST_THANKSGIVING).equals(
                   List.of(new HolidayManager.SharedChance(EntityType.CHICKEN, "Fire-Aspect", 2))),
                "Menu separates the three weapon-specific shares");
        try {
            EntityHead.disabledForTest = EntityHead.VEX_CHRISTMAS;
            verify(outcomes(manager, EntityType.VEX, null, 0, 1).equals(List.of(EntityHead.VEX_HALLOWEEN))
                    && !manager.getSharedChances().containsKey(EntityHead.VEX_HALLOWEEN),
                    "Disabled designs cannot win or dilute the remaining share");
        } finally {
            EntityHead.disabledForTest = null;
        }
        Files.writeString(bonus, weaponMappings + "Mobs:\n  VEX: VEX\n");
        manager.reload();
        verify(outcomes(manager, EntityType.VEX, null, 0, 3)
                .equals(List.of(EntityHead.VEX, EntityHead.VEX_HALLOWEEN, EntityHead.VEX_CHRISTMAS)),
                "Three choices get exactly one index each, regardless of overlay and duplicates");
        verify(manager.getSharedChances().get(EntityHead.VEX_CHRISTMAS).getFirst().count() == 3,
                "Menu denominator matches the three-way draw");
        manager.forceHoliday("Christmas");
        verify(outcomes(manager, EntityType.VEX, null, 0, 1).equals(List.of(EntityHead.VEX_CHRISTMAS))
                && manager.getSharedChances().isEmpty(), "Forced holiday runs alone");
        manager.clearForcedHoliday();
        verify(outcomes(manager, EntityType.VEX, null, 0, 3).size() == 3, "Clear restores the full set");
        clock.date("2027-01-01");
        verify(outcomes(manager, EntityType.VEX, null, 0, 2).equals(List.of(EntityHead.VEX, EntityHead.VEX_CHRISTMAS)),
                "Midnight removes expired variants without a reload");
        clock.date("2027-01-03");
        verify(outcomes(manager, EntityType.VEX, null, 0, 0).isEmpty()
                && manager.getHolidayHead(EntityType.VEX, EntityHead.VEX) == EntityHead.VEX,
                "No holidays keeps the normal supplier and needs no design roll");
        clock.date("2026-12-31");
        Files.writeString(schedule, calendar.replace("Enable: true", "Enable: false"));
        manager.reload();
        verify(outcomes(manager, EntityType.VEX, null, 0, 0).isEmpty() && manager.getSharedChances().isEmpty(),
                "Disabled calendar cannot split a drop");
    }

    public static void main(String[] args) throws Exception {
        Logger.getLogger("Audit").setLevel(Level.OFF);
        Path folder = Path.of(args[0]);
        Files.createDirectories(folder);
        Files.writeString(folder.resolve("config.yml"), "Config:\n  Debug: false\n");
        TestClock clock = new TestClock();
        clock.date("2026-10-04");
        schedule(folder, "10/01", "10/31", true, "system");
        HolidayManager manager = new HolidayManager(new HeadDrop(folder.toFile()), clock);
        verify(manager.isEnabled(), "Status reads enabled from holidays.yml");
        verify("Halloween".equals(manager.getActiveHoliday()), "October activates without forcing");
        verify(manager.getHolidayHead(EntityType.VEX, EntityHead.VEX) == EntityHead.VEX_HALLOWEEN, "Bundled mapping loads");
        for (String date : List.of("2025-09-30", "2025-10-01", "2025-10-31", "2025-11-01",
                "2026-09-30", "2026-10-01", "2026-10-31", "2026-11-01")) {
            clock.date(date);
            verify(manager.isHolidayActive() == (LocalDate.parse(date).getMonthValue() == 10), "Daily rollover " + date);
        }

        schedule(folder, "12/25", "01/05", true, "system");
        manager.reload();
        for (String date : List.of("2026-12-24", "2026-12-25", "2026-12-31", "2027-01-01",
                "2027-01-05", "2027-01-06", "2027-06-01")) {
            clock.date(date);
            LocalDate d = LocalDate.parse(date);
            boolean expected = d.getMonthValue() == 12 && d.getDayOfMonth() >= 25
                    || d.getMonthValue() == 1 && d.getDayOfMonth() <= 5;
            verify(manager.isHolidayActive() == expected, "Year wrapping " + date);
        }

        clock.date("2026-10-04");
        schedule(folder, "10/01", "10/31", false, "system");
        manager.reload();
        verify(!manager.isEnabled() && !manager.isHolidayActive(), "Reload disables holiday");
        schedule(folder, "10/1", "10/31", true, "system");
        manager.checkActiveHoliday(true);
        verify(manager.isHolidayActive(), "Recheck rereads schedule and accepts unpadded dates");
        Path mapping = folder.resolve("holidays/halloween.yml");
        Files.writeString(mapping, "Mobs:\n  VEX: VEX\n");
        manager.checkActiveHoliday(true);
        verify(manager.getHolidayHead(EntityType.VEX, null) == EntityHead.VEX, "Recheck rereads mob mappings");
        Files.writeString(mapping, "Mobs:\n  VEX: NOT_A_HEAD\n");
        manager.reload();
        verify(manager.getHolidayHead(EntityType.VEX, EntityHead.VEX) == EntityHead.VEX, "Invalid mapping falls back safely");

        manager.forceHoliday("hAlLoWeEn");
        verify("Halloween".equals(manager.getActiveHoliday()), "Force resolves configured name without case sensitivity");
        boolean rejected = false;
        try { manager.forceHoliday("Nonexistent"); } catch (IllegalArgumentException e) { rejected = true; }
        verify(rejected && "Halloween".equals(manager.getActiveHoliday()), "Invalid force rejected without changing active holiday");
        clock.date("2026-11-01");
        manager.checkActiveHoliday(true);
        verify(manager.isHolidayActive(), "Recheck preserves explicit forced holiday");
        manager.reload();
        verify(!manager.isHolidayActive(), "Reload clears forced holiday and restores calendar");
        clock.date("2026-10-04");
        manager.checkActiveHoliday(true);
        Path scheduleFile = folder.resolve("holidays.yml");
        Files.writeString(scheduleFile, Files.readString(scheduleFile).replace("List: [Halloween]", "List: [Halloween, Missing]"));
        manager.checkActiveHoliday(true);
        rejected = false;
        try { manager.forceHoliday("Missing"); } catch (IllegalArgumentException e) { rejected = true; }
        verify(rejected && "Halloween".equals(manager.getActiveHoliday()), "Configured holiday with missing mapping rejected safely");
        manager.clearForcedHoliday();
        clock.date("2026-02-28");
        schedule(folder, "02/30", "03/01", true, "system");
        manager.reload();
        verify(!manager.isHolidayActive(), "Impossible date rejected instead of becoming Feb 28");
        schedule(folder, "02/29", "02/29", true, "system");
        manager.reload();
        verify(!manager.isHolidayActive(), "Leap-only holiday inactive in non-leap year");
        clock.date("2028-02-29");
        verify(manager.isHolidayActive(), "Leap-only holiday activates on leap day");
        clock.date("2028-03-01");
        verify(!manager.isHolidayActive(), "Leap-only holiday ends after leap day");

        clock.now.set(Instant.parse("2026-10-01T03:00:00Z"));
        schedule(folder, "10/01", "10/31", true, "America/Chicago");
        manager.reload();
        verify(manager.getCurrentDate().equals(LocalDate.of(2026, 9, 30)) && !manager.isHolidayActive(), "Configured timezone controls midnight boundary");
        schedule(folder, "10/01", "10/31", true, "UTC");
        manager.checkActiveHoliday(true);
        verify(manager.isHolidayActive(), "Timezone edits take effect on recheck");
        schedule(folder, "10/01", "10/31", true, "Invalid/Timezone");
        manager.reload();
        verify(manager.getTimezone().equals("Z") && manager.isHolidayActive(), "Invalid timezone safely falls back to server zone");

        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<Void>> jobs = new ArrayList<>();
            for (int worker = 0; worker < 8; worker++) {
                final int w = worker;
                jobs.add(() -> {
                    for (int i = 0; i < 300; i++) {
                        if (w == 0 && i % 10 == 0) manager.reload();
                        if (!manager.isHolidayActive() || !"Halloween".equals(manager.getActiveHoliday()))
                            throw new AssertionError("Concurrent reader observed incomplete reload");
                    }
                    return null;
                });
            }
            for (Future<Void> job : pool.invokeAll(jobs)) job.get();
            verify(true, "2400 concurrent holiday reads during reloads");
        } finally { pool.shutdownNow(); }

        Files.writeString(folder.resolve("holidays.yml"), "Holidays: [malformed\n");
        manager.reload();
        verify(!manager.isHolidayActive(), "Malformed config fails safely without stale activation");
        Files.writeString(folder.resolve("holidays.yml"), "Holidays:\n  Enable: true\n  Christmas-Pack-Revision: 1\n  List: [Thanksgiving]\n  Thanksgiving:\n    Start-Date: '11/01'\n    End-Date: '12/05'\n");
        clock.date("2026-11-08");
        manager.reload();
        verify("Thanksgiving".equals(manager.getActiveHoliday()), "November activates Thanksgiving");
        verify(manager.getHolidayHead(EntityType.CHICKEN, null, "DIAMOND_SWORD", 0) == EntityHead.CHICKEN_TURKEY_THANKSGIVING, "Sword chicken gives turkey");
        verify(manager.getHolidayHead(EntityType.CHICKEN, null, "NETHERITE_AXE", 0) == EntityHead.CHICKEN_PATRIOTIC_THANKSGIVING, "Axe chicken gives patriotic turkey");
        verify(manager.getHolidayHead(EntityType.CHICKEN, null, "DIAMOND_SWORD", 2) == EntityHead.CHICKEN_ROAST_THANKSGIVING, "Fire Aspect overrides sword");
        verify(manager.getHolidayHead(EntityType.CHICKEN, null, "DIAMOND_AXE", 1) == EntityHead.CHICKEN_ROAST_THANKSGIVING, "Fire Aspect overrides axe");
        verify(manager.getHolidayHead(EntityType.CHICKEN, null, "BOW", 0) == null, "Bow chicken keeps normal head");
        verify(manager.getHolidayHead(EntityType.CHICKEN, null, "AIR", 0) == null, "Unarmed chicken keeps normal head");
        verify(manager.getHolidayHead(EntityType.CHICKEN, null, "DIAMOND_PICKAXE", 0) == null, "Pickaxe is not an axe");
        verify(manager.getHolidayHead(EntityType.CHICKEN, null) == null, "No recorded weapon cannot choose a turkey");
        verify(manager.getHolidayHead(EntityType.PIG, null, "DIAMOND_SWORD", 1) == EntityHead.PIG_ROAST_THANKSGIVING, "Fire Aspect pig gives roast pig");
        verify(manager.getHolidayHead(EntityType.PIG, null, "DIAMOND_SWORD", 0) == null, "Non-Fire-Aspect pig keeps normal head");
        verify(manager.getHolidayHead(EntityType.SNOW_GOLEM, null) == EntityHead.SNOW_GOLEM_THANKSGIVING, "Snow golem gives chocolate pumpkin");
        verify(manager.getHolidayHead(EntityType.SHULKER, null) == EntityHead.SHULKER_THANKSGIVING, "Shulker gives blueberry pie");
        verify(manager.getHolidayHead(EntityType.SLIME, null) == EntityHead.SLIME_THANKSGIVING, "Slime gives rainbow cake");
        clock.date("2026-11-30");
        verify(manager.getHolidayHead(EntityType.RABBIT, null) == EntityHead.RABBIT_THANKSGIVING, "Rabbit gives carrot cake");
        verify(manager.getHolidayHead(EntityType.FOX, null) == EntityHead.FOX_THANKSGIVING, "Fox gives acorn");
        verify(manager.getHolidayHead(EntityType.SHEEP, null) == EntityHead.SHEEP_THANKSGIVING, "Sheep gives yarn basket");
        verify(manager.isHolidayActive(), "Thanksgiving includes November 30");
        clock.date("2026-12-01");
        verify(manager.getHolidayHead(EntityType.CHICKEN, null, "DIAMOND_SWORD", 2) == EntityHead.CHICKEN_ROAST_THANKSGIVING, "December 1 retains conditional Thanksgiving drops");
        clock.date("2026-12-05");
        verify(manager.getHolidayHead(EntityType.SLIME, null) == EntityHead.SLIME_THANKSGIVING, "December 5 includes fall decorations");
        clock.date("2026-12-06");
        verify(manager.getHolidayHead(EntityType.CHICKEN, null, "DIAMOND_SWORD", 2) == null && !manager.isHolidayActive(), "December 6 ends fall drops");
        Path upgrade = folder.resolve("old-install");
        Files.createDirectories(upgrade.resolve("holidays"));
        String oldSchedule = "Holidays:\n  Enable: true\n  Timezone: America/Chicago\n  List: [Halloween]\n  Halloween:\n    Start-Date: '10/01'\n    End-Date: '10/31'\n";
        Files.writeString(upgrade.resolve("holidays.yml"), oldSchedule);
        String oldMapping = "Mobs:\n  SLIME: VEX\n";
        Files.writeString(upgrade.resolve("holidays/thanksgiving.yml"), oldMapping);
        clock.date("2026-11-20");
        HolidayManager upgraded = new HolidayManager(new HeadDrop(upgrade.toFile()), clock);
        verify("Thanksgiving".equals(upgraded.getActiveHoliday()), "Old Halloween-only install auto-activates fall pack");
        verify(Files.readString(upgrade.resolve("holidays.yml.before-fall-pack.bak")).equals(oldSchedule), "Schedule upgrade keeps exact original backup");
        verify(Files.readString(upgrade.resolve("holidays/thanksgiving.yml.before-fall-pack.bak")).equals(oldMapping), "Mapping upgrade keeps exact original backup");
        verify(upgraded.getHolidayHead(EntityType.RABBIT, null) == EntityHead.RABBIT_THANKSGIVING, "Upgrade adds missing carrot cake mapping");
        verify(upgraded.getHolidayHead(EntityType.FOX, null) == EntityHead.FOX_THANKSGIVING && upgraded.getHolidayHead(EntityType.SHEEP, null) == EntityHead.SHEEP_THANKSGIVING, "Upgrade adds acorn and yarn basket mappings");
        verify(upgraded.getHolidayHead(EntityType.SLIME, null) == EntityHead.VEX, "Upgrade preserves custom mob mapping");
        verify(upgraded.getHolidayHead(EntityType.CHICKEN, null, "DIAMOND_SWORD", 2) == EntityHead.CHICKEN_ROAST_THANKSGIVING, "Upgrade installs conditional turkey rules");
        verify(upgraded.getTimezone().equals("America/Chicago"), "Upgrade preserves custom timezone");
        clock.date("2026-12-05");
        verify(upgraded.isHolidayActive(), "Upgraded pack includes December 5");
        clock.date("2026-12-06");
        verify("Christmas".equals(upgraded.getActiveHoliday()), "Christmas follows Thanksgiving on December 6");

        Files.writeString(upgrade.resolve("holidays.yml"), "Holidays:\n  Fall-Pack-Revision: 1\n  Enable: true\n  List: [Halloween]\n");
        upgraded.reload();
        verify(!Files.readString(upgrade.resolve("holidays.yml")).contains("Thanksgiving"), "One-time migration respects later event removal");
        Path disabled = folder.resolve("disabled-install");
        Files.createDirectories(disabled);
        Files.writeString(disabled.resolve("holidays.yml"), oldSchedule.replace("Enable: true", "Enable: false"));
        clock.date("2026-11-20");
        HolidayManager disabledManager = new HolidayManager(new HeadDrop(disabled.toFile()), clock);
        verify(!disabledManager.isEnabled() && !disabledManager.isHolidayActive(), "Upgrade keeps holiday system explicitly disabled");

        Path customized = folder.resolve("custom-install");
        Files.createDirectories(customized.resolve("holidays"));
        Files.writeString(customized.resolve("holidays.yml"), "Holidays:\n  Enable: true\n  List: [Thanksgiving]\n  Thanksgiving:\n    Start-Date: '11/10'\n    End-Date: '12/20'\n");
        Files.writeString(customized.resolve("holidays/thanksgiving.yml"), "Mobs:\n  CHICKEN: VEX\n");
        HolidayManager customManager = new HolidayManager(new HeadDrop(customized.toFile()), clock);
        verify(customManager.getHolidayHead(EntityType.CHICKEN, null, "DIAMOND_SWORD", 2) == EntityHead.VEX, "Upgrade preserves unconditional custom chicken head");
        clock.date("2026-12-15");
        verify(customManager.isHolidayActive(), "Upgrade preserves custom event dates");
        Files.writeString(customized.resolve("holidays.yml"), "Holidays:\n  Enable: true\n  List: [Thanksgiving]\n  Thanksgiving:\n    Start-Date: '11/01'\n    End-Date: '11/30'\n");
        customManager.reload();
        clock.date("2026-12-05");
        verify(customManager.isHolidayActive(), "Upgrade extends original November-only fall schedule");

        Path christmas = folder.resolve("pre-christmas-install");
        Files.createDirectories(christmas);
        String fallSchedule = "Holidays:\n  Enable: true\n  Fall-Pack-Revision: 1\n  Timezone: America/Chicago\n"
                + "  List: [Thanksgiving]\n  Thanksgiving:\n    Start-Date: '11/01'\n    End-Date: '12/05'\n";
        Path installedSchedule = christmas.resolve("holidays.yml");
        Files.writeString(installedSchedule, fallSchedule);
        clock.now.set(Instant.parse("2026-12-06T05:59:59Z"));
        HolidayManager christmasManager = new HolidayManager(new HeadDrop(christmas.toFile()), clock);
        verify("Thanksgiving".equals(christmasManager.getActiveHoliday()), "Christmas waits for server midnight");
        verify(christmasManager.getHolidayHead(EntityType.CHICKEN, null, "DIAMOND_AXE", 0)
                == EntityHead.CHICKEN_PATRIOTIC_THANKSGIVING
                && christmasManager.getHolidayHead(EntityType.PIG, null, "DIAMOND_SWORD", 1)
                == EntityHead.PIG_ROAST_THANKSGIVING, "Thanksgiving weapon rules work until Christmas starts");
        verify(Files.readString(christmas.resolve("holidays.yml.before-christmas-pack.bak")).equals(fallSchedule),
                "Christmas upgrade backs up the installed schedule");
        clock.now.set(Instant.parse("2026-12-06T06:00:00Z"));
        verify("Christmas".equals(christmasManager.getActiveHoliday()), "Christmas activates at server midnight");
        for (EntityType mob : List.of(EntityType.HORSE, EntityType.CAT, EntityType.VILLAGER, EntityType.SHULKER,
                EntityType.IRON_GOLEM, EntityType.BEE, EntityType.WITCH, EntityType.POLAR_BEAR,
                EntityType.SLIME, EntityType.SNOW_GOLEM, EntityType.CREAKING, EntityType.SHEEP,
                EntityType.CREEPER, EntityType.ZOMBIE, EntityType.BLAZE, EntityType.SQUID,
                EntityType.STRAY, EntityType.DONKEY, EntityType.ALLAY, EntityType.FOX,
                EntityType.WOLF, EntityType.AXOLOTL, EntityType.FROG, EntityType.PARROT,
                EntityType.SPIDER, EntityType.PANDA, EntityType.PHANTOM, EntityType.GLOW_SQUID,
                EntityType.ENDERMAN, EntityType.CHICKEN, EntityType.PIG, EntityType.COW,
                EntityType.LLAMA, EntityType.ZOMBIFIED_PIGLIN, EntityType.SKELETON, EntityType.CAVE_SPIDER,
                EntityType.RABBIT, EntityType.MOOSHROOM, EntityType.HUSK, EntityType.SILVERFISH,
                EntityType.WITHER_SKELETON, EntityType.WANDERING_TRADER, EntityType.HAPPY_GHAST,
                EntityType.ELDER_GUARDIAN, EntityType.WITHER, EntityType.ENDER_DRAGON,
                EntityType.RAVAGER, EntityType.PILLAGER, EntityType.EVOKER, EntityType.COPPER_GOLEM,
                EntityType.PUFFERFISH, EntityType.MAGMA_CUBE, EntityType.BAT, EntityType.VEX, EntityType.TURTLE)) {
            verify(christmasManager.getHolidayHead(mob, null) == EntityHead.valueOf(mob.name() + "_CHRISTMAS"),
                    "Bundled Christmas mapping for " + mob);
        }
        verify(christmasManager.getHolidayHead(EntityType.CHICKEN, null, "DIAMOND_AXE", 0)
                == EntityHead.CHICKEN_CHRISTMAS
                && christmasManager.getHolidayHead(EntityType.CHICKEN, null, "DIAMOND_SWORD", 1)
                == EntityHead.CHICKEN_CHRISTMAS
                && christmasManager.getHolidayHead(EntityType.PIG, null, "DIAMOND_SWORD", 1)
                == EntityHead.PIG_CHRISTMAS, "Christmas chicken and pig drops use the seasonal textures with any weapon");
        clock.now.set(Instant.parse("2026-12-31T05:59:59Z"));
        verify(christmasManager.getActiveHolidays().equals(List.of("Christmas"))
                && christmasManager.getHolidayHead(EntityType.GHAST, null) == null,
                "New Year waits for midnight on Dec 31 in Chicago");
        clock.now.set(Instant.parse("2026-12-31T06:00:00Z"));
        verify(christmasManager.getActiveHolidays().equals(List.of("NewYear", "Christmas"))
                && christmasManager.getHolidayHead(EntityType.CHICKEN, null) == EntityHead.CHICKEN_CHRISTMAS,
                "December 31 keeps Christmas while putting New Year first");
        List<EntityType> newYearMobs = List.of(EntityType.PIGLIN, EntityType.GHAST, EntityType.BREEZE,
                EntityType.ARMADILLO, EntityType.DROWNED);
        Path newYearMap = christmas.resolve("holidays/newyear.yml");
        verify(YamlDocument.create(newYearMap.toFile()).getSection("Mobs").getRoutesAsStrings(false).size() == 5,
                "The bundled New Year event has exactly five mob mappings");
        for (String date : List.of("2026-12-31", "2027-01-01", "2027-01-02")) {
            clock.date(date);
            for (EntityType mob : newYearMobs) {
                verify(christmasManager.getHolidayHead(mob, null, "DIAMOND_SWORD", 1)
                        == EntityHead.valueOf(mob.name() + "_NEWYEAR"), date + " New Year drop for " + mob);
            }
            if (!date.endsWith("12-31")) {
                verify(christmasManager.getActiveHolidays().equals(List.of("NewYear"))
                        && christmasManager.getHolidayHead(EntityType.CHICKEN, null) == null,
                        date + " Christmas is over and New Year remains active");
            }
        }
        clock.now.set(Instant.parse("2027-01-03T05:59:59Z"));
        verify(christmasManager.getHolidayHead(EntityType.PIGLIN, null) == EntityHead.PIGLIN_NEWYEAR,
                "New Year includes all of Jan 2");
        clock.now.set(Instant.parse("2027-01-03T06:00:00Z"));
        verify(!christmasManager.isHolidayActive()
                && christmasManager.getHolidayHead(EntityType.PIGLIN, EntityHead.VEX) == EntityHead.VEX,
                "Ordinary drops resume at local midnight Jan 3");
        clock.date("2027-12-31");
        christmasManager.forceHoliday("newyear");
        verify(christmasManager.getActiveHolidays().equals(List.of("NewYear"))
                && christmasManager.getHolidayHead(EntityType.PIG, null) == null, "Forcing New Year isolates the pack");
        christmasManager.clearForcedHoliday();
        verify(christmasManager.getActiveHolidays().equals(List.of("NewYear", "Christmas")),
                "Clearing the override restores both packs the following year");
        clock.date("2027-01-01");
        Files.writeString(installedSchedule, fallSchedule.replace("  List: [Thanksgiving]",
                "  Christmas-Pack-Revision: 1\n  List: [Thanksgiving]"));
        christmasManager.reload();
        clock.date("2026-12-25");
        verify(!christmasManager.isHolidayActive(), "A later Christmas opt-out survives reload");

        Files.writeString(installedSchedule, fallSchedule.replace("[Thanksgiving]", "[Thanksgiving, Christmas]")
                + "  Christmas:\n    Start-Date: '12/24'\n    End-Date: '12/26'\n");
        Path customChristmas = christmas.resolve("holidays/christmas.yml");
        String customMapping = "Mobs:\n  SHULKER: VEX\n";
        Files.writeString(customChristmas, customMapping);
        christmasManager.reload();
        verify(christmasManager.getHolidayHead(EntityType.SHULKER, null) == EntityHead.VEX
                && Files.readString(customChristmas).equals(customMapping), "Upgrade keeps custom Christmas mappings");

        String originalPack = """
                Mobs:
                  HORSE: HORSE_CHRISTMAS
                  SHULKER: VEX
                  SHEEP: SHEEP_THANKSGIVING
                  CREAKING: CREAKING_CHRISTMAS
                Weapon-Mobs:
                  DONKEY:
                    Sword: VEX
                """;
        Files.writeString(customChristmas, originalPack);
        christmasManager.reload();
        verify(christmasManager.getHolidayHead(EntityType.CREEPER, null) == EntityHead.CREEPER_CHRISTMAS
                && christmasManager.getHolidayHead(EntityType.BLAZE, null) == EntityHead.BLAZE_CHRISTMAS
                && christmasManager.getHolidayHead(EntityType.ALLAY, null) == EntityHead.ALLAY_CHRISTMAS
                && christmasManager.getHolidayHead(EntityType.AXOLOTL, null) == EntityHead.AXOLOTL_CHRISTMAS
                && christmasManager.getHolidayHead(EntityType.PIG, null) == EntityHead.PIG_CHRISTMAS
                && christmasManager.getHolidayHead(EntityType.HAPPY_GHAST, null) == EntityHead.HAPPY_GHAST_CHRISTMAS
                && christmasManager.getHolidayHead(EntityType.ENDER_DRAGON, null) == EntityHead.ENDER_DRAGON_CHRISTMAS
                && christmasManager.getHolidayHead(EntityType.PUFFERFISH, null) == EntityHead.PUFFERFISH_CHRISTMAS,
                "A direct upgrade from the original Christmas pack adds heads from each expansion");
        verify(christmasManager.getHolidayHead(EntityType.SHULKER, null) == EntityHead.VEX
                && christmasManager.getHolidayHead(EntityType.SHEEP, null) == EntityHead.SHEEP_THANKSGIVING,
                "The expansion preserves custom mappings for original and new mobs");
        verify(christmasManager.getHolidayHead(EntityType.CAT, null) == null,
                "The expansion does not restore removed original mobs");
        verify(christmasManager.getHolidayHead(EntityType.DONKEY, null, "DIAMOND_SWORD", 0) == EntityHead.VEX
                && christmasManager.getHolidayHead(EntityType.DONKEY, null) == null,
                "The expansion preserves weapon-only custom mappings");
        verify(Files.readString(customChristmas.resolveSibling("christmas.yml.before-christmas-expansion.bak"))
                .equals(originalPack), "The expansion backs up the installed pack");
        String expandedPack = Files.readString(customChristmas);
        Files.writeString(customChristmas, expandedPack.replaceAll("(?m)^  ALLAY:.*\\R", ""));
        christmasManager.reload();
        verify(christmasManager.getHolidayHead(EntityType.ALLAY, null) == null,
                "The expansion runs once and respects later head removals");

        String revision2Pack = """
                Christmas-Pack-Revision: 2
                Mobs:
                  HORSE: HORSE_CHRISTMAS
                  AXOLOTL: VEX
                Weapon-Mobs:
                  GLOW_SQUID:
                    Sword: VEX
                """;
        Files.writeString(customChristmas, revision2Pack);
        christmasManager.reload();
        verify(christmasManager.getHolidayHead(EntityType.PARROT, null) == EntityHead.PARROT_CHRISTMAS
                && christmasManager.getHolidayHead(EntityType.ENDERMAN, null) == EntityHead.ENDERMAN_CHRISTMAS,
                "Upgrading revision 2 adds the newest Christmas drops");
        verify(christmasManager.getHolidayHead(EntityType.CAT, null) == null
                && christmasManager.getHolidayHead(EntityType.ALLAY, null) == null,
                "Upgrading revision 2 keeps heads removed from either earlier release out of the mapping");
        verify(christmasManager.getHolidayHead(EntityType.AXOLOTL, null) == EntityHead.VEX
                && christmasManager.getHolidayHead(EntityType.GLOW_SQUID, null) == null
                && christmasManager.getHolidayHead(EntityType.GLOW_SQUID, null, "DIAMOND_SWORD", 0) == EntityHead.VEX,
                "Upgrading revision 2 keeps custom mappings for newly added mobs");
        verify(Files.readString(customChristmas.resolveSibling("christmas.yml.before-christmas-revision-3.bak"))
                .equals(revision2Pack), "Upgrading revision 2 backs up the existing settings");
        Files.writeString(customChristmas, Files.readString(customChristmas).replaceAll("(?m)^  PARROT:.*\\R", ""));
        christmasManager.reload();
        verify(christmasManager.getHolidayHead(EntityType.PARROT, null) == null,
                "The revision 2 upgrade runs once");

        String revision3Pack = """
                Christmas-Pack-Revision: 3
                Mobs:
                  HORSE: HORSE_CHRISTMAS
                  PIG: VEX
                Weapon-Mobs:
                  CHICKEN:
                    Fire-Aspect: VEX
                """;
        Files.writeString(customChristmas, revision3Pack);
        christmasManager.reload();
        verify(christmasManager.getHolidayHead(EntityType.LLAMA, null) == EntityHead.LLAMA_CHRISTMAS
                && christmasManager.getHolidayHead(EntityType.COW, null) == EntityHead.COW_CHRISTMAS
                && christmasManager.getHolidayHead(EntityType.CAVE_SPIDER, null) == EntityHead.CAVE_SPIDER_CHRISTMAS,
                "Upgrading revision 3 installs the newest mob variants");
        verify(christmasManager.getHolidayHead(EntityType.PARROT, null) == null
                && christmasManager.getHolidayHead(EntityType.ALLAY, null) == null
                && christmasManager.getHolidayHead(EntityType.CAT, null) == null,
                "Upgrading revision 3 respects head removals from all earlier releases");
        verify(christmasManager.getHolidayHead(EntityType.PIG, null) == EntityHead.VEX
                && christmasManager.getHolidayHead(EntityType.CHICKEN, null) == null
                && christmasManager.getHolidayHead(EntityType.CHICKEN, null, "DIAMOND_SWORD", 1) == EntityHead.VEX,
                "Revision 4 respects custom pig and chicken settings");
        verify(Files.readString(customChristmas.resolveSibling("christmas.yml.before-christmas-revision-4.bak"))
                .equals(revision3Pack), "Upgrading revision 3 backs up the existing settings");
        Files.writeString(customChristmas, Files.readString(customChristmas).replaceAll("(?m)^  LLAMA:.*\\R", ""));
        christmasManager.reload();
        verify(christmasManager.getHolidayHead(EntityType.LLAMA, null) == null,
                "The revision 3 upgrade runs once");

        String revision4Pack = """
                Christmas-Pack-Revision: 4
                Mobs:
                  HORSE: HORSE_CHRISTMAS
                  RABBIT: VEX
                """;
        Files.writeString(customChristmas, revision4Pack);
        christmasManager.reload();
        verify(christmasManager.getHolidayHead(EntityType.WANDERING_TRADER, null)
                    == EntityHead.WANDERING_TRADER_CHRISTMAS
                && christmasManager.getHolidayHead(EntityType.MOOSHROOM, null) == EntityHead.MOOSHROOM_CHRISTMAS,
                "The revision 4 upgrade adds the newest variants");
        verify(christmasManager.getHolidayHead(EntityType.RABBIT, null) == EntityHead.VEX
                && christmasManager.getHolidayHead(EntityType.CHICKEN, null) == null
                && christmasManager.getHolidayHead(EntityType.PARROT, null) == null
                && christmasManager.getHolidayHead(EntityType.DONKEY, null) == null
                && christmasManager.getHolidayHead(EntityType.CAT, null) == null,
                "The revision 4 upgrade preserves custom mappings and all earlier removals");
        verify(Files.readString(customChristmas.resolveSibling("christmas.yml.before-christmas-revision-5.bak"))
                .equals(revision4Pack), "The revision 4 upgrade backs up the installed pack");
        Files.writeString(customChristmas, Files.readString(customChristmas).replaceAll("(?m)^  HUSK:.*\\R", ""));
        christmasManager.reload();
        verify(christmasManager.getHolidayHead(EntityType.HUSK, null) == null, "The revision 4 upgrade runs once");

        String revision5Pack = """
                Christmas-Pack-Revision: 5
                Mobs:
                  HORSE: HORSE_CHRISTMAS
                  PILLAGER: VEX
                """;
        Files.writeString(customChristmas, revision5Pack);
        christmasManager.reload();
        verify(christmasManager.getHolidayHead(EntityType.ENDER_DRAGON, null) == EntityHead.ENDER_DRAGON_CHRISTMAS
                && christmasManager.getHolidayHead(EntityType.EVOKER, null) == EntityHead.EVOKER_CHRISTMAS,
                "The revision 5 upgrade adds the new Christmas variants");
        verify(christmasManager.getHolidayHead(EntityType.HAPPY_GHAST, null) == null
                && christmasManager.getHolidayHead(EntityType.PILLAGER, null) == EntityHead.VEX,
                "The revision 5 upgrade respects previous removals and custom mappings");
        verify(Files.readString(customChristmas.resolveSibling("christmas.yml.before-christmas-revision-6.bak"))
                .equals(revision5Pack), "The revision 5 upgrade backs up the installed pack");
        Files.writeString(customChristmas, Files.readString(customChristmas).replaceAll("(?m)^  EVOKER:.*\\R", ""));
        christmasManager.reload();
        verify(christmasManager.getHolidayHead(EntityType.EVOKER, null) == null, "The revision 5 upgrade runs once");

        String revision6Pack = """
                Christmas-Pack-Revision: 6
                Mobs:
                  HORSE: HORSE_CHRISTMAS
                  TURTLE: VEX
                """;
        Files.writeString(customChristmas, revision6Pack);
        christmasManager.reload();
        verify(christmasManager.getHolidayHead(EntityType.COPPER_GOLEM, null) == EntityHead.COPPER_GOLEM_CHRISTMAS
                && christmasManager.getHolidayHead(EntityType.PUFFERFISH, null) == EntityHead.PUFFERFISH_CHRISTMAS,
                "The revision 6 upgrade adds both new ornaments");
        verify(christmasManager.getHolidayHead(EntityType.EVOKER, null) == null
                && christmasManager.getHolidayHead(EntityType.TURTLE, null) == EntityHead.VEX,
                "The revision 6 upgrade preserves previous removals and overrides");
        verify(Files.readString(customChristmas.resolveSibling("christmas.yml.before-christmas-revision-7.bak"))
                .equals(revision6Pack), "The revision 6 upgrade backs up the installed pack");
        verify(YamlDocument.create(customChristmas.toFile()).getInt("Christmas-Pack-Revision", 0) == 7,
                "The installed revision matches the new bundled pack");

        Files.writeString(customChristmas, revision6Pack.replace("Revision: 6", "Revision: 5"));
        christmasManager.reload();
        verify(christmasManager.getHolidayHead(EntityType.EVOKER, null) == null
                && christmasManager.getHolidayHead(EntityType.BAT, null) == EntityHead.BAT_CHRISTMAS
                && YamlDocument.create(customChristmas.toFile()).getInt("Christmas-Pack-Revision", 0) == 7,
                "The upgrade repairs a stale 5.4.15 marker using its backup and respects prior removals");

        Path earlierUpgrade = folder.resolve("christmas-stale-marker");
        Files.createDirectories(earlierUpgrade.resolve("holidays"));
        Files.copy(installedSchedule, earlierUpgrade.resolve("holidays.yml"));
        Files.writeString(earlierUpgrade.resolve("holidays/christmas.yml"), """
                Christmas-Pack-Revision: 5
                Mobs:
                  HORSE: HORSE_CHRISTMAS
                  ELDER_GUARDIAN: ELDER_GUARDIAN_CHRISTMAS
                """);
        HolidayManager earlierUpgradeManager = new HolidayManager(new HeadDrop(earlierUpgrade.toFile()), clock);
        verify(earlierUpgradeManager.getHolidayHead(EntityType.EVOKER, null) == null
                && earlierUpgradeManager.getHolidayHead(EntityType.TURTLE, null) == EntityHead.TURTLE_CHRISTMAS,
                "The upgrade recognizes revision 6 mappings in a stale file without its revision 6 backup");

        clock.date("2026-12-27");
        verify(!christmasManager.isHolidayActive(), "Upgrade keeps custom Christmas dates");
        Path newYearUpgrade = folder.resolve("pre-newyear-install");
        Files.createDirectories(newYearUpgrade.resolve("holidays"));
        Path calendar = newYearUpgrade.resolve("holidays.yml");
        String previous = """
                Holidays:
                  Fall-Pack-Revision: 1
                  Christmas-Pack-Revision: 1
                  Enable: true
                  Timezone: America/Chicago
                  List: [Christmas]
                  Christmas:
                    Start-Date: "12/10"
                    End-Date: "12/31"
                """;
        Files.writeString(calendar, previous);
        clock.date("2026-12-31");
        HolidayManager upgradedCalendar = new HolidayManager(new HeadDrop(newYearUpgrade.toFile()), clock);
        verify(Files.readString(newYearUpgrade.resolve("holidays.yml.before-newyear-pack.bak")).equals(previous)
                && upgradedCalendar.getActiveHolidays().equals(List.of("NewYear", "Christmas")),
                "Existing Christmas server gets a one-time upgrade and exact calendar backup");
        Path installedNewYear = newYearUpgrade.resolve("holidays/newyear.yml");
        String customizedMap = "Mobs:\n  PIGLIN: VEX\n";
        Files.writeString(installedNewYear, customizedMap);
        upgradedCalendar.reload();
        verify(upgradedCalendar.getHolidayHead(EntityType.PIGLIN, null) == EntityHead.VEX
                && upgradedCalendar.getHolidayHead(EntityType.GHAST, null) == null
                && upgradedCalendar.getHolidayHead(EntityType.HORSE, null) == EntityHead.HORSE_CHRISTMAS,
                "New Year custom mapping and removals survive reload, Christmas still drops");
        YamlDocument edited = YamlDocument.create(calendar.toFile());
        verify(edited.getString("Holidays.Christmas.Start-Date").equals("12/10")
                && edited.getString("Holidays.Timezone").equals("America/Chicago"),
                "New Year install preserves custom Christmas dates and server timezone");
        edited.set("Holidays.List", List.of("Christmas"));
        edited.save();
        upgradedCalendar.reload();
        verify(upgradedCalendar.getActiveHolidays().equals(List.of("Christmas"))
                && !upgradedCalendar.getConfiguredHolidays().contains("NewYear"),
                "An admin can opt out after the first install");
        Path fresh = folder.resolve("fresh-install");
        Files.createDirectories(fresh);
        HolidayManager freshCalendar = new HolidayManager(new HeadDrop(fresh.toFile()), clock);
        verify(freshCalendar.getActiveHolidays().equals(List.of("NewYear", "Christmas"))
                && freshCalendar.getHolidayHead(EntityType.BREEZE, null) == EntityHead.BREEZE_NEWYEAR,
                "Fresh installs get the New Year pack on December 31");
        sharedDrops(folder.resolve("shared"), clock);
        System.out.println("TOTAL " + passed + " checks");
    }
}
