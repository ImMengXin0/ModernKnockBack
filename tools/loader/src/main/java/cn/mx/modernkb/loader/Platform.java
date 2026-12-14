package cn.mx.modernkb.loader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

/** Paperclip stores the implementation and game version in META-INF/versions.list. */
final class Platform {
    private static final Pattern BUNDLE = Pattern.compile(
            "([^\\s]+)\\s+([0-9]+(?:\\.[0-9]+){1,3})\\s+\\2/(paper|purpur|leaf|folia|aspaper)-\\2\\.jar",
            Pattern.CASE_INSENSITIVE);

    static String describe(Path root, Path serverJar) {
        String java = "Java " + Runtime.version().feature();
        try {
            if (serverJar != null) {
                String found = inspect(root.resolve(serverJar));
                return found == null ? java : found + " · " + java;
            }
            String found = null;
            try (var files = Files.newDirectoryStream(root, "*.jar")) {
                for (var file : files) {
                    String bundle = inspect(file);
                    if (bundle == null) continue;
                    if (found != null && !found.equals(bundle)) return java;
                    found = bundle;
                }
            }
            return found == null ? java : found + " · " + java;
        } catch (IOException | DirectoryIteratorException | SecurityException ignored) {
            return java; // Missing platform metadata must never interrupt startup.
        }
    }

    private static String inspect(Path path) {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return null;
        try (var zip = new ZipFile(path.toFile())) {
            var entry = zip.getEntry("META-INF/versions.list");
            if (entry == null || entry.getSize() < 1 || entry.getSize() > 4096) return null;
            try (var in = zip.getInputStream(entry)) {
                String line = new String(in.readNBytes(4097), StandardCharsets.UTF_8).strip();
                var m = BUNDLE.matcher(line);
                if (!m.matches()) return null;
                String name = m.group(3).toLowerCase(Locale.ROOT);
                String brand = name.equals("aspaper") ? "ASPaper" : Character.toUpperCase(name.charAt(0)) + name.substring(1);
                return brand + " " + m.group(2);
            }
        } catch (IOException | IllegalArgumentException ignored) {
            return null;
        }
    }
}
