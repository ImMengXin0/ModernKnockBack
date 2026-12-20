package cn.mx.modernkb.compat;

import cn.mx.modernkb.api.CombatMode;
import cn.mx.modernkb.combat.CombatTracker;
import cn.mx.modernkb.config.*;
import cn.mx.modernkb.rod.RodListener;
import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent;
import io.papermc.paper.threadedregions.scheduler.EntityScheduler;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.FishHook;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.Plugin;
import org.junit.*;
import org.mockito.MockedStatic;
import static org.bukkit.event.player.PlayerFishEvent.State.*;
import static org.bukkit.inventory.EquipmentSlot.*;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class RodSwingTest {
    private final Player player = mock(Player.class);
    private final FishHook hook = mock(FishHook.class);
    private final List<EquipmentSlot> seen = new ArrayList<>();
    private int protocol = 777;
    private final RodSwing swings = new RodSwing(id -> protocol, (caster, hand) -> {
        assertSame(player, caster);
        seen.add(hand);
    });
    private final EntityAddToWorldEvent spawn = mock(EntityAddToWorldEvent.class);
    private MockedStatic<Bukkit> bukkit;
    private Settings settings;
    private RodListener listener;

    @Before public void setup() {
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(player)).thenReturn(true);
        bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(hook)).thenReturn(true);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(hook.getShooter()).thenReturn(player);
        when(hook.getEntityId()).thenReturn(13);
        when(hook.isValid()).thenReturn(true);
        when(hook.getScheduler()).thenReturn(mock(EntityScheduler.class));
        when(hook.getPersistentDataContainer()).thenReturn(mock(PersistentDataContainer.class));
        when(spawn.getEntity()).thenReturn(hook);
        PlayerStore players = mock(PlayerStore.class);
        when(players.get(player.getUniqueId())).thenReturn(new PlayerStore.Preference("default", false));
        settings = new Settings(true, false, true, true, Set.of(),
                Map.of("default", KnockbackProfile.read(new YamlConfiguration())), Map.of(), Map.of());
        listener = new RodListener(mock(Plugin.class), () -> settings, players, mock(CombatTracker.class),
                null, RodCollision.nativeOnly(), null, swings);
    }
    @After public void close() { bukkit.close(); }

    private PlayerFishEvent fish(EquipmentSlot hand, PlayerFishEvent.State state) {
        return new PlayerFishEvent(player, null, hook, hand, state);
    }

    @Test public void oldClientsAndServersWithNativePredictionDoNotRelay() {
        for (int version : new int[]{774, 775, 776, 779, -1}) {
            protocol = version;
            listener.accepted(fish(HAND, FISHING));
            listener.spawned(spawn);
            listener.accepted(fish(HAND, REEL_IN));
        }
        assertTrue(seen.isEmpty());
        for (String version : List.of("26.3", "26.4")) {
            bukkit.when(Bukkit::getMinecraftVersion).thenReturn(version);
            assertSame(RodSwing.DISABLED, RodSwing.forServer(mock(Plugin.class)));
        }
    }

    @Test public void classicInterceptedPullStillShowsExactlyOneReelUsingTheActualHand() {
        settings = settings.withMode(CombatMode.CLASSIC, ClassicSettings.defaults());
        listener.accepted(fish(OFF_HAND, FISHING));
        assertTrue(seen.isEmpty());
        listener.spawned(spawn);
        listener.spawned(spawn);
        var reel = new PlayerFishEvent(player, mock(Player.class), hook, HAND, CAUGHT_ENTITY);
        listener.preventClassicPull(reel);
        listener.accepted(reel);
        assertTrue(reel.isCancelled());
        verify(hook).remove();
        verify(hook, never()).pullHookedEntity();
        assertEquals(List.of(OFF_HAND, HAND), seen);
        verify(player, never()).swingMainHand();
        verify(player, never()).swingOffHand();
    }

    @Test public void modernMultipleLootEventsAndBitesDoNotAddSwings() {
        protocol = 778;
        listener.accepted(fish(OFF_HAND, FISHING));
        listener.spawned(spawn);
        listener.accepted(fish(null, BITE));
        var blocked = fish(HAND, REEL_IN);
        blocked.setCancelled(true);
        listener.accepted(blocked);
        assertEquals(List.of(OFF_HAND), seen);
        listener.accepted(fish(null, CAUGHT_FISH));
        listener.accepted(fish(OFF_HAND, CAUGHT_FISH));
        assertEquals(List.of(OFF_HAND, OFF_HAND), seen);
    }

    @Test public void lateReelFromAnOlderHookDoesNotConsumeTheNewSwing() {
        listener.accepted(fish(HAND, FISHING));
        listener.spawned(spawn);
        var earlier = mock(FishHook.class);
        bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(earlier)).thenReturn(true);
        when(earlier.getEntityId()).thenReturn(12);
        listener.accepted(new PlayerFishEvent(player, null, earlier, OFF_HAND, REEL_IN));
        listener.accepted(fish(HAND, REEL_IN));
        assertEquals(List.of(HAND, HAND), seen);
    }

    @Test public void cancelledOrUnspawnedCastAndReloadCannotLeakAnAnimation() {
        var blocked = fish(HAND, FISHING);
        blocked.setCancelled(true);
        listener.accepted(blocked);
        listener.spawned(spawn);
        listener.accepted(fish(HAND, FISHING));
        listener.accepted(fish(HAND, REEL_IN));
        listener.accepted(fish(HAND, FISHING));
        listener.reset();
        listener.spawned(spawn);
        listener.accepted(fish(HAND, REEL_IN));
        assertTrue(seen.isEmpty());
    }
}
