package me.rrs.headdrop.util;

import dev.dejvokep.boostedyaml.YamlDocument;
import me.rrs.headdrop.HeadDrop;
import me.rrs.headdrop.database.EntityHead;
import org.bukkit.entity.EntityType;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import dev.dejvokep.boostedyaml.block.implementation.Section;
import java.time.LocalDate;
import java.time.Clock;
import java.time.MonthDay;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.IntUnaryOperator;
import java.util.List;
import java.util.Map;
import java.util.Locale;

public class HolidayManager {
    // Groups from earlier bundled revisions, in order starting with revision 1.
    private static final List<List<String>> EARLIER_CHRISTMAS_MOBS = List.of(
            List.of("HORSE", "CAT", "VILLAGER", "SHULKER", "IRON_GOLEM", "BEE",
                    "WITCH", "POLAR_BEAR", "SLIME", "SNOW_GOLEM", "CREAKING"),
            List.of("SHEEP", "CREEPER", "ZOMBIE", "BLAZE", "SQUID", "STRAY", "DONKEY", "ALLAY"),
            List.of("FOX", "WOLF", "AXOLOTL", "FROG", "PARROT", "SPIDER", "PANDA", "PHANTOM", "GLOW_SQUID", "ENDERMAN"),
            List.of("CHICKEN", "PIG", "COW", "LLAMA", "ZOMBIFIED_PIGLIN", "SKELETON", "CAVE_SPIDER"),
            List.of("RABBIT", "MOOSHROOM", "HUSK", "SILVERFISH", "WITHER_SKELETON", "WANDERING_TRADER", "HAPPY_GHAST"),
            List.of("ELDER_GUARDIAN", "WITHER", "ENDER_DRAGON", "RAVAGER", "PILLAGER", "EVOKER"));

    private final HeadDrop plugin;
    private final Clock clock;
    private ZoneId holidayZone;
    private YamlDocument holidaysConfig;
    private final Map<String, YamlDocument> holidayConfigs = new HashMap<>();
    // Immutable snapshot in menu order. A forced event always runs alone.
    private List<String> activeHolidays = List.of();
    private LocalDate lastCheckedDate = null;
    private String forcedHoliday = null;  // For testing/debugging

    public HolidayManager(HeadDrop plugin) {
        this(plugin, Clock.systemDefaultZone());
    }

    HolidayManager(HeadDrop plugin, Clock clock) {
        this.plugin = plugin;
        this.clock = clock;
        this.holidayZone = clock.getZone();
        plugin.getLogger().info("[Holiday] Initializing Holiday Manager...");
        loadHolidaysConfig();
        extractHolidayConfigs();
        checkActiveHoliday();

        // Log startup status
        if (holidaysConfig != null && holidaysConfig.getBoolean("Holidays.Enable", false)) {
            if (!activeHolidays.isEmpty()) {
                plugin.getLogger().info("[Holiday] ✓ Active Holiday: " + displayNames(activeHolidays));
            } else {
                plugin.getLogger().info("[Holiday] No active holidays for current date: " + getCurrentDate());
            }
        } else {
            plugin.getLogger().info("[Holiday] Holiday system is disabled in config");
        }
    }

    private void loadHolidaysConfig() {
        holidaysConfig = null;
        holidayZone = clock.getZone();
        try {
            File holidaysFile = new File(plugin.getDataFolder(), "holidays.yml");
            if (!holidaysFile.exists()) {
                plugin.saveResource("holidays.yml", false);
            }
            holidaysConfig = YamlDocument.create(holidaysFile);
            upgradeFallSchedule(holidaysFile);
            installSchedule(holidaysFile, "Christmas", ".before-christmas-pack.bak");
            installSchedule(holidaysFile, "NewYear", ".before-newyear-pack.bak");
            String zone = holidaysConfig.getString("Holidays.Timezone", "system").trim();
            if (!zone.equalsIgnoreCase("system")) {
                try {
                    holidayZone = ZoneId.of(zone);
                } catch (java.time.DateTimeException e) {
                    plugin.getLogger().warning("[Holiday] Invalid timezone '" + zone + "'; using " + holidayZone);
                }
            }
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().severe("Failed to load holidays.yml: " + e.getMessage());
        }
    }

