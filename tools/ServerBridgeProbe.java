package cn.mx.modernkb.compat;

import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import io.netty.channel.embedded.EmbeddedChannel;
import org.mockito.Mockito;

/** Offline native adapter check. Bootstraps registries, never starts a server or opens a port. */
public final class ServerBridgeProbe {
    public static void main(String[] args) throws Exception {
        Class.forName("net.minecraft.SharedConstants").getMethod("tryDetectVersion").invoke(null);
        Class.forName("net.minecraft.server.Bootstrap").getMethod("bootStrap").invoke(null);
        verifyNetheriteArmorModifiers();
        verifyDispatchInitialization();
        verifyProjectileCollision();
        verifyRodSweep();
        verifyRetainedRodContact();
        verifyAttackReach();
        verifyModernItemEntryPoints();
        verifyClassicVelocityDelivery();
        RodVelocity.forServer();
        new ThrowableMotion();
        TeamPacketCodec codec = new TeamPacketCodec();
        Class<?> boardClass = Class.forName("net.minecraft.world.scores.Scoreboard");
        Class<?> teamClass = Class.forName("net.minecraft.world.scores.PlayerTeam");
        Object team = teamClass.getConstructor(boardClass, String.class).newInstance(boardClass.getConstructor().newInstance(), "test");
        Class<?> component = Class.forName("net.minecraft.network.chat.Component");
        teamClass.getMethod("setPlayerPrefix", component).invoke(team, component.getMethod("literal", String.class).invoke(null, "[VIP]"));
        Class<?> packetClass = Class.forName("net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket");
        Object original = packetClass.getMethod("createAddOrModifyPacket", teamClass, boolean.class).invoke(null, team, true);
        var decoded = codec.decode(original);
        Object copy = codec.noCollision(decoded.parameters());
        Class<?> params = copy.getClass();
        for (String property : List.of("DisplayName", "PlayerPrefix", "PlayerSuffix", "Color", "NametagVisibility", "Options")) {
            Method getter = params.getMethod("get" + property);
            require(Objects.equals(getter.invoke(decoded.parameters()), getter.invoke(copy)), "Lost team property " + property);
        }
        Method rule = params.getMethod("getCollisionRule");
        require(rule.invoke(decoded.parameters()).toString().equals("ALWAYS"), "Original packet was mutated");
        require(rule.invoke(copy).toString().equals("NEVER"), "Client collision rule was not applied");
        var state = new CollisionTeams<Object>("Alice", "mkb_test", codec.noCollision(null), codec::noCollision);
        state.accept(decoded);
        for (var message : state.enabled(true)) require(codec.decode(codec.encode(message)).equals(message), "Team packet round trip failed");
        Class<?> bundle = Class.forName("net.minecraft.network.protocol.game.ClientboundBundlePacket");
        Object wrapped = bundle.getConstructor(Iterable.class).newInstance(List.of(original));
        var output = codec.transform(wrapped, state);
        Object child = ((Iterable<?>) bundle.getMethod("subPackets").invoke(output.getFirst())).iterator().next();
        require(rule.invoke(codec.decode(child).parameters()).toString().equals("NEVER"), "Bundled team was not rewritten");
        var restored = state.enabled(false).getLast();
        require(rule.invoke(codec.decode(codec.encode(restored)).parameters()).toString().equals("ALWAYS"), "Modern restore failed");
        // Exercise real Netty ordering: fallback, original packet rewrite, mode restore, remove.
        var channelState = new CollisionTeams<Object>("Alice", "mkb_test", codec.noCollision(null), codec::noCollision);
        var enabled = new AtomicBoolean(true);
        var channel = new EmbeddedChannel();
        var overlay = new ClientCollisions.Overlay(channel, channelState, codec, enabled::get,
                warning -> { throw new IllegalStateException(warning); });
        channel.pipeline().addLast("overlay", overlay);
        channel.writeOutbound(original);
        require(codec.decode(channel.readOutbound()).name().equals("mkb_test"), "Missing fallback for unteamed viewer");
        require(rule.invoke(codec.decode(channel.readOutbound()).parameters()).toString().equals("NEVER"), "Channel failed to rewrite team");
        enabled.set(false); overlay.refresh(); channel.runPendingTasks();
        require(codec.decode(channel.readOutbound()).method() == 1, "Fallback not removed on modern");
        require(rule.invoke(codec.decode(channel.readOutbound()).parameters()).toString().equals("ALWAYS"), "Channel failed to restore original");
        channel.writeOutbound(original);
        require(rule.invoke(codec.decode(channel.readOutbound()).parameters()).toString().equals("ALWAYS"), "Modern packet changed");
        enabled.set(true); overlay.refresh(); channel.runPendingTasks();
        while (channel.readOutbound() != null) { }
        overlay.remove(); channel.runPendingTasks();
        require(codec.decode(channel.readOutbound()).method() == 1, "Disable failed to remove fallback");
        require(rule.invoke(codec.decode(channel.readOutbound()).parameters()).toString().equals("ALWAYS"), "Disable failed to restore rules");
        require(channel.pipeline().context(overlay) == null, "Handler was not removed");
        channel.finishAndReleaseAll();
        verifySweepEffects(codec, original);
        verifyLegacyHitEffects(codec);
        verifyHurtAnimation(codec, original);
        verifyTimelyVelocity(codec);
        System.out.println("Native bridge probe OK (no running server / no client PvP test)");
    }
    private static void verifyNetheriteArmorModifiers() {
        var pieces = new net.minecraft.world.item.Item[]{net.minecraft.world.item.Items.NETHERITE_HELMET,
                net.minecraft.world.item.Items.NETHERITE_CHESTPLATE, net.minecraft.world.item.Items.NETHERITE_LEGGINGS,
                net.minecraft.world.item.Items.NETHERITE_BOOTS};
        var slots = new net.minecraft.world.entity.EquipmentSlot[]{net.minecraft.world.entity.EquipmentSlot.HEAD,
                net.minecraft.world.entity.EquipmentSlot.CHEST, net.minecraft.world.entity.EquipmentSlot.LEGS,
                net.minecraft.world.entity.EquipmentSlot.FEET};
        var names = new String[]{"helmet", "chestplate", "leggings", "boots"};
        for (int i = 0; i < pieces.length; i++) {
            String key = "minecraft:armor." + names[i];
            int[] count = {0};
            new net.minecraft.world.item.ItemStack(pieces[i]).forEachModifier(slots[i], (attribute, modifier) -> {
                if (!attribute.equals(net.minecraft.world.entity.ai.attributes.Attributes.KNOCKBACK_RESISTANCE)) return;
                require(modifier.id().toString().equals(key), "Netherite resistance key changed: " + modifier.id());
                require(modifier.operation() == net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_VALUE
                        && Math.abs(modifier.amount() - (double) .1f) < 1e-8, "Netherite resistance signature changed");
                count[0]++;
            });
            require(count[0] == 1, "Expected one built-in netherite resistance modifier for " + key);
        }
        System.out.println("Native netherite armor OK: all four slot keys and resistance signatures match the Classic filter");
    }
    private static void verifyTimelyVelocity(TeamPacketCodec codec) throws Exception {
        for (boolean classic : new boolean[]{false, true}) {
            var view = new java.util.concurrent.atomic.AtomicReference<>(new ClientCollisions.View(classic, true, true));
            var state = new CollisionTeams<Object>("Alice", "mkb_network", codec.noCollision(null), codec::noCollision);
            var channel = new EmbeddedChannel();
            var overlay = new ClientCollisions.Overlay(channel, state, codec,
                    warning -> { throw new IllegalStateException(warning); }, 42, view::get);
            channel.pipeline().addLast("overlay", overlay);
            overlay.refresh(); channel.runPendingTasks();
            while (channel.readOutbound() != null) { }
            var self = new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(42,
                    new net.minecraft.world.phys.Vec3(.5274, .361375, -.3));
            var other = new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(43,
                    new net.minecraft.world.phys.Vec3(.1, .2, .3));
            var waiting = channel.write(other);
            require(!waiting.isDone() && channel.readOutbound() == null, "Other entity velocity forced a flush");
            var sent = channel.write(self);
            require(waiting.isSuccess() && sent.isSuccess(), "Own velocity still waits for tick-end flush");
            require(channel.readOutbound() == other && channel.readOutbound() == self && channel.readOutbound() == null,
                    "Timely velocity changed packet identity/order or duplicated an impulse");
            var hurt = new net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket(42, 75f);
            var bundle = new net.minecraft.network.protocol.game.ClientboundBundlePacket(List.of(hurt, self, other));
            sent = channel.write(bundle);
            require(sent.isSuccess(), "Bundled velocity was not flushed");
            var delivered = (net.minecraft.network.protocol.game.ClientboundBundlePacket) channel.readOutbound();
            var children = new ArrayList<Object>(); delivered.subPackets().forEach(children::add);
            require(children.size() == 3 && children.get(1) == self && children.get(2) == other
                    && ((net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket) children.getFirst()).yaw() == (classic ? 0f : 75f)
                    && channel.readOutbound() == null, "Velocity flush broke bundle/effect order");
            var explosion = new net.minecraft.network.protocol.game.ClientboundExplodePacket(
                    net.minecraft.world.phys.Vec3.ZERO, 1f, 0, Optional.of(new net.minecraft.world.phys.Vec3(.1, .2, .3)),
                    net.minecraft.core.particles.ParticleTypes.EXPLOSION,
                    net.minecraft.sounds.SoundEvents.GENERIC_EXPLODE,
                    net.minecraft.util.random.WeightedList.of());
            sent = channel.write(explosion);
            require(sent.isSuccess() && channel.readOutbound() == explosion && channel.readOutbound() == null,
                    "Recipient explosion did not flush intact");
            view.set(new ClientCollisions.View(false, true, false)); overlay.refresh(); channel.runPendingTasks();
            while (channel.readOutbound() != null) { }
            waiting = channel.write(self);
            require(!waiting.isDone() && channel.readOutbound() == null, "Excluded/disabled connection still forced a flush");
            channel.flush(); require(channel.readOutbound() == self, "Inactive connection lost a velocity");
            overlay.remove(); channel.runPendingTasks();
            while (channel.readOutbound() != null) { }
            waiting = channel.write(self);
            require(!waiting.isDone() && channel.readOutbound() == null, "Removal left timely flush installed");
            channel.flush(); require(channel.readOutbound() == self && channel.readOutbound() == null, "Removal lost/duplicated velocity");
            channel.finishAndReleaseAll();
        }
        System.out.println("Native timely velocity OK: both modes, single ordered delivery, bundles, explosions, opt-out and removal; no real network impairment test");
    }
    private static void verifyDispatchInitialization() throws Exception {
        Field option = null;
        boolean previous = false;
        try {
            option = Class.forName("org.dreeam.leaf.config.modules.gameplay.Knockback").getField("flushKnockback");
            previous = option.getBoolean(null);
            option.setBoolean(null, false);
        } catch (ClassNotFoundException ignored) { }
        try {
            // Matches startup: no connected player, world, packet transport or combat event.
            var warmupProfile = cn.mx.modernkb.config.KnockbackProfile.read(new org.bukkit.configuration.file.YamlConfiguration());
            cn.mx.modernkb.combat.CombatWarmup.prepare(warmupProfile);
            cn.mx.modernkb.combat.CombatWarmup.prepare(warmupProfile);
            LeafVelocityDispatch.initialize();
            LeafVelocityDispatch.initialize();
            require(LeafVelocityDispatch.stage() == LeafVelocityDispatch.Stage.NONE,
                    "Startup initialization incorrectly installed an active melee stage");
            if (option != null) {
                require(!option.getBoolean(null), "Initialization changed the core flush setting");
                option.setBoolean(null, true);
                require(LeafVelocityDispatch.stage() == LeafVelocityDispatch.Stage.NONE,
                        "Enabling the core option fabricated a melee call stack");
                LeafVelocityDispatch.initialize();
                require(option.getBoolean(null), "Repeated initialization changed the enabled core setting");
            }
        } finally {
            if (option != null) option.setBoolean(null, previous);
        }
        // verifyClassicVelocityDelivery below checks both real native dispatches after
        // initializing with the option OFF, then switching it ON (no cached option).
        System.out.println("Native startup initialization OK: no player/transport, repeatable, core option preserved; dispatch regression follows");
    }
    private static void verifyProjectileCollision() throws Exception {
        Class<?> entity = Class.forName("net.minecraft.world.entity.Entity");
        Class<?> living = Class.forName("net.minecraft.world.entity.LivingEntity");
        Class<?> nativePlayer = Class.forName("net.minecraft.server.level.ServerPlayer");
        UUID otherId = UUID.randomUUID();
        // Mock only construction/world state. Execute the actual core targeting and collision methods.
        Object target = Mockito.mock(nativePlayer, call -> switch (call.getMethod().getName()) {
            case "isAlive", "isPushable" -> true;
            case "isRemoved", "isSpectator" -> false;
            case "getTeam" -> null;
            default -> call.callRealMethod();
        });
        Field collides = living.getField("collides");
        Set<UUID> exemptions = new HashSet<>();
        living.getField("collidableExemptions").set(target, exemptions);
        Object other = Mockito.mock(nativePlayer, call -> switch (call.getMethod().getName()) {
            case "getUUID" -> otherId;
            case "isSpectator" -> false;
            case "canCollideWithBukkit", "isPushable" -> true;
            default -> call.callRealMethod();
        });
        Class<?> hookClass = Class.forName("net.minecraft.world.entity.projectile.FishingHook");
        Object hook = Mockito.mock(hookClass, call -> call.getMethod().getName().equals("getOwner") ? null : call.callRealMethod());
        Method canHit = hookClass.getDeclaredMethod("canHitEntity", entity); canHit.setAccessible(true);
        Method push = living.getMethod("canCollideWithBukkit", entity);
        Method projectileTarget = entity.getMethod("canBeHitByProjectile");
        collides.setBoolean(target, false);
        require(!(Boolean) canHit.invoke(hook, target), "Failed to reproduce 1.2.8 rod regression");
        collides.setBoolean(target, true);
        require((Boolean) push.invoke(target, other), "Native push baseline failed");
        exemptions.add(otherId);
        require((Boolean) projectileTarget.invoke(target), "Exemptions disabled projectile targeting");
        require((Boolean) canHit.invoke(hook, target), "Rod cannot hit exempted player");
        require(!(Boolean) push.invoke(target, other), "Player push was not disabled");
        var selector = (java.util.function.Predicate<Object>) Class.forName("net.minecraft.world.entity.EntitySelector")
                .getMethod("pushableBy", entity).invoke(null, target);
        require(!selector.test(other), "Core push selector ignored exemptions");
        exemptions.remove(otherId);
        require((Boolean) push.invoke(target, other), "Modern restore did not recover native pushing");
        System.out.println("Native collision regression OK: 1.2.8 rod failure reproduced; projectile targeting and player push exemptions verified");
    }
    private static void require(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }

