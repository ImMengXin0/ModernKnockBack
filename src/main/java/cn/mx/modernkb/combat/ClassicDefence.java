package cn.mx.modernkb.combat;

import cn.mx.modernkb.config.*;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.BlocksAttacks;
import io.papermc.paper.datacomponent.item.blocksattacks.*;
import io.papermc.paper.event.player.PlayerItemCooldownEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.BoundingBox;

/** Temporary blocking components live only for the duration of the use action. */
public final class ClassicDefence implements Listener {
    private final Plugin plugin;
    private final Supplier<Settings> settings;
    private final PlayerStore players;
    private final NamespacedKey marker;
    private final Map<UUID, Object> guards = new ConcurrentHashMap<>();

    public ClassicDefence(Plugin plugin, Supplier<Settings> settings, PlayerStore players) {
        this.plugin = plugin;
        this.settings = settings;
        this.players = players;
        marker = new NamespacedKey(plugin, "temporary_guard");
    }
    private boolean active(Player p, Settings config) {
        return config.classicEnabled() && CombatTracker.owns(p) && !players.get(p.getUniqueId()).excluded();
    }
    private boolean offhand(Player player) {
        Settings config = settings.get();
        return config.classic().defence().disableOffhand() && active(player, config);
    }

    static boolean inRange(Location eye, BoundingBox bounds, double reach, double margin) {
        double dx = eye.getX() - Math.clamp(eye.getX(), bounds.getMinX() - margin, bounds.getMaxX() + margin);
        double dy = eye.getY() - Math.clamp(eye.getY(), bounds.getMinY() - margin, bounds.getMaxY() + margin);
        double dz = eye.getZ() - Math.clamp(eye.getZ(), bounds.getMinZ() - margin, bounds.getMaxZ() + margin);
        return dx * dx + dy * dy + dz * dz <= reach * reach;
    }
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void reach(PrePlayerAttackEntityEvent event) {
        Settings config = settings.get();
        var rule = config.classic().defence();
        Player player = event.getPlayer();
        var target = event.getAttacked();
        if (!rule.limitReach() || !event.willAttack() || !active(player, config) || !CombatTracker.owns(target)
                || config.modernItem(CombatItems.held(player))) return;
        if (target instanceof Player other && players.get(other.getUniqueId()).excluded()) return;
        double max = player.getGameMode() == GameMode.CREATIVE ? rule.creativeReach() : rule.survivalReach();
        // Only tighten an existing server-authorised attack, never manufacture a new hit.
        if (!inRange(player.getEyeLocation(), target.getBoundingBox(), max, rule.hitboxMargin())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void pearl(PlayerItemCooldownEvent event) {
        if (event.getType() != Material.ENDER_PEARL || event.getCooldown() <= 0) return;
        Settings config = settings.get();
        var rule = config.classic().defence();
        if (rule.changePearlCooldown() && active(event.getPlayer(), config) && !config.modernItem("ENDER_PEARL"))
            event.setCooldown(rule.pearlCooldownTicks());
    }

    private static BlocksAttacks component(BlocksAttacks shield) {
        // Remaining damage = max(0, (incoming - 1) / 2).
        var reduction = DamageReduction.damageReduction().horizontalBlockingAngle(shield == null ? 180 : 90)
                .base(.5f).factor(.5f).build();
        var builder = BlocksAttacks.blocksAttacks().addDamageReduction(reduction);
        if (shield != null) return builder.blockDelaySeconds(shield.blockDelaySeconds())
                .disableCooldownScale(shield.disableCooldownScale()).itemDamage(shield.itemDamage())
                .blockSound(shield.blockSound()).disableSound(shield.disableSound()).bypassedBy(shield.bypassedBy()).build();
        return builder.blockDelaySeconds(0).disableCooldownScale(0)
                .itemDamage(ItemDamageFunction.itemDamageFunction().threshold(0).base(0).factor(0).build()).build();
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void use(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        EquipmentSlot hand = event.getHand();
        if (hand == EquipmentSlot.OFF_HAND && offhand(player)) {
            event.setUseItemInHand(Event.Result.DENY);
            return;
        }
        if (hand == null || !event.getAction().isRightClick() || event.useItemInHand() == Event.Result.DENY
                || player.hasActiveItem()) return;
        Settings config = settings.get();
        var rule = config.classic().defence();
        if ((!rule.swordBlocking() && !rule.shieldReduction()) || !active(player, config)) return;
        ItemStack item = player.getInventory().getItem(hand);
        Material material = item.getType();
        if (config.modernItem(material.name()) || item.isDataOverridden(DataComponentTypes.BLOCKS_ATTACKS)) return;
        boolean sword = hand == EquipmentSlot.HAND && material.name().endsWith("_SWORD") && rule.swordBlocking();
        boolean shield = material == Material.SHIELD && rule.shieldReduction();
        if (!sword && !shield) return;
        var original = item.getData(DataComponentTypes.BLOCKS_ATTACKS);
        if (sword && original != null || shield && original == null || player.hasCooldown(item)) return;
        if (guards.containsKey(player.getUniqueId())) clear(player);
        item.setData(DataComponentTypes.BLOCKS_ATTACKS, component(original));
        item.editPersistentDataContainer(c -> c.set(marker, PersistentDataType.BYTE, (byte) 1));
        player.getInventory().setItem(hand, item);
        UUID id = player.getUniqueId();
        Object guard = new Object();
        guards.put(id, guard);
        player.getScheduler().runAtFixedRate(plugin, task -> {
            if (guards.get(id) != guard) { task.cancel(); return; }
            if (settings.get() != config || !active(player, config) || !player.hasActiveItem()
                    || player.getActiveItemHand() != hand || !marked(player.getInventory().getItem(hand))) {
                clear(player);
                task.cancel();
            }
        }, () -> guards.remove(id, guard), 1, 1);
    }
    private boolean marked(ItemStack item) {
        return item != null && !item.getType().isAir()
                && item.getPersistentDataContainer().has(marker, PersistentDataType.BYTE);
    }
    private boolean strip(ItemStack item) {
        if (!marked(item)) return false;
        item.resetData(DataComponentTypes.BLOCKS_ATTACKS);
        item.editPersistentDataContainer(c -> c.remove(marker));
        return true;
    }
    private void clear(Player player) {
        if (guards.remove(player.getUniqueId()) != null) cleanInventory(player);
    }
    private void cleanInventory(Player player) {
        if (player.hasActiveItem() && marked(player.getActiveItem())) player.clearActiveItem();
        var inventory = player.getInventory();
        for (int i = 0; i < inventory.getSize(); ++i) {
            var item = inventory.getItem(i);
            if (strip(item)) inventory.setItem(i, item);
        }
    }
    @EventHandler public void join(PlayerJoinEvent event) { cleanInventory(event.getPlayer()); }
    @EventHandler public void quit(PlayerQuitEvent event) { clear(event.getPlayer()); }
    @EventHandler public void held(PlayerItemHeldEvent event) { clear(event.getPlayer()); }
    @EventHandler public void world(PlayerChangedWorldEvent event) { clear(event.getPlayer()); }
    @EventHandler public void death(PlayerDeathEvent event) {
        event.getDrops().forEach(this::strip);
        clear(event.getEntity());
    }
    @EventHandler public void drop(PlayerDropItemEvent event) {
        var stack = event.getItemDrop().getItemStack();
        if (strip(stack)) event.getItemDrop().setItemStack(stack);
        clear(event.getPlayer());
    }
    @EventHandler public void open(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player) clear(player);
    }
    @EventHandler public void click(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        clear(player);
        if (offhand(player) && (event.getClick() == ClickType.SWAP_OFFHAND
                || event.getClickedInventory() == player.getInventory() && event.getSlot() == 40))
            event.setCancelled(true);
    }
    @EventHandler public void drag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        clear(player);
        if (offhand(player) && event.getRawSlots().stream().anyMatch(slot ->
                event.getView().getInventory(slot) == player.getInventory() && event.getView().convertSlot(slot) == 40))
            event.setCancelled(true);
    }
    @EventHandler public void swap(PlayerSwapHandItemsEvent event) {
        clear(event.getPlayer());
        if (offhand(event.getPlayer())) event.setCancelled(true);
        else {
            if (strip(event.getMainHandItem())) event.setMainHandItem(event.getMainHandItem());
            if (strip(event.getOffHandItem())) event.setOffHandItem(event.getOffHandItem());
        }
    }
    @EventHandler public void consume(PlayerItemConsumeEvent event) {
        if (event.getHand() == EquipmentSlot.OFF_HAND && offhand(event.getPlayer())) event.setCancelled(true);
    }
    @EventHandler public void shoot(EntityShootBowEvent event) {
        if (event.getHand() == EquipmentSlot.OFF_HAND && event.getEntity() instanceof Player p && offhand(p))
            event.setCancelled(true);
    }
    @EventHandler public void interact(PlayerInteractEntityEvent event) {
        if (event.getHand() == EquipmentSlot.OFF_HAND && offhand(event.getPlayer())) event.setCancelled(true);
    }
    @EventHandler public void resurrect(EntityResurrectEvent event) {
        if (event.getHand() == EquipmentSlot.OFF_HAND && event.getEntity() instanceof Player p && offhand(p))
            event.setCancelled(true);
    }
    @EventHandler public void disable(PluginDisableEvent event) {
        if (event.getPlugin() != plugin) return;
        for (var player : Bukkit.getOnlinePlayers()) if (CombatTracker.owns(player)) clear(player);
        guards.clear();
    }
}
