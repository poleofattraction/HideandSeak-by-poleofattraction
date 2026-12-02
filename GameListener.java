package ua.sunflower.hideandseek.listener;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.ItemMergeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.EquipmentSlot;
import ua.sunflower.hideandseek.SunflowerHideAndSeek;
import ua.sunflower.hideandseek.ability.AbilityType;
import ua.sunflower.hideandseek.game.GameSession;

import java.util.List;
import java.util.Locale;

/** Захист арени, механіка ударів, використання здібностей, вхід/вихід/смерть учасників. */
public final class GameListener implements Listener {

    private final SunflowerHideAndSeek plugin;

    public GameListener(SunflowerHideAndSeek plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------ допоміжні

    /** Сесія, якщо гравець бере участь у запущеній грі (і не має права обходу). */
    private GameSession protectedSession(Player p) {
        GameSession s = plugin.games().runningSessionOf(p);
        if (s == null || p.hasPermission("hideandseek.bypass")) {
            return null;
        }
        return s;
    }

    private boolean flag(String path, boolean def) {
        return plugin.getConfig().getBoolean("protection." + path, def);
    }

    private static boolean matches(String pattern, String value) {
        pattern = pattern.toUpperCase(Locale.ROOT);
        if (pattern.startsWith("*") && pattern.length() > 1) {
            return value.endsWith(pattern.substring(1));
        }
        if (pattern.endsWith("*") && pattern.length() > 1) {
            return value.startsWith(pattern.substring(0, pattern.length() - 1));
        }
        return value.equals(pattern);
    }

    private boolean interactionAllowed(Material type) {
        List<String> allowed = plugin.getConfig().getStringList("protection.allowed-interact-blocks");
        for (String pattern : allowed) {
            if (matches(pattern, type.name())) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ удари та шкода

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDamageByEntity(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player victim)) {
            return;
        }
        GameSession vs = plugin.games().runningSessionOf(victim);
        if (vs == null) {
            return;
        }
        // удари між учасниками ніколи не завдають звичайної шкоди
        e.setCancelled(true);
        if (e.getDamager() instanceof Player attacker && vs.isActive(attacker.getUniqueId())) {
            vs.onHit(attacker, victim);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDamage(EntityDamageEvent e) {
        if (e instanceof EntityDamageByEntityEvent) {
            return;
        }
        if (e.getEntity() instanceof Player p && plugin.games().runningSessionOf(p) != null
                && plugin.getConfig().getBoolean("game.invulnerable", true)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onFood(FoodLevelChangeEvent e) {
        if (e.getEntity() instanceof Player p && plugin.games().runningSessionOf(p) != null) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDeath(PlayerDeathEvent e) {
        Player p = e.getEntity();
        GameSession s = plugin.games().sessionOf(p);
        if (s == null || !s.phase().isRunning()) {
            return;
        }
        e.setKeepInventory(true);
        e.getDrops().clear();
        e.setKeepLevel(true);
        e.setDroppedExp(0);
        e.deathMessage(null);
        s.handleDeath(p);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onRespawn(PlayerRespawnEvent e) {
        GameSession s = plugin.games().sessionOf(e.getPlayer());
        if (s == null || !s.phase().isRunning()) {
            return;
        }
        Location loc = s.respawnLocation(e.getPlayer());
        if (loc != null) {
            e.setRespawnLocation(loc);
        }
    }

    // ------------------------------------------------------------------ блоки та взаємодії

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBlockBreak(BlockBreakEvent e) {
        if (flag("block-break", true) && protectedSession(e.getPlayer()) != null) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBlockPlace(BlockPlaceEvent e) {
        if (flag("block-place", true) && protectedSession(e.getPlayer()) != null) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBucketEmpty(PlayerBucketEmptyEvent e) {
        if (flag("block-place", true) && protectedSession(e.getPlayer()) != null) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBucketFill(PlayerBucketFillEvent e) {
        if (flag("block-break", true) && protectedSession(e.getPlayer()) != null) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onHangingBreak(HangingBreakByEntityEvent e) {
        if (e.getRemover() instanceof Player p && flag("block-break", true) && protectedSession(p) != null) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        if (flag("interact-entities", true) && protectedSession(e.getPlayer()) != null) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onArmorStand(PlayerArmorStandManipulateEvent e) {
        if (flag("interact-entities", true) && protectedSession(e.getPlayer()) != null) {
            e.setCancelled(true);
        }
    }

    /** Предмети здібностей та захист блоків. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInteract(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        GameSession s = plugin.games().runningSessionOf(p);
        if (s == null) {
            return;
        }
        Action action = e.getAction();

        if ((action == Action.RIGHT_CLICK_AIR || action == Action.RIGHT_CLICK_BLOCK) && e.getHand() == EquipmentSlot.HAND) {
            AbilityType type = s.abilities().abilityOf(e.getItem());
            if (type != null) {
                e.setCancelled(true);
                s.abilities().use(p, type);
                return;
            }
        }
        if (p.hasPermission("hideandseek.bypass")) {
            return;
        }
        if (action == Action.PHYSICAL) {
            if (flag("block-physical", true)) {
                e.setCancelled(true);
            }
            return;
        }
        if (action == Action.RIGHT_CLICK_BLOCK && e.getClickedBlock() != null) {
            Block block = e.getClickedBlock();
            Material type = block.getType();
            if (flag("block-interactable", true) && type.isInteractable() && !interactionAllowed(type)) {
                if (flag("allow-containers", false) && isContainerLike(type)) {
                    return;
                }
                e.setUseInteractedBlock(Event.Result.DENY);
                e.setCancelled(true);
            }
        }
    }

    private static boolean isContainerLike(Material type) {
        String n = type.name();
        return n.endsWith("CHEST") || n.equals("BARREL") || n.endsWith("SHULKER_BOX");
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryOpen(InventoryOpenEvent e) {
        if (!(e.getPlayer() instanceof Player p) || protectedSession(p) == null) {
            return;
        }
        if (e.getInventory().getType() == InventoryType.PLAYER || e.getInventory().getType() == InventoryType.CRAFTING) {
            return;
        }
        if (!flag("allow-containers", false)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryClick(InventoryClickEvent e) {
        if (e.getWhoClicked() instanceof Player p && flag("lock-inventory", true) && protectedSession(p) != null) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDrop(PlayerDropItemEvent e) {
        if (flag("lock-inventory", true) && protectedSession(e.getPlayer()) != null) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onSwap(PlayerSwapHandItemsEvent e) {
        if (flag("lock-inventory", true) && protectedSession(e.getPlayer()) != null) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPickup(EntityPickupItemEvent e) {
        if (plugin.games().session() != null && e.getEntity() instanceof Player p && plugin.games().runningSessionOf(p) != null) {
            e.setCancelled(true); // бонуси підбираються за відстанню, а не стандартним підбором
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onItemMerge(ItemMergeEvent e) {
        GameSession s = plugin.games().session();
        if (s != null && (s.bonuses().isBonusEntity(e.getEntity()) || s.bonuses().isBonusEntity(e.getTarget()))) {
            e.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ команди, телепорти, елітри

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        if (!flag("block-commands", true)) {
            return;
        }
        Player p = e.getPlayer();
        if (protectedSession(p) == null) {
            return;
        }
        String msg = e.getMessage();
        String base = msg.length() > 1 ? msg.substring(1).split(" ")[0].toLowerCase(Locale.ROOT) : "";
        int colon = base.indexOf(':');
        if (colon >= 0) {
            base = base.substring(colon + 1);
        }
        for (String allowed : plugin.getConfig().getStringList("protection.allowed-commands")) {
            if (allowed.equalsIgnoreCase(base)) {
                return;
            }
        }
        e.setCancelled(true);
        plugin.messages().send(p, "game.command-blocked");
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onTeleport(PlayerTeleportEvent e) {
        if (!flag("block-teleport", true) || plugin.games().isInternalTeleport()) {
            return;
        }
        Player p = e.getPlayer();
        if (protectedSession(p) == null || e.getCause() == PlayerTeleportEvent.TeleportCause.SPECTATE) {
            return;
        }
        e.setCancelled(true);
        plugin.messages().send(p, "game.teleport-blocked");
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onGlide(EntityToggleGlideEvent e) {
        if (e.getEntity() instanceof Player p && e.isGliding() && flag("block-elytra", true) && protectedSession(p) != null) {
            e.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ рух

    /** Шукач нерухомий на етапі підготовки: дозволено лише повертати голову. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Location from = e.getFrom();
        Location to = e.getTo();
        if (to == null || (from.getX() == to.getX() && from.getY() == to.getY() && from.getZ() == to.getZ())) {
            return;
        }
        GameSession s = plugin.games().session();
        if (s == null || !s.isFrozen(e.getPlayer().getUniqueId())) {
            return;
        }
        Location fixed = from.clone();
        fixed.setYaw(to.getYaw());
        fixed.setPitch(to.getPitch());
        e.setTo(fixed);
    }

    // ------------------------------------------------------------------ вхід / вихід

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        // невелика затримка, щоб інші плагіни (авторизація тощо) завершили свої дії
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline()) {
                plugin.games().handleJoin(p);
            }
        }, 20L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        plugin.games().handleQuit(e.getPlayer());
    }
}