    private static void verifyRetainedRodContact() throws Exception {
        var hook = Mockito.mock(net.minecraft.world.entity.projectile.FishingHook.class, Mockito.CALLS_REAL_METHODS);
        var target = Mockito.mock(net.minecraft.server.level.ServerPlayer.class);
        Mockito.when(target.getId()).thenReturn(77);
        var world = Mockito.mock(net.minecraft.world.level.Level.class);
        Mockito.when(world.getEntity(77)).thenReturn(target);
        Mockito.doReturn(world).when(hook).level();
        // Use the real metadata storage/setter/callback for the attachment field. Other
        // entity data and world lifecycle are outside this small native bridge probe.
        var attachment = net.minecraft.world.entity.projectile.FishingHook.DATA_HOOKED_ENTITY;
        var items = new net.minecraft.network.syncher.SynchedEntityData.DataItem<?>[attachment.id() + 1];
        items[attachment.id()] = new net.minecraft.network.syncher.SynchedEntityData.DataItem<>(attachment, 0);
        var dataConstructor = net.minecraft.network.syncher.SynchedEntityData.class.getDeclaredConstructor(
                net.minecraft.network.syncher.SyncedDataHolder.class,
                net.minecraft.network.syncher.SynchedEntityData.DataItem[].class);
        dataConstructor.setAccessible(true);
        var metadata = dataConstructor.newInstance(hook, items);
        Mockito.doReturn(metadata).when(hook).getEntityData();
        var craftHook = Mockito.mock(org.bukkit.craftbukkit.entity.CraftFishHook.class);
        Mockito.when(craftHook.getHandle()).thenReturn(hook);
        Mockito.doCallRealMethod().when(craftHook).setHookedEntity(Mockito.any());
        Mockito.doCallRealMethod().when(craftHook).getHookedEntity();
        var craftTarget = Mockito.mock(org.bukkit.craftbukkit.entity.CraftPlayer.class);
        Mockito.when(craftTarget.getHandle()).thenReturn(target);
        Mockito.when(target.getBukkitEntity()).thenReturn(craftTarget);
        var hit = new net.minecraft.world.phys.EntityHitResult(target, net.minecraft.world.phys.Vec3.ZERO);
        var event = new org.bukkit.event.entity.ProjectileHitEvent(craftHook, craftTarget);
        event.setCancelled(true);
        // Exercise the real Paper pre-hit gate, mocking only the external Bukkit dispatch.
        // Rejected contact remains detached; accepted plugin attachment remains attached.
        try (var events = Mockito.mockStatic(org.bukkit.craftbukkit.event.CraftEventFactory.class)) {
            events.when(() -> org.bukkit.craftbukkit.event.CraftEventFactory.callProjectileHitEvent(hook, hit)).thenReturn(event);
            for (int tick : new int[]{1, 2, 20}) {
                hook.tickCount = tick;
                require(hook.preHitTargetOrDeflectSelf(hit) == net.minecraft.world.entity.projectile.ProjectileDeflection.NONE,
                        "Cancelled rod contact entered native hit handling");
                require(hook.hookedIn == null && !hook.isRemoved(), "Cancelled contact attached or removed the retained bobber");
            }
            craftHook.setHookedEntity(craftTarget);
            require(hook.hookedIn == target && craftHook.getHookedEntity() == craftTarget
                            && metadata.get(attachment) == 78 && metadata.getItem(attachment).isDirty(),
                    "CraftFishHook attachment did not publish the native entity reference and id+1 metadata");
            for (int tick : new int[]{21, 22, 40}) {
                hook.tickCount = tick;
                require(hook.preHitTargetOrDeflectSelf(hit) == net.minecraft.world.entity.projectile.ProjectileDeflection.NONE,
                        "Accepted attachment entered an extra native collision");
                require(hook.hookedIn == target && metadata.get(attachment) == 78 && !hook.isRemoved(),
                        "Cancelled native collision detached or removed the plugin's accepted attachment");
            }
        }
        craftHook.setHookedEntity(null);
        require(hook.hookedIn == null && metadata.get(attachment) == 0,
                "CraftFishHook detach left native attachment metadata behind");
        hook.setHookedEntity(target);
        require(hook.hookedIn == target && metadata.get(attachment) == 78,
                "Native FishingHook attachment disagrees with the Bukkit bridge");
        hook.setHookedEntity(null);
        require(hook.hookedIn == null && metadata.get(attachment) == 0,
                "Native FishingHook detach failed to clear its entity metadata");
        Mockito.verify(hook, Mockito.never()).pullEntity(Mockito.any());

        UUID hookId = UUID.randomUUID(), otherHiddenId = UUID.randomUUID();
        Mockito.doReturn(hookId).when(hook).getUUID();
        var hidden = new HashMap<UUID, Set<java.lang.ref.WeakReference<org.bukkit.plugin.Plugin>>>();
        hidden.put(hookId, Set.of()); hidden.put(otherHiddenId, Set.of());
        Field visibility = org.bukkit.craftbukkit.entity.CraftPlayer.class.getDeclaredField("invertedVisibilityEntities");
        visibility.setAccessible(true); visibility.set(craftTarget, hidden);
        Mockito.doCallRealMethod().when(craftTarget).onEntityRemove(Mockito.any());
        craftTarget.onEntityRemove(hook);
        require(!hidden.containsKey(hookId) && hidden.containsKey(otherHiddenId),
                "Native entity-removal callback did not clear only the removed hook's visibility record");
        System.out.println("Native retained rod OK: rejected contacts stay detached; accepted native metadata survives cancelled hits without pull; detach and removal visibility cleanup passed");
    }

