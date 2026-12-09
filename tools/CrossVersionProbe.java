package cn.mx.modernkb.compat;

import java.util.List;
import cn.mx.modernkb.combat.ClassicKnockbackMath;
import cn.mx.modernkb.combat.NativeKnockbackMath;
import cn.mx.modernkb.api.*;
import cn.mx.modernkb.config.KnockbackProfile;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;

/** Run against the shipped plugin JAR and one patched Paper runtime at a time, never a live world. */
public final class CrossVersionProbe {
    public static void main(String[] args) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        var global = new io.papermc.paper.configuration.GlobalConfiguration();
        global.collisions = global.new Collisions();
        global.collisions.enablePlayerCollisions = true;
        var set = global.getClass().getDeclaredMethod("set", global.getClass()); set.setAccessible(true); set.invoke(null, global);
        RodVelocity.forServer(); RodCollision.forServer(); new ThrowableMotion();
        var codec = new TeamPacketCodec();
        var team = new net.minecraft.world.scores.PlayerTeam(new net.minecraft.world.scores.Scoreboard(), "test");
        team.setPlayerPrefix(net.minecraft.network.chat.Component.literal("[test]"));
        var params = codec.decode(net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket.createAddOrModifyPacket(team, true)).parameters();
        var copy = codec.noCollision(params);
        check(ServerSymbols.getter(copy.getClass(), "getCollisionRule", "collisionRule").invoke(copy).toString().equals("NEVER"));
        for (var names : List.of(List.of("getPlayerPrefix", "playerPrefix"), List.of("getColor", "color"), List.of("getOptions", "options"))) {
            var getter = ServerSymbols.getter(copy.getClass(), names.get(0), names.get(1)); check(getter.invoke(copy).equals(getter.invoke(params)));
        }
        var motion = new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(9, new net.minecraft.world.phys.Vec3(.5274, .361375, -.3));
        var bundle = new net.minecraft.network.protocol.game.ClientboundBundlePacket(List.of(motion));
        check(!codec.requiresVelocityFlush(bundle, 8) && codec.requiresVelocityFlush(bundle, 9));
        int[] count = {0}; codec.visitMotion(bundle, 9, (x,y,z,b) -> { check(b && x == .5274 && y == .361375 && z == -.3); count[0]++; }); check(count[0] == 1);
        var config = new YamlConfiguration(); config.set("classic.vertical-air", .361375); config.set("classic.sprint-vertical", 0); config.set("native.enabled", true);
        var profile = KnockbackProfile.read(config);
        var hit = new HitContext(null,null,null,HitType.MELEE,CombatantKind.PLAYER,CombatantKind.PLAYER,"ENTITY_ATTACK",false,false,false,1,false);
        var before = new Vector(-.3,.42,0); var dir = new Vector(1,0,0);
        var swing = new ClassicKnockbackMath.Attack(dir,dir,false,0,0,1);
        var out = before.clone().add(ClassicKnockbackMath.impulse(before,hit,profile,swing,0,false,true,.2));
        check(Math.abs(out.getX()-.2)<1e-10 && Math.abs(out.getY()-.361375)<1e-10);
        var delta = new Vector(1.2-before.getX()/2,0,0); // 0.4 strength with -2 resistance; already adjusted once.
        var nativeKB = NativeKnockbackMath.calculate(delta,before,1.2,hit,profile); check(nativeKB.nativeApplied() && nativeKB.impulse().equals(delta));
        System.out.println("PASS: native bridges, collision, velocity packet, Classic and Modern");
    }
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
}
