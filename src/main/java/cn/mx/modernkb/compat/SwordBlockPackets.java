package cn.mx.modernkb.compat;

import cn.mx.modernkb.combat.ClassicDefence;
import cn.mx.modernkb.config.Settings;
import java.lang.reflect.*;
import java.util.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

/** Predict native sword use before the first click, including a same-tick hotbar switch. */
final class SwordBlockPackets {
    private final Class<?> slot, content, direct;
    private final Method mirror, copy;
    private final Method menuId, index, state, item;
    private final Method contentId, contentState, items, cursor;
    private final Method directIndex, directItem;
    private final Constructor<?> newSlot, newContent, newDirect;
    private final ClassicDefence defence;
    private final Plugin plugin;
    private volatile boolean failed;

    private static Class<?> packet(String name) throws ClassNotFoundException {
        return Class.forName("net.minecraft.network.protocol.game.Clientbound" + name + "Packet");
    }
    SwordBlockPackets(Plugin plugin, ClassicDefence defence, Class<?> craft, Class<?> stack, Class<?> slot,
                      Class<?> content, Class<?> direct) throws ReflectiveOperationException {
        this.slot = slot;
        this.content = content;
        this.direct = direct;
        mirror = mirrorMethod(craft, stack);
        copy = craft.getMethod("asNMSCopy", ItemStack.class);
        menuId = slot.getMethod("getContainerId");
        index = slot.getMethod("getSlot");
        state = slot.getMethod("getStateId");
        item = slot.getMethod("getItem");
        contentId = content.getMethod("containerId");
        contentState = content.getMethod("stateId");
        items = content.getMethod("items");
        cursor = content.getMethod("carriedItem");
        directIndex = direct.getMethod("slot");
        directItem = direct.getMethod("contents");
        newSlot = slot.getConstructor(int.class, int.class, int.class, stack);
        newContent = content.getConstructor(int.class, int.class, List.class, stack);
        newDirect = direct.getConstructor(int.class, stack);
        this.plugin = plugin;
        this.defence = defence;
    }

    private static Method mirrorMethod(Class<?> craft, Class<?> stack) throws NoSuchMethodException {
        try { return craft.getMethod("asBukkitMirror", stack); } // Paper 26.3+
        catch (NoSuchMethodException older) { return craft.getMethod("asCraftMirror", stack); }
    }

    static SwordBlockPackets forServer(Plugin plugin, ClassicDefence defence) {
        if (defence == null) return null;
        try {
            return new SwordBlockPackets(plugin, defence, Class.forName("org.bukkit.craftbukkit.inventory.CraftItemStack"),
                    Class.forName("net.minecraft.world.item.ItemStack"), packet("ContainerSetSlot"),
                    packet("ContainerSetContent"), packet("SetPlayerInventory"));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            plugin.getLogger().warning("Sword prediction unavailable, keeping server-side blocking: " + ex);
            return null;
        }
    }

    private Object project(Object value, Settings config) throws ReflectiveOperationException {
        ItemStack original = (ItemStack) mirror.invoke(null, value);
        ItemStack view = defence.swordView(original, config);
        return view == original ? value : copy.invoke(null, view);
    }

    // Only the recipient's own hotbar. Other menus do not have the player inventory's layout.
    Object transform(Object packet, Settings config) {
        if (failed) return packet;
        try {
            if (slot.isInstance(packet)) {
                int pos = (int) index.invoke(packet);
                if (pos < 36 || pos > 44 || (int) menuId.invoke(packet) != 0) return packet;
                Object old = item.invoke(packet), view = project(old, config);
                if (view != old) return newSlot.newInstance(0, state.invoke(packet), pos, view);
            } else if (direct.isInstance(packet)) {
                int pos = (int) directIndex.invoke(packet);
                if (pos < 0 || pos > 8) return packet;
                Object old = directItem.invoke(packet), view = project(old, config);
                if (view != old) return newDirect.newInstance(pos, view);
            } else if (content.isInstance(packet) && (int) contentId.invoke(packet) == 0) {
                List<?> original = (List<?>) items.invoke(packet);
                List<Object> changed = null;
                for (int i = 36; i <= 44 && i < original.size(); i++) {
                    Object old = original.get(i), view = project(old, config);
                    if (view == old) continue;
                    if (changed == null) changed = new ArrayList<>(original);
                    changed.set(i, view);
                }
                if (changed != null) return newContent.newInstance(0, contentState.invoke(packet), changed, cursor.invoke(packet));
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            failed = true;
            plugin.getLogger().warning("Sword prediction failed, keeping original inventory packets: " + ex);
        }
        return packet;
    }
}
