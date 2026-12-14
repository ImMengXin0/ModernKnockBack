package cn.mx.modernkb.loader;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import static java.nio.file.StandardCopyOption.*;
import static java.nio.file.StandardOpenOption.*;

final class Loader {
    record Result(String message, boolean fallback) {}

    static Result run(Path root, Path cache, Channel channel, boolean check) throws IOException {
        Path plugins = root.toRealPath().resolve("plugins");
        if (!Files.isDirectory(plugins, LinkOption.NOFOLLOW_LINKS)) throw new IOException("请指定已有 plugins 目录的服务端根目录");
        Path state = plugins.getParent().resolve(".modernkb-loader");
        Files.createDirectories(state);
        try (var lockFile = FileChannel.open(state.resolve("boot.lock"), CREATE, WRITE);
             var lock = lockFile.tryLock()) {
            if (lock == null) throw new IOException("另一个进程正在更新这个服");
            var jars = PluginJar.find(plugins);
            if (jars.size()>1 || !PluginJar.find(plugins.resolve("update")).isEmpty())
                throw new IOException("有重复或待安装的 ModernKnockBack，请先处理");
            Path target = jars.isEmpty() ? plugins.resolve("ModernKnockBack.jar") : jars.getFirst();
            byte[] old = jars.isEmpty() ? null : PluginJar.read(target);
            var current = old == null ? null : PluginJar.inspect(target);
            if (current != null && !channel.accepts(current)) throw new IOException("已安装其他分支，拒绝覆盖");
            String before = current == null ? "未安装" : current.version();
            Channel.Release release;
            Path candidate = null;
            try {
                release = channel.latest();
                int delta = channel.compare(release.version(), current==null ? release.version() : before);
                if (current!=null && delta<0) return new Result("本地版本较新，保留 " + before, false);
                if (current!=null && delta==0) {
                    if (!release.sha256().equals(PluginJar.hash(old))) throw new IOException("同版文件摘要不同，请人工确认");
                    return new Result("已是最新版本 " + before, false);
                }
                if (check) return new Result("可更新 " + before + " → " + release.version(), false);
                byte[] bytes = fetch(cache,channel,release);
                candidate = Files.createTempFile(plugins, ".mkb-", ".tmp");
                Files.write(candidate,bytes);
                var jar = PluginJar.inspect(candidate);
                if (!jar.version().equals(release.version()) || !channel.accepts(jar)
                        || !release.sha256().equals(PluginJar.hash(PluginJar.read(candidate))))
                    throw new IOException("更新包通道、版本或内容不符");
                if (old != null) {
                    Path backup = state.resolve("backup-" + PluginJar.hash(old) + ".jar");
                    if (!Files.exists(backup)) Files.write(backup,old,CREATE_NEW);
                    if (Files.mismatch(target,backup)!=-1) throw new IOException("旧包备份校验失败");
                }
            } catch (IOException | RuntimeException failure) {
                if (candidate!=null) Files.deleteIfExists(candidate);
                if (old==null || check) throw failure;
                return new Result("未更新，保留 " + before + " · " + failure.getMessage(), true);
            }
            // Do not classify a failed final commit or changed installation as safe fallback.
            try {
                if (!PluginJar.find(plugins).equals(jars) || !PluginJar.find(plugins.resolve("update")).isEmpty()
                        || (old!=null && !java.util.Arrays.equals(old,PluginJar.read(target))))
                    throw new IOException("更新期间安装目录发生变化");
                Files.move(candidate,target,ATOMIC_MOVE,REPLACE_EXISTING);
                return new Result("已安装 " + before + " → " + release.version(),false);
            } finally { Files.deleteIfExists(candidate); }
        }
    }

    private static byte[] fetch(Path cache, Channel channel, Channel.Release release) throws IOException {
        Files.createDirectories(cache);
        Path file = cache.resolve(release.sha256()+".bin");
        try (var l = FileChannel.open(cache.resolve(release.sha256()+".lock"),CREATE,WRITE);
             var ignored = l.lock()) {
            if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && Files.size(file)<=PluginJar.LIMIT) {
                var bytes=PluginJar.read(file);
                if (PluginJar.hash(bytes).equals(release.sha256())) return bytes;
            }
            byte[] bytes=channel.download(release);
            if (bytes.length>PluginJar.LIMIT || !PluginJar.hash(bytes).equals(release.sha256()))
                throw new IOException("下载包 SHA-256 不匹配");
            var tmp=Files.createTempFile(cache,"asset-", ".tmp");
            try {
                Files.write(tmp,bytes);
                Files.move(tmp,file,ATOMIC_MOVE,REPLACE_EXISTING);
            } finally { Files.deleteIfExists(tmp); }
            return bytes;
        }
    }
}
