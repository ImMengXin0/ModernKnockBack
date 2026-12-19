package cn.mx.modernkb.profiler;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.ToIntFunction;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** Session-local diagnostics. Never select combat settings from a client protocol. */
final class ClientProtocols {
    private record Reading(int protocol, String source) {}
    private final Map<UUID, Reading> connections = new ConcurrentHashMap<>();
    private final ToIntFunction<UUID> via;

    ClientProtocols(ToIntFunction<UUID> via) { this.via = via; }

    static ClientProtocols discover() {
        var plugins = Bukkit.getPluginManager();
        Plugin plugin = plugins == null ? null : plugins.getPlugin("ViaVersion");
        if (plugin != null && plugin.isEnabled()) {
            try {
                ClassLoader loader = plugin.getClass().getClassLoader();
                Object api = loader.loadClass("com.viaversion.viaversion.api.Via").getMethod("getAPI").invoke(null);
                Method read = loader.loadClass("com.viaversion.viaversion.api.ViaAPI").getMethod("getPlayerVersion", UUID.class);
                return new ClientProtocols(id -> {
                    try { return (int) read.invoke(api, id); }
                    catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) { return -1; }
                });
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
                // Optional API. A proxy may also have translated an upstream connection.
            }
        }
        return new ClientProtocols(id -> -1);
    }

    void prepare(Player player) { reading(player); }

    private Reading reading(Player player) {
        return connections.computeIfAbsent(player.getUniqueId(), id -> {
            int translated = via.applyAsInt(id);
            if (translated > 0) return new Reading(translated, "ViaVersion");
            int paper = player.getProtocolVersion();
            return paper > 0 ? new Reading(paper, "Paper") : null;
        });
    }

    void record(Map<String, Object> fields, String role, Player player) {
        Reading value = reading(player);
        if (value != null) {
            fields.put(role + "Protocol", value.protocol());
            fields.put(role + "ProtocolSource", value.source());
        }
    }

    void forget(UUID id) { connections.remove(id); }
}
