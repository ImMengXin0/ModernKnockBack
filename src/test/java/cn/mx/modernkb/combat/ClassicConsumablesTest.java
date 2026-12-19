package cn.mx.modernkb.combat;

import cn.mx.modernkb.api.CombatMode;
import cn.mx.modernkb.config.*;
import java.nio.file.*;
import java.util.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class ClassicConsumablesTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void durationsAreExplicitForBothDeliveryMethods() {
        Map<String, List<Integer>> cases = Map.ofEntries(
                Map.entry("strong_poison", List.of(22, 16)), Map.entry("long_regeneration", List.of(120, 90)),
                Map.entry("regeneration", List.of(45, 33)), Map.entry("swiftness", List.of(180, 135)),
                Map.entry("long_strength", List.of(480, 360)), Map.entry("strong_strength", List.of(90, 67)),
                Map.entry("long_slowness", List.of(240, 180)), Map.entry("night_vision", List.of(180, 180)),
                Map.entry("weakness", List.of(90, 90)), Map.entry("instant_health", List.of(0, 0)),
                Map.entry("turtle_master", List.of(0, 0)));
        cases.forEach((name, durations) -> {
            assertEquals(name, (int) durations.getFirst(), ClassicConsumables.seconds(name, false));
            assertEquals(name, (int) durations.getLast(), ClassicConsumables.seconds(name, true));
        });
    }

    @Test public void upgradesAddMissingSwitchesAndPreserveExplicitOptOuts() throws Exception {
        Path root = temporary.getRoot().toPath();
        ModeFiles files = new ModeFiles(root);
        files.initialize();
        Path combat = root.resolve("classic/combat.yml");
        Files.writeString(combat, "legacy-potion-damage: false\n");
        ClassicSettings result = files.load(CombatMode.CLASSIC).classic();
        assertTrue(result.legacyPotionEffects());
        assertTrue(result.legacyGoldenApples());
        assertFalse(result.legacyNaturalRegen());
        assertFalse(result.legacyPotionDamage());
        assertEquals(result, ClassicSettings.load(combat));
        for (String key : List.of("legacy-potion-effects", "legacy-golden-apples", "legacy-potion-damage", "legacy-natural-regen")) {
            String invalid = key + ": 'true'\n";
            Files.writeString(combat, invalid);
            assertThrows(IllegalArgumentException.class, () -> files.load(CombatMode.CLASSIC));
            assertEquals(invalid, Files.readString(combat));
        }
    }
}
