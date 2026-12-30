package me.rrs.headdrop.listener;

import dev.dejvokep.boostedyaml.YamlDocument;
import me.clip.placeholderapi.PlaceholderAPI;
import me.rrs.headdrop.HeadDrop;
import me.rrs.headdrop.api.HeadDropAPI;
import me.rrs.headdrop.api.HeadDropEvent;
import me.rrs.headdrop.database.EntityHead;
import me.rrs.headdrop.hook.WorldGuardSupport;
import me.rrs.headdrop.util.Embed;
import me.rrs.headdrop.util.HolidayManager;
import me.rrs.headdrop.util.ItemUtils;
import me.rrs.headdrop.util.SkullCreator;
import org.bukkit.Bukkit;
import org.bukkit.Keyed;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.inventory.ItemStack;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.stream.IntStream;


public class EntityDeath implements Listener {

    private final YamlDocument config = HeadDrop.getInstance().getConfiguration();
    private final Map<EntityType, Consumer<EntityDeathEvent>> entityActions = new EnumMap<>(EntityType.class);
    private final ItemUtils itemUtils = new ItemUtils();
    private final List<String> loreList;
    private final Set<UUID> spawnerSpawnedMobs = new HashSet<>();
    private final boolean worldGuardEnabled;
    private HolidayManager holidayManager;

    private static final Enchantment LOOTING_ENCHANTMENT =
            Enchantment.LOOTING != null ? Enchantment.LOOTING :
                    Enchantment.getByName("LOOT_BONUS_MOBS"); // Legacy support

    public EntityDeath() {
        this.loreList = config.getStringList("Lores");
        this.holidayManager = HeadDrop.getInstance().getHolidayManager();
        populateEntityActions();
        this.worldGuardEnabled = Bukkit.getPluginManager().isPluginEnabled("WorldGuard");
        HeadDropAPI.integrateWithEntityDeath(this);
    }

    /**
     * Wraps a head supplier to check for active holidays and return holiday variant if available
     */
    private Supplier<ItemStack> wrapWithHolidayCheck(EntityType entityType, Supplier<ItemStack> defaultSupplier) {
        return () -> {
            if (holidayManager != null && holidayManager.isHolidayActive()) {
                // Get the default head first
                EntityHead defaultHead = getEntityHeadFromSupplier(defaultSupplier);

                // Check if there's a holiday variant
                EntityHead holidayHead = holidayManager.getHolidayHead(entityType, defaultHead);

                // If a holiday head was found, use it; otherwise use default
                if (holidayHead != null && holidayHead != defaultHead) {
                    return holidayHead.getSkull();
                }
            }
            return defaultSupplier.get();
        };
    }

    /**
     * Helper method to extract EntityHead from a supplier (for holiday checking)
     * Returns null if the supplier doesn't provide an EntityHead
     */
    private EntityHead getEntityHeadFromSupplier(Supplier<ItemStack> supplier) {
        // This is a workaround since we can't easily extract the EntityHead from lambda
        // We'll return null and let HolidayManager handle it
        return null;
    }

    private void updateDatabase(Player player, int point) {
        if (!config.getBoolean("Database.Enable")) {
            return;
        }

        HeadDrop plugin = HeadDrop.getInstance();
        String uuid = player.getUniqueId().toString();
        String name = player.getName();
        boolean useUuid = config.getBoolean("Database.Online");
        Bukkit.getAsyncScheduler().runNow(plugin, task ->
                plugin.getDatabase().addHeadPoints(uuid, name, point, useUuid));
    }

    // ---------------------------------------------------------------------
    // Diagnostics: Config.Debug logs the drop pipeline for EVERY entity;
    // Config.Debug-Player-Drops logs it for player deaths only.
    // ---------------------------------------------------------------------
    private boolean shouldDebug(EntityType type) {
        return config.getBoolean("Config.Debug", false)
                || (type == EntityType.PLAYER && config.getBoolean("Config.Debug-Player-Drops", true));
    }

    private void debug(EntityType type, String message) {
        if (shouldDebug(type)) {
            HeadDrop.getInstance().getLogger().info("[Drop:" + type + "] " + message);
        }
    }

    private void debugBlocked(EntityType type, String reason) {
        if (shouldDebug(type)) {
            HeadDrop.getInstance().getLogger().warning("[Drop:" + type + "] BLOCKED: " + reason);
        }
    }

    /**
     * Returns the registry key path of a mob variant, e.g. "tabby", "temperate", "british_shorthair", "armorer".
     * Cat.Type, Frog.Variant, Villager.Profession, Wolf.Variant, ... are registry-backed {@link Keyed} objects on
     * modern Paper, so their toString() is NOT the constant name. Never throws; returns "" for null.
     */
    static String variantKey(Object variant) {
        if (variant == null) return "";
        if (variant instanceof Keyed keyed) {
            return keyed.getKey().getKey().toLowerCase(Locale.ROOT);
        }
        String raw = variant.toString();
        int slash = raw.indexOf(" / minecraft:");
        if (slash >= 0) {
            int start = slash + " / minecraft:".length();
            int end = raw.indexOf(']', start);
            if (end > start) return raw.substring(start, end).toLowerCase(Locale.ROOT);
        }
        return raw.toLowerCase(Locale.ROOT);
    }

    private double getLootingLevel(ItemStack item) {
        return item.getEnchantmentLevel(LOOTING_ENCHANTMENT);
    }

    private void sendEmbedMessage(Player killer, LivingEntity entity) {
        if (!config.getBoolean("Bot.Enable") || killer == null) {
            return;
        }

        String killerName = killer.getName();
        String mobName = entity.getName();

        String title = config.getString("Bot.Title", "")
                .replace("{KILLER}", killerName)
                .replace("{MOB}", mobName)
                .replace("{WEAPON}", killer.getInventory().getItemInMainHand().getType().toString());
        String description = config.getString("Bot.Description", "")
                .replace("{KILLER}", killerName)
                .replace("{MOB}", mobName)
                .replace("{WEAPON}", killer.getInventory().getItemInMainHand().getType().toString());
        String footer = config.getString("Bot.Footer", "")
                .replace("{KILLER}", killerName)
                .replace("{MOB}", mobName)
                .replace("{WEAPON}", killer.getInventory().getItemInMainHand().getType().toString());

        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            title = PlaceholderAPI.setPlaceholders(killer, title);
            description = PlaceholderAPI.setPlaceholders(killer, description);
            footer = PlaceholderAPI.setPlaceholders(killer, footer);
        }

