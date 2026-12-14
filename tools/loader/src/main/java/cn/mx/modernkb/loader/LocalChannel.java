package cn.mx.modernkb.loader;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** Only an explicit, operator-owned rule can select a local feed. Plugins supply no URLs or loader code. */
record LocalChannel(Path feed, String flavor, String plugin, Set<String> classes,
                    String dependency, String label) implements Channel {
    static Properties read(Path path) throws IOException {
        var p = new Properties();
        try (var r = Files.newBufferedReader(path, StandardCharsets.UTF_8)) { p.load(r); }
        return p;
    }
    static String key(Properties p, String key) throws IOException {
        String value = p.getProperty(key, "").strip();
        if (value.isEmpty()) throw new LoaderProblem("Missing local setting: " + key, "缺少本地配置项 " + key);
        return value;
    }

    static Channel choose(Path root, Path rule) throws IOException {
        return forPlugins(root.resolve("plugins"),rule);
    }

    static Channel forPlugins(Path plugins, Path rule) throws IOException {
        if (rule == null) return new GitHubReleases();
        var p = read(rule);
        String name = key(p, "watch.name"), main = key(p, "watch.main"), version = key(p, "watch.version");
        int matches = matches(plugins, name, main, version);
        if (matches > 1 || matches(plugins.resolve("update"), name, main, version) > 0)
            throw new LoaderProblem("Resolve duplicate or pending dependency JARs first", "检测到重复或待更新的依赖插件，先核对版本");
        if (matches == 0) return new GitHubReleases();
        String flavor = key(p,"flavor");
        if (!flavor.matches("[a-z0-9-]{1,48}")) throw new LoaderProblem("Invalid local release suffix", "本地版本后缀不合法");
        var feed = rule.toAbsolutePath().getParent().resolve(key(p, "feed")).normalize();
        Set<String> required = new HashSet<>();
        for (String value : key(p, "requires").split(",")) required.add(value.strip().replace('.', '/') + ".class");
        return new LocalChannel(feed, flavor, key(p, "plugin.name"), Set.copyOf(required), name,
                p.getProperty("display.name", flavor));
    }

    private static int matches(Path dir, String name, String main, String version) throws IOException {
        if (!Files.isDirectory(dir)) return 0;
        int count=0;
        try (var files = Files.list(dir)) {
            for (var path : files.filter(f -> f.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")).toList()) {
                try (var z = new ZipFile(path.toFile())) {
                    var entry = z.getEntry("plugin.yml");
                    if (entry == null) continue;
                    if (entry.getSize() < 0 || entry.getSize()>65536) throw new LoaderProblem("Invalid descriptor size", "插件描述大小异常");
                    String text;
                    try (var in = z.getInputStream(entry)) {
                        text = new String(in.readNBytes(65537), StandardCharsets.UTF_8);
                    }
                    boolean hasMain = z.getEntry(main.replace('.', '/') + ".class") != null;
                    if (!hasMain && !text.contains(name)) continue;
                    var options = new LoaderOptions();
                    options.setAllowDuplicateKeys(false);
                    options.setMaxAliasesForCollections(8);
                    Map<?,?> y = new Yaml(new SafeConstructor(options)).load(text);
                    if (!hasMain && !name.equals(y.get("name"))) continue;
                    if (!hasMain || !name.equals(y.get("name")) || !main.equals(y.get("main"))
                            || !version.equals(String.valueOf(y.get("version"))))
                        throw new LoaderProblem("Dependency entry point or version does not match the local rule", "依赖插件入口或版本与本地规则不同");
                    count++;
                }
            }
        }
        return count;
    }

    public Pattern versions() {
        return Pattern.compile("(\\d{1,7})\\.(\\d{1,7})\\.(\\d{1,7})-" + Pattern.quote(flavor) + "\\.(\\d{1,7})");
    }
    public boolean accepts(PluginJar jar) {
        return plugin.equals(jar.name()) && versions().matcher(jar.version()).matches()
                && jar.entries().containsAll(classes);
    }
    public Release latest() throws IOException {
        var p = read(feed.resolve("approved.properties"));
        String version = key(p,"version");
        if (!versions().matcher(version).matches()) throw new LoaderProblem("Approved version does not match local channel", "本地发布版本不匹配");
        return new Release(version,key(p,"sha256").toLowerCase(Locale.ROOT));
    }
    public byte[] download(Release release, StartupEvents events) throws IOException {
        return PluginJar.read(feed.resolve("ModernKnockBack-" + release.version() + ".jar"));
    }
}
