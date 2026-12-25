package cn.mx.modernkb.combat;

import cn.mx.modernkb.compat.SwordEquipment;
import cn.mx.modernkb.config.*;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.BlocksAttacks;
import io.papermc.paper.datacomponent.item.blocksattacks.*;
import io.papermc.paper.event.player.PlayerItemCooldownEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.bukkit.*;
import org.bukkit.entity.AbstractArrow;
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
    private record Sword(BlocksAttacks blocks, Consumer<Player> sync) {}
    private volatile Sword sword;
    private final Map<UUID, Object> guards = new ConcurrentHashMap<>();

    public ClassicDefence(Plugin plugin, Supplier<Settings> settings, PlayerStore players) {
        this.plugin = plugin;
        this.settings = settings;
        this.players = players;
        marker = new NamespacedKey(plugin, "temporary_guard");
        prepareSwords();
    }

    /** Resolve Paper's component provider at enable/reload, never on the first inventory write. */
    public void prepareSwords() {
        Settings config = settings.get();
        if (sword == null && config.classicEnabled() && config.classic().defence().swordBlocking())
            sword = new Sword(swordComponent(), SwordEquipment.forServer(plugin));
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

    private static BlocksAttacks swordComponent() {
        // Any positive native reduction marks the whole hit as shield-blocked BEFORE
        // Bukkit damage events, suppressing hurt feedback and the victim's velocity packet.
        // Use the component only for the pose, use duration and movement slowdown.
        return BlocksAttacks.blocksAttacks().damageReductions(List.of()).blockDelaySeconds(0).disableCooldownScale(0)
                .itemDamage(ItemDamageFunction.itemDamageFunction().threshold(0).base(0).factor(0).build()).build();
    }

    private static BlocksAttacks shieldComponent(BlocksAttacks shield) {
        var reduction = DamageReduction.damageReduction().horizontalBlockingAngle(90)
                .base(.5f).factor(.5f).build();
        return BlocksAttacks.blocksAttacks().addDamageReduction(reduction).blockDelaySeconds(shield.blockDelaySeconds())
                .disableCooldownScale(shield.disableCooldownScale()).itemDamage(shield.itemDamage())
                .blockSound(shield.blockSound()).disableSound(shield.disableSound()).bypassedBy(shield.bypassedBy()).build();
    }

    // After ClassicDamage's weapon bonuses, before armour, resistance and absorption.
    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void swordDamage(EntityDamageEvent event) {
        Settings config = settings.get();
        if (!config.classicEnabled() || !config.classic().defence().swordBlocking()
                || !(event.getEntity() instanceof Player player) || !guards.containsKey(player.getUniqueId())
                || !active(player, config)
                || !player.hasActiveItem() || player.getActiveItemHand() != EquipmentSlot.HAND) return;
        ItemStack item = player.getActiveItem();
        if (!marked(item) || !item.getType().name().endsWith("_SWORD") || config.modernItem(item.getType().name())) return;
        reduceSwordHit(event);
    }

    static void reduceSwordHit(EntityDamageEvent event) {
        // 1.8 keeps (damage + 1) / 2. Do not amplify weak hits or damage zero-damage contacts.
        double damage = event.getDamage();
        if (damage <= 1 || !ClassicDamage.physical(event.getCause())) return;
        if (event.getDamageSource().getDirectEntity() instanceof AbstractArrow arrow && arrow.getPierceLevel() > 0) return;
        event.setDamage((damage + 1) * .5);
    }

    // Both sides must see the same use action. Leave custom right-click behaviour alone.
    static boolean canBlock(ItemStack item, Settings config) {
        String name = item.getType().name();
        return name.endsWith("_SWORD") && !config.modernItem(name)
                && !item.isDataOverridden(DataComponentTypes.BLOCKS_ATTACKS)
                && !item.hasData(DataComponentTypes.BLOCKS_ATTACKS)
                && !item.hasData(DataComponentTypes.CONSUMABLE)
                && !item.hasData(DataComponentTypes.EQUIPPABLE)
                && !item.hasData(DataComponentTypes.KINETIC_WEAPON)
                && !item.isDataOverridden(DataComponentTypes.USE_EFFECTS);
    }

    private void apply(ItemStack item, BlocksAttacks blocks) {
        item.setData(DataComponentTypes.BLOCKS_ATTACKS, blocks);
        item.editPersistentDataContainer(c -> c.set(marker, PersistentDataType.BYTE, (byte) 1));
    }

    /** Packet-local copy only. No player, inventory, or mutable combat state on the network thread. */
    public ItemStack swordView(ItemStack item, Settings config) {
        Sword ready = sword;
        if (ready == null || !config.classicEnabled() || !config.classic().defence().swordBlocking()
                || !canBlock(item, config)) return item;
        ItemStack copy = item.clone();
        apply(copy, ready.blocks());
        return copy;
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
        Sword ready = sword;
        boolean useSword = hand == EquipmentSlot.HAND && rule.swordBlocking() && ready != null && canBlock(item, config);
        if (!useSword && (material != Material.SHIELD || !rule.shieldReduction() || config.modernItem(material.name())
                || item.isDataOverridden(DataComponentTypes.BLOCKS_ATTACKS)
                || !item.hasData(DataComponentTypes.BLOCKS_ATTACKS))) return;
        if (player.hasCooldown(item)) return;
        if (guards.containsKey(player.getUniqueId())) clear(player);
        apply(item, useSword ? ready.blocks() : shieldComponent(item.getData(DataComponentTypes.BLOCKS_ATTACKS)));
        // CraftInventory hands out a live mirror. Replacing it again would send a duplicate
        // slot change on every press. Keep the write for shields and inventory implementations returning copies.
        if (!useSword || !marked(player.getInventory().getItem(hand))) player.getInventory().setItem(hand, item);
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
        if (useSword) ready.sync().accept(player);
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
            if (strip(item) && (!item.getType().name().endsWith("_SWORD") || marked(inventory.getItem(i))))
                inventory.setItem(i, item);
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
    // Creative packets can echo the entire client copy, unlike ordinary inventory clicks.
    @EventHandler(priority = EventPriority.LOWEST)
    public void creative(InventoryCreativeEvent event) {
        ItemStack cursor = event.getCursor();
        if (strip(cursor)) event.setCursor(cursor);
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
