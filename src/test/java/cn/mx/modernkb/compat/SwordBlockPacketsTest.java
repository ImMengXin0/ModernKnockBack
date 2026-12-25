package cn.mx.modernkb.compat;

import cn.mx.modernkb.combat.ClassicDefence;
import cn.mx.modernkb.config.Settings;
import java.util.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class SwordBlockPacketsTest {
    public record Stack(ItemStack value) {
        public static ItemStack asBukkitMirror(Stack stack) { return stack.value(); }
        public static Stack asNMSCopy(ItemStack value) { return new Stack(value); }
    }
    public static class OldCraft {
        public static ItemStack asCraftMirror(Stack stack) { return stack.value(); }
        public static Stack asNMSCopy(ItemStack value) { return new Stack(value); }
    }
    public record Slot(int getContainerId, int getStateId, int getSlot, Stack getItem) {}
    public record Contents(int containerId, int stateId, List<Stack> items, Stack carriedItem) {}
    public record Direct(int slot, Stack contents) {}

    private final Settings config = mock(Settings.class);
    private final Stack sword = new Stack(mock(ItemStack.class));
    private final Stack preview = new Stack(mock(ItemStack.class));
    private final Stack other = new Stack(mock(ItemStack.class));
    private SwordBlockPackets packets;

    @Before public void setUp() throws Exception { packets = codec(Stack.class); }
    private SwordBlockPackets codec(Class<?> craft) throws Exception {
        var defence = mock(ClassicDefence.class);
        when(defence.swordView(sword.value(), config)).thenReturn(preview.value());
        when(defence.swordView(other.value(), config)).thenReturn(other.value());
        return new SwordBlockPackets(mock(Plugin.class), defence, craft, Stack.class, Slot.class, Contents.class, Direct.class);
    }

    @Test public void olderCraftMirrorAlsoPredictsSwordBeforeFirstUse() throws Exception {
        assertEquals(new Direct(2, preview), codec(OldCraft.class).transform(new Direct(2, sword), config));
    }

    @Test public void firstAndLastSwordAreReadyBeforeSelectingEitherWithoutMutatingSharedInventory() {
        var items = new ArrayList<>(Collections.nCopies(46, other));
        for (int i : List.of(9, 35, 36, 44, 45)) items.set(i, sword);
        var original = new Contents(0, 572, List.copyOf(items), sword);
        var view = (Contents) packets.transform(original, config);
        assertEquals(572, view.stateId());
        assertSame(sword, view.carriedItem());
        assertEquals(items, original.items());
        items.set(36, preview);
        items.set(44, preview);
        assertEquals(items, view.items());
    }

    @Test public void slotCorrectionsAndDirectInventoryPacketsHaveDifferentNumbering() {
        assertEquals(new Slot(0, 712, 36, preview), packets.transform(new Slot(0, 712, 36, sword), config));
        assertEquals(new Slot(0, 714, 44, preview), packets.transform(new Slot(0, 714, 44, sword), config));
        assertEquals(new Direct(0, preview), packets.transform(new Direct(0, sword), config));
        assertEquals(new Direct(8, preview), packets.transform(new Direct(8, sword), config));
    }

    @Test public void noChangeToChestViewsOffhandOrNonSwordSync() {
        for (var packet : List.of(new Contents(7, 55, Collections.nCopies(54, sword), sword),
                new Slot(7, 56, 36, sword), new Slot(0, 57, 45, sword), new Slot(0, 58, 35, sword),
                new Slot(0, 59, 36, other), new Direct(-1, sword), new Direct(9, sword),
                new Contents(0, 60, Collections.nCopies(46, other), sword), new Object())) {
            assertSame(packet, packets.transform(packet, config));
        }
    }
}
