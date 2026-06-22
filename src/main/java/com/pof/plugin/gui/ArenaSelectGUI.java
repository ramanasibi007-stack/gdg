package com.pof.plugin.gui;

import com.pof.plugin.PillarsOfFortune;
import com.pof.plugin.game.GameManager;
import com.pof.plugin.game.GameState;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.*;

public class ArenaSelectGUI implements Listener {

    private static final String GUI_TITLE = ChatColor.DARK_AQUA + "" + ChatColor.BOLD + "Arena Selector";
    // Max arenas that fit inside a bordered 6-row chest: (6-2) rows * 7 cols = 28
    private static final int MAX_ARENAS = 28;

    // Tracks which inventory belongs to which player so we can validate clicks
    private final Map<UUID, Inventory> openInventories = new HashMap<>();

    private final PillarsOfFortune plugin;

    public ArenaSelectGUI(PillarsOfFortune plugin) {
        this.plugin = plugin;
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    // ------------------------------------------------------------------ //
    //  Open
    // ------------------------------------------------------------------ //

    public void open(Player player) {
        // BUG FIX 1 — player already in a game shouldn't open the GUI
        if (plugin.getArenaService().findGameForPlayer(player) != null) {
            player.sendMessage(plugin.getMessages().getPrefix()
                    + ChatColor.RED + "You are already in a game! Use /pof leave first.");
            return;
        }

        Collection<GameManager> managers = plugin.getArenaService().getAllGameManagers();

        if (managers.isEmpty()) {
            player.sendMessage(plugin.getMessages().getPrefix()
                    + ChatColor.RED + "There are no arenas set up yet.");
            return;
        }

        // BUG FIX 2 — correct size formula.
        // A bordered chest has (rows-2)*7 inner slots.
        // We need at least 3 rows (minimum for a border to have any inner space).
        int arenaCount = Math.min(managers.size(), MAX_ARENAS);
        int rows = Math.max(3, (int) Math.ceil(arenaCount / 7.0) + 2);
        rows = Math.min(6, rows);
        int size = rows * 9;

        Inventory inv = Bukkit.createInventory(null, size, GUI_TITLE);
        fillBorder(inv, size);

        // BUG FIX 3 — correct inner slot iteration.
        // Inner slots are cols 1-7 on rows 1..(rows-2).
        // We build the list explicitly instead of guessing with slot++ and isBorderSlot().
        List<Integer> innerSlots = new ArrayList<>();
        for (int row = 1; row <= rows - 2; row++) {
            for (int col = 1; col <= 7; col++) {
                innerSlots.add(row * 9 + col);
            }
        }

        int i = 0;
        for (GameManager gm : managers) {
            if (i >= innerSlots.size()) break; // more arenas than slots — skip silently
            inv.setItem(innerSlots.get(i), buildArenaItem(gm));
            i++;
        }

        openInventories.put(player.getUniqueId(), inv);
        player.openInventory(inv);
    }

    // ------------------------------------------------------------------ //
    //  Click handler
    // ------------------------------------------------------------------ //

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player)) return;
        Player player = (Player) event.getWhoClicked();

        Inventory tracked = openInventories.get(player.getUniqueId());
        if (tracked == null || !tracked.equals(event.getInventory())) return;

        // BUG FIX 4 — cancel ALL clicks in this inventory (top and bottom).
        // Without cancelling the bottom inventory clicks, players can move items
        // out of their own inventory while the GUI is open.
        event.setCancelled(true);

        // Only act on clicks in the top (GUI) inventory
        if (!event.getInventory().equals(event.getClickedInventory())) return;

        ItemStack clicked = event.getCurrentItem();
        if (clicked == null || clicked.getType() == Material.AIR) return;
        if (clicked.getType() == Material.GRAY_STAINED_GLASS_PANE) return; // border pane

        ItemMeta meta = clicked.getItemMeta();
        if (meta == null || !meta.hasLore()) return;

        // Arena name is stored in the last lore line as hidden black text
        String arenaName = null;
        for (String line : meta.getLore()) {
            String stripped = ChatColor.stripColor(line);
            if (stripped.startsWith("Arena: ")) {
                arenaName = stripped.substring("Arena: ".length()).trim();
                break;
            }
        }
        if (arenaName == null) return;

        GameManager gm = plugin.getArenaService().getGameManagerFor(arenaName);
        if (gm == null) {
            player.sendMessage(ChatColor.RED + "That arena no longer exists.");
            player.closeInventory();
            return;
        }

        if (gm.getState() == GameState.RUNNING || gm.getState() == GameState.ENDING) {
            player.sendMessage(plugin.getMessages().getPrefix()
                    + ChatColor.RED + "That game is already in progress!");
            return; // keep GUI open so they can pick another arena
        }

        player.closeInventory();
        gm.joinGame(player);
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        openInventories.remove(event.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ //
    //  Item builder
    // ------------------------------------------------------------------ //

    private ItemStack buildArenaItem(GameManager gm) {
        GameState state = gm.getState();
        int current = gm.getCurrentCount();
        int max = plugin.getConfig().getInt("game.max-players", 16);
        String arenaName = gm.getArena().getName();

        boolean running = (state == GameState.RUNNING || state == GameState.ENDING);
        Material mat = running ? Material.RED_WOOL : Material.LIME_WOOL;
        ChatColor nameColour = running ? ChatColor.RED : ChatColor.GREEN;
        String statusLine = running
                ? ChatColor.RED + "In Progress"
                : ChatColor.GREEN + "Open - Click to join!";

        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(nameColour + "" + ChatColor.BOLD + arenaName);

        List<String> lore = new ArrayList<>();
        lore.add(ChatColor.GRAY + "Status: " + statusLine);
        lore.add(ChatColor.GRAY + "Players: " + ChatColor.WHITE + current + "/" + max);
        // Hidden line — black text so it's invisible but parseable on click
        lore.add(ChatColor.BLACK + "Arena: " + arenaName);

        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    // ------------------------------------------------------------------ //
    //  Border helpers
    // ------------------------------------------------------------------ //

    private void fillBorder(Inventory inv, int size) {
        ItemStack pane = makeBorderPane();
        int rows = size / 9;
        for (int slot = 0; slot < size; slot++) {
            int row = slot / 9;
            int col = slot % 9;
            if (row == 0 || row == rows - 1 || col == 0 || col == 8) {
                inv.setItem(slot, pane);
            }
        }
    }

    private ItemStack makeBorderPane() {
        ItemStack pane = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
        ItemMeta meta = pane.getItemMeta();
        meta.setDisplayName(" ");
        pane.setItemMeta(meta);
        return pane;
    }
}
