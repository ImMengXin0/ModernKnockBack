package cn.mx.modernkb.combat;

import cn.mx.modernkb.ClassicCombatTest;
import cn.mx.modernkb.api.CombatMode;
import cn.mx.modernkb.api.HitType;
import cn.mx.modernkb.compat.MovementEfficiencySync;
import cn.mx.modernkb.config.*;
import io.papermc.paper.event.entity.EntityKnockbackEvent;
import io.papermc.paper.event.entity.EntityPushedByEntityAttackEvent;
import io.papermc.paper.threadedregions.scheduler.EntityScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.util.*;
import java.util.function.Consumer;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.damage.DamageSource;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Vector;
import org.junit.*;
import org.mockito.MockedStatic;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class ClassicTerrainTest {
    private final Settings modern = new Settings(true, false, true, true, Set.of(), Map.of(), Map.of(), Map.of());
    private final Settings classic = modern.withMode(CombatMode.CLASSIC, ClassicSettings.defaults());
    private final PlayerStore store = mock(PlayerStore.class);
    private final Player player = mock(Player.class);
    private final World world = mock(World.class);
    private final AttributeInstance efficiency = mock(AttributeInstance.class);
    private final MovementEfficiencySync sync = mock(MovementEfficiencySync.class);
    private final ClassicTerrain terrain = new ClassicTerrain(mock(Plugin.class), sync);
    private final UUID id = UUID.randomUUID();
    private final Vector push = new Vector(.4, .36075, 0);
    private final List<Runnable> tasks = new ArrayList<>();
    private final Map<net.kyori.adventure.key.Key, AttributeModifier> modifiers = new HashMap<>();
    private final EntityDamageEvent damage = mock(EntityDamageEvent.class);
    private MockedStatic<Bukkit> bukkit;

    @BeforeClass public static void attributes() { ClassicCombatTest.bootstrapAttributes(); }
    @Before public void setup() {
        bukkit = mockStatic(Bukkit.class);
        UUID wid = UUID.randomUUID();
        when(world.getUID()).thenReturn(wid);
        bukkit.when(() -> Bukkit.getWorld(wid)).thenReturn(world);
        bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(player)).thenReturn(true);
        bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(any(Location.class))).thenReturn(true);
        when(world.isChunkLoaded(0, 0)).thenReturn(true);
        when(world.getMaxHeight()).thenReturn(320);
        when(world.getMinHeight()).thenReturn(-64);
        block(3, 99, Material.SOUL_SAND);
        block(3, 100, Material.AIR);
        var frictionBlock = mock(Block.class);
        var surface = mock(Material.class);
        when(surface.getSlipperiness()).thenReturn(.6F);
        when(frictionBlock.getType()).thenReturn(surface);
        when(world.getBlockAt(any(Location.class))).thenReturn(frictionBlock);
        when(player.getLocation()).thenAnswer(call -> new Location(world, 3.5, 99.875, .5));
        when(player.hasGravity()).thenReturn(true);
        when(player.isOnGround()).thenReturn(true);
        when(player.getVelocity()).thenAnswer(call -> new Vector());
        when(player.getUniqueId()).thenReturn(id);
        when(player.getLastDamageCause()).thenReturn(damage);
        when(player.getTicksLived()).thenReturn(42);
        when(store.get(id)).thenReturn(new PlayerStore.Preference("default", false));
        var scheduler = mock(EntityScheduler.class);
        when(player.getScheduler()).thenReturn(scheduler);
        when(scheduler.runDelayed(any(), any(), any(), anyLong())).thenAnswer(call -> {
            Consumer<ScheduledTask> work = call.getArgument(1);
            var task = mock(ScheduledTask.class);
            tasks.add(() -> work.accept(task));
            return task;
        });
        when(player.getAttribute(Attribute.MOVEMENT_EFFICIENCY)).thenReturn(efficiency);
        when(efficiency.getModifier(any(NamespacedKey.class))).thenAnswer(call -> modifiers.get(call.getArgument(0)));
        doAnswer(call -> {
            AttributeModifier mod = call.getArgument(0);
            assertNull(modifiers.put(mod.getKey(), mod));
            return null;
        }).when(efficiency).addTransientModifier(any());
        doAnswer(call -> modifiers.remove(call.getArgument(0))).when(efficiency).removeModifier(any(NamespacedKey.class));
    }
    @After public void close() { bukkit.close(); }

    private void block(int x, int y, Material material) {
        Block block = mock(Block.class);
        when(block.getType()).thenReturn(material);
        when(world.getBlockAt(x, y, 0)).thenReturn(block);
    }

    private EntityKnockbackEvent hit() {
        var event = new EntityKnockbackEvent(player, EntityKnockbackEvent.Cause.ENTITY_ATTACK, push.clone());
        terrain.track(player, event, classic);
        return event;
    }

    private void send() {
        var event = new PlayerVelocityEvent(player, push.clone());
        terrain.dispatch(event, classic, store);
        assertEquals(push, event.getVelocity());
        verify(player, never()).setVelocity(any());
    }

    @Test public void oneTakeoffAndNoReplayOrResidualModifier() {
        hit();
        when(player.isOnGround()).thenReturn(false); // Leaf has already simulated one step
        send();
        assertEquals(1, modifiers.size());
        send();
        verify(sync, times(1)).send(player);
        tasks.forEach(Runnable::run);
        assertTrue(modifiers.isEmpty());
        verify(efficiency, never()).setBaseValue(anyDouble());
    }

    @Test public void cancelledChangedOrStaleMovementCannotActivateProtection() {
        hit().setCancelled(true);
        send();
        hit();
        var veto = new PlayerVelocityEvent(player, push.clone());
        veto.setCancelled(true);
        terrain.dispatch(veto, classic, store);
        send();
        hit();
        terrain.dispatch(new PlayerVelocityEvent(player, new Vector(.15, .2, 0)), classic, store);
        hit();
        terrain.dispatch(new PlayerVelocityEvent(player, push.clone()), modern, store);
        hit();
        when(player.getTicksLived()).thenReturn(44);
        send();
        hit();
        when(player.getLastDamageCause()).thenReturn(mock(EntityDamageEvent.class));
        send();
        hit();
        when(store.get(id)).thenReturn(new PlayerStore.Preference("default", true));
        send();
        verifyNoInteractions(sync);
        assertTrue(modifiers.isEmpty());
    }

    @Test public void onlySlowBlocksUnderTheFirstStepNeedProtection() {
        for (Material type : List.of(Material.STONE, Material.ICE, Material.BLUE_ICE, Material.SLIME_BLOCK,
                Material.SOUL_SOIL, Material.STONE_SLAB)) {
            block(3, 99, type);
            hit();
            send();
        }
        block(3, 99, Material.SOUL_SAND);
        block(4, 99, Material.AIR);
        block(4, 100, Material.AIR);
        when(player.getLocation()).thenAnswer(call -> new Location(world, 3.8, 99.875, .5));
        hit();
        send(); // crossed off the edge
        when(player.getLocation()).thenAnswer(call -> new Location(world, 3.5, 99.875, .5));
        when(efficiency.getValue()).thenReturn(1d);
        hit();
        send(); // Soul Speed already handles it
        when(efficiency.getValue()).thenReturn(0d);
        when(player.isInWater()).thenReturn(true);
        hit();
        send();
        verifyNoInteractions(sync);
        when(player.isInWater()).thenReturn(false);
        block(3, 99, Material.HONEY_BLOCK);
        hit();
        send();
        verify(sync).send(player);
    }

    @Test public void teleportAndOldCleanupCannotLeakOrClearANewerHit() {
        hit();
        send();
        Runnable old = tasks.getLast();
        terrain.clear(player);
        assertTrue(modifiers.isEmpty());
        hit();
        send();
        old.run();
        assertEquals(1, modifiers.size());
        tasks.getLast().run();
        assertTrue(modifiers.isEmpty());
    }

    @Test public void noForeignRegionOrUnloadedChunkRead() {
        bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(any(Location.class))).thenReturn(false);
        assertFalse(ClassicTerrain.slowedAt(new Location(world, 2, 99.875, 0)));
        bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(any(Location.class))).thenReturn(true);
        assertFalse(ClassicTerrain.slowedAt(new Location(world, 19, 99.875, 0)));
        verify(world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
    }

    @Test public void restoresOnlyTheExactThreeAxisClassicStepWithPartialEfficiency() {
        var delivery = new ClassicProjectileDelivery();
        var arrow = mock(Arrow.class);
        var source = mock(DamageSource.class);
        when(damage.getDamageSource()).thenReturn(source);
        when(source.getDirectEntity()).thenReturn(arrow);
        var gravity = mock(AttributeInstance.class);
        when(gravity.getValue()).thenReturn(.08);
        when(player.getAttribute(Attribute.GRAVITY)).thenReturn(gravity);
        when(efficiency.getValue()).thenReturn(.5);
        var hit = new EntityPushedByEntityAttackEvent(player, EntityKnockbackEvent.Cause.ENTITY_ATTACK, arrow, push.clone());
        Vector aged = new Vector(.1528800281715405, .2751350053548813, 0);
        for (Settings config : List.of(classic, modern)) {
            for (Vector actual : List.of(aged, aged.clone().setZ(.01), aged.clone().setY(.26), aged.clone().setX(.08736))) {
                when(player.getVelocity()).thenReturn(new Vector());
                delivery.record(hit, HitType.ARROW, config);
                when(player.getVelocity()).thenReturn(actual);
                var event = new PlayerVelocityEvent(player, actual.clone());
                delivery.consume(event, config, store);
                assertEquals(config == classic && actual == aged ? push : actual, event.getVelocity());
                assertNull(delivery.consume(event, config, store));
            }
        }
    }

    @Test public void cancelledPunchComponentPreservesOnlyItsOwnArrowsSample() {
        var delivery = new ClassicProjectileDelivery();
        var arrow = mock(Arrow.class);
        var source = mock(DamageSource.class);
        when(damage.getDamageSource()).thenReturn(source);
        when(source.getDirectEntity()).thenReturn(arrow);
        var gravity = mock(AttributeInstance.class);
        when(gravity.getValue()).thenReturn(.08);
        when(player.getAttribute(Attribute.GRAVITY)).thenReturn(gravity);
        block(5, 99, Material.SOUL_SAND);
        block(5, 100, Material.AIR);
        var punch = new Vector(1.6, .36075, 0);
        var hit = new EntityPushedByEntityAttackEvent(player, EntityKnockbackEvent.Cause.ENTITY_ATTACK, arrow, punch.clone());
        var aged = new Vector(.3494400457954413, .2751350053548813, 0);
        for (Arrow second : List.of(arrow, mock(Arrow.class))) {
            when(player.getVelocity()).thenReturn(new Vector());
            delivery.record(hit, HitType.ARROW, classic);
            var extra = new EntityPushedByEntityAttackEvent(player, EntityKnockbackEvent.Cause.PUSH,
                    second, new Vector(1.2, .1, 0));
            delivery.begin(player, extra);
            extra.setCancelled(true);
            when(player.getVelocity()).thenReturn(aged);
            var event = new PlayerVelocityEvent(player, aged.clone());
            delivery.consume(event, classic, store);
            assertEquals(second == arrow ? punch : aged, event.getVelocity());
        }
    }
}
