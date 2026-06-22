package com.pof.plugin.listener;

import com.pof.plugin.PillarsOfFortune;
import com.pof.plugin.game.GameManager;
import com.pof.plugin.game.GameState;
import com.pof.plugin.util.WorldGuardHelper;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * During a live game:
 *  - Players CAN place block-type loot items inside the region
 *  - Players CAN break blocks THEY placed during the game
 *  - Players CANNOT break original map blocks
 *  - Region regen at game end restores everything anyway
 *
 * BUG FIX: playerPlacedBlocks is now keyed per-arena so that clearing
 * one arena's blocks doesn't wipe another arena's block tracking.
 */
public class BlockListener implements Listener {

    private final PillarsOfFortune plugin;

    /**
     * Tracks every block location placed by a player during a running game,
     * keyed by arena name (lowercase) so multi-arena is safe.
     * Inner sets stored as "world:x:y:z" strings.
     */
    private final Map<String, Set<String>> placedBlocksByArena = new HashMap<>();

    public BlockListener(PillarsOfFortune plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------ //
    //  BLOCK PLACE — allow inside region during a live game
    // ------------------------------------------------------------------ //

    @EventHandler(priority = EventPriority.HIGH)
    public void onBlockPlace(BlockPlaceEvent event) {
        Player player = event.getPlayer();

        GameManager gm = plugin.getArenaService().findGameForPlayer(player);
        if (gm == null || gm.getState() != GameState.RUNNING) return;

        String regionName = gm.getArena().getRegionName();
        if (regionName == null || regionName.isEmpty()) return;

        if (!WorldGuardHelper.isLocationInRegion(event.getBlock().getLocation(), regionName)) return;

        Material mat = event.getItemInHand().getType();
        if (!mat.isBlock()) return;

        event.setCancelled(false);
        event.setBuild(true);

        // Track per arena — Bug 5 fix
        String arenaKey = gm.getArena().getName().toLowerCase();
        placedBlocksByArena
                .computeIfAbsent(arenaKey, k -> Collections.synchronizedSet(new HashSet<>()))
                .add(locationKey(event.getBlock().getLocation()));
    }

    // ------------------------------------------------------------------ //
    //  BLOCK BREAK — allow only player-placed blocks, deny original map
    // ------------------------------------------------------------------ //

    @EventHandler(priority = EventPriority.HIGH)
    public void onBlockBreak(BlockBreakEvent event) {
        Player player = event.getPlayer();

        GameManager gm = plugin.getArenaService().findGameForPlayer(player);
        if (gm == null || gm.getState() != GameState.RUNNING) return;

        String regionName = gm.getArena().getRegionName();
        if (regionName == null || regionName.isEmpty()) return;

        if (!WorldGuardHelper.isLocationInRegion(event.getBlock().getLocation(), regionName)) return;

        String arenaKey = gm.getArena().getName().toLowerCase();
        Set<String> placed = placedBlocksByArena.get(arenaKey);
        String key = locationKey(event.getBlock().getLocation());

        if (placed != null && placed.contains(key)) {
            event.setCancelled(false);
            event.setDropItems(false);
            placed.remove(key);
        } else {
            event.setCancelled(true);
            player.sendMessage(plugin.getMessages().getPrefix()
                    + "§cYou can only break blocks you placed!");
        }
    }

    // ------------------------------------------------------------------ //
    //  HELPERS
    // ------------------------------------------------------------------ //

    private String locationKey(Location loc) {
        return loc.getWorld().getName() + ":" + loc.getBlockX() + ":" + loc.getBlockY() + ":" + loc.getBlockZ();
    }

    /**
     * Called by GameManager when a specific arena's game ends.
     * Only clears that arena's blocks — leaves other arenas untouched.
     */
    public void clearPlacedBlocks(String arenaName) {
        placedBlocksByArena.remove(arenaName.toLowerCase());
    }

    /** Legacy no-arg version kept for safety — clears everything (used on plugin disable). */
    public void clearPlacedBlocks() {
        placedBlocksByArena.clear();
    }
}