    private static void verifyAttackReach() {
        double reach = net.minecraft.world.entity.ai.attributes.Attributes.ENTITY_INTERACTION_RANGE.value().getDefaultValue();
        require(reach == 3.0, "Core default player interaction range is not 3.0");
        var player = Mockito.mock(net.minecraft.server.level.ServerPlayer.class, call -> switch (call.getMethod().getName()) {
            case "getAttributeValue" -> reach;
            case "isCreative", "isSpectator" -> false;
            case "getEyePosition" -> net.minecraft.world.phys.Vec3.ZERO;
            default -> call.callRealMethod();
        });
        for (var item : List.of(net.minecraft.world.item.ItemStack.EMPTY,
                new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.DIAMOND_SWORD),
                new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.NETHERITE_AXE))) {
            Mockito.doReturn(item).when(player).getActiveItem();
            var range = player.entityAttackRange();
            require(range.effectiveMaxRange(player) == 3.0f, "Default ordinary melee range changed for " + item);
            require(player.isWithinAttackRange(new net.minecraft.world.phys.AABB(2.99, -0.5, -0.3, 3.59, 1.3, 0.3), 0),
                    "Core rejected ordinary melee at 2.99 blocks");
            require(!player.isWithinAttackRange(new net.minecraft.world.phys.AABB(3.01, -0.5, -0.3, 3.61, 1.3, 0.3), 0),
                    "Core accepted ordinary melee beyond 3.0 without network tolerance");
        }
        System.out.println("Native reach OK: default hand/sword/axe range 3.0; 2.99 accepted, 3.01 rejected with zero tolerance");
    }

    private static void verifyModernItemEntryPoints() {
        for (var item : List.of(net.minecraft.world.item.Items.WOODEN_SPEAR, net.minecraft.world.item.Items.STONE_SPEAR,
                net.minecraft.world.item.Items.COPPER_SPEAR, net.minecraft.world.item.Items.IRON_SPEAR,
                net.minecraft.world.item.Items.GOLDEN_SPEAR, net.minecraft.world.item.Items.DIAMOND_SPEAR,
                net.minecraft.world.item.Items.NETHERITE_SPEAR)) {
            var stack = new net.minecraft.world.item.ItemStack(item);
            require(stack.has(net.minecraft.core.component.DataComponents.KINETIC_WEAPON)
                    && stack.has(net.minecraft.core.component.DataComponents.PIERCING_WEAPON)
                    && stack.has(net.minecraft.core.component.DataComponents.ATTACK_RANGE),
                    "Spear is missing native kinetic, piercing or attack range components: " + item);
        }
        var player = Mockito.mock(net.minecraft.server.level.ServerPlayer.class);
        var target = Mockito.mock(net.minecraft.server.level.ServerPlayer.class);
        var craftPlayer = Mockito.mock(org.bukkit.craftbukkit.entity.CraftPlayer.class);
        var craftTarget = Mockito.mock(org.bukkit.craftbukkit.entity.CraftPlayer.class);
        Mockito.when(player.getBukkitEntity()).thenReturn(craftPlayer);
        Mockito.when(target.getBukkitEntity()).thenReturn(craftTarget);
        Mockito.when(target.isAttackable()).thenReturn(true);
        Mockito.doCallRealMethod().when(player).attack(target);
        Mockito.doCallRealMethod().when(player).stabAttack(Mockito.any(), Mockito.eq(target),
                Mockito.anyFloat(), Mockito.anyBoolean(), Mockito.anyBoolean(), Mockito.anyBoolean());
        var manager = Mockito.mock(org.bukkit.plugin.PluginManager.class);
        var attempts = new ArrayList<io.papermc.paper.event.player.PrePlayerAttackEntityEvent>();
        Mockito.doAnswer(call -> {
            var event = (io.papermc.paper.event.player.PrePlayerAttackEntityEvent) call.getArgument(0);
            require(event.getPlayer() == craftPlayer && event.getAttacked() == craftTarget && event.willAttack(),
                    "Native pre-attack has incorrect source/target/eligibility");
            attempts.add(event); event.setCancelled(true); return null;
        }).when(manager).callEvent(Mockito.any());
        try (var bukkit = Mockito.mockStatic(org.bukkit.Bukkit.class)) {
            bukkit.when(org.bukkit.Bukkit::getPluginManager).thenReturn(manager);
            player.attack(target);
            player.stabAttack(net.minecraft.world.entity.EquipmentSlot.MAINHAND, target, 4, true, true, false);
        }
        require(attempts.size() == 2, "Ordinary attack or spear stab skipped the early pre-attack event");
        Mockito.verify(player, Mockito.never()).getWeaponItem();
        Mockito.verify(player, Mockito.never()).getItemBySlot(Mockito.any());
        System.out.println("Native modern item entry points OK: all seven spear components; melee and stab pre-attack before weapon/damage evaluation (cancelled offline probe)");
    }

    private static void verifyClassicVelocityDelivery() throws Exception {
        // Execute the actual melee delivery branch. Its event starts with PRE-hit motion,
        // and equal event values skip the native setVelocity call even if another plugin
        // has directly changed the entity motion in the meantime.
        var desired = new org.bukkit.util.Vector(0.4, 0.36075, -0.12);
        var motion = new java.util.concurrent.atomic.AtomicReference<>(net.minecraft.world.phys.Vec3.ZERO);
        var packets = new ArrayList<net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket>();
        var nativeVictim = Mockito.mock(net.minecraft.server.level.ServerPlayer.class);
        Mockito.when(nativeVictim.getDeltaMovement()).thenAnswer(call -> motion.get());
        Mockito.doAnswer(call -> { motion.set(call.getArgument(0)); return null; })
                .when(nativeVictim).setDeltaMovement(Mockito.any(net.minecraft.world.phys.Vec3.class));
        nativeVictim.connection = Mockito.mock(net.minecraft.server.network.ServerGamePacketListenerImpl.class);
        Mockito.doAnswer(call -> {
            if (call.getArgument(0) instanceof net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket packet)
                packets.add(packet);
            return null;
        }).when(nativeVictim.connection).send(Mockito.any(net.minecraft.network.protocol.Packet.class));
        var victim = Mockito.mock(org.bukkit.craftbukkit.entity.CraftPlayer.class);
        Field entity = org.bukkit.craftbukkit.entity.CraftEntity.class.getDeclaredField("entity");
        entity.setAccessible(true); entity.set(victim, nativeVictim);
        Mockito.doCallRealMethod().when(victim).getVelocity();
        Mockito.doCallRealMethod().when(victim).setVelocity(Mockito.any(org.bukkit.util.Vector.class));
        Mockito.when(victim.getUniqueId()).thenReturn(UUID.randomUUID());
        Mockito.when(victim.getTicksLived()).thenReturn(100);
        Mockito.when(victim.getScheduler()).thenReturn(Mockito.mock(io.papermc.paper.threadedregions.scheduler.EntityScheduler.class));
        Mockito.when(nativeVictim.getBukkitEntity()).thenReturn(victim);
        var manager = Mockito.mock(org.bukkit.plugin.PluginManager.class);
        var server = Mockito.mock(org.bukkit.craftbukkit.CraftServer.class);
        var level = Mockito.mock(net.minecraft.server.level.ServerLevel.class);
        Mockito.when(level.getCraftServer()).thenReturn(server);
        Mockito.when(server.getPluginManager()).thenReturn(manager);
        var attacker = Mockito.mock(net.minecraft.server.level.ServerPlayer.class);
        Mockito.when(attacker.level()).thenReturn(level);
        Mockito.doCallRealMethod().when(attacker).causeExtraKnockback(Mockito.any(), Mockito.anyFloat(), Mockito.any());
        var plugin = Mockito.mock(org.bukkit.plugin.Plugin.class);
        Mockito.when(plugin.namespace()).thenReturn("modernknockback");
        Mockito.when(plugin.getName()).thenReturn("ModernKnockBack");
        var config = new cn.mx.modernkb.config.Settings(true, false, true, true, Set.of(), Map.of(), Map.of(), Map.of())
                .withMode(cn.mx.modernkb.api.CombatMode.CLASSIC, cn.mx.modernkb.config.ClassicSettings.defaults());
        var store = Mockito.mock(cn.mx.modernkb.config.PlayerStore.class);
        Mockito.when(store.get(Mockito.any())).thenReturn(new cn.mx.modernkb.config.PlayerStore.Preference("default", false));
        var hit = new cn.mx.modernkb.api.HitContext(victim.getUniqueId(), null, null, cn.mx.modernkb.api.HitType.MELEE,
                cn.mx.modernkb.api.CombatantKind.PLAYER, cn.mx.modernkb.api.CombatantKind.PLAYER,
                "ENTITY_ATTACK", true, false, false, 1, false);
        // Leaf optionally enters the real tracker immediately and dispatches a second event.
        Field flush = null;
        boolean previousFlush = false;
        try {
            flush = Class.forName("org.dreeam.leaf.config.modules.gameplay.Knockback").getField("flushKnockback");
            previousFlush = flush.getBoolean(null); flush.setBoolean(null, false);
        } catch (ClassNotFoundException ignored) { }
        try (var bukkit = Mockito.mockStatic(org.bukkit.Bukkit.class)) {
            bukkit.when(() -> org.bukkit.Bukkit.isOwnedByCurrentRegion(victim)).thenReturn(true);
            bukkit.when(org.bukkit.Bukkit::getPluginManager).thenReturn(manager);
            for (boolean flushEnabled : flush == null ? new boolean[]{false} : new boolean[]{false, true}) {
                if (flush != null) flush.setBoolean(null, flushEnabled);
                for (boolean protectedMotion : new boolean[]{false, true}) {
                    if (flushEnabled) attachNativeVelocityTracker(nativeVictim, level, packets);
                    var classic = new cn.mx.modernkb.combat.ClassicCombat(plugin, () -> config, store,
                            Mockito.mock(cn.mx.modernkb.combat.CombatTracker.class));
                    victim.setVelocity(desired.clone());
                    classic.applied(victim, new org.bukkit.util.Vector(), config, hit);
                    int[] dispatches = {0};
                    Mockito.doAnswer(call -> {
                        int count = ++dispatches[0];
                        require(count <= (flushEnabled ? 2 : 1), "setVelocity recursively dispatched another velocity event");
                        var event = (org.bukkit.event.player.PlayerVelocityEvent) call.getArgument(0);
                        require(event.getVelocity().equals(desired), "Native event no longer starts with supplied motion");
                        var expectedStage = !flushEnabled ? LeafVelocityDispatch.Stage.NONE
                                : count == 1 ? LeafVelocityDispatch.Stage.BEFORE_FLUSH : LeafVelocityDispatch.Stage.IN_FLUSH;
                        require(LeafVelocityDispatch.stage() == expectedStage, "Leaf native dispatch stage was not recognized");
                        // The old consume-once implementation protected only event #1 under Leaf.
                        boolean handle = protectedMotion || flushEnabled && count == 1;
                        if (handle) classic.beginVelocity(event);
                        victim.setVelocity(new org.bukkit.util.Vector(0.4, 0.8, -0.12));
                        if (handle) classic.velocity(event);
                        else if (!flushEnabled) event.setVelocity(desired.clone()); // Earlier event-only equality bug.
                        return null;
                    }).when(manager).callEvent(Mockito.any(org.bukkit.event.Event.class));
                    packets.clear();
                    attacker.causeExtraKnockback(nativeVictim, 0,
                            org.bukkit.craftbukkit.util.CraftVector.toVec3(desired));
                    require(dispatches[0] == (flushEnabled ? 2 : 1) && packets.size() == 1,
                            "Native delivery did not send exactly one self velocity packet");
                    double expectedY = protectedMotion ? desired.getY() : 0.8;
                    require(Math.abs(packets.getFirst().getMovement().y - expectedY) < 1e-4,
                            "Native packet ignored " + (protectedMotion ? "restored" : "directly modified") + " entity motion");
                    require(!nativeVictim.hurtMarked, "Native send left a duplicate velocity notification pending");
                    require(victim.getVelocity().equals(desired), "Native post-send old-motion restoration changed");
                }
            }
        } finally {
            if (flush != null) flush.setBoolean(null, previousFlush);
        }
        System.out.println("Native classic velocity OK: event-only equality bug reproduced; restored entity motion sent once without recursive events");
        if (flush != null) System.out.println("Native Leaf flush OK: two synchronous events reproduced; one-shot protection fails, both dispatches preserve the final self packet");
    }

    private static void attachNativeVelocityTracker(net.minecraft.server.level.ServerPlayer player,
            net.minecraft.server.level.ServerLevel level,
            List<net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket> selfPackets) throws Exception {
        Mockito.when(player.trackingPosition()).thenReturn(net.minecraft.world.phys.Vec3.ZERO);
        Mockito.when(player.position()).thenReturn(net.minecraft.world.phys.Vec3.ZERO);
        Mockito.when(player.getPassengers()).thenReturn(List.of());
        var data = Mockito.mock(net.minecraft.network.syncher.SynchedEntityData.class);
        Mockito.when(data.packDirty()).thenReturn(null);
        Mockito.when(player.getEntityData()).thenReturn(data);
        var attributes = Mockito.mock(net.minecraft.world.entity.ai.attributes.AttributeMap.class);
        Mockito.when(attributes.getAttributesToSync()).thenReturn(Set.of());
        Mockito.when(player.getAttributes()).thenReturn(attributes);
        var synchronizer = Mockito.mock(net.minecraft.server.level.ServerEntity.Synchronizer.class);
        Mockito.doAnswer(call -> {
            if (call.getArgument(0) instanceof net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket packet)
                selfPackets.add(packet);
            return null;
        }).when(synchronizer).sendToTrackingPlayersAndSelf(Mockito.any(net.minecraft.network.protocol.Packet.class));
        // A real ServerEntity executes sendChanges so the production stack classifier is exercised.
        var serverEntity = new net.minecraft.server.level.ServerEntity(level, player, 1, true, synchronizer, Set.of());
        var tracked = Mockito.mock(net.minecraft.server.level.ChunkMap.TrackedEntity.class);
        Field trackingState = tracked.getClass().getField("serverEntity");
        trackingState.setAccessible(true); trackingState.set(tracked, serverEntity);
        Mockito.when(player.moonrise$getTrackedEntity()).thenReturn(tracked);
    }

    private static void verifySweepEffects(TeamPacketCodec codec, Object team) throws Exception {
        var registered = net.minecraft.core.registries.BuiltInRegistries.SOUND_EVENT
                .wrapAsHolder(net.minecraft.sounds.SoundEvents.PLAYER_ATTACK_SWEEP);
        var direct = net.minecraft.core.Holder.direct(net.minecraft.sounds.SoundEvent.createVariableRangeEvent(
                net.minecraft.resources.Identifier.withDefaultNamespace("entity.player.attack.sweep")));
        var sweep = new net.minecraft.network.protocol.game.ClientboundSoundPacket(registered,
                net.minecraft.sounds.SoundSource.PLAYERS, 1, 64, 2, 1, 1, 1);
        var directSweep = new net.minecraft.network.protocol.game.ClientboundSoundPacket(direct,
                net.minecraft.sounds.SoundSource.MASTER, 1, 64, 2, 0.5f, 1.5f, 2);
        var attached = new net.minecraft.network.protocol.game.ClientboundSoundEntityPacket(registered,
                net.minecraft.sounds.SoundSource.PLAYERS, Mockito.mock(net.minecraft.world.entity.Entity.class), 1, 1, 3);
        var hurt = new net.minecraft.network.protocol.game.ClientboundSoundPacket(
                net.minecraft.core.Holder.direct(net.minecraft.sounds.SoundEvents.PLAYER_HURT),
                net.minecraft.sounds.SoundSource.PLAYERS, 1, 64, 2, 1, 1, 4);
        var critical = new net.minecraft.network.protocol.game.ClientboundSoundPacket(
                net.minecraft.core.Holder.direct(net.minecraft.sounds.SoundEvents.PLAYER_ATTACK_CRIT),
                net.minecraft.sounds.SoundSource.PLAYERS, 1, 64, 2, 1, 1, 5);
        var rod = new net.minecraft.network.protocol.game.ClientboundSoundPacket(net.minecraft.core.Holder.direct(
                net.minecraft.sounds.SoundEvent.createVariableRangeEvent(
                        net.minecraft.resources.Identifier.withDefaultNamespace("entity.fishing_bobber.throw"))),
                net.minecraft.sounds.SoundSource.PLAYERS, 1, 64, 2, 1, 1, 6);
        var sweepParticle = new net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket(
                net.minecraft.core.particles.ParticleTypes.SWEEP_ATTACK, true, true, 1, 64, 2, 0, 0, 0, 0, 1);
        var criticalParticle = new net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket(
                net.minecraft.core.particles.ParticleTypes.CRIT, false, false, 1, 64, 2, 0, 0, 0, 0, 5);
        var damageParticle = new net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket(
                net.minecraft.core.particles.ParticleTypes.DAMAGE_INDICATOR, false, false, 1, 64, 2, 0, 0, 0, 0, 5);
        var enabled = new AtomicBoolean(true);
        var state = new CollisionTeams<Object>("Alice", "mkb_sound", codec.noCollision(null), codec::noCollision);
        var channel = new EmbeddedChannel();
        // Turning the new effect option off must retain the existing sweep suppression.
        var overlay = new ClientCollisions.Overlay(channel, state, codec,
                warning -> { throw new IllegalStateException(warning); }, -1,
                () -> new ClientCollisions.View(enabled.get(), false));
        channel.pipeline().addLast("overlay", overlay);
        overlay.refresh(); channel.runPendingTasks();
        while (channel.readOutbound() != null) { }
        var allMuted = new net.minecraft.network.protocol.game.ClientboundBundlePacket(List.of(sweep, directSweep, attached, sweepParticle));
        for (Object packet : List.of(sweep, directSweep, attached, sweepParticle, allMuted)) {
            var promise = channel.newPromise();
            channel.writeAndFlush(packet, promise); channel.runPendingTasks();
            require(promise.isSuccess(), "Muted sound write promise was not completed");
            require(channel.readOutbound() == null, "Classic sweep sound escaped suppression");
        }
        for (Object packet : List.of(hurt, critical, rod, criticalParticle, damageParticle)) {
            channel.writeOutbound(packet);
            require(channel.readOutbound() == packet, "Unrelated combat sound changed");
        }
        var mixed = new net.minecraft.network.protocol.game.ClientboundBundlePacket(List.of(sweep, sweepParticle, hurt, criticalParticle,
                (net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket) team));
        channel.writeOutbound(mixed);
        var filtered = (net.minecraft.network.protocol.game.ClientboundBundlePacket) channel.readOutbound();
        var children = new ArrayList<Object>(); filtered.subPackets().forEach(children::add);
        require(children.size() == 3 && children.getFirst() == hurt && children.get(1) == criticalParticle,
                "Mixed bundle lost unrelated sound/particles or packet order");
        Object parameters = codec.decode(children.getLast()).parameters();
        require(parameters.getClass().getMethod("getCollisionRule").invoke(parameters).toString().equals("NEVER"),
                "Mixed sound/team bundle broke classic collision rules");
        var originalChildren = new ArrayList<Object>(); mixed.subPackets().forEach(originalChildren::add);
        require(originalChildren.size() == 5 && originalChildren.getFirst() == sweep, "Shared effect bundle was mutated");
        enabled.set(false); overlay.refresh(); channel.runPendingTasks();
        while (channel.readOutbound() != null) { }
        for (Object packet : List.of(sweep, directSweep, attached, sweepParticle)) {
            channel.writeOutbound(packet);
            require(channel.readOutbound() == packet, "Modern/excluded viewer lost sweep sound");
        }
        enabled.set(true); overlay.refresh(); channel.runPendingTasks();
        while (channel.readOutbound() != null) { }
        overlay.remove(); channel.runPendingTasks();
        while (channel.readOutbound() != null) { }
        channel.writeOutbound(sweep);
        require(channel.readOutbound() == sweep, "Sweep sound not restored after handler removal");
        channel.writeOutbound(sweepParticle);
        require(channel.readOutbound() == sweepParticle, "Sweep particles not restored after handler removal");
        channel.finishAndReleaseAll();
        System.out.println("Native sweep effects OK: sweep sound/particles hidden; mixed bundles, promises, unrelated effects and mode/disable restoration passed");
    }

    private static void verifyLegacyHitEffects(TeamPacketCodec codec) throws Exception {
        var entity = Mockito.mock(net.minecraft.world.entity.Entity.class);
        var muted = new ArrayList<net.minecraft.network.protocol.Packet<? super net.minecraft.network.protocol.game.ClientGamePacketListener>>();
        for (var sound : List.of(net.minecraft.sounds.SoundEvents.PLAYER_ATTACK_STRONG,
                net.minecraft.sounds.SoundEvents.PLAYER_ATTACK_WEAK, net.minecraft.sounds.SoundEvents.PLAYER_ATTACK_KNOCKBACK,
                net.minecraft.sounds.SoundEvents.PLAYER_ATTACK_CRIT, net.minecraft.sounds.SoundEvents.PLAYER_ATTACK_NODAMAGE)) {
            var registered = net.minecraft.core.registries.BuiltInRegistries.SOUND_EVENT.wrapAsHolder(sound);
            var direct = net.minecraft.core.Holder.direct(net.minecraft.sounds.SoundEvent.createVariableRangeEvent(sound.location()));
            for (var holder : List.of(registered, direct)) {
                muted.add(new net.minecraft.network.protocol.game.ClientboundSoundPacket(holder,
                        net.minecraft.sounds.SoundSource.PLAYERS, 1, 64, 2, 1, 1, 1));
                muted.add(new net.minecraft.network.protocol.game.ClientboundSoundEntityPacket(holder,
                        net.minecraft.sounds.SoundSource.PLAYERS, entity, 1, 1, 2));
            }
        }
        muted.add(new net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket(
                net.minecraft.core.particles.ParticleTypes.DAMAGE_INDICATOR, false, false, 1, 64, 2, 0, 0, 0, 0, 5));
        var preserved = new ArrayList<net.minecraft.network.protocol.Packet<? super net.minecraft.network.protocol.game.ClientGamePacketListener>>();
        preserved.add(new net.minecraft.network.protocol.game.ClientboundDamageEventPacket(42,
                net.minecraft.core.Holder.direct(new net.minecraft.world.damagesource.DamageType("player", 0.1f)), 43, 43, Optional.empty()));
        preserved.add(new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(42, new net.minecraft.world.phys.Vec3(0.4, 0.36, -0.3)));
        for (int action : new int[]{net.minecraft.network.protocol.game.ClientboundAnimatePacket.SWING_MAIN_HAND,
                net.minecraft.network.protocol.game.ClientboundAnimatePacket.SWING_OFF_HAND,
                net.minecraft.network.protocol.game.ClientboundAnimatePacket.CRITICAL_HIT,
                net.minecraft.network.protocol.game.ClientboundAnimatePacket.MAGIC_CRITICAL_HIT})
            preserved.add(new net.minecraft.network.protocol.game.ClientboundAnimatePacket(entity, action));
        for (var particle : List.of(net.minecraft.core.particles.ParticleTypes.CRIT, net.minecraft.core.particles.ParticleTypes.ENCHANTED_HIT,
                net.minecraft.core.particles.ParticleTypes.HEART, net.minecraft.core.particles.ParticleTypes.SMOKE))
            preserved.add(new net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket(particle, false, false, 1, 64, 2, 0, 0, 0, 0, 5));
        for (String key : List.of("minecraft:entity.player.hurt", "minecraft:entity.player.death",
                "minecraft:entity.fishing_bobber.throw", "minecraft:entity.fishing_bobber.retrieve",
                "custom:entity.player.attack.strong", "minecraft:entity.player.attack.strong.custom")) {
            var holder = net.minecraft.core.Holder.direct(net.minecraft.sounds.SoundEvent.createVariableRangeEvent(
                    net.minecraft.resources.Identifier.parse(key)));
            preserved.add(new net.minecraft.network.protocol.game.ClientboundSoundPacket(holder,
                    net.minecraft.sounds.SoundSource.PLAYERS, 1, 64, 2, 1, 1, 3));
            preserved.add(new net.minecraft.network.protocol.game.ClientboundSoundEntityPacket(holder,
                    net.minecraft.sounds.SoundSource.PLAYERS, entity, 1, 1, 4));
        }
        var view = new java.util.concurrent.atomic.AtomicReference<>(new ClientCollisions.View(true, true));
        var channel = new EmbeddedChannel();
        var state = new CollisionTeams<Object>("Alice", "mkb_hitfx", codec.noCollision(null), codec::noCollision);
        var overlay = new ClientCollisions.Overlay(channel, state, codec,
                warning -> { throw new IllegalStateException(warning); }, 42, view::get);
        channel.pipeline().addLast("overlay", overlay);
        overlay.refresh(); channel.runPendingTasks();
        while (channel.readOutbound() != null) { }
        var allMuted = new ArrayList<Object>(muted);
        allMuted.add(new net.minecraft.network.protocol.game.ClientboundBundlePacket(muted));
        for (Object packet : allMuted) {
            var promise = channel.newPromise();
            channel.writeAndFlush(packet, promise); channel.runPendingTasks();
            require(promise.isSuccess() && channel.readOutbound() == null, "Legacy hit effect escaped suppression or left an incomplete promise");
        }
        for (var packet : preserved) {
            channel.writeOutbound(packet);
            require(channel.readOutbound() == packet && channel.readOutbound() == null, "Legacy effects changed or duplicated a hurt/velocity/animation packet");
        }
        var hurt = new net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket(42, 75f);
        var mixedPackets = new ArrayList<>(preserved);
        mixedPackets.addAll(0, muted); mixedPackets.add(hurt);
        var mixed = new net.minecraft.network.protocol.game.ClientboundBundlePacket(mixedPackets);
        channel.writeOutbound(mixed);
        var filtered = (net.minecraft.network.protocol.game.ClientboundBundlePacket) channel.readOutbound();
        var children = new ArrayList<Object>(); filtered.subPackets().forEach(children::add);
        require(children.size() == preserved.size() + 1 && children.subList(0, preserved.size()).equals(preserved),
                "Legacy hit feedback changed bundle ordering or duplicated feedback");
        var fixed = (net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket) children.getLast();
        require(fixed.id() == 42 && fixed.yaw() == 0f && hurt.yaw() == 75f, "Legacy effects broke the fixed local tilt or changed the shared packet");
        var originalChildren = new ArrayList<Object>(); mixed.subPackets().forEach(originalChildren::add);
        require(originalChildren.equals(mixedPackets), "Legacy effects changed the shared bundle");
        // Reloading only this option must neither remove the fixed tilt nor require a rejoin.
        view.set(new ClientCollisions.View(true, false));
        for (var packet : muted) {
            channel.writeOutbound(packet); require(channel.readOutbound() == packet, "Effect opt-out did not restore native feedback");
        }
        channel.writeOutbound(hurt);
        require(((net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket) channel.readOutbound()).yaw() == 0,
                "Effect opt-out unexpectedly disabled the existing classic tilt");
        // The same inactive snapshot covers modern, excluded players and plugin disable.
        view.set(new ClientCollisions.View(false, true)); overlay.refresh(); channel.runPendingTasks();
        while (channel.readOutbound() != null) { }
        for (var packet : muted) {
            channel.writeOutbound(packet); require(channel.readOutbound() == packet, "Modern/excluded viewer lost native hit feedback");
        }
        view.set(new ClientCollisions.View(true, true)); overlay.refresh(); channel.runPendingTasks();
        while (channel.readOutbound() != null) { }
        channel.writeOutbound(muted.getFirst());
        require(channel.readOutbound() == null, "Returning to classic did not restore legacy effects");
        overlay.remove(); channel.runPendingTasks();
        while (channel.readOutbound() != null) { }
        for (var packet : muted) {
            channel.writeOutbound(packet); require(channel.readOutbound() == packet, "Removing handler did not restore native hit feedback");
        }
        channel.finishAndReleaseAll();
        System.out.println("Native legacy hit effects OK: modern accents/damage particles hidden; hurt, velocity, swing, crit and fishing retained; exact IDs, bundles, reload, modes and removal passed");
    }

    private static void verifyHurtAnimation(TeamPacketCodec codec, Object team) throws Exception {
        var self = new net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket(42, 75f);
        var other = new net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket(43, -90f);
        var zero = new net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket(42, 0f);
        var respawned = new net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket(84, 120f);
        var sound = new net.minecraft.network.protocol.game.ClientboundSoundPacket(
                net.minecraft.core.Holder.direct(net.minecraft.sounds.SoundEvents.PLAYER_HURT),
                net.minecraft.sounds.SoundSource.PLAYERS, 1, 64, 2, 1, 1, 7);
        var enabled = new AtomicBoolean(true);
        var state = new CollisionTeams<Object>("Alice", "mkb_hurt", codec.noCollision(null), codec::noCollision);
        var channel = new EmbeddedChannel();
        var overlay = new ClientCollisions.Overlay(channel, state, codec, enabled::get,
                warning -> { throw new IllegalStateException(warning); }, 42);
        channel.pipeline().addLast("overlay", overlay);
        overlay.refresh(); channel.runPendingTasks();
        while (channel.readOutbound() != null) { }

        var promise = channel.newPromise();
        channel.writeAndFlush(self, promise); channel.runPendingTasks();
        var fixed = (net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket) channel.readOutbound();
        require(promise.isSuccess() && channel.readOutbound() == null, "Hurt animation was dropped, duplicated or left pending");
        require(fixed != self && fixed.id() == self.id() && fixed.yaw() == 0f,
                "Classic own hurt animation did not retain its id with fixed tilt");
        require(self.yaw() == 75f, "Shared own hurt animation packet was mutated");
        // Exercise the actual native animation method: the fixed angle still starts the
        // normal ten-tick hurt animation instead of suppressing the damage indication.
        var nativeVictim = Mockito.mock(net.minecraft.server.level.ServerPlayer.class, Mockito.CALLS_REAL_METHODS);
        nativeVictim.animateHurt(fixed.yaw());
        require(nativeVictim.hurtTime == 10 && nativeVictim.hurtDuration == 10 && nativeVictim.getHurtDir() == 0f,
                "Fixed tilt lost the native hurt animation duration");
        for (Object packet : List.of(other, zero, sound)) {
            channel.writeOutbound(packet);
            require(channel.readOutbound() == packet, "Other entity, fixed animation or hurt sound was modified");
        }

        var mixed = new net.minecraft.network.protocol.game.ClientboundBundlePacket(List.of(
                other, self, sound, (net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket) team));
        channel.writeOutbound(mixed);
        var filtered = (net.minecraft.network.protocol.game.ClientboundBundlePacket) channel.readOutbound();
        var children = new ArrayList<Object>(); filtered.subPackets().forEach(children::add);
        require(children.size() == 4 && children.getFirst() == other && children.get(2) == sound,
                "Hurt bundle lost another entity, sound or packet order");
        var bundledHurt = (net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket) children.get(1);
        require(bundledHurt.id() == 42 && bundledHurt.yaw() == 0f && bundledHurt != self,
                "Own hurt animation in bundle was not copied to fixed tilt");
        Object parameters = codec.decode(children.getLast()).parameters();
        require(parameters.getClass().getMethod("getCollisionRule").invoke(parameters).toString().equals("NEVER"),
                "Hurt bundle broke classic collision rules");
        var originalChildren = new ArrayList<Object>(); mixed.subPackets().forEach(originalChildren::add);
        require(originalChildren.equals(List.of(other, self, sound, team)) && self.yaw() == 75f,
                "Shared hurt bundle or its original animation was mutated");

        enabled.set(false); overlay.refresh(); channel.runPendingTasks();
        while (channel.readOutbound() != null) { }
        for (Object packet : List.of(self, other)) {
            channel.writeOutbound(packet);
            require(channel.readOutbound() == packet, "Modern/excluded viewer lost native directional hurt animation");
        }
        enabled.set(true); overlay.refresh(); channel.runPendingTasks();
        while (channel.readOutbound() != null) { }
        channel.writeOutbound(self);
        require(((net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket) channel.readOutbound()).yaw() == 0f,
                "Returning to classic did not restore fixed hurt tilt");

        overlay.selfEntityId(84);
        channel.writeOutbound(self);
        require(channel.readOutbound() == self, "Respawn kept rewriting the old entity id");
        channel.writeOutbound(respawned);
        var afterRespawn = (net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket) channel.readOutbound();
        require(afterRespawn.id() == 84 && afterRespawn.yaw() == 0f && respawned.yaw() == 120f,
                "Respawn did not update the local hurt-animation id safely");
        overlay.remove(); channel.runPendingTasks();
        while (channel.readOutbound() != null) { }
        channel.writeOutbound(respawned);
        require(channel.readOutbound() == respawned, "Removing handler did not restore directional hurt animation");
        channel.finishAndReleaseAll();
        System.out.println("Native hurt animation OK: own classic tilt fixed; animation duration, other entities, bundles, modes, respawn and removal preserved");
    }

    private static void verifyRodSweep() throws Exception {
        var target = Mockito.mock(net.minecraft.server.level.ServerPlayer.class, call -> switch (call.getMethod().getName()) {
            case "isAlive" -> true;
            case "isRemoved", "isSpectator" -> false;
            default -> call.callRealMethod();
        });
        target.collides = true;
        var start = new net.minecraft.world.phys.Vec3(0, 65, 0);
        var motion = new net.minecraft.world.phys.Vec3(4, 0, 0);
        var wall = new AtomicBoolean();
        var world = Mockito.mock(net.minecraft.world.level.Level.class, call -> switch (call.getMethod().getName()) {
            case "getEntities" -> {
                var bounds = (net.minecraft.world.phys.AABB) call.getArgument(1);
                var predicate = (java.util.function.Predicate<net.minecraft.world.entity.Entity>) call.getArgument(2);
                yield bounds.intersects(target.getBoundingBox()) && predicate.test(target) ? List.of(target) : List.of();
            }
            case "clipIncludingBorder" -> {
                var clip = (net.minecraft.world.level.ClipContext) call.getArgument(0);
                yield wall.get() ? new net.minecraft.world.phys.BlockHitResult(new net.minecraft.world.phys.Vec3(1, 65, 0),
                        net.minecraft.core.Direction.WEST, new net.minecraft.core.BlockPos(1, 65, 0), false)
                        : net.minecraft.world.phys.BlockHitResult.miss(clip.getTo(), net.minecraft.core.Direction.WEST,
                                net.minecraft.core.BlockPos.containing(clip.getTo()));
            }
            default -> throw new IllegalStateException("Unexpected world operation: " + call.getMethod());
        });
        var hook = Mockito.mock(net.minecraft.world.entity.projectile.FishingHook.class, call -> switch (call.getMethod().getName()) {
            case "position" -> start;
            case "isDescending" -> false;
            case "getY" -> start.y;
            case "getDeltaMovement" -> motion;
            case "level" -> world;
            case "getBoundingBox" -> new net.minecraft.world.phys.AABB(-0.125, 65, -0.125, 0.125, 65.25, 0.125);
            case "getOwner" -> null;
            default -> call.callRealMethod();
        });
        var bridge = new RodCollision.Bridge();
        for (int tick = 0; tick <= 2; tick++) {
            hook.tickCount = tick;
            for (double z : new double[]{0.55, 0.45, 0.35}) {
                Mockito.doReturn(new net.minecraft.world.phys.AABB(1.7, 64, z - 0.3, 2.3, 65.8, z + 0.3)).when(target).getBoundingBox();
                var nativeHit = net.minecraft.world.entity.projectile.ProjectileUtil.getHitResultOnMoveVector(hook, hook::canHitEntityPublic);
                require(nativeHit.getType() == net.minecraft.world.phys.HitResult.Type.MISS, "Early native margin regression not reproduced");
                require(bridge.trace(hook) == target, "Classic margin missed moving-target snapshot at " + z);
                require(hook.tickCount == tick, "Classic trace changed hook age");
            }
        }
        hook.tickCount = 8;
        require(net.minecraft.world.entity.projectile.ProjectileUtil.getHitResultOnMoveVector(hook, hook::canHitEntityPublic)
                .getType() == net.minecraft.world.phys.HitResult.Type.ENTITY, "Expected mature native margin to hit");
        wall.set(true);
        require(bridge.trace(hook) == null, "Classic rod traced through a blocking wall");
        wall.set(false);
        target.collides = false;
        require(bridge.trace(hook) == null, "Classic rod bypassed native projectile eligibility");
        target.collides = true;
        Mockito.doReturn(new net.minecraft.world.phys.AABB(1.7, 64, 0.5, 2.3, 65.8, 1.1)).when(target).getBoundingBox();
        require(bridge.trace(hook) == null, "Classic margin extended beyond 0.3");
        Mockito.doReturn(new net.minecraft.world.phys.AABB(5, 64, -0.3, 5.6, 65.8, 0.3)).when(target).getBoundingBox();
        require(bridge.trace(hook) == null, "Classic trace extended beyond this tick's flight segment");
        System.out.println("Native rod sweep OK: early modern misses reproduced; legacy 0.3 margin, moving target snapshots, fast segment, walls, eligibility and range verified");
    }
}
