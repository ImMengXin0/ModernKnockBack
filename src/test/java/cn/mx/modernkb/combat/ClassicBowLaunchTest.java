package cn.mx.modernkb.combat;

import cn.mx.modernkb.api.CombatMode;
import cn.mx.modernkb.compat.ThrowableMotion;
import cn.mx.modernkb.config.*;
import io.papermc.paper.event.player.PlayerStopUsingItemEvent;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.*;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Player;
import org.bukkit.entity.SpectralArrow;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import org.junit.*;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class ClassicBowLaunchTest {
    private final Settings modern = new Settings(true, false, true, true, Set.of(), Map.of(), Map.of(), Map.of());
    private Settings config = modern.withMode(CombatMode.CLASSIC, ClassicSettings.defaults());
    private final PlayerStore store = mock(PlayerStore.class);
    private final ThrowableMotion motion = mock(ThrowableMotion.class);
    private final ClassicBowLaunch listener = new ClassicBowLaunch(() -> config, store, motion);
    private final Player player = mock(Player.class);
    private final Arrow arrow = mock(Arrow.class);
    private final World world = mock(World.class);
    private final UUID id = UUID.randomUUID();
    private MockedStatic<Bukkit> bukkit;
    private ItemStack bow, ammo;

    private static ItemStack item(Material type) {
        ItemStack stack = mock(ItemStack.class);
        when(stack.getType()).thenReturn(type);
        return stack;
    }

    @Before public void setup() {
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(player)).thenReturn(true);
        bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(arrow)).thenReturn(true);
        bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(any(Location.class))).thenReturn(true);
        when(world.isChunkLoaded(0, 0)).thenReturn(true);
        when(player.getUniqueId()).thenReturn(id);
        when(player.getTicksLived()).thenReturn(123);
        when(player.getEyeLocation()).thenReturn(new Location(world, 4, 65.62, 4, -90, 0));
        when(store.get(id)).thenReturn(new PlayerStore.Preference("default", false));
        bow = item(Material.BOW);
        ammo = item(Material.ARROW);
        when(arrow.getItemStack()).thenReturn(ammo);
        when(arrow.hasGravity()).thenReturn(true);
        when(arrow.getShooter()).thenReturn(player);
    }
    @After public void close() { bukkit.close(); }

    private void release() { listener.release(new PlayerStopUsingItemEvent(player, bow, 20)); }
    private EntityShootBowEvent shot() {
        return new EntityShootBowEvent(player, bow, ammo, arrow, EquipmentSlot.HAND, 1F, true);
    }

    @Test public void actualReleaseUsesOriginalArrowAndDoesNotCorrectExtraShots() {
        listener.shoot(shot()); // skill shot without a release
        verifyNoInteractions(motion);
        release();
        listener.shoot(shot());
        listener.shoot(shot()); // supplemental shot in the same tick
        var origin = ArgumentCaptor.forClass(Location.class);
        verify(motion).launch(same(arrow), origin.capture(), any());
        assertEquals(0, origin.getValue().toVector().distance(new Vector(4, 65.52, 4.16)), 1e-6);
        verify(arrow, never()).setDamage(anyDouble());
        verify(arrow, never()).setCritical(anyBoolean());
        verify(player, never()).getVelocity();
        verify(arrow, never()).getVelocity();
    }

    @Test public void cancelledAndExpiredReleasesCannotBeClaimedByReplacementShots() {
        release();
        var cancelled = shot();
        cancelled.setCancelled(true);
        listener.shoot(cancelled);
        listener.shoot(shot());
        release();
        when(player.getTicksLived()).thenReturn(124);
        listener.shoot(shot());
        verifyNoInteractions(motion);
    }

    @Test public void modeChangeExclusionsAndModernBowOptOutTakeEffectAtRelease() {
        release();
        Settings classic = config;
        config = modern;
        listener.shoot(shot());
        release();
        config = classic;
        listener.shoot(shot());
        config = classic.withItems(new ItemCombat(Set.of("BOW"), modern));
        release(); listener.shoot(shot());
        config = classic;
        when(store.get(id)).thenReturn(new PlayerStore.Preference("default", true));
        release(); listener.shoot(shot());
        verifyNoInteractions(motion);
    }

    @Test public void crossbowsSpecialAmmoAndAlreadySpawnedArrowsKeepTheirFlight() {
        release();
        listener.shoot(new EntityShootBowEvent(player, item(Material.CROSSBOW), ammo, arrow, EquipmentSlot.HAND, 1F, true));
        release();
        var spectral = shot();
        spectral.setProjectile(mock(SpectralArrow.class));
        listener.shoot(spectral);
        when(ammo.getType()).thenReturn(Material.TIPPED_ARROW);
        release(); listener.shoot(shot());
        when(ammo.getType()).thenReturn(Material.ARROW);
        when(arrow.isInWorld()).thenReturn(true);
        release(); listener.shoot(shot());
        verifyNoInteractions(motion);
    }

    @Test public void cannotMoveAnArrowAcrossAnUnownedOrUnloadedBoundary() {
        bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(any(Location.class))).thenReturn(false);
        release(); listener.shoot(shot());
        verify(world, never()).isChunkLoaded(anyInt(), anyInt());
        bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(any(Location.class))).thenReturn(true);
        when(world.isChunkLoaded(0, 0)).thenReturn(false);
        release(); listener.shoot(shot());
        verifyNoInteractions(motion);
    }
}
