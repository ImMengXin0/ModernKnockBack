package cn.mx.modernkb.combat;

import cn.mx.modernkb.api.CombatMode;
import cn.mx.modernkb.config.*;
import java.nio.file.*;
import org.bukkit.Material;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class ClassicDamageTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();
    private ModeFiles modes;
    private Path combat;

    @Before public void setup() throws Exception {
        var root = folder.getRoot().toPath();
        modes = new ModeFiles(root);
        modes.initialize();
        combat = root.resolve("classic/combat.yml");
    }
    private DamageRules load(String section) throws Exception {
        Files.writeString(combat, "damage:\n  " + section.replace("\n", "\n  ") + "\n");
        return modes.load(CombatMode.CLASSIC).classic().damage();
    }

    @Test public void existingInstallDoesNotOptIn() throws Exception {
        assertEquals(DamageRules.defaults(), modes.load(CombatMode.CLASSIC).classic().damage());
        Files.writeString(combat, "hit-interval-ticks: 7\n");
        var snapshot = modes.load(CombatMode.CLASSIC).classic();
        assertEquals(7, snapshot.hitIntervalTicks());
        assertEquals(DamageRules.defaults(), snapshot.damage());
    }
    @Test public void rejectsBadInput() {
        for (String bad : new String[] {"typo: true", "tools: 1", "wear-per-hit: 1.2", "wear-per-hit: 0", "wear-per-hit: 65"})
            assertThrows(bad, IllegalArgumentException.class, () -> load(bad));
    }

    @Test public void independentFlags() throws Exception {
        var config = load("tools: true\nwear-per-hit: 2\nsharpness: true");
        assertTrue(config.tools());
        assertTrue(config.sharpness());
        assertEquals(2, config.wearPerHit());
        assertFalse(config.durability());
        assertFalse(config.armour());
        assertFalse(config.sprintCriticals());
    }
    @Test public void toolOffsetsDoNotStackWithExistingAxes() {
        assertEquals(1, ClassicDamage.toolOffset(Material.DIAMOND_SWORD), 0);
        assertEquals(1, ClassicDamage.toolOffset(Material.IRON_PICKAXE), 0);
        assertEquals(-.5, ClassicDamage.toolOffset(Material.GOLDEN_SHOVEL), 0);
        assertEquals(0, ClassicDamage.toolOffset(Material.IRON_AXE), 0);
        assertEquals(0, ClassicDamage.toolOffset(Material.MACE), 0);
    }
    @Test public void sharpnessOnlyAddsMissingDamage() {
        assertEquals(0, ClassicDamage.sharpnessDelta(0), 0);
        assertEquals(1.25, 1 + ClassicDamage.sharpnessDelta(1), 0);
        assertEquals(6.25, 3 + ClassicDamage.sharpnessDelta(5), 0);
    }
    @Test public void armourAndProtectionAreBounded() {
        assertEquals(0, ClassicDamage.armourFraction(-1), 0);
        assertEquals(.4, ClassicDamage.armourFraction(10), 0);
        assertEquals(.8, ClassicDamage.armourFraction(35), 0);
        assertEquals(0, ClassicDamage.protectionPoints(0, .75));
        assertEquals(5, ClassicDamage.protectionPoints(4, .75));
    }
}
