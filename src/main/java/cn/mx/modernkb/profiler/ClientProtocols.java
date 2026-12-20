package cn.mx.modernkb.profiler;

import cn.mx.modernkb.compat.ViaProtocol;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.ToIntFunction;
import org.bukkit.entity.Player;

/** Session-local diagnostics. Never select combat settings from a client protocol. */
final class ClientProtocols {
    private record Reading(int protocol, String source) {}
    private final Map<UUID, Reading> connections = new ConcurrentHashMap<>();
    private final ToIntFunction<UUID> via;

    ClientProtocols(ToIntFunction<UUID> via) { this.via = via; }

    static ClientProtocols discover() { return new ClientProtocols(ViaProtocol.discover()); }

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
