package cn.mx.modernkb;

import cn.mx.modernkb.api.*;
import cn.mx.modernkb.config.*;
import java.nio.file.*;
import java.util.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class ModeFilesTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    @Test public void throwableProfileUpgradesAndReloadsIndependentlyOfRodAndModern() throws Exception {
        Path root = temporary.getRoot().toPath(); var files = new ModeFiles(root); files.initialize();
        Path profiles = root.resolve("classic/profiles.yml"), routes = root.resolve("classic/config.yml");
        var old = YamlFiles.load(profiles); old.set("profiles.egg_snowball", null); YamlFiles.save(profiles, old);
        var routing = YamlFiles.load(routes); routing.set("profiles.egg-snowball", null); YamlFiles.save(routes, routing);
        var upgraded = files.load(CombatMode.CLASSIC);
        assertEquals("egg_snowball", upgraded.select(KnockbackMathTest.hit(HitType.EGG_SNOWBALL, true, false, false, 1, false), "default"));
        var edited = YamlFiles.load(profiles); edited.set("profiles.egg_snowball.classic.horizontal", .62); YamlFiles.save(profiles, edited);
        var reloaded = files.load(CombatMode.CLASSIC);
        assertEquals(.62, reloaded.profiles().get("egg_snowball").classic().horizontalAir(), 0);
        assertEquals(.50, reloaded.profiles().get("fishing_rod").classic().horizontalAir(), 0);
        assertFalse(files.load(CombatMode.MODERN).profiles().containsKey("egg_snowball"));
    }
    @Test public void firstStartCreatesBothModesAndRestartsInSavedMode() throws Exception {
        Path root = temporary.getRoot().toPath();
        ModeFiles files = new ModeFiles(root); files.initialize();
        assertEquals(CombatMode.MODERN, files.selected());
        for (CombatMode mode : CombatMode.values()) {
            var config = files.load(mode);
            assertEquals(mode, config.mode());
            for (HitType type : HitType.values()) assertTrue(config.profiles().containsKey(config.select(
                    KnockbackMathTest.hit(type, true, false, false, 1, false), "default")));
        }
        files.save(CombatMode.CLASSIC);
        ModeFiles restarted = new ModeFiles(root); restarted.initialize();
        assertEquals(CombatMode.CLASSIC, restarted.selected());
        assertEquals(10, restarted.load(restarted.selected()).classic().hitIntervalTicks());
        assertFalse(restarted.load(restarted.selected()).classic().stopSprint());
    }
    @Test public void migrationCopiesExistingModernConfigAndNeverOverwritesEitherMode() throws Exception {
        Path root = temporary.getRoot().toPath();
        for (String name : List.of("config.yml", "profiles.yml"))
            try (var stream = getClass().getResourceAsStream("/" + name)) { Files.copy(stream, root.resolve(name)); }
        var yaml = YamlFiles.load(root.resolve("profiles.yml")); yaml.set("profiles.player.horizontal.air", 0.73);
        YamlFiles.save(root.resolve("profiles.yml"), yaml);
        ModeFiles files = new ModeFiles(root); files.initialize();
        assertEquals(0.73, files.load(CombatMode.MODERN).profiles().get("player").airHorizontal(), 0);
        String classic = Files.readString(root.resolve("classic/profiles.yml"));
        files.initialize();
        assertEquals(classic, Files.readString(root.resolve("classic/profiles.yml")));
        assertEquals(Files.readString(root.resolve("profiles.yml")), Files.readString(root.resolve("modern/profiles.yml")));
    }
    @Test public void legacyEffectsCompleteOldConfigsWithoutChangingTimingOrKb() throws Exception {
        Path root = temporary.getRoot().toPath(); ModeFiles files = new ModeFiles(root); files.initialize();
        Path combat = root.resolve("classic/combat.yml");
        var old = YamlFiles.load(combat);
        old.set("legacy-hit-effects", null); old.set("hit-interval-ticks", 9);
        YamlFiles.save(combat, old);
        String profiles = Files.readString(root.resolve("classic/profiles.yml"));
        var upgraded = files.load(CombatMode.CLASSIC);
        assertTrue(upgraded.classic().legacyHitEffects());
        assertEquals(9, upgraded.classic().hitIntervalTicks());
        assertTrue(YamlFiles.load(combat).getBoolean("legacy-hit-effects"));
        assertEquals(profiles, Files.readString(root.resolve("classic/profiles.yml")));
        String completed = Files.readString(combat);
        files.load(CombatMode.CLASSIC);
        assertEquals(completed, Files.readString(combat));
    }
    @Test public void legacyEffectsOptOutSurvivesReloadModeSwitchAndRestart() throws Exception {
        Path root = temporary.getRoot().toPath(); ModeFiles files = new ModeFiles(root); files.initialize();
        Path combat = root.resolve("classic/combat.yml");
        var yaml = YamlFiles.load(combat); yaml.set("legacy-hit-effects", false); YamlFiles.save(combat, yaml);
        assertFalse(files.load(CombatMode.CLASSIC).classic().legacyHitEffects());
        files.save(CombatMode.MODERN); files.load(CombatMode.MODERN); files.save(CombatMode.CLASSIC);
        ModeFiles restarted = new ModeFiles(root); restarted.initialize();
        assertEquals(CombatMode.CLASSIC, restarted.selected());
        assertFalse(restarted.load(restarted.selected()).classic().legacyHitEffects());
        assertTrue(new ClassicSettings(10, 10, true, true, false, true, 2, 10, false).legacyHitEffects());
    }
    @Test public void legacyEffectsRejectInvalidTypesWithoutOverwritingConfig() throws Exception {
        Path root = temporary.getRoot().toPath(); ModeFiles files = new ModeFiles(root); files.initialize();
        Path combat = root.resolve("classic/combat.yml");
        for (String value : List.of("1", "'true'", "[]")) {
            String invalid = "legacy-hit-effects: " + value + "\n";
            Files.writeString(combat, invalid);
            assertThrows(IllegalArgumentException.class, () -> files.load(CombatMode.CLASSIC));
            assertEquals(invalid, Files.readString(combat));
        }
    }
    @Test public void invalidTargetDoesNotChangeSavedModeOrDestroyFile() throws Exception {
        Path root = temporary.getRoot().toPath(); ModeFiles files = new ModeFiles(root); files.initialize();
        Files.writeString(root.resolve("classic/combat.yml"), "hit-interval-ticks: 0\n");
        assertThrows(IllegalArgumentException.class, () -> files.load(CombatMode.CLASSIC));
        assertEquals(CombatMode.MODERN, files.selected());
        assertEquals("hit-interval-ticks: 0\n", Files.readString(root.resolve("classic/combat.yml")));
        Files.writeString(root.resolve("mode.yml"), "mode: clasic\n");
        assertThrows(IllegalArgumentException.class, files::selected);
    }
    @Test public void classicRejectsUnknownOrInvalidVectorAndTimingFields() throws Exception {
        Path root = temporary.getRoot().toPath(); ModeFiles files = new ModeFiles(root); files.initialize();
        var yaml = YamlFiles.load(root.resolve("classic/profiles.yml"));
        yaml.set("profiles.player.classic.horizontal-retention", 1.1);
        YamlFiles.save(root.resolve("classic/profiles.yml"), yaml);
        assertThrows(IllegalArgumentException.class, () -> files.load(CombatMode.CLASSIC));
        assertEquals(CombatMode.MODERN, files.load(CombatMode.MODERN).mode());
    }
    @Test public void saveFailureRetainsPriorMode() throws Exception {
        Path root = temporary.getRoot().toPath(); ModeFiles files = new ModeFiles(root); files.initialize();
        Files.delete(root.resolve("mode.yml")); Files.createDirectory(root.resolve("mode.yml"));
        Files.writeString(root.resolve("mode.yml/keep"), "keep");
        assertThrows(java.io.IOException.class, () -> files.save(CombatMode.CLASSIC));
        assertEquals("keep", Files.readString(root.resolve("mode.yml/keep")));
    }
    @Test public void compactHorizontalOverridesBothInheritedAxesAndStillSupportsOldFields() throws Exception {
        Path root = temporary.getRoot().toPath(); ModeFiles files = new ModeFiles(root); files.initialize();
        var yaml = YamlFiles.load(root.resolve("classic/profiles.yml"));
        yaml.set("profiles.player.classic.horizontal", 0.6);
        yaml.set("profiles.bot.classic.horizontal-air", 0.3);
        YamlFiles.save(root.resolve("classic/profiles.yml"), yaml);
        var classic = files.load(CombatMode.CLASSIC);
        assertEquals(0.6, classic.profiles().get("player").classic().horizontalGround(), 0);
        assertEquals(0.6, classic.profiles().get("player").classic().horizontalAir(), 0);
        assertEquals(0.4, classic.profiles().get("bot").classic().horizontalGround(), 0);
        assertEquals(0.3, classic.profiles().get("bot").classic().horizontalAir(), 0);
        yaml.set("profiles.player.classic.horizontal", 4.1);
        YamlFiles.save(root.resolve("classic/profiles.yml"), yaml);
        assertThrows(IllegalArgumentException.class, () -> files.load(CombatMode.CLASSIC));
    }
    @Test public void classicDefaultsHaveFiveMainParametersAndNoHiddenHeightOrMomentumVariation() throws Exception {
        Path root = temporary.getRoot().toPath(); ModeFiles files = new ModeFiles(root); files.initialize();
        var yaml = YamlFiles.load(root.resolve("classic/profiles.yml"));
        assertEquals(Set.of("horizontal", "vertical-ground", "vertical-air", "sprint-horizontal", "sprint-vertical"),
                yaml.getConfigurationSection("defaults.classic").getKeys(false));
        for (var profile : files.load(CombatMode.CLASSIC).profiles().values()) {
            assertFalse(profile.classic().yLimit());
            assertEquals(0, profile.classic().horizontalRetention(), 0);
            assertEquals(0, profile.classic().verticalRetention(), 0);
        }
    }
    @Test public void stopSprintDefaultsOffAndLegacyFieldStillLoadsWithoutOverwriting() throws Exception {
        Path root = temporary.getRoot().toPath(); ModeFiles files = new ModeFiles(root); files.initialize();
        Path combat = root.resolve("classic/combat.yml");
        assertFalse(files.load(CombatMode.CLASSIC).classic().stopSprint());
        assertFalse(new ClassicSettings(10, 4, true, true).resetSprintOnHit());
        Files.writeString(combat, "reset-sprint-on-hit: true\n");
        files.initialize();
        assertTrue(files.load(CombatMode.CLASSIC).classic().stopSprint());
        assertTrue(Files.readString(combat).contains("reset-sprint-on-hit: true"));
        assertFalse(YamlFiles.load(combat).contains("stop_sprint"));
        Files.writeString(combat, "reset-sprint-on-hit: false\n");
        assertFalse(files.load(CombatMode.CLASSIC).classic().stopSprint());
        Files.writeString(combat, "hit-interval-ticks: 10\n");
        assertFalse(files.load(CombatMode.CLASSIC).classic().stopSprint());
    }
    @Test public void rodPresetOverridesOldHalfStrengthWithoutChangingCustomizedMelee() throws Exception {
        Path root = temporary.getRoot().toPath(); ModeFiles files = new ModeFiles(root); files.initialize();
        Path file = root.resolve("classic/profiles.yml");
        var yaml = YamlFiles.load(file);
        yaml.set("defaults.classic.horizontal-ground", 0.5274);
        yaml.set("defaults.classic.horizontal-air", 0.5274);
        yaml.set("defaults.classic.vertical-ground", 0.361375);
        yaml.set("defaults.rod.impact-strength", 0.2);
        yaml.set("profiles.fishing_rod.classic", null); yaml.set("profiles.fishing_rod.rod", null);
        var patch = YamlFiles.load(Path.of("presets/classic-rod-responsive.yml"));
        for (String key : patch.getKeys(true)) if (!patch.isConfigurationSection(key)) yaml.set(key, patch.get(key));
        YamlFiles.save(file, yaml);
        var config = files.load(CombatMode.CLASSIC);
        assertEquals(0.5274, config.profiles().get("player").classic().horizontalGround(), 0);
        assertEquals(0.361375, config.profiles().get("player").classic().verticalGround(), 0);
        assertEquals("fishing_rod", config.rodProfile("default"));
        assertEquals("fishing_rod", config.select(KnockbackMathTest.hit(HitType.FISHING_ROD, true, false, false, 1, false), "default"));
        var rod = config.profiles().get("fishing_rod");
        assertEquals(0.5, rod.classic().horizontalGround(), 0); assertEquals(0.5, rod.classic().horizontalAir(), 0);
        assertEquals(0.34, rod.classic().verticalGround(), 0); assertEquals(0.34, rod.classic().verticalAir(), 0);
        assertEquals(0.4, rod.rod().impactStrength(), 0);
        assertEquals(2, rod.rod().castTicks()); assertEquals(0, rod.rod().recastTicks());
    }
    @Test public void rodMeleeIntervalValidatesBoundsAndRetainsExistingApiConstructors() throws Exception {
        Path root = temporary.getRoot().toPath(); ModeFiles files = new ModeFiles(root); files.initialize();
        Path combat = root.resolve("classic/combat.yml");
        assertEquals(10, files.load(CombatMode.CLASSIC).classic().rodMeleeIntervalTicks());
        assertEquals(4, new ClassicSettings(10, 4, true, true).rodMeleeIntervalTicks());
        assertEquals(4, new ClassicSettings(10, 4, true, true, false, true, 2).rodMeleeIntervalTicks());
        for (String value : List.of("0", "-1", "41", "1.5", "'2'", "false")) {
            String invalid = "rod-melee-interval-ticks: " + value + "\n";
            Files.writeString(combat, invalid);
            assertThrows(IllegalArgumentException.class, () -> files.load(CombatMode.CLASSIC));
            assertEquals(invalid, Files.readString(combat));
        }
        for (int value : new int[]{1, 2, 40}) {
            Files.writeString(combat, "rod-melee-interval-ticks: " + value + "\n");
            assertEquals(value, files.load(CombatMode.CLASSIC).classic().rodMeleeIntervalTicks());
        }
    }
    @Test public void stopSprintRejectsConflictingAliasesAndNonBooleanValues() throws Exception {
        Path root = temporary.getRoot().toPath(); ModeFiles files = new ModeFiles(root); files.initialize();
        Path combat = root.resolve("classic/combat.yml");
        Files.writeString(combat, "stop_sprint: false\nreset-sprint-on-hit: true\n");
        assertThrows(IllegalArgumentException.class, () -> files.load(CombatMode.CLASSIC));
        for (String key : List.of("stop_sprint", "reset-sprint-on-hit")) {
            Files.writeString(combat, key + ": 'false'\n");
            assertThrows(IllegalArgumentException.class, () -> files.load(CombatMode.CLASSIC));
        }
        Files.writeString(combat, "stop_sprint: false\nreset-sprint-on-hit: false\n");
        assertFalse(files.load(CombatMode.CLASSIC).classic().stopSprint());
        Files.writeString(combat, "stop_sprint: true\n");
        assertTrue(files.load(CombatMode.CLASSIC).classic().stopSprint());
        assertEquals(CombatMode.MODERN, files.selected());
    }
    @Test public void clickDensityCompletesOldConfigsAndHonorsExplicitDisableAcrossRestart() throws Exception {
        Path root = temporary.getRoot().toPath(); ModeFiles files = new ModeFiles(root); files.initialize();
        Path combat = root.resolve("classic/combat.yml");
        Files.writeString(combat, "hit-interval-ticks: 9\njump-reset-window-ticks: 2\n");
        assertTrue(files.load(CombatMode.CLASSIC).classic().clickDensityEnabled());
        assertEquals(9, files.load(CombatMode.CLASSIC).classic().hitIntervalTicks());
        assertTrue(YamlFiles.load(combat).getBoolean("click-density-enabled"));
        var yaml = YamlFiles.load(combat); yaml.set("click-density-enabled", false); YamlFiles.save(combat, yaml);
        assertFalse(new ModeFiles(root).load(CombatMode.CLASSIC).classic().clickDensityEnabled());
        assertTrue(new ClassicSettings(10, 10, true, true, false, true, 2, 10).clickDensityEnabled());
        Files.writeString(combat, "click-density-enabled: 'true'\n");
        assertThrows(IllegalArgumentException.class, () -> files.load(CombatMode.CLASSIC));
        assertEquals("click-density-enabled: 'true'\n", Files.readString(combat));
    }
    @Test public void rodGravityCompletesOldModesAndPersistsPerProfileAcrossRestart() throws Exception {
        Path root = temporary.getRoot().toPath(); ModeFiles files = new ModeFiles(root); files.initialize();
        for (var mode : CombatMode.values()) {
            Path profiles = root.resolve(mode.key()).resolve("profiles.yml");
            var yaml = YamlFiles.load(profiles);
            yaml.set("defaults.rod.gravity-multiplier", null);
            yaml.set("profiles.fishing_rod.rod.gravity-multiplier", null);
            YamlFiles.save(profiles, yaml);
            assertEquals(1, files.load(mode).profiles().get("fishing_rod").rod().gravityMultiplier(), 0);
            assertEquals(1, YamlFiles.load(profiles).getDouble("defaults.rod.gravity-multiplier"), 0);
            yaml = YamlFiles.load(profiles);
            yaml.set("defaults.rod.gravity-multiplier", 1.3);
            yaml.set("profiles.fishing_rod.rod.gravity-multiplier", null);
            YamlFiles.save(profiles, yaml);
            assertEquals(1.3, files.load(mode).profiles().get("fishing_rod").rod().gravityMultiplier(), 0);
            yaml = YamlFiles.load(profiles);
            yaml.set("profiles.fishing_rod.rod.gravity-multiplier", 1.5);
            YamlFiles.save(profiles, yaml);
            assertEquals(1.5, new ModeFiles(root).load(mode).profiles().get("fishing_rod").rod().gravityMultiplier(), 0);
        }
        Path profiles = root.resolve("classic/profiles.yml");
        var yaml = YamlFiles.load(profiles);
        for (Object invalid : List.of(0, -1, 0.5, 4.1, "1.5")) {
            yaml.set("profiles.fishing_rod.rod.gravity-multiplier", invalid); YamlFiles.save(profiles, yaml);
            assertThrows(IllegalArgumentException.class, () -> files.load(CombatMode.CLASSIC));
        }
        assertEquals(1, new KnockbackProfile.Rod(true, 2, 0, 1, 1, 24, 0, 0.4).gravityMultiplier(), 0);
    }
    @Test public void guiProfileEditsAreValidatedPersistedAndScopedToTheSelectedMode() throws Exception {
        Path root = temporary.getRoot().toPath();
        ModeFiles files = new ModeFiles(root); files.initialize();
        Path classicFile = root.resolve("classic/profiles.yml");
        Path modernFile = root.resolve("modern/profiles.yml");
        String untouchedModern = Files.readString(modernFile);
        Settings changed = files.editProfile(CombatMode.CLASSIC, "player", "classic.horizontal-ground", .72);
        assertEquals(.72, changed.profiles().get("player").classic().horizontalGround(), 0);
        assertEquals(.72, files.load(CombatMode.CLASSIC).profiles().get("player").classic().horizontalGround(), 0);
        assertEquals(untouchedModern, Files.readString(modernFile));
        String beforeInvalidEdit = Files.readString(classicFile);
        assertThrows(IllegalArgumentException.class, () -> files.editProfile(CombatMode.CLASSIC,
                "player", "classic.horizontal-ground", 5.0));
        assertEquals(beforeInvalidEdit, Files.readString(classicFile));
        assertThrows(IllegalArgumentException.class, () -> files.editProfile(CombatMode.CLASSIC,
                "player", "config.enabled", false));
        assertThrows(IllegalArgumentException.class, () -> files.editProfile(CombatMode.CLASSIC,
                "missing", "classic.horizontal-ground", .8));
        Settings modern = files.editProfile(CombatMode.MODERN, "player", "horizontal.air", .81);
        assertEquals(.81, modern.profiles().get("player").airHorizontal(), 0);
        assertEquals(.72, files.load(CombatMode.CLASSIC).profiles().get("player").classic().horizontalGround(), 0);
    }
    @Test public void guiDefaultEditsUpdateInheritedProfilesButKeepExplicitOverrides() throws Exception {
        Path root = temporary.newFolder("defaults").toPath();
        ModeFiles files = new ModeFiles(root); files.initialize();
        Settings defaults = files.editProfile(CombatMode.CLASSIC, "defaults", "classic.horizontal-ground", .65);
        assertEquals(.65, defaults.profiles().get("player").classic().horizontalGround(), 0);
        assertEquals(.65, defaults.profiles().get("arrow").classic().horizontalGround(), 0);
        Settings override = files.editProfile(CombatMode.CLASSIC, "player", "classic.horizontal-ground", .9);
        assertEquals(.9, override.profiles().get("player").classic().horizontalGround(), 0);
        Settings changedDefault = files.editProfile(CombatMode.CLASSIC, "defaults", "classic.horizontal-ground", .7);
        assertEquals(.9, changedDefault.profiles().get("player").classic().horizontalGround(), 0);
        assertEquals(.7, changedDefault.profiles().get("arrow").classic().horizontalGround(), 0);
    }
}
