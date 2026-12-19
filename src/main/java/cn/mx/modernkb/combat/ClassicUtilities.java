package cn.mx.modernkb.combat;

import cn.mx.modernkb.compat.ThrowableMotion;
import cn.mx.modernkb.config.*;
import com.destroystokyo.paper.event.player.PlayerLaunchProjectileEvent;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.consumable.ConsumeEffect;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.entity.SplashPotion;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.view.BrewingStandView;

/** Per-player rules. Do not remove recipes globally or change unrelated teleports. */
public final class ClassicUtilities implements Listener {
    private final Supplier<Settings> settings;
    private final PlayerStore players;
    private final ThrowableMotion motion;
    private final Set<Location> credits = ConcurrentHashMap.newKeySet();

    public ClassicUtilities(Supplier<Settings> settings, PlayerStore players, ThrowableMotion motion) {
        this.settings = settings;
        this.players = players;
        this.motion = motion;
    }

    private boolean active(Player player, Settings config) {
        return config.classicEnabled() && CombatTracker.owns(player) && !players.get(player.getUniqueId()).excluded();
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void launch(PlayerLaunchProjectileEvent event) {
        if (!(event.getProjectile() instanceof SplashPotion potion) || !potion.hasGravity()) return;
        Settings config = settings.get();
        if (!config.classic().utilities().potionThrowing() || config.modernItem("SPLASH_POTION")
                || !active(event.getPlayer(), config)) return;
        var shot = ClassicProjectileLaunch.splash(ClassicProjectileLaunch.eye(event.getPlayer()), ThreadLocalRandom.current());
        if (!shot.canPlace()) return;
        double drag = potion.isInWater() ? ClassicThrowableFlight.WATER : ClassicThrowableFlight.AIR;
        var velocity = shot.firstStep().clone().multiply(1 / drag);
        motion.launch(potion, shot.origin(), velocity.setY(velocity.getY() + .05));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void fire(EntityDamageEvent event) {
        if (event.getCause() != EntityDamageEvent.DamageCause.FIRE || !(event.getEntity() instanceof Player p)
                || p.getFireTicks() > 0 || p.isInWaterOrRain() || p.isInvulnerable()) return;
        Settings config = settings.get();
        var rules = config.classic().utilities();
        if (!rules.instantFire() || !active(p, config)) return;
        var block = p.getLocation().getBlock();
        if (block.getType() != Material.FIRE && block.getType() != Material.SOUL_FIRE) return;
        var ignite = new EntityCombustByBlockEvent(block, p, rules.fireTicks() / 20f);
        if (ignite.callEvent() && ignite.getDuration() > 0) p.setFireTicks(Math.round(ignite.getDuration() * 20));
    }

    private boolean denied(Player player, ItemStack output) {
        if (output == null) return false;
        Settings config = settings.get();
        var rules = config.classic().utilities();
        return rules.restrictCrafting() && rules.deniedRecipes().contains(output.getType())
                && !config.modernItem(output.getType().name()) && active(player, config);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void prepare(PrepareItemCraftEvent event) {
        if (!event.isRepair() && event.getView().getPlayer() instanceof Player player
                && denied(player, event.getInventory().getResult())) event.getInventory().setResult(null);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void craft(CraftItemEvent event) {
        if (event.getWhoClicked() instanceof Player player && denied(player, event.getCurrentItem()))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void chorus(PlayerItemConsumeEvent event) {
        ItemStack item = event.getItem();
        if (item.getType() != Material.CHORUS_FRUIT) return;
        Settings config = settings.get();
        if (!active(event.getPlayer(), config) || config.modernItem("CHORUS_FRUIT")) return;
        var rules = config.classic().utilities();
        if (rules.disableChorusFruit()) {
            event.setCancelled(true);
            return;
        }
        if (!rules.limitChorusTeleport() && !rules.changeChorusFood()) return;
        if (item.isDataOverridden(DataComponentTypes.CONSUMABLE) || item.isDataOverridden(DataComponentTypes.FOOD)) return;
        var consumable = item.getData(DataComponentTypes.CONSUMABLE);
        var food = item.getData(DataComponentTypes.FOOD);
        if (consumable == null || food == null) return;
        if (rules.limitChorusTeleport()) item.setData(DataComponentTypes.CONSUMABLE, consumable.toBuilder()
                .effects(List.of(ConsumeEffect.teleportRandomlyEffect((float) rules.chorusDistance() * 2))).build());
        if (rules.changeChorusFood()) item.setData(DataComponentTypes.FOOD, food.toBuilder()
                .nutrition(rules.chorusNutrition()).saturation((float) rules.chorusSaturation()).build());
        boolean creative = event.getPlayer().getGameMode() == GameMode.CREATIVE;
        if (event.getReplacement() == null && (creative || item.getAmount() > 1))
            event.setReplacement(event.getItem().asQuantity(creative ? item.getAmount() : item.getAmount() - 1));
        event.setItem(item);
    }

    private void topUp(BrewingStandView view) {
        Settings config = settings.get();
        if (!config.classic().utilities().freeBrewing() || !(view.getPlayer() instanceof Player p)
                || !active(p, config) || view.getFuelLevel() != 0) return;
        Location at = view.getTopInventory().getLocation();
        if (at == null) return;
        credits.add(at);
        view.setFuelLevel(1);
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void open(InventoryOpenEvent event) {
        if (event.getView() instanceof BrewingStandView view) topUp(view);
    }
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void click(InventoryClickEvent event) {
        if (event.getView() instanceof BrewingStandView view) topUp(view);
    }
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void brew(BrewEvent event) {
        if (!settings.get().classic().utilities().freeBrewing()) return;
        for (var viewer : event.getContents().getViewers())
            if (viewer.getOpenInventory() instanceof BrewingStandView view) topUp(view);
    }
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void fuel(BrewingStandFuelEvent event) {
        // A stand with powder in the fuel slot tries to refill as soon as brewing starts.
        var config = settings.get();
        if (!config.classic().utilities().freeBrewing() || !config.classicEnabled()
                || !(event.getBlock().getState(false) instanceof org.bukkit.block.BrewingStand stand)) return;
        for (var viewer : stand.getInventory().getViewers()) {
            if (viewer instanceof Player p && active(p, config)) {
                credits.add(event.getBlock().getLocation());
                event.setFuelPower(1);
                event.setConsuming(false);
                return;
            }
        }
    }
    @EventHandler public void close(InventoryCloseEvent event) {
        if (credits.isEmpty() || !(event.getView() instanceof BrewingStandView view)) return;
        var inventory = view.getTopInventory();
        if (inventory.getViewers().stream().anyMatch(other -> other != event.getPlayer())) return;
        Location at = inventory.getLocation();
        // Paper's menu setter rejects zero. Use the live tile, never a stale inventory snapshot.
        if (at != null && credits.remove(at) && view.getFuelLevel() == 1
                && at.getBlock().getState(false) instanceof org.bukkit.block.BrewingStand stand
                && stand.getFuelLevel() == 1) stand.setFuelLevel(0);
    }
}
