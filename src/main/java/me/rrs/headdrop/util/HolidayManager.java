package me.rrs.headdrop.util;

import dev.dejvokep.boostedyaml.YamlDocument;
import me.rrs.headdrop.HeadDrop;
import me.rrs.headdrop.database.EntityHead;
import org.bukkit.entity.EntityType;

import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.time.Clock;
import java.time.MonthDay;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;

public class HolidayManager {
    private final HeadDrop plugin;
    private final Clock clock;
    private ZoneId holidayZone;
    private YamlDocument holidaysConfig;
    private final Map<String, YamlDocument> holidayConfigs = new HashMap<>();
    private String currentActiveHoliday = null;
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
            if (currentActiveHoliday != null) {
                plugin.getLogger().info("[Holiday] ✓ Active Holiday: " + currentActiveHoliday);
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
            currentActiveHoliday = forcedHoliday;
            return;
        }

        LocalDate today = getCurrentDate();

        // Only check once per day for performance (unless forced)
        if (!forceRecheck && lastCheckedDate != null && lastCheckedDate.equals(today)) {
            return;
        }

        lastCheckedDate = today;
        currentActiveHoliday = null;

        // Always log the date being checked
        plugin.getLogger().info("[Holiday] Checking for active holidays on date: " + today.format(DateTimeFormatter.ofPattern("yyyy-MM-dd (EEEE)")));

        if (!isEnabled()) {
            plugin.getLogger().warning("[Holiday] Holiday system is DISABLED in holidays.yml - Set 'Holidays.Enable: true' to enable");
            return;
        }

        List<String> holidays = holidaysConfig.getStringList("Holidays.List");
        plugin.getLogger().info("[Holiday] Checking " + holidays.size() + " configured holiday(s)...");

        for (String holidayName : holidays) {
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
                    currentActiveHoliday = holidayName;
                    plugin.getLogger().info("[Holiday] ════════════════════════════════════════");
                    plugin.getLogger().info("[Holiday] ✓ ACTIVATED: " + holidayName);
                    plugin.getLogger().info("[Holiday] ✓ Date Range: " + startDateStr + " - " + endDateStr);
                    plugin.getLogger().info("[Holiday] Configured mob mappings will use holiday heads (timezone: " + holidayZone + ")");
                    plugin.getLogger().info("[Holiday] ════════════════════════════════════════");
                    break;
                }
            } catch (Exception e) {
                plugin.getLogger().warning("[Holiday] ✗ Invalid date format for " + holidayName + ": " + e.getMessage());
                plugin.getLogger().warning("[Holiday]   Start: '" + startDateStr + "', End: '" + endDateStr + "'");
                plugin.getLogger().warning("[Holiday]   Expected format: MM/DD (e.g., 10/01 for October 1st)");
            }
        }

        // Log if no holiday is active
        if (currentActiveHoliday == null) {
            plugin.getLogger().info("[Holiday] No active holidays found for current date");
        }
    }

    public synchronized boolean isHolidayActive() {
        checkActiveHoliday();
        return currentActiveHoliday != null;
    }

    public synchronized String getActiveHoliday() {
        checkActiveHoliday();
        return currentActiveHoliday;
    }

    public synchronized EntityHead getHolidayHead(EntityType entityType, EntityHead defaultHead) {
        if (!isHolidayActive()) {
            return defaultHead;
        }

        YamlDocument holidayConfig = loadHolidayConfig(currentActiveHoliday);
        if (holidayConfig == null) {
            return defaultHead;
        }

        String entityName = entityType.name();
        String holidayHeadName = holidayConfig.getString("Mobs." + entityName);

        if (holidayHeadName == null) {
            // This mob doesn't have a holiday variant, return default
            return defaultHead;
        }

        try {
            EntityHead holidayHead = EntityHead.valueOf(holidayHeadName);

            if (plugin.getConfiguration().getBoolean("Config.Debug", false)) {
                plugin.getLogger().info("Using holiday head " + holidayHeadName + " for " + entityName);
            }

            return holidayHead;
        } catch (IllegalArgumentException e) {
            plugin.getLogger().warning("Invalid holiday head name: " + holidayHeadName + " for " + entityName);
            return defaultHead;
        }
    }

    public synchronized void reload() {
        holidayConfigs.clear();
        currentActiveHoliday = null;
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
        currentActiveHoliday = configuredName;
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
