package cn.mx.modernkb.combat;

import cn.mx.modernkb.api.CombatMode;
import cn.mx.modernkb.config.ModeFiles;
import java.nio.file.Files;
import org.bukkit.util.Vector;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class ClassicRodFlightTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    @Test public void simulatedNativeMotionFollowsTheLegacyFreeFlightAtEveryStep() {
        for (double multiplier : new double[]{1, 1.45, 4}) {
            Vector prepared = ClassicRodFlight.first(new Vector(1, .2, -.75), 1.15, .8);
            Vector legacy = new Vector(1.15, .16, -.8625);
            for (int tick = 0; tick < 20; tick++) {
                var step = prepared.clone().subtract(new Vector(0, .03, 0));
                assertEquals(0, legacy.distance(step), 1e-12);
                assertEquals(0, legacy.distance(ClassicRodFlight.displacement(prepared)), 1e-12);
                prepared = ClassicRodFlight.next(step.multiply(.92), multiplier);
                legacy.setY(legacy.getY() - .04F * multiplier).multiply(.92F);
            }
        }
    }
    @Test public void upgradeAndReloadValidateAllTuningAndRespectExtendedOrShortWindows() throws Exception {
        var root = folder.getRoot().toPath();
        var modes = new ModeFiles(root); modes.initialize();
        var file = root.resolve("classic/combat.yml");
        Files.writeString(file, "hit-interval-ticks: 10\n");
        assertEquals(9, modes.load(CombatMode.CLASSIC).classic().effectiveRodSwordTicks());
        assertTrue(Files.readString(file).contains("rod-tuning:"));
        var off = "rod-tuning:\n  legacy-flight: false\n  rewind-ticks: 0\n  sword-advance-ticks: 0\n";
        Files.writeString(file, off);
        var old = modes.load(CombatMode.CLASSIC).classic();
        assertEquals(10, old.effectiveRodSwordTicks()); assertFalse(old.rodTuning().legacyFlight());
        assertEquals(0, old.rodTuning().rewindTicks());
        for (String key : new String[]{"rewind-ticks: 3", "sword-advance-ticks: -1", "legacy-flight: 2", "rewind-ticks: 0.5", "typo: true"}) {
            String text = "rod-tuning:\n  " + key + "\n";
            Files.writeString(file, text);
            assertThrows(IllegalArgumentException.class, () -> modes.load(CombatMode.CLASSIC));
            assertEquals(text, Files.readString(file));
        }
        Files.writeString(file, "rod-melee-interval-ticks: 14\nrod-tuning:\n  sword-advance-ticks: 2\n");
        assertEquals(14, modes.load(CombatMode.CLASSIC).classic().effectiveRodSwordTicks());
        Files.writeString(file, "rod-tuning:\n  sword-advance-ticks: 2\n");
        assertEquals(8, modes.load(CombatMode.CLASSIC).classic().effectiveRodSwordTicks());
        Files.writeString(file, "hit-interval-ticks: 7\nrod-melee-interval-ticks: 7\nrod-hit-interval-ticks: 7\n");
        assertEquals(7, modes.load(CombatMode.CLASSIC).classic().effectiveRodSwordTicks());
    }
}