    /** Upgrade old installed packs once; preserve later edits and explicit opt-outs. */
    private void upgradeFallSchedule(File file) throws IOException {
        if (holidaysConfig.getInt("Holidays.Fall-Pack-Revision", 0) >= 1) return;
        backupConfig(file, ".before-fall-pack.bak");
        boolean newEvent = !holidaysConfig.contains("Holidays.Thanksgiving");
        if (newEvent) {
            holidaysConfig.set("Holidays.Thanksgiving.Start-Date", "11/01");
            holidaysConfig.set("Holidays.Thanksgiving.End-Date", "12/05");
            holidaysConfig.set("Holidays.Thanksgiving.Description", "Thanksgiving and fall decorations");
            List<String> events = new ArrayList<>(holidaysConfig.getStringList("Holidays.List"));
            if (events.stream().noneMatch("Thanksgiving"::equalsIgnoreCase)) events.add("Thanksgiving");
            holidaysConfig.set("Holidays.List", events);
        } else if ("11/01".equals(holidaysConfig.getString("Holidays.Thanksgiving.Start-Date"))
                && "11/30".equals(holidaysConfig.getString("Holidays.Thanksgiving.End-Date"))) {
            // The original bundled fall schedule ended in November.
            holidaysConfig.set("Holidays.Thanksgiving.End-Date", "12/05");
        }
        holidaysConfig.set("Holidays.Fall-Pack-Revision", 1);
        holidaysConfig.save();
        plugin.getLogger().info("[Holiday] Updated installed fall schedule; original saved as "
                + file.getName() + ".before-fall-pack.bak");
    }

    private void installSchedule(File file, String name, String backupSuffix) throws IOException {
        String path = "Holidays." + name;
        String revisionKey = path + "-Pack-Revision";
        if (holidaysConfig.getInt(revisionKey, 0) >= 1) return;

        backupConfig(file, backupSuffix);
        if (!holidaysConfig.contains(path)) {
            try (InputStream resource = plugin.getResource("holidays.yml")) {
                if (resource == null) throw new IOException("Missing bundled holidays.yml");
                Section defaults = YamlDocument.create(resource).getSection(path);
                if (defaults == null) throw new IOException("Missing bundled schedule for " + name);
                for (String key : defaults.getRoutesAsStrings(false)) {
                    holidaysConfig.set(path + "." + key, defaults.get(key));
                }
            }
            List<String> events = new ArrayList<>(holidaysConfig.getStringList("Holidays.List"));
            if (events.stream().noneMatch(name::equalsIgnoreCase)) events.add(name);
            holidaysConfig.set("Holidays.List", events);
        }
        holidaysConfig.set(revisionKey, 1);
        holidaysConfig.save();
        plugin.getLogger().info("[Holiday] Saved " + name + " pack configuration. Previous settings are in "
                + file.getName() + backupSuffix);
    }

    private static void backupConfig(File file, String suffix) throws IOException {
        Path backup = file.toPath().resolveSibling(file.getName() + suffix);
        if (file.exists() && !Files.exists(backup)) Files.copy(file.toPath(), backup);
    }

    private void upgradeFallMappings(String holidayName, File file, YamlDocument config) throws IOException {
        if (!holidayName.equalsIgnoreCase("Thanksgiving") || config.getInt("Fall-Pack-Revision", 0) >= 1) return;
        try (InputStream resource = plugin.getResource("holidays/thanksgiving.yml")) {
            if (resource == null) return;
            YamlDocument defaults = YamlDocument.create(resource);
            backupConfig(file, ".before-fall-pack.bak");
            for (String route : defaults.getRoutesAsStrings(true)) {
                Object value = defaults.get(route);
                if (value instanceof Section || config.contains(route)) continue;
                // A custom unconditional chicken/pig head overrides bundled weapon rules.
                if (route.startsWith("Weapon-Mobs.")) {
                    String mob = route.split("\\.")[1];
                    if (config.contains("Mobs." + mob)) continue;
                }
                config.set(route, value);
            }
            config.set("Fall-Pack-Revision", 1);
            config.save();
        }
    }

