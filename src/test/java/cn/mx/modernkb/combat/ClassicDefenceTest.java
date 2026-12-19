package cn.mx.modernkb.combat;

import cn.mx.modernkb.api.CombatMode;
import cn.mx.modernkb.config.*;
import java.nio.file.*;
import org.bukkit.Location;
import org.bukkit.util.BoundingBox;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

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
