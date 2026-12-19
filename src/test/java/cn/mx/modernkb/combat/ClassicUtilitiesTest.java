package cn.mx.modernkb.combat;

import cn.mx.modernkb.api.CombatMode;
import cn.mx.modernkb.config.*;
import java.nio.file.*;
import java.util.Random;
import org.bukkit.Location;
import org.bukkit.Material;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class ClassicUtilitiesTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();
    private ModeFiles modes;
    private Path combat;

    @Before public void setup() throws Exception {
        var root = folder.getRoot().toPath();
        modes = new ModeFiles(root);
        modes.initialize();
        combat = root.resolve("classic/combat.yml");
    }
    private UtilitiesRules load(String section) throws Exception {
        Files.writeString(combat, "utilities:\n  " + section.replace("\n", "\n  ") + "\n");
        return modes.load(CombatMode.CLASSIC).classic().utilities();
    }

    @Test public void existingInstallDoesNotOptIn() throws Exception {
        assertEquals(UtilitiesRules.defaults(), modes.load(CombatMode.CLASSIC).classic().utilities());
        Files.writeString(combat, "hit-interval-ticks: 7\n");
        var snapshot = modes.load(CombatMode.CLASSIC).classic();
        assertEquals(7, snapshot.hitIntervalTicks());
        assertEquals(UtilitiesRules.defaults(), snapshot.utilities());
    }
    @Test public void rejectsBadInput() {
        for (String bad : new String[] {"typo: true", "fire-ticks: 0", "chorus-distance: 9", "denied-recipes: SHIELD", "denied-recipes: [WRONG]"})
            assertThrows(bad, IllegalArgumentException.class, () -> load(bad));
    }

    @Test public void recipeListIsExplicitAndImmutable() throws Exception {
        var rules = load("denied-recipes: [shield, CROSSBOW]\nrestrict-crafting: true");
        assertTrue(rules.restrictCrafting());
        assertTrue(rules.deniedRecipes().contains(Material.SHIELD));
        assertTrue(rules.deniedRecipes().contains(Material.CROSSBOW));
        assertThrows(UnsupportedOperationException.class, () -> rules.deniedRecipes().clear());
        assertTrue(load("denied-recipes: []").deniedRecipes().isEmpty());
    }

    @Test public void neutralSpreadUsesLegacyHandAndVerticalOffset() {
        var eye = new Location(null, 0, 10, 2, 0, 0);
        var shot = ClassicProjectileLaunch.splash(eye, new Random() {
            @Override public double nextGaussian() { return 0; }
        });
        assertEquals(-.16, shot.origin().getX(), .00001);
        assertEquals(9.9, shot.origin().getY(), .00001);
        assertEquals(10, eye.getY(), 0);
        assertEquals(.5, shot.firstStep().length(), .00001);
        assertEquals(Math.sin(Math.toRadians(20)), shot.firstStep().getY() / shot.firstStep().getZ(), .0002);
    }

    @Test public void chorusOverridesAreSeparate() throws Exception {
        var rules = load("limit-chorus-teleport: true\nchorus-distance: 3");
        assertEquals(3, rules.chorusDistance(), 0);
        assertTrue(rules.limitChorusTeleport());
        assertFalse(rules.changeChorusFood());
        assertFalse(rules.disableChorusFruit());
    }
}