    private void upgradeChristmasMappings(String holidayName, File file, YamlDocument config) throws IOException {
        String revisionKey = "Christmas-Pack-Revision";
        if (!holidayName.equalsIgnoreCase("Christmas")) return;
        int revision = config.getInt(revisionKey, 0);
        int latestRevision = EARLIER_CHRISTMAS_MOBS.size() + 1;
        if (revision >= latestRevision) return;
        if (revision < 2 && !hasBundledChristmasMapping(config, EARLIER_CHRISTMAS_MOBS.getFirst())) return;

        // 5.4.15 added the revision 6 mappings while saving the installed marker as 5.
        if (revision == 5) {
            Path backup = file.toPath().resolveSibling(file.getName() + ".before-christmas-revision-6.bak");
            if (hasBundledChristmasMapping(config, EARLIER_CHRISTMAS_MOBS.get(5))
                    || (Files.isRegularFile(backup) && Files.mismatch(file.toPath(), backup) >= 0)) {
                revision = 6;
            }
        }

        List<String> previouslyOffered = EARLIER_CHRISTMAS_MOBS.stream()
                .limit(Math.max(1, revision)).flatMap(List::stream).toList();
        try (InputStream resource = plugin.getResource("holidays/christmas.yml")) {
            if (resource == null) return;
            Section defaults = YamlDocument.create(resource).getSection("Mobs");
            String backupSuffix = revision < 2 ? ".before-christmas-expansion.bak"
                    : ".before-christmas-revision-" + (revision + 1) + ".bak";
            backupConfig(file, backupSuffix);
            for (String mob : defaults.getRoutesAsStrings(false)) {
                String route = "Mobs." + mob;
                if (previouslyOffered.contains(mob) || config.contains(route)
                        || config.contains("Weapon-Mobs." + mob)) continue;
                config.set(route, defaults.getString(mob));
            }
            config.set(revisionKey, latestRevision);
            config.save();
        }
    }

    private static boolean hasBundledChristmasMapping(YamlDocument config, List<String> mobs) {
        return mobs.stream().anyMatch(mob ->
                (mob + "_CHRISTMAS").equalsIgnoreCase(config.getString("Mobs." + mob, "")));
    }

    /**
     * Extracts all holiday config files from the JAR on plugin startup
     * This ensures config files are visible to server admins
     */
    private void extractHolidayConfigs() {
        if (holidaysConfig == null) {
            return;
        }

        // Create holidays directory if it doesn't exist
        File holidaysDir = new File(plugin.getDataFolder(), "holidays");
        if (!holidaysDir.exists()) {
            holidaysDir.mkdirs();
        }

        // Get the list of holidays from config
        List<String> holidays = holidaysConfig.getStringList("Holidays.List");

        for (String holidayName : holidays) {
            if (!isValidHolidayName(holidayName)) {
                plugin.getLogger().warning("[Holiday] Invalid holiday name: " + holidayName);
                continue;
            }
            String fileName = "holidays/" + holidayName.toLowerCase(Locale.ROOT) + ".yml";
            File holidayFile = new File(plugin.getDataFolder(), fileName);

            // Only extract if file doesn't exist (don't overwrite customizations)
            if (!holidayFile.exists()) {
                try {
                    plugin.saveResource(fileName, false);
                    if (plugin.getConfiguration().getBoolean("Config.Debug", false)) {
                        plugin.getLogger().info("Extracted holiday config: " + fileName);
                    }
                } catch (Exception e) {
                    plugin.getLogger().warning("Could not extract holiday config " + fileName + ": " + e.getMessage());
                }
            }
        }
    }

