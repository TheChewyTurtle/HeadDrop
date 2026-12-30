package me.rrs.headdrop.listener;

import me.rrs.headdrop.HeadDrop;
import me.rrs.headdrop.database.EntityHead;
import me.rrs.headdrop.util.HolidayManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;

public class HeadGUI implements InventoryHolder {

    // Configuration Constants
    private static final int INVENTORY_ROWS = 6;
    private static final int ITEMS_PER_PAGE = (INVENTORY_ROWS - 1) * 9;
    private static final int PREVIOUS_SLOT = 0;
    private static final int NEXT_SLOT = 8;
    private static final int INFO_SLOT = 4;
    private static final NamespacedKey BUTTON_KEY = new NamespacedKey(HeadDrop.getInstance(), "gui_button");

    private int currentPage = 0;
    /** Pre-built head items: holiday heads only while their holiday is active, and never a null (Drop: false) head. */
    private final List<ItemStack> items = new ArrayList<>();
    private final List<String> activeHolidays;
    private final Map<EntityHead, List<HolidayManager.SharedChance>> shares;

    public HeadGUI() {
        HolidayManager holidayManager = HeadDrop.getInstance().getHolidayManager();
        this.activeHolidays = holidayManager == null ? List.of() : holidayManager.getActiveHolidays();
        this.shares = holidayManager == null ? Map.of() : holidayManager.getSharedChances();
        // Display overlays first so New Year is visible on the first page
        // even when Christmas still has more than a page of its own.
        EntityHead[] heads = EntityHead.values();
        LinkedHashSet<EntityHead> ordered = new LinkedHashSet<>();
        for (String holiday : activeHolidays) {
            for (EntityHead head : heads) {
                if (holiday.equalsIgnoreCase(head.getHoliday())) ordered.add(head);
            }
        }
        // A custom calendar may use a shared design from another collection.
        ordered.addAll(shares.keySet());
        for (EntityHead head : heads) {
            if (!head.isHolidayHead()) ordered.add(head);
        }
        ordered.forEach(this::addIfEnabled);
    }

    private void addIfEnabled(EntityHead head) {
        ItemStack skull = head.getSkull();
        if (skull == null) return;
        if (shares.containsKey(head)) {
            ItemMeta meta = skull.getItemMeta();
            List<Component> lore = new ArrayList<>(meta.lore());
            // The original last line is this mob's normal chance, before splitting.
            if (shares.get(head).stream().anyMatch(s -> s.mob().name().equals(head.getName()))) {
                lore.removeLast();
                lore.add(Component.text(String.format(Locale.ROOT, "Base head chance: %.2f%%",
                        HeadDrop.getInstance().getConfiguration().getDouble(head.getName() + ".Chance", 5.0)), NamedTextColor.GRAY));
            }
            for (HolidayManager.SharedChance share : shares.get(head)) {
                String mob = share.mob().name().replace('_', ' ').toLowerCase(Locale.ROOT);
                String label = Character.toUpperCase(mob.charAt(0)) + mob.substring(1);
                if (!share.condition().isEmpty()) label += " (" + share.condition() + ")";
                double rate = HeadDrop.getInstance().getConfiguration().getDouble(share.mob().name() + ".Chance", 5.0);
                lore.add(Component.text(String.format(Locale.ROOT, "%s: %.2f%% of heads", label, 100.0 / share.count()), NamedTextColor.GOLD));
                lore.add(Component.text(String.format(Locale.ROOT, "%.2f%% per kill before bonuses",
                        Math.min(rate, 100.0) / share.count()), NamedTextColor.GREEN));
            }
            meta.lore(lore);
            skull.setItemMeta(meta);
        }
        items.add(skull);
    }

    @NotNull
    @Override
    public Inventory getInventory() {
        Component title = Component.text("Mob Heads ", NamedTextColor.BLUE)
                .append(Component.text((currentPage + 1) + "/" + getTotalPages(), NamedTextColor.DARK_GRAY));

        Inventory inv = Bukkit.createInventory(this, INVENTORY_ROWS * 9, title);

        setupControls(inv);
        populateItems(inv);
        return inv;
    }

    private void setupControls(Inventory inv) {
        inv.setItem(PREVIOUS_SLOT, createNavigationItem("Previous", Material.ARROW));
        inv.setItem(NEXT_SLOT, createNavigationItem("Next", Material.ARROW));
        inv.setItem(INFO_SLOT, createInfoItem());
    }

    private ItemStack createNavigationItem(String text, Material material) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        Component displayName = Component.text(text, NamedTextColor.GREEN);
        meta.displayName(displayName);
        meta.getPersistentDataContainer().set(BUTTON_KEY, PersistentDataType.STRING, text.toLowerCase());
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack createInfoItem() {
        ItemStack info = new ItemStack(Material.BOOK);
        ItemMeta meta = info.getItemMeta();
        List<Component> lore = new ArrayList<>();
        lore.add(Component.text("Heads: " + items.size(), NamedTextColor.GRAY));
        if (!activeHolidays.isEmpty()) {
            lore.add(Component.text("Holiday: " + HolidayManager.displayNames(activeHolidays), NamedTextColor.GOLD));
        }
        if (!shares.isEmpty()) lore.add(Component.text("Shared drops split equally", NamedTextColor.YELLOW));
        meta.displayName(Component.text("Mob Heads", NamedTextColor.GOLD));
        meta.lore(lore);
        info.setItemMeta(meta);
        return info;
    }

    private void populateItems(Inventory inv) {
        int start = currentPage * ITEMS_PER_PAGE;
        int end = Math.min(start + ITEMS_PER_PAGE, items.size());

        for (int i = start; i < end; i++) {
            int slot = 9 + (i - start); // Start from second row
            inv.setItem(slot, items.get(i));
        }
    }

    private int getTotalPages() {
        return Math.max(1, (items.size() + ITEMS_PER_PAGE - 1) / ITEMS_PER_PAGE);
    }

    public static class GUIListener implements Listener {

        @EventHandler
        public void onInventoryClick(InventoryClickEvent e) {
            if (!(e.getInventory().getHolder() instanceof HeadGUI gui)) return;

            e.setCancelled(true);
            ItemStack clicked = e.getCurrentItem();
            if (clicked == null) return;

            Player player = (Player) e.getWhoClicked();
            PersistentDataContainer data = clicked.getItemMeta().getPersistentDataContainer();

            if (data.has(BUTTON_KEY, PersistentDataType.STRING)) {
                String buttonType = data.get(BUTTON_KEY, PersistentDataType.STRING);
                handleButtonClick(gui, buttonType, player);
            } else if (e.getRawSlot() >= 9 && e.getRawSlot() < e.getInventory().getSize()) {
                handleItemTake(player, clicked);
            }
        }

        private void handleButtonClick(HeadGUI gui, String type, Player player) {
            switch (type) {
                case "previous" -> gui.currentPage = Math.max(0, gui.currentPage - 1);
                case "next" -> gui.currentPage = Math.min(gui.getTotalPages() - 1, gui.currentPage + 1);
            }
            player.openInventory(gui.getInventory());
        }

        private void handleItemTake(Player player, ItemStack item) {
            if (player.hasPermission("headdrop.take")) {
                player.getInventory().addItem(item).values().forEach(left ->
                        player.getWorld().dropItem(player.getLocation(), left));
                player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, 1, 1);
            }
        }
    }

}
