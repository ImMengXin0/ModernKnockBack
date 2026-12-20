package cn.mx.modernkb.compat;

import java.lang.reflect.Method;
import java.util.UUID;
import java.util.function.ToIntFunction;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

/** Read the original client protocol when ViaVersion translates on this server. */
public final class ViaProtocol {
    private ViaProtocol() {}

    public static ToIntFunction<UUID> discover() {
        var plugins = Bukkit.getPluginManager();
        Plugin plugin = plugins == null ? null : plugins.getPlugin("ViaVersion");
        if (plugin != null && plugin.isEnabled()) {
            try {
                ClassLoader loader = plugin.getClass().getClassLoader();
                Object api = loader.loadClass("com.viaversion.viaversion.api.Via").getMethod("getAPI").invoke(null);
                Method read = loader.loadClass("com.viaversion.viaversion.api.ViaAPI").getMethod("getPlayerVersion", UUID.class);
                return id -> {
                    try { return (int) read.invoke(api, id); }
                    catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) { return -1; }
                };
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
                // Optional API. A proxy may also have translated an upstream connection.
            }
        }
        return id -> -1;
    }
}