    private YamlDocument loadHolidayConfig(String holidayName) {
        if (!isValidHolidayName(holidayName)) return null;
        if (holidayConfigs.containsKey(holidayName)) {
            return holidayConfigs.get(holidayName);
        }

        try {
            String fileName = "holidays/" + holidayName.toLowerCase(Locale.ROOT) + ".yml";
            File holidayFile = new File(plugin.getDataFolder(), fileName);

            if (!holidayFile.exists()) {
                // Create holidays directory if it doesn't exist
                File holidaysDir = new File(plugin.getDataFolder(), "holidays");
                if (!holidaysDir.exists()) {
                    holidaysDir.mkdirs();
                }
                plugin.saveResource(fileName, false);
            }

            YamlDocument config = YamlDocument.create(holidayFile);
            upgradeFallMappings(holidayName, holidayFile, config);
            upgradeChristmasMappings(holidayName, holidayFile, config);
            holidayConfigs.put(holidayName, config);
            return config;
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().severe("Failed to load " + holidayName + ".yml: " + e.getMessage());
            holidayConfigs.put(holidayName, null);
            return null;
        }
    }

    public synchronized void checkActiveHoliday() {
        checkActiveHoliday(false);
    }

    public synchronized void checkActiveHoliday(boolean forceRecheck) {
        if (forceRecheck) {
            holidayConfigs.clear();
            loadHolidaysConfig();
            extractHolidayConfigs();
            lastCheckedDate = null;
        }
        // If a holiday is forced for testing, use that
        if (forcedHoliday != null) {
            activeHolidays = List.of(forcedHoliday);
            return;
        }

        LocalDate today = getCurrentDate();

        // Only check once per day for performance (unless forced)
        if (!forceRecheck && lastCheckedDate != null && lastCheckedDate.equals(today)) {
            return;
        }

        lastCheckedDate = today;
        activeHolidays = List.of();

        // Always log the date being checked
        plugin.getLogger().info("[Holiday] Checking for active holidays on date: " + today.format(DateTimeFormatter.ofPattern("yyyy-MM-dd (EEEE)")));

        if (!isEnabled()) {
            plugin.getLogger().warning("[Holiday] Holiday system is DISABLED in holidays.yml - Set 'Holidays.Enable: true' to enable");
            return;
        }

        List<String> holidays = holidaysConfig.getStringList("Holidays.List");
        plugin.getLogger().info("[Holiday] Checking " + holidays.size() + " configured holiday(s)...");

        // Overlay only controls display order. Every in-range collection can supply drops.
        List<String> overlays = new ArrayList<>();
        List<String> ordinary = new ArrayList<>();
        for (String holidayName : holidays) {
            boolean overlay = holidaysConfig.getBoolean("Holidays." + holidayName + ".Overlay", false);
            String startDateStr = holidaysConfig.getString("Holidays." + holidayName + ".Start-Date");
            String endDateStr = holidaysConfig.getString("Holidays." + holidayName + ".End-Date");

            if (startDateStr == null || endDateStr == null) {
                plugin.getLogger().warning("[Holiday] " + holidayName + " is missing Start-Date or End-Date in holidays.yml!");
                continue;
            }

            try {
                // Parse dates in MM/DD format
                MonthDay startDate = parseDate(startDateStr);
                MonthDay endDate = parseDate(endDateStr);
                MonthDay currentDate = MonthDay.from(today);

                plugin.getLogger().info("[Holiday]   - " + holidayName + ": " + startDateStr + " to " + endDateStr + " (" + startDate + " to " + endDate + ")");

                boolean afterStart = currentDate.compareTo(startDate) >= 0;
                boolean beforeEnd = currentDate.compareTo(endDate) <= 0;
                boolean inRange = endDate.isBefore(startDate)
                        ? afterStart || beforeEnd : afterStart && beforeEnd;

                plugin.getLogger().info("[Holiday]     Match: " + (inRange ? "YES ✓" : "NO"));

                if (inRange) {
                    if (loadHolidayConfig(holidayName) == null) continue;
                    if (overlay) overlays.add(holidayName);
                    else ordinary.add(holidayName);
                    plugin.getLogger().info("[Holiday] ════════════════════════════════════════");
                    plugin.getLogger().info("[Holiday] ✓ ACTIVATED: " + holidayName);
                    plugin.getLogger().info("[Holiday] ✓ Date Range: " + startDateStr + " - " + endDateStr);
                    plugin.getLogger().info("[Holiday] Configured mob mappings will use holiday heads (timezone: " + holidayZone + ")");
                    plugin.getLogger().info("[Holiday] ════════════════════════════════════════");
                }
            } catch (Exception e) {
                plugin.getLogger().warning("[Holiday] ✗ Invalid date format for " + holidayName + ": " + e.getMessage());
                plugin.getLogger().warning("[Holiday]   Start: '" + startDateStr + "', End: '" + endDateStr + "'");
                plugin.getLogger().warning("[Holiday]   Expected format: MM/DD (e.g., 10/01 for October 1st)");
            }
        }

        overlays.addAll(ordinary);
        activeHolidays = overlays.stream().distinct().toList();
        if (activeHolidays.isEmpty()) {
            plugin.getLogger().info("[Holiday] No active holidays found for current date");
        }
    }

