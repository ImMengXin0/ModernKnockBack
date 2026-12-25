package cn.mx.modernkb.config;

import java.io.IOException;
import java.nio.file.*;

/** Preserve settings across plugin renames, including older case-sensitive installations. */
public final class DataDirectory {
    private DataDirectory() {}

    public static boolean migrateLegacy(Path current) throws IOException {
        for (String name : new String[] {"ModernKnockBack-SHAPSHOT", "ModernKnockBack", "ModernKnockback"}) {
            Path previous = current.resolveSibling(name);
            if (!previous.equals(current) && migrate(previous, current)) return true;
        }
        return false;
    }

    public static boolean migrate(Path previous, Path current) throws IOException {
        if (!Files.isDirectory(previous)) return false;
        if (Files.exists(current)) {
            if (Files.isSameFile(previous, current)) return false;
            // A current installation takes precedence. Never merge or overwrite two installations.
            try (var entries = Files.list(current)) {
                if (entries.findAny().isPresent()) return false;
            }
            Files.delete(current); // Only the verified empty directory created by the loader.
        }
        Files.move(previous, current); // Same parent, no REPLACE_EXISTING; old data stays intact on failure.
        return true;
    }
}
