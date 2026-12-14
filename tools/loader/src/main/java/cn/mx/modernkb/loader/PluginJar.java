package cn.mx.modernkb.loader;

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;

record PluginJar(String name, String version, Set<String> entries, boolean postWorld) {
    static final int LIMIT = 16 * 1024 * 1024;
    static final String MAIN = "cn.mx.modernkb.ModernKnockbackPlugin";
    static final String MAIN_CLASS = MAIN.replace('.', '/') + ".class";

    static String hash(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }

    static byte[] read(Path path) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path)>LIMIT)
            throw new LoaderProblem("Invalid or oversized JAR: " + path.getFileName(), "不是普通 JAR 或文件过大: " + path.getFileName());
        try (var in = Files.newInputStream(path)) {
            byte[] data = in.readNBytes(LIMIT + 1);
            if (data.length > LIMIT) throw new LoaderProblem("File exceeds size limit", "文件超过大小限制");
            return data;
        }
    }

    // Inspect descriptors, never load a class from an update.
    static PluginJar inspect(Path path) throws IOException {
        if (Files.size(path)>LIMIT) throw new LoaderProblem("Plugin exceeds size limit", "插件过大");
        try (var z = new ZipFile(path.toFile())) {
            var descriptor = z.getEntry("plugin.yml");
            if (descriptor == null || descriptor.getSize() < 1 || descriptor.getSize() > 65536
                    || z.getEntry(MAIN_CLASS) == null) throw new LoaderProblem("Missing plugin entry point", "缺少插件入口");
            var options = new LoaderOptions();
            options.setAllowDuplicateKeys(false);
            options.setMaxAliasesForCollections(8);
            Map<?, ?> y;
            try (var in = z.getInputStream(descriptor)) {
                y = new Yaml(new SafeConstructor(options)).load(in);
            }
            if (y == null || !MAIN.equals(y.get("main"))) throw new LoaderProblem("Unexpected plugin main class", "插件主类不匹配");
            var entries = new HashSet<String>();
            long total = 0;
            var all = z.entries();
            byte[] buf = new byte[16384];
            while (all.hasMoreElements()) {
                var entry = all.nextElement();
                if (!entries.add(entry.getName())) throw new LoaderProblem("Duplicate JAR entries", "JAR 有重复条目");
                CRC32 crc = new CRC32();
                try (var in = z.getInputStream(entry)) {
                    for (int n; (n = in.read(buf)) != -1;) {
                        total += n;
                        if (total > 4L*LIMIT) throw new LoaderProblem("Expanded plugin exceeds size limit", "插件解压后过大");
                        crc.update(buf,0,n);
                    }
                }
                if (entry.getCrc() != crc.getValue()) throw new LoaderProblem("JAR integrity check failed", "JAR 校验失败");
            }
            boolean postWorld = !y.containsKey("load") || "POSTWORLD".equalsIgnoreCase(String.valueOf(y.get("load")));
            return new PluginJar(String.valueOf(y.get("name")), String.valueOf(y.get("version")), entries,postWorld);
        } catch (RuntimeException e) { throw new LoaderProblem("Invalid plugin descriptor", "插件描述无效"); }
    }

    static List<Path> find(Path plugins) throws IOException {
        var list = new ArrayList<Path>();
        if (!Files.isDirectory(plugins)) return list;
        try (var jars = Files.list(plugins)) {
            for (var p : jars.toList()) {
                String name=p.getFileName().toString().toLowerCase(Locale.ROOT);
                if (!name.endsWith(".jar")) continue;
                boolean looksLikeCore = name.startsWith("modernknockback");
                try (var z=new ZipFile(p.toFile())) {
                    if (z.getEntry(MAIN_CLASS)!=null || looksLikeCore &&
                            z.getEntry("cn/mx/modernkb/loader/AutoLoaderPlugin.class")==null) list.add(p);
                } catch (ZipException ignored) { if (looksLikeCore) list.add(p); }
            }
        }
        return list;
    }
}