    public synchronized boolean isHolidayActive() {
        checkActiveHoliday();
        return !activeHolidays.isEmpty();
    }

    public synchronized String getActiveHoliday() {
        checkActiveHoliday();
        return activeHolidays.isEmpty() ? null : activeHolidays.getFirst();
    }

    public synchronized List<String> getActiveHolidays() {
        checkActiveHoliday();
        return activeHolidays;
    }

    public synchronized List<String> getConfiguredHolidays() {
        return holidaysConfig == null ? List.of() : List.copyOf(holidaysConfig.getStringList("Holidays.List"));
    }

    public static String displayNames(List<String> holidays) {
        return String.join(" + ", holidays.stream()
                .map(name -> name.equalsIgnoreCase("NewYear") ? "New Year" : name).toList());
    }

    public synchronized EntityHead getHolidayHead(EntityType entityType, EntityHead defaultHead) {
        return getHolidayHead(entityType, defaultHead, null, 0);
    }

    /** Stable preview for availability checks. Only successful kills draw a random index. */
    public synchronized EntityHead getHolidayHead(EntityType entityType, EntityHead defaultHead,
                                                  String weapon, int fireAspect) {
        List<EntityHead> choices = choicesForKill(entityType, weapon, fireAspect);
        return choices.isEmpty() ? defaultHead : choices.getFirst();
    }

    public EntityHead rollHolidayHead(EntityType type, String weapon, int fireAspect) {
        return rollHolidayHead(type, weapon, fireAspect, ThreadLocalRandom.current()::nextInt);
    }

    synchronized EntityHead rollHolidayHead(EntityType type, String weapon, int fireAspect,
                                             IntUnaryOperator chooseIndex) {
        List<EntityHead> choices = choicesForKill(type, weapon, fireAspect);
        if (choices.isEmpty()) return null;
        EntityHead chosen = choices.size() == 1 ? choices.getFirst() : choices.get(chooseIndex.applyAsInt(choices.size()));
        if (plugin.getConfiguration().getBoolean("Config.Debug", false)) {
            plugin.getLogger().info("Using holiday head " + chosen.name() + " for " + type.name());
        }
        return chosen;
    }

    private List<EntityHead> choicesForKill(EntityType type, String weapon, int fireAspect) {
        checkActiveHoliday();
        String rule = fireAspect > 0 ? "Fire-Aspect"
                : weapon != null && weapon.endsWith("_SWORD") ? "Sword"
                : weapon != null && weapon.endsWith("_AXE") ? "Axe" : null;
        return choicesForRule(type, rule);
    }

    // Resolve each holiday independently. A weapon-specific mapping replaces that
    // holiday's base mapping. Repeated mappings cannot give a design extra weight.
    private List<EntityHead> choicesForRule(EntityType type, String rule) {
        if (activeHolidays.isEmpty()) return List.of();
        List<EntityHead> choices = new ArrayList<>(activeHolidays.size());
        for (String holiday : activeHolidays) {
            YamlDocument config = loadHolidayConfig(holiday);
            if (config == null) continue;
            String name = config.getString("Mobs." + type.name());
            if (rule != null) {
                name = config.getString("Weapon-Mobs." + type.name() + "." + rule, name);
            }
            if (name == null) continue;
            try {
                EntityHead head = EntityHead.valueOf(name);
                if (head.isDropEnabled() && !choices.contains(head)) choices.add(head);
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning("Invalid holiday head name: " + name + " for " + type.name());
            }
        }
        return choices;
    }

