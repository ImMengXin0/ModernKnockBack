package cn.mx.modernkb.rod;

import cn.mx.modernkb.config.PlayerStore;
import java.util.List;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.FishHook;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class RodHistoryTest {
    @Test public void relativeSweepFindsAStrafeButCannotExtendTheHookOrEnlargeTheTarget() {
        Vector start = new Vector(0, 1.5, 0), step = new Vector(1.5, 0, 0);
        BoundingBox body = new BoundingBox(.8, 0, .45, 1.4, 1.8, 1.05);
        assertTrue(Double.isFinite(RodHistory.crossing(start, step, body, 0, -.35)));
        assertFalse(Double.isFinite(RodHistory.crossing(start, step, body, 0, .35)));
        assertFalse(Double.isFinite(RodHistory.crossing(start, step, body, 0, -2)));
        assertFalse(Double.isFinite(RodHistory.crossing(start, step, body, -.35, 0)));
        assertFalse(Double.isFinite(RodHistory.crossing(start, step, body.clone().shift(1.1, 0, 0), -.4, -.35)));
        assertFalse(Double.isFinite(RodHistory.crossing(start, step, body.clone().shift(0, 3, 0), 0, -.35)));
        assertEquals(.45, body.getMinZ(), 0);
        assertEquals(1.5, step.getX(), 0);
    }
    @Test public void onlyFreshVisibleLocalMovementCanFillANativeMiss() {
        try (var bukkit = mockStatic(Bukkit.class)) {
            var history = new RodHistory();
            Player angler = mock(Player.class), target = mock(Player.class);
            var hook = mock(FishHook.class);
            var world = mock(World.class); when(world.getUID()).thenReturn(UUID.randomUUID());
            var id = UUID.randomUUID(); when(target.getUniqueId()).thenReturn(id);
            var players = mock(PlayerStore.class); when(players.get(id)).thenReturn(new PlayerStore.Preference("default", false));
            bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(angler)).thenReturn(true);
            bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(hook)).thenReturn(true);
            bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(target)).thenReturn(true);
            when(hook.getWorld()).thenReturn(world); when(hook.getLocation()).thenReturn(new Location(world, 0, 1.5, 0));
            when(target.isValid()).thenReturn(true); when(target.getWorld()).thenReturn(world);
            when(angler.canSee(target)).thenReturn(true); when(target.hasLineOfSight(hook)).thenReturn(true);
            when(angler.hasLineOfSight(target)).thenReturn(true);
            var start = new Location(world, 1.1, 0, .40);
            var last = new Location(world, 1.1, 0, .69);
            var end = new Location(world, 1.1, 0, .75);
            when(target.getLocation()).thenReturn(end);
            when(target.getBoundingBox()).thenReturn(new BoundingBox(.8, 0, .45, 1.4, 1.8, 1.05));
            when(target.getTicksLived()).thenReturn(40);
            history.move(target, start, last);
            when(target.getTicksLived()).thenReturn(41);
            history.move(target, last, end);
            var nearby = List.of(target);
            var step = new Vector(1.5, 0, 0);
            when(angler.getPing()).thenReturn(50);
            assertNull(history.pick(hook, angler, nearby, step, 2, players));
            when(angler.getPing()).thenReturn(51);
            assertNull(history.pick(hook, angler, nearby, step, 1, players));
            assertSame(target, history.pick(hook, angler, nearby, step, 2, players));
            when(angler.hasLineOfSight(target)).thenReturn(false);
            assertNull(history.pick(hook, angler, nearby, step, 2, players));
            when(angler.hasLineOfSight(target)).thenReturn(true);
            bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(target)).thenReturn(false);
            clearInvocations(target);
            assertNull(history.pick(hook, angler, nearby, step, 2, players));
            verifyNoInteractions(target);
            bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(target)).thenReturn(true);
            history.forget(target);
            assertNull(history.pick(hook, angler, nearby, step, 2, players));
            history.move(target, start, end);
            assertSame(target, history.pick(hook, angler, nearby, step, 1, players));
            when(target.getTicksLived()).thenReturn(43);
            assertNull(history.pick(hook, angler, nearby, step, 2, players));
        }
    }
}
