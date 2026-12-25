package cn.mx.modernkb.compat;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** Flush the normal equipment change before remote clients latch the sword's use duration. */
public final class SwordEquipment {
    private SwordEquipment() {}

    public static Consumer<Player> forServer(Plugin plugin) {
        try {
            var handle = Class.forName("org.bukkit.craftbukkit.entity.CraftPlayer").getMethod("getHandle");
            var detect = handle.getReturnType().getMethod("detectEquipmentUpdates");
            var failed = new AtomicBoolean();
            return player -> {
                if (failed.get()) return;
                try { detect.invoke(handle.invoke(player)); }
                catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
                    if (failed.compareAndSet(false, true))
                        plugin.getLogger().warning("Using normal sword equipment sync: " + ex);
                }
            };
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            plugin.getLogger().warning("Early sword equipment sync unavailable: " + ex);
            return player -> {};
        }
    }
}
