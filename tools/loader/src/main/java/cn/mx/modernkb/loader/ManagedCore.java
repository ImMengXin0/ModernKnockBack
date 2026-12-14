package cn.mx.modernkb.loader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import static java.nio.file.StandardCopyOption.*;
import static cn.mx.modernkb.loader.Channel.Release;

/** The only pointer used offline is committed after the server actually enabled the plugin. */
final class ManagedCore {
    record Build(Release release, Path file, String name) {}
    record Selection(Build build, Loader.Result result) {}
    private final Path directory;
    private final Channel channel;
    private final StartupEvents events;

    ManagedCore(Path directory, Channel channel, StartupEvents events) throws IOException {
        this.directory = directory;
        this.channel = channel;
        this.events = events;
        Files.createDirectories(directory);
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid core directory");
    }

    private Path jar(Release release) {
        return directory.resolve("core-" + release.sha256() + ".jar");
    }

    private Release pointer(String name) throws IOException {
        Path path = directory.resolve(name + ".properties");
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return null;
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > 512)
            throw new IOException("Invalid core manifest");
        var props = LocalChannel.read(path);
        String version = LocalChannel.key(props, "version");
        if (!channel.versions().matcher(version).matches())
            throw new LoaderProblem("Core belongs to another channel", "本体不属于当前更新通道");
        return new Release(version, LocalChannel.key(props, "sha256"));
    }

    private void write(String name, Release release) throws IOException {
        var tmp = Files.createTempFile(directory, "manifest-", ".tmp");
        try {
            Files.writeString(tmp, "version="+release.version()+"\nsha256="+release.sha256()+"\n",
                    StandardCharsets.UTF_8);
            Files.move(tmp, directory.resolve(name+".properties"), ATOMIC_MOVE, REPLACE_EXISTING);
        } finally { Files.deleteIfExists(tmp); }
    }

    private Build verify(Path file, Release expected) throws IOException {
        if (!PluginJar.hash(PluginJar.read(file)).equals(expected.sha256()))
            throw new LoaderProblem("Core checksum mismatch", "本体文件校验失败");
        var jar = PluginJar.inspect(file);
        if (!jar.postWorld() || !channel.accepts(jar) || !expected.version().equals(jar.version())
                || jar.entries().contains("paper-plugin.yml"))
            throw new LoaderProblem("Unsupported core or wrong version", "本体格式不支持或版本不符");
        return new Build(expected, file, jar.name());
    }

    private Build acquire(Release release) throws IOException {
        Path target = jar(release);
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            try {
                var cached = verify(target,release);
                events.reading(true);
                return cached;
            } catch (IOException bad) {
                if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) throw bad;
            }
        }
        events.reading(false);
        byte[] bytes = channel.download(release,events);
        if (bytes.length>PluginJar.LIMIT || !PluginJar.hash(bytes).equals(release.sha256()))
            throw new LoaderProblem("SHA-256 mismatch", "下载包 SHA-256 不匹配");
        var tmp = Files.createTempFile(directory, "core-", ".tmp");
        try {
            Files.write(tmp,bytes);
            Build verified = verify(tmp, release);
            Files.move(tmp,target,ATOMIC_MOVE,REPLACE_EXISTING);
            events.verified();
            return new Build(release,target,verified.name());
        } finally { Files.deleteIfExists(tmp); }
    }

    Selection select() throws IOException {
        Release active = pointer("active");
        Build previous = null;
        if (active!=null) {
            try { previous = verify(jar(active), active); }
            catch (IOException bad) {
                // Only freshly checked upstream bytes may repair a damaged local copy.
            }
        }
        events.installed(previous == null ? null : active.version());
        try {
            Release offered = channel.latest();
            if (active!=null) {
                int order = channel.compare(offered.version(),active.version());
                if (order<0) {
                    if (previous==null) throw new LoaderProblem("Refusing downgrade", "本地文件损坏，拒绝降级");
                    return new Selection(previous,new Loader.Result(Loader.Status.LOCAL_NEWER));
                }
                if (order==0) {
                    if (!offered.equals(active)) throw new LoaderProblem("Release checksum changed", "同版文件摘要变化");
                    if (previous!=null) return new Selection(previous,new Loader.Result(Loader.Status.CURRENT));
                }
                if (previous!=null && offered.equals(pointer("pending")))
                    throw new LoaderProblem("Last update did not start; keeping previous version",
                            "上次更新未成功启动，暂时保留旧版");
            }
            events.offered(offered.version());
            Build next = acquire(offered);
            write("pending", offered);
            if (previous!=null) events.backedUp();
            return new Selection(next, new Loader.Result(previous==null ? Loader.Status.INSTALLED : Loader.Status.UPDATED));
        } catch (IOException | RuntimeException failure) {
            if (previous == null) throw failure;
            return new Selection(previous,new Loader.Result(Loader.Status.FALLBACK,failure));
        }
    }

    void confirm(Build running) throws IOException {
        if (!running.release().equals(pointer("pending"))) return;
        verify(jar(running.release()),running.release());
        Release previous = pointer("active");
        if (previous!=null && !previous.equals(running.release())) write("previous",previous);
        write("active",running.release());
        Files.deleteIfExists(directory.resolve("pending.properties"));
    }
}
