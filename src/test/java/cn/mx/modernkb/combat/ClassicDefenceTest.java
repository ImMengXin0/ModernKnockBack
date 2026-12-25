package cn.mx.modernkb.combat;

import cn.mx.modernkb.api.CombatMode;
import cn.mx.modernkb.config.*;
import java.nio.file.*;
import org.bukkit.Location;
import org.bukkit.damage.DamageSource;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.util.BoundingBox;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class ClassicDefenceTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();
    private ModeFiles modes;
    private Path combat;

    @Before public void setup() throws Exception {
        var root = folder.getRoot().toPath();
        modes = new ModeFiles(root);
        modes.initialize();
        combat = root.resolve("classic/combat.yml");
    }
    private DefenceRules load(String section) throws Exception {
        Files.writeString(combat, "defence:\n  " + section.replace("\n", "\n  ") + "\n");
        return modes.load(CombatMode.CLASSIC).classic().defence();
    }

    @Test public void existingInstallDoesNotOptIn() throws Exception {
        assertEquals(DefenceRules.defaults(), modes.load(CombatMode.CLASSIC).classic().defence());
        Files.writeString(combat, "hit-interval-ticks: 7\n");
        var snapshot = modes.load(CombatMode.CLASSIC).classic();
        assertEquals(7, snapshot.hitIntervalTicks());
        assertEquals(DefenceRules.defaults(), snapshot.defence());
    }
    @Test public void rejectsBadInput() {
        for (String bad : new String[] {"typo: true", "limit-reach: 1", "survival-reach: -1", "pearl-cooldown-ticks: 2.5", "hitbox-margin: 2"})
            assertThrows(bad, IllegalArgumentException.class, () -> load(bad));
    }

    @Test public void cooldownZeroRequiresExplicitSwitch() throws Exception {
        var rules = load("pearl-cooldown-ticks: 0\nsword-blocking: true");
        assertTrue(rules.swordBlocking());
        assertFalse(rules.shieldReduction());
        assertFalse(rules.changePearlCooldown());
        assertFalse(rules.disableOffhand());
        assertTrue(load("change-pearl-cooldown: true").changePearlCooldown());
    }

    @Test public void swordKeepsRealMeleeDamageWithoutTurningWeakHitsOrRodContactsIntoDamage() {
        var victim = mock(Player.class);
        var source = mock(DamageSource.class);
        for (double[] hit : new double[][]{{6, 3.5}, {8, 4.5}, {1, 1}, {.5, .5}, {0, 0}}) {
            var event = new EntityDamageEvent(victim, DamageCause.ENTITY_ATTACK, source, hit[0]);
            ClassicDefence.reduceSwordHit(event);
            assertEquals(hit[1], event.getFinalDamage(), 1e-9);
            assertFalse(event.isCancelled());
        }
        var contact = new EntityDamageEvent(victim, DamageCause.PROJECTILE, source, 0);
        ClassicDefence.reduceSwordHit(contact);
        assertEquals(0, contact.getFinalDamage(), 0);
        verifyNoInteractions(victim);
    }

    @Test public void piercingAndNonCombatDamageBypassSwordGuard() {
        var victim = mock(Player.class);
        var source = mock(DamageSource.class);
        var arrow = mock(AbstractArrow.class);
        when(source.getDirectEntity()).thenReturn(arrow);
        var plain = new EntityDamageEvent(victim, DamageCause.PROJECTILE, source, 5);
        ClassicDefence.reduceSwordHit(plain);
        assertEquals(3, plain.getFinalDamage(), 0);
        when(arrow.getPierceLevel()).thenReturn(1);
        var piercing = new EntityDamageEvent(victim, DamageCause.PROJECTILE, source, 5);
        ClassicDefence.reduceSwordHit(piercing);
        assertEquals(5, piercing.getFinalDamage(), 0);
        when(source.getDirectEntity()).thenReturn(null);
        for (var cause : new DamageCause[]{DamageCause.FALL, DamageCause.FIRE_TICK, DamageCause.MAGIC, DamageCause.VOID}) {
            var event = new EntityDamageEvent(victim, cause, source, 6);
            ClassicDefence.reduceSwordHit(event);
            assertEquals(6, event.getFinalDamage(), 0);
        }
    }

    @Test public void distanceUsesNearestPointOfExpandedBox() {
        var box = new BoundingBox(3.1, 0, -.3, 3.7, 1.8, .3);
        var eye = new Location(null, 0, 1.62, 0);
        assertTrue(ClassicDefence.inRange(eye, box, 3, .1));
        assertFalse(ClassicDefence.inRange(eye, box, 3, .09));
        assertFalse(ClassicDefence.inRange(eye.clone().add(0, 2, 0), box, 3, .1));
        assertTrue(ClassicDefence.inRange(eye.clone().add(3.5, 0, 0), box, 0, 0));
        assertTrue(ClassicDefence.inRange(eye, box, 4, 0));
    }
}