    /** Conditional shares for the menu, evaluated without consuming any randomness. */
    public record SharedChance(EntityType mob, String condition, int count) {}

    public synchronized Map<EntityHead, List<SharedChance>> getSharedChances() {
        checkActiveHoliday();
        if (activeHolidays.size() < 2) return Map.of();
        Map<EntityHead, List<SharedChance>> result = new EnumMap<>(EntityHead.class);
        YamlDocument settings = plugin.getConfiguration();
        for (EntityType type : EntityType.values()) {
            if (!settings.getBoolean(type.name() + ".Drop", false)) continue;
            List<EntityHead> normal = choicesForRule(type, null);
            // EntityDeath records the killing weapon only for these two mobs.
            boolean conditional = false;
            if (type == EntityType.CHICKEN || type == EntityType.PIG) {
                for (String rule : List.of("Sword", "Axe", "Fire-Aspect")) {
                    List<EntityHead> choices = choicesForRule(type, rule);
                    if (!choices.equals(normal)) {
                        conditional = true;
                        addShares(result, type, rule, choices);
                    }
                }
            }
            addShares(result, type, conditional ? "Other" : "", normal);
        }
        return result;
    }

    private static void addShares(Map<EntityHead, List<SharedChance>> result, EntityType type,
                                  String condition, List<EntityHead> choices) {
        if (choices.size() < 2) return;
        SharedChance share = new SharedChance(type, condition, choices.size());
        for (EntityHead head : choices) {
            result.computeIfAbsent(head, ignored -> new ArrayList<>()).add(share);
        }
    }

    public synchronized void reload() {
        holidayConfigs.clear();
        activeHolidays = List.of();
        lastCheckedDate = null;
        forcedHoliday = null;
        loadHolidaysConfig();
        extractHolidayConfigs();
        checkActiveHoliday();
    }

    /**
     * Force a specific holiday to be active (for testing)
     */
    public synchronized void forceHoliday(String holidayName) {
        String configuredName = holidaysConfig == null ? null : holidaysConfig.getStringList("Holidays.List").stream()
                .filter(name -> name.equalsIgnoreCase(holidayName)).findFirst().orElse(null);
        if (configuredName == null || loadHolidayConfig(configuredName) == null) {
            throw new IllegalArgumentException("Unknown holiday or missing mapping file. Check Holidays.List and holidays/<name>.yml.");
        }
        forcedHoliday = configuredName;
        activeHolidays = List.of(configuredName);
        lastCheckedDate = null; // Clear cache
        plugin.getLogger().info("[Holiday] Forced holiday: " + holidayName);
    }

    /**
     * Clear forced holiday and return to normal date-based detection
     */
    public synchronized void clearForcedHoliday() {
        forcedHoliday = null;
        lastCheckedDate = null; // Force recheck
        checkActiveHoliday();
        plugin.getLogger().info("[Holiday] Cleared forced holiday, using date-based detection");
    }

    public synchronized boolean isEnabled() {
        return holidaysConfig != null && holidaysConfig.getBoolean("Holidays.Enable", false);
    }

    public synchronized LocalDate getCurrentDate() {
        return LocalDate.now(clock.withZone(holidayZone));
    }

    public synchronized String getTimezone() {
        return holidayZone.getId();
    }

    private static boolean isValidHolidayName(String name) {
        return name != null && name.matches("[A-Za-z0-9_-]+");
    }

    private static MonthDay parseDate(String value) {
        String date = value.trim();
        if (!date.matches("\\d{1,2}/\\d{1,2}")) {
            throw new IllegalArgumentException("Expected MM/DD");
        }
        String[] parts = date.split("/");
        return MonthDay.of(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]));
    }
}