        final String finalTitle = title;
        final String finalDescription = description;
        final String finalFooter = footer;

        Bukkit.getScheduler().runTaskAsynchronously(HeadDrop.getInstance(), () -> {
            new Embed().msg(finalTitle, finalDescription, finalFooter);
        });
    }

    @EventHandler
    public void onEntitySpawn(CreatureSpawnEvent event) {
        if (config.getBoolean("Config.Nerf-Spawner")
                && event.getSpawnReason() == CreatureSpawnEvent.SpawnReason.SPAWNER) {
            spawnerSpawnedMobs.add(event.getEntity().getUniqueId());
        }
    }

    private static final String HOLIDAY_WEAPON = "headdrop-holiday-weapon";
    private record HolidayWeapon(UUID player, String material, int fireAspect) {}

    // Entity metadata expires with the entity; no global map of living mobs is retained.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void recordHolidayWeapon(org.bukkit.event.entity.EntityDamageByEntityEvent event) {
        if (event.getEntityType() != EntityType.CHICKEN && event.getEntityType() != EntityType.PIG) return;
        if (event.getFinalDamage() <= 0) return;
        if (event.getDamager() instanceof Player player) {
            ItemStack weapon = player.getInventory().getItemInMainHand();
            event.getEntity().setMetadata(HOLIDAY_WEAPON, new org.bukkit.metadata.FixedMetadataValue(
                    HeadDrop.getInstance(), new HolidayWeapon(player.getUniqueId(), weapon.getType().name(),
                    weapon.getEnchantmentLevel(Enchantment.FIRE_ASPECT))));
        } else {
            // Projectiles and other attackers must not inherit an earlier melee weapon.
            event.getEntity().removeMetadata(HOLIDAY_WEAPON, HeadDrop.getInstance());
        }
    }

    private HolidayWeapon getHolidayWeapon(LivingEntity entity, Player killer) {
        for (org.bukkit.metadata.MetadataValue value : entity.getMetadata(HOLIDAY_WEAPON)) {
            if (value.getOwningPlugin() == HeadDrop.getInstance()
                    && value.value() instanceof HolidayWeapon hit && killer != null
                    && hit.player().equals(killer.getUniqueId())) return hit;
        }
        return new HolidayWeapon(null, "AIR", 0);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void entityDropHeadEvent(EntityDeathEvent event) {
        LivingEntity entity = event.getEntity();
        Player killer = entity.getKiller();
        EntityType type = event.getEntityType();

        debug(type, "Processing death of '" + entity.getName() + "' | killer: " + (killer != null ? killer.getName() : "null/environment"));

        if (!config.getBoolean(type + ".Drop")) {
            debugBlocked(type, "'" + type + ".Drop' is false (or the section is missing) in config.yml");
            return;
        }

        if (spawnerSpawnedMobs.remove(entity.getUniqueId())) {
            debugBlocked(type, "entity was spawned from a spawner (Nerf-Spawner enabled)");
            return;
        }

        if (!isDropAllowed(entity, killer)) {
            return; // isDropAllowed() logs the specific reason
        }

        if (worldGuardEnabled && !WorldGuardSupport.canDrop(entity.getLocation())) {
            debugBlocked(type, "WorldGuard region at " + entity.getLocation() + " does not allow HeadDrop (set the 'HeadDrop' flag to ALLOW)");
            return;
        }

        double lootBonus = 0;
        boolean enableLooting = config.getBoolean("Config.Enable-Looting");
        boolean enablePermChance = config.getBoolean("Config.Enable-Perm-Chance");

        if (killer != null) {
            if (enableLooting) {
                lootBonus += getLootingLevel(killer.getInventory().getItemInMainHand());
            }
            if (enablePermChance) {
                int permBonus = IntStream.rangeClosed(1, 100)
                        .filter(i -> killer.hasPermission("headdrop.chance" + i))
                        .max()
                        .orElse(0);
                lootBonus += permBonus;
            }
        }

        debug(type, "Loot bonus: " + lootBonus + "% (looting=" + enableLooting + ", permChance=" + enablePermChance + ")");

        Consumer<EntityDeathEvent> action = entityActions.get(entity.getType());
        if (action == null) {
            debugBlocked(type, "no drop handler registered for this entity type");
            return;
        }
        ActionContext.setLootBonus(lootBonus);
        try {
            action.accept(event);
        } finally {
            ActionContext.clearLootBonus();
        }
    }

    private boolean isDropAllowed(LivingEntity entity, Player killer) {
        EntityType type = entity.getType();

        // Baby mob check
        if (!config.getBoolean("Config.Baby-HeadDrop")
                && entity instanceof Ageable ageable
                && !ageable.isAdult()) {
            debugBlocked(type, "baby mob and Config.Baby-HeadDrop is false");
            return false;
        }

        // Weapon requirement check
        if (config.getBoolean("Require-Weapon.Enable")) {
            List<String> requiredWeapons = config.getStringList("Require-Weapon.Weapons");

            if (requiredWeapons == null || requiredWeapons.isEmpty()) {
                debugBlocked(type, "Require-Weapon is enabled but the weapons list is empty");
                return false;
            }
            if (killer == null) {
                debugBlocked(type, "Require-Weapon is enabled but killer is null (environmental death)");
                return false;
            }

            ItemStack weapon = killer.getInventory().getItemInMainHand();
            String weaponName = weapon.getType().name();
            boolean weaponAllowed = requiredWeapons.stream()
                    .filter(Objects::nonNull)
                    .map(String::toUpperCase)
                    .anyMatch(weaponName::equals);

            if (!weaponAllowed) {
                debugBlocked(type, "killer weapon '" + weaponName + "' is not in Require-Weapon.Weapons");
            }
            return weaponAllowed;
        }

        // Killer requirement check
        if (config.getBoolean("Config.Require-Killer-Player") && killer == null) {
            debugBlocked(type, "Config.Require-Killer-Player is true but killer is null (environmental death)");
            return false;
        }

        // Permission check
        if (killer == null) {
            debugBlocked(type, "killer is null (cannot check 'headdrop.killer' permission)");
            return false;
        }
        if (!killer.hasPermission("headdrop.killer")) {
            debugBlocked(type, "killer '" + killer.getName() + "' lacks the 'headdrop.killer' permission");
            return false;
        }

        // World blacklist check
        if (config.getStringList("Config.Disable-Worlds").contains(entity.getWorld().getName())) {
            debugBlocked(type, "world '" + entity.getWorld().getName() + "' is in Config.Disable-Worlds");
            return false;
        }

        return true;
    }

    protected void handleEntityDrop(EntityDeathEvent event, String entityType, Supplier<ItemStack> itemSupplier) {
        EntityType type = event.getEntityType();
        String configKey = entityType + ".Chance";
        double baseChanceDouble = config.getDouble(configKey, 5.0);
        float baseChance = (float) baseChanceDouble;
        float lootBonus = (float) ActionContext.getLootBonus();

        float totalChance = Math.min(baseChance + lootBonus, 100.0F);

        // Check for admin force mode
        Player killer = event.getEntity().getKiller();
        HeadDrop.ForceMode forceMode = HeadDrop.getInstance().getForceMode();
        boolean forcedDrop = false;

        if (forceMode == HeadDrop.ForceMode.ALL) {
            totalChance = 100.0F;
            forcedDrop = true;
        } else if (forceMode == HeadDrop.ForceMode.ADMIN && killer != null && (killer.isOp() || killer.hasPermission("headdrop.admin"))) {
            totalChance = 100.0F;
            forcedDrop = true;
        }

        float randomValue = ThreadLocalRandom.current().nextFloat() * 100.0F;

        debug(type, String.format("configKey='%s', base=%.2f, bonus=%.2f, forceMode=%s, forced=%b, total=%.2f, roll=%.2f, willDrop=%b",
                configKey, baseChance, lootBonus, forceMode, forcedDrop, totalChance, randomValue, randomValue <= totalChance));

        if (randomValue > totalChance) {
            debugBlocked(type, String.format("random roll failed (%.2f > %.2f)", randomValue, totalChance));
            return;
        }

        ItemStack headItem;
        try {
            // The base chance already passed. Select at most one eligible holiday design.
            HolidayWeapon hit = getHolidayWeapon(event.getEntity(), killer);
            EntityHead holidayHead = holidayManager == null ? null
                    : holidayManager.rollHolidayHead(type, hit.material(), hit.fireAspect());
            headItem = holidayHead != null ? holidayHead.getSkull() : itemSupplier.get();
        } catch (Throwable t) {
            // Always logged: a throwing supplier is a plugin defect, not a configuration choice.
            HeadDrop.getInstance().getLogger().log(Level.SEVERE,
                    "[HeadDrop] Head supplier for " + entityType + " threw an exception; no head was dropped", t);
            return;
        }
        if (headItem == null) {
            debugBlocked(type, "head supplier returned null (is '" + entityType + ".Drop' false or the config section missing?)");
            return;
        }

        HeadDropEvent headDropEvent = new HeadDropEvent(killer, event.getEntity(), headItem);
        Bukkit.getPluginManager().callEvent(headDropEvent);
        if (headDropEvent.isCancelled()) {
            debugBlocked(type, "HeadDropEvent was cancelled by another plugin");
            return;
        }

        itemUtils.addLore(headItem, loreList, killer);
        event.getDrops().add(headItem);

        debug(type, "SUCCESS: head added to drops of '" + event.getEntity().getName() + "'"
                + (killer != null ? " (killer: " + killer.getName() + ")" : ""));

        if (killer != null) {
            if (config.getBoolean("Bot.Enable")) {
                sendEmbedMessage(killer, event.getEntity());
            }
            updateDatabase(killer, config.getInt(entityType + ".Point"));
        }
    }

    public static class ActionContext {
        private static final ThreadLocal<Double> lootBonus = new ThreadLocal<>();

        public static void setLootBonus(double bonus) {
            lootBonus.set(bonus);
        }

        public static double getLootBonus() {
            Double bonus = lootBonus.get();
            return bonus != null ? bonus : 0;
        }

        public static void clearLootBonus() {
            lootBonus.remove();
        }
    }

    private void populateEntityActions() {
        try {
            entityActions.put(EntityType.PLAYER, event -> {
                handleEntityDrop(event, "PLAYER", () -> SkullCreator.createSkullWithName(event.getEntity().getName()));
            });
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        // These mobs participate only when a holiday mapping is active.
        for (EntityType vanillaType : new EntityType[] {
                EntityType.CREEPER, EntityType.SKELETON, EntityType.ZOMBIE, EntityType.WITHER_SKELETON}) {
            entityActions.put(vanillaType, event -> {
                if (holidayManager != null && holidayManager.getHolidayHead(vanillaType, null) != null) {
                    handleEntityDrop(event, vanillaType.name(), () -> null);
                }
            });
        }
        try {
            entityActions.put(EntityType.BEE, event -> handleEntityDrop(event, "BEE",
                    wrapWithHolidayCheck(EntityType.BEE, () -> {
                        Bee bee = (Bee) event.getEntity();
                        return bee.getAnger() > 0 ? EntityHead.BEE_AWARE.getSkull() : EntityHead.BEE.getSkull();
                    })));
        } catch (NoSuchFieldError | IllegalArgumentException ignored) {}

        try {
            entityActions.put(EntityType.PANDA, event -> handleEntityDrop(event, "PANDA",
                    () -> {
                        Panda panda = (Panda) event.getEntity();
                        // Use the COMBINED (visually expressed) gene. WEAK and BROWN are recessive: a panda with
                        // main=WEAK hidden=NORMAL looks and behaves like a normal panda, so getMainGene() alone
                        // wrongly handed out the sickly head.
                        Panda.Gene gene = panda.getCombinedGene();

                        // Halloween: map genes to gummy bear colours
                        if (holidayManager != null && holidayManager.isHolidayActive()) {
                            EntityHead holidayHead = holidayManager.getHolidayHead(EntityType.PANDA, null);
                            if (holidayHead != null) {
                                if (holidayHead != EntityHead.PANDA_BLUE_HALLOWEEN) return holidayHead.getSkull();
                                return switch (gene) {
                                    case BROWN -> EntityHead.PANDA_GREEN_HALLOWEEN.getSkull();  // Green gummy bear
                                    case LAZY -> EntityHead.PANDA_RED_HALLOWEEN.getSkull();     // Red gummy bear
                                    case WEAK -> EntityHead.PANDA_YELLOW_HALLOWEEN.getSkull();  // Yellow gummy bear
                                    default -> EntityHead.PANDA_BLUE_HALLOWEEN.getSkull();      // Normal, worried, playful, aggressive
                                };
                            }
                        }

                        // Non-holiday: use normal panda heads
                        return switch (gene) {
                            case BROWN -> EntityHead.PANDA_BROWN.getSkull();
                            case LAZY -> EntityHead.PANDA_LAZY.getSkull();
                            case WORRIED -> EntityHead.PANDA_WORRIED.getSkull();
                            case PLAYFUL -> EntityHead.PANDA_PLAYFUL.getSkull();
                            case WEAK -> EntityHead.PANDA_WEAK.getSkull();
                            case AGGRESSIVE -> EntityHead.PANDA_AGGRESSIVE.getSkull();
                            default -> EntityHead.PANDA.getSkull();
                        };
                    }));
        } catch (NoSuchFieldError | IllegalArgumentException ignored) {}

        try {
            entityActions.put(EntityType.MOOSHROOM, event -> handleEntityDrop(event, "MOOSHROOM",
                    () -> {
                        MushroomCow mushroomCow = (MushroomCow) event.getEntity();

                        // Check for Halloween holiday
                        if (holidayManager != null && holidayManager.isHolidayActive()) {
                            EntityHead holidayHead = holidayManager.getHolidayHead(EntityType.MOOSHROOM, null);
                            if (holidayHead != null) {
                                if (holidayHead != EntityHead.MOOSHROOM_RED_HALLOWEEN) return holidayHead.getSkull();
                                // Return color-specific basket
                                return switch (mushroomCow.getVariant()) {
                                    case RED -> EntityHead.MOOSHROOM_RED_HALLOWEEN.getSkull();
                                    case BROWN -> EntityHead.MOOSHROOM_BROWN_HALLOWEEN.getSkull();
                                };
                            }
                        }

                        // Non-holiday: use normal mooshroom variants
                        return switch (mushroomCow.getVariant()) {
                            case RED -> EntityHead.MOOSHROOM_COW_RED.getSkull();
                            case BROWN -> EntityHead.MOOSHROOM_COW_BROWN.getSkull();
                        };
                    }));
        } catch (NoSuchFieldError | IllegalArgumentException ignored) {}
        try {
            entityActions.put(EntityType.ZOMBIE_VILLAGER, event -> handleEntityDrop(event, "ZOMBIE_VILLAGER",
                    () -> {
                        ZombieVillager zombieVillager = (ZombieVillager) event.getEntity();
                        return switch (variantKey(zombieVillager.getVillagerProfession())) {
                            case "armorer" -> EntityHead.ZOMBIE_VILLAGER_ARMORER.getSkull();
                            case "butcher" -> EntityHead.ZOMBIE_VILLAGER_BUTCHER.getSkull();
                            case "cartographer" -> EntityHead.ZOMBIE_VILLAGER_CARTOGRAPHER.getSkull();
                            case "cleric" -> EntityHead.ZOMBIE_VILLAGER_CLERIC.getSkull();
                            case "farmer" -> EntityHead.ZOMBIE_VILLAGER_FARMER.getSkull();
                            case "fisherman" -> EntityHead.ZOMBIE_VILLAGER_FISHERMAN.getSkull();
                            case "fletcher" -> EntityHead.ZOMBIE_VILLAGER_FLETCHER.getSkull();
                            case "librarian" -> EntityHead.ZOMBIE_VILLAGER_LIBRARIAN.getSkull();
                            case "shepherd" -> EntityHead.ZOMBIE_VILLAGER_SHEPHERD.getSkull();
                            case "weaponsmith" -> EntityHead.ZOMBIE_VILLAGER_WEAPONSMITH.getSkull();
                            default -> EntityHead.ZOMBIE_VILLAGER_NULL.getSkull();
                        };
                    }));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {
            entityActions.put(EntityType.PARROT, event -> handleEntityDrop(event, "PARROT",
                    () -> {
                        Parrot parrot = (Parrot) event.getEntity();
                        return switch (parrot.getVariant()) {
                            case BLUE -> EntityHead.PARROT_BLUE.getSkull();
                            case CYAN -> EntityHead.PARROT_CYAN.getSkull();
                            case GRAY -> EntityHead.PARROT_GRAY.getSkull();
                            case RED -> EntityHead.PARROT_RED.getSkull();
                            case GREEN -> EntityHead.PARROT_GREEN.getSkull();
                        };
                    }));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {
            entityActions.put(EntityType.TROPICAL_FISH, event -> handleEntityDrop(event, "TROPICAL_FISH",
                    () -> {
                        TropicalFish tropicalFish = (TropicalFish) event.getEntity();
                        return switch (tropicalFish.getBodyColor()) {
                            case MAGENTA -> EntityHead.TROPICAL_FISH_MAGENTA.getSkull();
                            case LIGHT_BLUE -> EntityHead.TROPICAL_FISH_LIGHT_BLUE.getSkull();
                            case YELLOW -> EntityHead.TROPICAL_FISH_YELLOW.getSkull();
                            case PINK -> EntityHead.TROPICAL_FISH_PINK.getSkull();
                            case GRAY -> EntityHead.TROPICAL_FISH_GRAY.getSkull();
                            case LIGHT_GRAY -> EntityHead.TROPICAL_FISH_LIGHT_GRAY.getSkull();
                            case CYAN -> EntityHead.TROPICAL_FISH_CYAN.getSkull();
                            case BLUE -> EntityHead.TROPICAL_FISH_BLUE.getSkull();
                            case GREEN -> EntityHead.TROPICAL_FISH_GREEN.getSkull();
                            case RED -> EntityHead.TROPICAL_FISH_RED.getSkull();
                            case BLACK -> EntityHead.TROPICAL_FISH_BLACK.getSkull();
                            case ORANGE -> EntityHead.TROPICAL_FISH_ORANGE.getSkull();
                            default -> EntityHead.TROPICAL_FISH_ORANGE.getSkull();
                        };
                    }));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {
            entityActions.put(EntityType.TRADER_LLAMA, event -> handleEntityDrop(event, "TRADER_LLAMA",
                    () -> {
                        TraderLlama traderLlama = (TraderLlama) event.getEntity();
                        return switch (traderLlama.getColor()) {
                            case BROWN -> EntityHead.TRADER_LLAMA_BROWN.getSkull();
                            case GRAY -> EntityHead.TRADER_LLAMA_GRAY.getSkull();
                            case CREAMY -> EntityHead.TRADER_LLAMA_CREAMY.getSkull();
                            case WHITE -> EntityHead.TRADER_LLAMA_WHITE.getSkull();
                        };
                    }));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {
            entityActions.put(EntityType.LLAMA, event -> handleEntityDrop(event, "LLAMA",
                    () -> {
                        Llama llama = (Llama) event.getEntity();
                        return switch (llama.getColor()) {
                            case BROWN -> EntityHead.LLAMA_BROWN.getSkull();
                            case GRAY -> EntityHead.LLAMA_GRAY.getSkull();
                            case CREAMY -> EntityHead.LLAMA_CREAMY.getSkull();
                            case WHITE -> EntityHead.LLAMA_WHITE.getSkull();
                        };
                    }));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {
            entityActions.put(EntityType.FOX, event -> handleEntityDrop(event, "FOX",
                    () -> {
                        Fox fox = (Fox) event.getEntity();
                        return switch (fox.getFoxType()) {
                            case RED -> EntityHead.FOX.getSkull();
                            case SNOW -> EntityHead.FOX_WHITE.getSkull();
                        };
                    }));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {
            entityActions.put(EntityType.CAT, event -> handleEntityDrop(event, "CAT",
                    wrapWithHolidayCheck(EntityType.CAT, () -> {
                        Cat cat = (Cat) event.getEntity();
                        return switch (variantKey(cat.getCatType())) {
                            case "black" -> EntityHead.CAT_BLACK.getSkull();
                            case "british_shorthair" -> EntityHead.CAT_BRITISH.getSkull();
                            case "calico" -> EntityHead.CAT_CALICO.getSkull();
                            case "jellie" -> EntityHead.CAT_JELLIE.getSkull();
                            case "persian" -> EntityHead.CAT_PERSIAN.getSkull();
                            case "ragdoll" -> EntityHead.CAT_RAGDOLL.getSkull();
                            case "red" -> EntityHead.CAT_RED.getSkull();
                            case "siamese" -> EntityHead.CAT_SIAMESE.getSkull();
                            case "tabby" -> EntityHead.CAT_TABBY.getSkull();
                            case "all_black" -> EntityHead.CAT_ALL_BLACK.getSkull();
                            case "white" -> EntityHead.CAT_WHITE.getSkull();
                            default -> EntityHead.CAT_TABBY.getSkull();
                        };
                    })));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {
            entityActions.put(EntityType.AXOLOTL, event -> handleEntityDrop(event, "AXOLOTL",
                    wrapWithHolidayCheck(EntityType.AXOLOTL, () -> {
                        Axolotl axolotl = (Axolotl) event.getEntity();
                        return switch (axolotl.getVariant()) {
                            case LUCY -> EntityHead.AXOLOTL_LUCY.getSkull();
                            case BLUE -> EntityHead.AXOLOTL_BLUE.getSkull();
                            case WILD -> EntityHead.AXOLOTL_WILD.getSkull();
                            case CYAN -> EntityHead.AXOLOTL_CYAN.getSkull();
                            case GOLD -> EntityHead.AXOLOTL_GOLD.getSkull();
                        };
                    })));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {
            entityActions.put(EntityType.FROG, event -> handleEntityDrop(event, "FROG",
                    wrapWithHolidayCheck(EntityType.FROG, () -> {
                        Frog frog = (Frog) event.getEntity();
                        return switch (variantKey(frog.getVariant())) {
                            case "temperate" -> EntityHead.FROG_TEMPERATE.getSkull();
                            case "warm" -> EntityHead.FROG_WARM.getSkull();
                            case "cold" -> EntityHead.FROG_COLD.getSkull();
                            default -> EntityHead.FROG_TEMPERATE.getSkull();
                        };
                    })));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {
            entityActions.put(EntityType.HORSE, event -> handleEntityDrop(event, "HORSE",
                    () -> {
                        Horse horse = (Horse) event.getEntity();
                        return switch (horse.getColor()) {
                            case WHITE -> EntityHead.HORSE_WHITE.getSkull();
                            case CREAMY -> EntityHead.HORSE_CREAMY.getSkull();
                            case CHESTNUT -> EntityHead.HORSE_CHESTNUT.getSkull();
                            case BROWN -> EntityHead.HORSE_BROWN.getSkull();
                            case BLACK -> EntityHead.HORSE_BLACK.getSkull();
                            case GRAY -> EntityHead.HORSE_GRAY.getSkull();
                            case DARK_BROWN -> EntityHead.HORSE_DARK_BROWN.getSkull();
                        };
                    }));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {
            entityActions.put(EntityType.SHEEP, event -> handleEntityDrop(event, "SHEEP",
                    () -> {
                        Sheep sheep = (Sheep) event.getEntity();
                        return switch (sheep.getColor()) {
                            case WHITE -> EntityHead.SHEEP_WHITE.getSkull();
                            case ORANGE -> EntityHead.SHEEP_ORANGE.getSkull();
                            case MAGENTA -> EntityHead.SHEEP_MAGENTA.getSkull();
                            case LIGHT_BLUE -> EntityHead.SHEEP_LIGHT_BLUE.getSkull();
                            case YELLOW -> EntityHead.SHEEP_YELLOW.getSkull();
                            case LIME -> EntityHead.SHEEP_LIME.getSkull();
                            case PINK -> EntityHead.SHEEP_PINK.getSkull();
                            case GRAY -> EntityHead.SHEEP_GRAY.getSkull();
                            case LIGHT_GRAY -> EntityHead.SHEEP_LIGHT_GRAY.getSkull();
                            case CYAN -> EntityHead.SHEEP_CYAN.getSkull();
                            case PURPLE -> EntityHead.SHEEP_PURPLE.getSkull();
                            case BLUE -> EntityHead.SHEEP_BLUE.getSkull();
                            case BROWN -> EntityHead.SHEEP_BROWN.getSkull();
                            case GREEN -> EntityHead.SHEEP_GREEN.getSkull();
                            case RED -> EntityHead.SHEEP_RED.getSkull();
                            case BLACK -> EntityHead.SHEEP_BLACK.getSkull();
                        };
                    }));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {
            entityActions.put(EntityType.WOLF, event -> handleEntityDrop(event, "WOLF",
                    () -> {
                        Wolf wolf = (Wolf) event.getEntity();
                        String variant = variantKey(wolf.getVariant()).toUpperCase(Locale.ROOT);
                        debug(EntityType.WOLF, "variant=" + variant + " angry=" + wolf.isAngry());
                        switch (variant) {
                            case "ASHEN" -> {
                                if (wolf.isAngry()) {
                                    return EntityHead.WOLF_ASHEN_ANGRY.getSkull();
                                } else return EntityHead.WOLF_ASHEN.getSkull();
                            }
                            case "BLACK" -> {
                                if (wolf.isAngry()) {
                                    return EntityHead.WOLF_BLACK_ANGRY.getSkull();
                                } else return EntityHead.WOLF_BLACK.getSkull();
                            }
                            case "CHESTNUT" -> {
                                if (wolf.isAngry()) {
                                    return EntityHead.WOLF_CHESTNUT_ANGRY.getSkull();
                                } else return EntityHead.WOLF_CHESTNUT.getSkull();
                            }
                            case "RUSTY" -> {
                                if (wolf.isAngry()) {
                                    return EntityHead.WOLF_RUSTY_ANGRY.getSkull();
                                } else return EntityHead.WOLF_RUSTY.getSkull();
                            }
                            case "SNOWY" -> {
                                if (wolf.isAngry()) {
                                    return EntityHead.WOLF_SNOWY_ANGRY.getSkull();
                                } else return EntityHead.WOLF_SNOWY.getSkull();
                            }
                            case "SPOTTED" -> {
                                if (wolf.isAngry()) {
                                    return EntityHead.WOLF_SPOTTED_ANGRY.getSkull();
                                } else return EntityHead.WOLF_SPOTTED.getSkull();
                            }
                            case "STRIPED" -> {
                                if (wolf.isAngry()) {
                                    return EntityHead.WOLF_STRIPED_ANGRY.getSkull();
                                } else return EntityHead.WOLF_STRIPED.getSkull();
                            }
                            case "WOODS" -> {
                                if (wolf.isAngry()) {
                                    return EntityHead.WOLF_WOODS_ANGRY.getSkull();
                                } else return EntityHead.WOLF_WOODS.getSkull();
                            }
                            default -> {
                                if (wolf.isAngry()) {
                                    return EntityHead.WOLF_PALE_ANGRY.getSkull();
                                } else return EntityHead.WOLF_PALE.getSkull();
                            }
                        }
                    }));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {
            entityActions.put(EntityType.VILLAGER, event -> handleEntityDrop(event, "VILLAGER",
                    () -> {
                        Villager villager = (Villager) event.getEntity();
                        return switch (variantKey(villager.getProfession())) {
                            case "weaponsmith" -> EntityHead.VILLAGER_WEAPONSMITH.getSkull();
                            case "shepherd" -> EntityHead.VILLAGER_SHEPHERD.getSkull();
                            case "librarian" -> EntityHead.VILLAGER_LIBRARIAN.getSkull();
                            case "fletcher" -> EntityHead.VILLAGER_FLETCHER.getSkull();
                            case "fisherman" -> EntityHead.VILLAGER_FISHERMAN.getSkull();
                            case "farmer" -> EntityHead.VILLAGER_FARMER.getSkull();
                            case "cleric" -> EntityHead.VILLAGER_CLERIC.getSkull();
                            case "cartographer" -> EntityHead.VILLAGER_CARTOGRAPHER.getSkull();
                            case "butcher" -> EntityHead.VILLAGER_BUTCHER.getSkull();
                            case "armorer" -> EntityHead.VILLAGER_ARMORER.getSkull();
                            case "leatherworker" -> EntityHead.VILLAGER_LEATHERWORKER.getSkull();
                            case "mason" -> EntityHead.VILLAGER_MASON.getSkull();
                            case "toolsmith" -> EntityHead.VILLAGER_TOOLSMITH.getSkull();
                            default -> EntityHead.VILLAGER_NULL.getSkull();
                        };
                    }));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {
            entityActions.put(EntityType.RABBIT, event -> handleEntityDrop(event, "RABBIT",
                    () -> {
                        Rabbit rabbit = (Rabbit) event.getEntity();

                        // Check for Halloween holiday
                        if (holidayManager != null && holidayManager.isHolidayActive()) {
                            EntityHead holidayHead = holidayManager.getHolidayHead(EntityType.RABBIT, null);
                            if (holidayHead != null) {
                                if (holidayHead != EntityHead.RABBIT_HALLOWEEN) return holidayHead.getSkull();
                                // Special case: Killer Bunny gets special basket
                                if (rabbit.getRabbitType() == Rabbit.Type.THE_KILLER_BUNNY) {
                                    return EntityHead.KILLER_RABBIT_HALLOWEEN.getSkull();
                                }
                                // All other rabbits get chocolate bunny
                                return EntityHead.RABBIT_HALLOWEEN.getSkull();
                            }
                        }

                        // Non-holiday: use normal rabbit variants
                        return switch (rabbit.getRabbitType()) {
                            case BROWN -> EntityHead.RABBIT_BROWN.getSkull();
                            case WHITE -> EntityHead.RABBIT_WHITE.getSkull();
                            case BLACK -> EntityHead.RABBIT_BLACK.getSkull();
                            case BLACK_AND_WHITE -> EntityHead.RABBIT_BLACK_AND_WHITE.getSkull();
                            case GOLD -> EntityHead.RABBIT_GOLD.getSkull();
                            case SALT_AND_PEPPER -> EntityHead.RABBIT_SALT_AND_PEPPER.getSkull();
                            case THE_KILLER_BUNNY -> EntityHead.RABBIT_THE_KILLER_BUNNY.getSkull();
                        };
                    }));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {
            entityActions.put(EntityType.STRIDER, event -> handleEntityDrop(event, "STRIDER",
                    () -> {
                        Strider strider = (Strider) event.getEntity();
                        if (strider.isShivering()){
                            return EntityHead.STRIDER_SHIVERING.getSkull();
                        }else return EntityHead.STRIDER.getSkull();
                    }));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}

        try {
            entityActions.put(EntityType.CHICKEN, event -> handleEntityDrop(event, "CHICKEN",
                    wrapWithHolidayCheck(EntityType.CHICKEN, () -> {
                        try {
                            Chicken chicken = (Chicken) event.getEntity();
                            String variantRaw = variantKey(chicken.getVariant());
                            if (variantRaw.contains("cold")) {
                                return EntityHead.CHICKEN_COLD.getSkull();
                            } else if (variantRaw.contains("warm")) {
                                return EntityHead.CHICKEN_WARM.getSkull();
                            } else {
                                return EntityHead.CHICKEN_TEMPERATE.getSkull();
                            }
                        } catch (Exception e) {
                            return EntityHead.CHICKEN_TEMPERATE.getSkull();
                        }
                    })));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {
            entityActions.put(EntityType.COW, event -> handleEntityDrop(event, "COW",
                    () -> {
                        try {
                            Cow cow = (Cow) event.getEntity();
                            String variantRaw = variantKey(cow.getVariant());
                            if (variantRaw.contains("cold") || variantRaw.contains("COLD")) {
                                return EntityHead.COW_COLD.getSkull();
                            } else if (variantRaw.contains("warm") || variantRaw.contains("WARM")) {
                                return EntityHead.COW_WARM.getSkull();
                            } else {
                                return EntityHead.COW_TEMPERATE.getSkull();
                            }
                        } catch (Exception e) {
                            return EntityHead.COW_TEMPERATE.getSkull();
                        }
                    }));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {
            entityActions.put(EntityType.PIG, event -> handleEntityDrop(event, "PIG",
                    () -> {
                        try {
                            Pig pig = (Pig) event.getEntity();
                            String variantRaw = variantKey(pig.getVariant());
                            if (variantRaw.contains("cold")) {
                                return EntityHead.PIG_COLD.getSkull();
                            } else if (variantRaw.contains("warm")) {
                                return EntityHead.PIG_WARM.getSkull();
                            } else {
                                return EntityHead.PIG_TEMPERATE.getSkull();
                            }
                        } catch (Exception e) {
                            return EntityHead.PIG_TEMPERATE.getSkull();
                        }
                    }));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.CREAKING, event -> handleEntityDrop(event, "CREAKING", EntityHead.CREAKING::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.ENDER_DRAGON, event -> handleEntityDrop(event, "ENDER_DRAGON", () -> new ItemStack(Material.DRAGON_HEAD)));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.CAVE_SPIDER, event -> handleEntityDrop(event, "CAVE_SPIDER", EntityHead.CAVE_SPIDER::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.SPIDER, event -> handleEntityDrop(event, "SPIDER", wrapWithHolidayCheck(EntityType.SPIDER, EntityHead.SPIDER::getSkull)));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.SLIME, event -> handleEntityDrop(event, "SLIME", wrapWithHolidayCheck(EntityType.SLIME, EntityHead.SLIME::getSkull)));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.BLAZE, event -> handleEntityDrop(event, "BLAZE", wrapWithHolidayCheck(EntityType.BLAZE, EntityHead.BLAZE::getSkull)));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.BAT, event -> handleEntityDrop(event, "BAT", wrapWithHolidayCheck(EntityType.BAT, EntityHead.BAT::getSkull)));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.ENDERMAN, event -> handleEntityDrop(event, "ENDERMAN", EntityHead.ENDERMAN::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.GIANT, event -> handleEntityDrop(event, "GIANT", EntityHead.GIANT::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.ILLUSIONER, event -> handleEntityDrop(event, "ILLUSIONER", EntityHead.ILLUSIONER::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.IRON_GOLEM, event -> handleEntityDrop(event, "IRON_GOLEM", EntityHead.IRON_GOLEM::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.MAGMA_CUBE, event -> handleEntityDrop(event, "MAGMA_CUBE", wrapWithHolidayCheck(EntityType.MAGMA_CUBE, EntityHead.MAGMA_CUBE::getSkull)));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.OCELOT, event -> handleEntityDrop(event, "OCELOT", EntityHead.OCELOT::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.SILVERFISH, event -> handleEntityDrop(event, "SILVERFISH", EntityHead.SILVERFISH::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.SNOW_GOLEM, event -> handleEntityDrop(event, "SNOW_GOLEM", EntityHead.SNOWMAN::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.SQUID, event -> handleEntityDrop(event, "SQUID", EntityHead.SQUID::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.WITCH, event -> handleEntityDrop(event, "WITCH", wrapWithHolidayCheck(EntityType.WITCH, EntityHead.WITCH::getSkull)));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.WITHER, event -> handleEntityDrop(event, "WITHER", EntityHead.WITHER::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.ZOMBIFIED_PIGLIN, event -> handleEntityDrop(event, "ZOMBIFIED_PIGLIN", EntityHead.ZOMBIFIED_PIGLIN::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.GHAST, event -> handleEntityDrop(event, "GHAST", wrapWithHolidayCheck(EntityType.GHAST, EntityHead.GHAST::getSkull)));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.ENDERMITE, event -> handleEntityDrop(event, "ENDERMITE", wrapWithHolidayCheck(EntityType.ENDERMITE, EntityHead.ENDERMITE::getSkull)));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.GUARDIAN, event -> handleEntityDrop(event, "GUARDIAN", wrapWithHolidayCheck(EntityType.GUARDIAN, EntityHead.GUARDIAN::getSkull)));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.SHULKER, event -> handleEntityDrop(event, "SHULKER", wrapWithHolidayCheck(EntityType.SHULKER, EntityHead.SHULKER::getSkull)));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.POLAR_BEAR, event -> handleEntityDrop(event, "POLAR_BEAR", wrapWithHolidayCheck(EntityType.POLAR_BEAR, EntityHead.POLAR_BEAR::getSkull)));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.VINDICATOR, event -> handleEntityDrop(event, "VINDICATOR", EntityHead.VINDICATOR::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.VEX, event -> handleEntityDrop(event, "VEX", wrapWithHolidayCheck(EntityType.VEX,
                () -> ((Vex) event.getEntity()).isCharging()
                        ? EntityHead.VEX_CHARGE.getSkull()
                        : EntityHead.VEX.getSkull())));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.EVOKER, event -> handleEntityDrop(event, "EVOKER", EntityHead.EVOKER::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.HUSK, event -> handleEntityDrop(event, "HUSK", EntityHead.HUSK::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.STRAY, event -> handleEntityDrop(event, "STRAY", EntityHead.STRAY::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.ELDER_GUARDIAN, event -> handleEntityDrop(event, "ELDER_GUARDIAN", EntityHead.ELDER_GUARDIAN::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.DONKEY, event -> handleEntityDrop(event, "DONKEY", EntityHead.DONKEY::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.ZOMBIE_HORSE, event -> handleEntityDrop(event, "ZOMBIE_HORSE", EntityHead.ZOMBIE_HORSE::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.SKELETON_HORSE, event -> handleEntityDrop(event, "SKELETON_HORSE", EntityHead.SKELETON_HORSE::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.MULE, event -> handleEntityDrop(event, "MULE", EntityHead.MULE::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.PUFFERFISH, event -> handleEntityDrop(event, "PUFFERFISH", wrapWithHolidayCheck(EntityType.PUFFERFISH, EntityHead.PUFFERFISH::getSkull)));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.SALMON, event -> handleEntityDrop(event, "SALMON", EntityHead.SALMON::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.COD, event -> handleEntityDrop(event, "COD", wrapWithHolidayCheck(EntityType.COD, EntityHead.COD::getSkull)));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.TURTLE, event -> handleEntityDrop(event, "TURTLE", wrapWithHolidayCheck(EntityType.TURTLE, EntityHead.TURTLE::getSkull)));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.DOLPHIN, event -> handleEntityDrop(event, "DOLPHIN", EntityHead.DOLPHIN::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.PHANTOM, event -> handleEntityDrop(event, "PHANTOM", wrapWithHolidayCheck(EntityType.PHANTOM, EntityHead.PHANTOM::getSkull)));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.DROWNED, event -> handleEntityDrop(event, "DROWNED", EntityHead.DROWNED::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.WANDERING_TRADER, event -> handleEntityDrop(event, "WANDERING_TRADER", EntityHead.WANDERING_TRADER::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.RAVAGER, event -> handleEntityDrop(event, "RAVAGER", EntityHead.RAVAGER::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.PILLAGER, event -> handleEntityDrop(event, "PILLAGER", EntityHead.PILLAGER::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.ZOGLIN, event -> handleEntityDrop(event, "ZOGLIN", EntityHead.ZOGLIN::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.PIGLIN, event -> handleEntityDrop(event, "PIGLIN", EntityHead.PIGLIN::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.HOGLIN, event -> handleEntityDrop(event, "HOGLIN", EntityHead.HOGLIN::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.PIGLIN_BRUTE, event -> handleEntityDrop(event, "PIGLIN_BRUTE", EntityHead.PIGLIN_BRUTE::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.GLOW_SQUID, event -> handleEntityDrop(event, "GLOW_SQUID", wrapWithHolidayCheck(EntityType.GLOW_SQUID, EntityHead.GLOW_SQUID::getSkull)));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.GOAT, event -> handleEntityDrop(event, "GOAT", EntityHead.GOAT::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.ALLAY, event -> handleEntityDrop(event, "ALLAY", wrapWithHolidayCheck(EntityType.ALLAY, EntityHead.ALLAY::getSkull)));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.TADPOLE, event -> handleEntityDrop(event, "TADPOLE", EntityHead.TADPOLE::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.WARDEN, event -> handleEntityDrop(event, "WARDEN", EntityHead.WARDEN::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.CAMEL, event -> handleEntityDrop(event, "CAMEL", EntityHead.CAMEL::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.SNIFFER, event -> handleEntityDrop(event, "SNIFFER", EntityHead.SNIFFER::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.ARMADILLO, event -> handleEntityDrop(event, "ARMADILLO", EntityHead.ARMADILLO::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.BREEZE, event -> handleEntityDrop(event, "BREEZE", EntityHead.BREEZE::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.BOGGED, event -> handleEntityDrop(event, "BOGGED", wrapWithHolidayCheck(EntityType.BOGGED, EntityHead.BOGGED::getSkull)));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.HAPPY_GHAST, event -> handleEntityDrop(event, "HAPPY_GHAST", wrapWithHolidayCheck(EntityType.HAPPY_GHAST, EntityHead.HAPPY_GHAST::getSkull)));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}

        // Minecraft 1.21.9 "The Copper Age" / 1.21.11 "Mounts of Mayhem" mobs (require a 1.21.11+ server)
        try {entityActions.put(EntityType.NAUTILUS, event -> handleEntityDrop(event, "NAUTILUS", EntityHead.NAUTILUS::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {
            entityActions.put(EntityType.ZOMBIE_NAUTILUS, event -> handleEntityDrop(event, "ZOMBIE_NAUTILUS",
                    () -> {
                        ZombieNautilus zombieNautilus = (ZombieNautilus) event.getEntity();
                        return "warm".equals(variantKey(zombieNautilus.getVariant()))
                                ? EntityHead.ZOMBIE_NAUTILUS_WARM.getSkull()
                                : EntityHead.ZOMBIE_NAUTILUS.getSkull();
                    }));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.CAMEL_HUSK, event -> handleEntityDrop(event, "CAMEL_HUSK", EntityHead.CAMEL_HUSK::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {entityActions.put(EntityType.PARCHED, event -> handleEntityDrop(event, "PARCHED", EntityHead.PARCHED::getSkull));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
        try {
            entityActions.put(EntityType.COPPER_GOLEM, event -> handleEntityDrop(event, "COPPER_GOLEM",
                    () -> {
                        CopperGolem copperGolem = (CopperGolem) event.getEntity();
                        return switch (copperGolem.getWeatheringState()) {
                            case EXPOSED -> EntityHead.COPPER_GOLEM_EXPOSED.getSkull();
                            case WEATHERED -> EntityHead.COPPER_GOLEM_WEATHERED.getSkull();
                            case OXIDIZED -> EntityHead.COPPER_GOLEM_OXIDIZED.getSkull();
                            default -> EntityHead.COPPER_GOLEM.getSkull();
                        };
                    }));
        }catch (NoSuchFieldError | IllegalArgumentException ignored){}
    }


    public void registerCustomDropHandler(EntityType type, Consumer<EntityDeathEvent> handler) {
        entityActions.put(type, handler);
    }

    public void removeCustomDropHandler(EntityType type) {
        entityActions.remove(type);
    }

    public double getCurrentLootBonus() {
        return ActionContext.getLootBonus();
    }

    public void awardPoints(Player player, int points) {
        updateDatabase(player, points);
    }


}
