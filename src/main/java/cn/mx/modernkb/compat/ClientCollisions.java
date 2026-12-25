package cn.mx.modernkb.compat;

import cn.mx.modernkb.combat.ClassicDefence;
import cn.mx.modernkb.combat.CombatTracker;
import cn.mx.modernkb.config.*;
import io.netty.channel.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.*;
import org.bukkit.plugin.Plugin;

/** Classic client rules plus timely delivery of the recipient's velocity in either combat mode. */
public final class ClientCollisions implements Listener, AutoCloseable {
    private static final String HANDLER = "modernkb_collision";
    private final Plugin plugin;
    private final Supplier<Settings> settings;
    private final PlayerStore players;
    private final TeamPacketCodec codec;
    private final boolean predictsSwords;
    private final Map<UUID, Overlay> connections = new ConcurrentHashMap<>();
    private volatile boolean closed;
    private final MotionWriteProbe probe;

    public ClientCollisions(Plugin plugin, Supplier<Settings> settings, PlayerStore players) throws ReflectiveOperationException {
        this(plugin, settings, players, null);
    }
    public ClientCollisions(Plugin plugin, Supplier<Settings> settings, PlayerStore players, MotionWriteProbe probe) throws ReflectiveOperationException {
        this(plugin, settings, players, probe, null);
    }
    public ClientCollisions(Plugin plugin, Supplier<Settings> settings, PlayerStore players, MotionWriteProbe probe,
                            ClassicDefence defence) throws ReflectiveOperationException {
        this.probe = probe;
        this.plugin = plugin; this.settings = settings; this.players = players;
        var swords = SwordBlockPackets.forServer(plugin, defence);
        predictsSwords = swords != null;
        codec = new TeamPacketCodec(swords);
    }
    record View(boolean classic, boolean legacyHitEffects, boolean timelyVelocity, Settings swordSettings) {
        View(boolean classic, boolean legacyHitEffects, boolean timelyVelocity) { this(classic, legacyHitEffects, timelyVelocity, null); }
        View(boolean classic, boolean legacyHitEffects) { this(classic, legacyHitEffects, classic); }
    }
    private View view(UUID id) {
        Settings config = settings.get();
        boolean active = !closed && config.enabled() && !players.get(id).excluded();
        boolean classic = active && config.classicEnabled();
        return new View(classic, config.classic().legacyHitEffects(), active,
                predictsSwords && classic && config.classic().defence().swordBlocking() ? config : null);
    }
    private void refreshSwords(Player player, Overlay overlay) {
        boolean enabled = view(player.getUniqueId()).swordSettings() != null;
        if (!enabled && !overlay.previewing) return;
        overlay.previewing = enabled;
        // Only lifecycle changes / menu returns need a resync. Normal use and release use the native packets.
        for (int i = 0; i < 9; i++) {
            var stack = player.getInventory().getItem(i);
            if (stack != null && stack.getType().name().endsWith("_SWORD")) {
                player.updateInventory();
                break;
            }
        }
    }
    @EventHandler(priority = EventPriority.MONITOR)
    public void closeMenu(InventoryCloseEvent event) {
        if (!predictsSwords || !(event.getPlayer() instanceof Player player)) return;
        Overlay overlay = connections.get(player.getUniqueId());
        if (overlay == null || !overlay.previewing) return;
        player.getScheduler().run(plugin, task -> {
            if (!closed && connections.get(player.getUniqueId()) == overlay) refreshSwords(player, overlay);
        }, null);
    }
    public void reconcile(Player player) {
        if (closed || !CombatTracker.owns(player)) return;
        UUID id = player.getUniqueId();
        Overlay existing = connections.get(id);
        if (existing != null) {
            existing.selfEntityId(player.getEntityId());
            existing.refresh();
            refreshSwords(player, existing);
            return;
        }
        try {
            Channel channel = codec.channel(player);
            var state = new CollisionTeams<Object>(player.getName(), "mkb" + UUID.randomUUID().toString().replace("-", "").substring(0, 13),
                    codec.noCollision(null), codec::noCollision);
            for (Object message : codec.snapshot(player)) state.accept(codec.decode(message));
            var overlay = new Overlay(channel, state, codec,
                    message -> plugin.getLogger().warning(message), player.getEntityId(), () -> view(id));
            overlay.observe(id, probe);
            if (connections.putIfAbsent(id, overlay) != null) return;
            channel.eventLoop().execute(() -> {
                if (closed || connections.get(id) != overlay || !channel.isActive()) { connections.remove(id, overlay); return; }
                channel.pipeline().addBefore("packet_handler", HANDLER, overlay);
                overlay.update(channel.pipeline().context(overlay));
            });
            // The login inventory can precede pipeline installation.
            if (predictsSwords) player.getScheduler().run(plugin, task -> {
                if (!closed && connections.get(id) == overlay) refreshSwords(player, overlay);
            }, null);
        } catch (ReflectiveOperationException ex) { throw new IllegalStateException("Cannot install classic client collision rules", ex); }
    }
    public void refreshAll() {
        connections.values().forEach(Overlay::refresh);
        for (Player player : Bukkit.getOnlinePlayers()) player.getScheduler().run(plugin, task -> reconcile(player), null);
    }
    @EventHandler(priority = EventPriority.LOWEST) public void join(PlayerJoinEvent event) { reconcile(event.getPlayer()); }
    @EventHandler(priority = EventPriority.MONITOR) public void respawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        if (!CombatTracker.owns(player)) return;
        Overlay overlay = connections.get(player.getUniqueId());
        if (overlay != null) overlay.selfEntityId(player.getEntityId());
        // Refresh again after the core has finished replacing the respawned player handle.
        player.getScheduler().run(plugin, task -> reconcile(player), null);
    }
    @EventHandler public void quit(PlayerQuitEvent event) {
        Overlay overlay = connections.remove(event.getPlayer().getUniqueId());
        if (overlay != null) overlay.remove();
    }
    @Override public void close() {
        closed = true;
        if (predictsSwords) for (Player player : Bukkit.getOnlinePlayers()) {
            Overlay overlay = connections.get(player.getUniqueId());
            if (overlay != null && overlay.previewing && CombatTracker.owns(player)) refreshSwords(player, overlay);
        }
        connections.values().forEach(Overlay::remove); connections.clear();
    }
    static final class Overlay extends ChannelDuplexHandler {
        private final Channel channel;
        private final CollisionTeams<Object> state;
        private final TeamPacketCodec codec;
        private final Supplier<View> view;
        private final Consumer<String> warning;
        private volatile int selfEntityId;
        private volatile boolean previewing;
        Overlay(Channel channel, CollisionTeams<Object> state, TeamPacketCodec codec, BooleanSupplier active, Consumer<String> warning) {
            this(channel, state, codec, active, warning, -1);
        }
        Overlay(Channel channel, CollisionTeams<Object> state, TeamPacketCodec codec, BooleanSupplier active,
                Consumer<String> warning, int selfEntityId) {
            this(channel, state, codec, warning, selfEntityId, () -> new View(active.getAsBoolean(), true));
        }
        Overlay(Channel channel, CollisionTeams<Object> state, TeamPacketCodec codec,
                Consumer<String> warning, int selfEntityId, Supplier<View> view) {
            this.channel = channel; this.state = state; this.codec = codec; this.view = view; this.warning = warning;
            this.selfEntityId = selfEntityId;
        }
        private UUID recipient;
        private MotionWriteProbe probe;
        void observe(UUID id, MotionWriteProbe probe) { this.recipient = id; this.probe = probe; }
        private boolean positionUnavailable;
        @Override public void channelRead(ChannelHandlerContext context, Object packet) {
            if (probe != null && !positionUnavailable) {
                try {
                    if (probe.recordingPositions() && codec.isPosition(packet))
                        probe.positionReceived(recipient, System.nanoTime());
                } catch (RuntimeException unavailable) {
                    positionUnavailable = true;
                    warning.accept("Profiler position observer disabled on this connection: " + unavailable);
                }
            }
            context.fireChannelRead(packet);
        }
        private MotionWriteProbe.Capture motionTarget() {
            try {
                return probe == null ? null : probe.motionTarget(recipient);
            } catch (RuntimeException unavailable) {
                probe = null;
                warning.accept("Profiler motion observer disabled on this connection: " + unavailable);
                return null;
            }
        }
        private record Observation(Object packet, int self, ChannelPromise tracked, MotionWriteProbe.Capture capture, long submitted) {}
        private void observeWrite(Observation write) {
            ChannelPromise tracked = write.tracked;
            // The connection may have completed inline. Do not bill reflection/recording time to the write.
            boolean complete = tracked.isDone();
            long completed = complete ? System.nanoTime() : 0;
            try {
                codec.visitMotion(write.packet, write.self, (x, y, z, bundled) -> {
                    var done = write.capture.submitted(write.submitted, x, y, z, bundled);
                    if (done == null) return;
                    if (complete) done.completed(tracked.isSuccess(), completed);
                    else tracked.addListener(f -> done.completed(f.isSuccess(), System.nanoTime()));
                });
            } catch (ReflectiveOperationException | RuntimeException unavailable) {
                probe = null;
                warning.accept("Profiler motion observer disabled on this connection: " + unavailable);
            }
        }
        private boolean feedbackUnavailable;
        private void observeFeedback(Object packet) {
            if (probe == null || feedbackUnavailable) return;
            try {
                var capture = probe.feedbackTarget(recipient);
                if (capture != null) codec.visitFeedback(packet, selfEntityId, capture);
            } catch (ReflectiveOperationException | RuntimeException unavailable) {
                feedbackUnavailable = true;
                warning.accept("Profiler damage feedback unavailable on this connection: " + unavailable);
            }
        }
        void selfEntityId(int id) { selfEntityId = id; }
        void update(ChannelHandlerContext context) { update(context, view.get().classic()); }
        private void update(ChannelHandlerContext context, boolean enabled) {
            if (context == null || !channel.isActive()) return;
            try {
                var messages = state.enabled(enabled);
                for (var message : messages) context.write(codec.encode(message));
                if (!messages.isEmpty()) context.flush();
            } catch (ReflectiveOperationException ex) { throw new IllegalStateException("Cannot update collision overlay", ex); }
        }
        void refresh() { channel.eventLoop().execute(() -> update(channel.pipeline().context(this))); }
        void remove() {
            channel.eventLoop().execute(() -> {
                ChannelHandlerContext context = channel.pipeline().context(this);
                if (context == null) return;
                try {
                    if (channel.isActive()) {
                        for (var message : state.enabled(false)) context.write(codec.encode(message));
                        context.flush();
                    }
                } catch (ReflectiveOperationException ex) { warning.accept("Could not restore client collision rules: " + ex); }
                finally { channel.pipeline().remove(this); }
            });
        }
        @Override public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) throws Exception {
            // One immutable settings snapshot for this packet and every child of a bundle.
            View current = view.get();
            update(context, current.classic());
            var output = current.swordSettings() == null
                    ? codec.transform(message, state, current.classic(), selfEntityId, current.legacyHitEffects())
                    : codec.transform(message, state, true, selfEntityId, current.legacyHitEffects(), current.swordSettings());
            if (output.isEmpty()) {
                // Dropped packets still need a completed write promise; otherwise the
                // connection's completion listeners can wait forever for a hidden effect.
                io.netty.util.ReferenceCountUtil.release(message);
                promise.trySuccess();
                return;
            }
            boolean flush = false;
            List<Observation> observations = null;
            for (int index = 0; index < output.size(); index++) {
                Object packet = output.get(index);
                ChannelPromise next = index == output.size() - 1 ? promise : context.voidPromise();
                if (current.timelyVelocity() && codec.requiresVelocityFlush(packet, selfEntityId)) {
                    flush = true;
                    var capture = motionTarget();
                    if (capture != null) {
                        next = next.unvoid();
                        if (observations == null) observations = new ArrayList<>(1);
                        observations.add(new Observation(packet, selfEntityId, next, capture, System.nanoTime()));
                    }
                }
                if (current.timelyVelocity()) observeFeedback(packet);
                context.write(packet, next);
            }
            // Keep the entire transformed output in one flush, with or without a recording.
            // Decode only after handing it to Netty; a profiler failure must not delay delivery.
            if (flush) context.flush();
            if (observations != null) for (var write : observations) observeWrite(write);
        }
    }
}
