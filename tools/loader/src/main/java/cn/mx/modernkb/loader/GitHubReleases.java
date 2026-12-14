package cn.mx.modernkb.loader;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.regex.Pattern;

final class GitHubReleases implements Channel {
    private static final String BASE = "https://github.com/ImMengXin0/ModernKnockBack/releases";
    private static final Pattern VERSION = Pattern.compile("(\\d{1,7})\\.(\\d{1,7})\\.(\\d{1,7})");
    private static final Set<String> HOSTS = Set.of("github.com",
            "objects.githubusercontent.com", "release-assets.githubusercontent.com");

    public String label() { return "ModernKnockBack · GitHub Releases"; }
    public Pattern versions() { return VERSION; }
    public boolean accepts(PluginJar jar) {
        return jar.name().equals("ModernKnockBack-SHAPSHOT") && VERSION.matcher(jar.version()).matches();
    }
    public Release latest() throws IOException {
        // The ordinary releases/latest link works without an API token or a REST quota per server.
        var c = (HttpURLConnection) URI.create(BASE+"/latest").toURL().openConnection();
        c.setRequestMethod("HEAD");
        c.setConnectTimeout(3500);
        c.setReadTimeout(4500);
        c.setInstanceFollowRedirects(false);
        c.setRequestProperty("User-Agent", "ModernKnockBack-Loader/1.0");
        String version;
        try {
            int code=c.getResponseCode();
            if (code < 300 || code >= 400) throw new IOException("无法确认最新正式版，GitHub HTTP " + code);
            version = tag(c.getHeaderField("Location"));
        } finally { c.disconnect(); }
        var sums = get(URI.create(BASE+"/download/v"+version+"/SHA256SUMS-"+version+".txt"), 65536);
        return parse(version,new String(sums,StandardCharsets.UTF_8));
    }

    static String tag(String location) throws IOException {
        if (location == null) throw new IOException("正式版链接为空");
        String url=URI.create(BASE+"/latest").resolve(location).toString();
        String prefix=BASE+"/tag/v";
        if (!url.startsWith(prefix) || !VERSION.matcher(url.substring(prefix.length())).matches())
            throw new IOException("仅接受当前项目的正式版本号");
        return url.substring(prefix.length());
    }
    static String filename(String version) { return "ModernKnockBack-" + version + "-SHAPSHOT.jar"; }

    static Release parse(String version, String text) throws IOException {
        Release found = null;
        for (String line : text.lines().toList()) {
            String[] fields=line.strip().split("\\s+",2);
            if (fields.length!=2 || !fields[1].equals(filename(version))) continue;
            if (found!=null || !fields[0].matches("[0-9a-f]{64}")) throw new IOException("发布包摘要重复或无效");
            found=new Release(version,fields[0]);
        }
        if (found==null) throw new IOException("缺少该版本的 JAR 校验值");
        return found;
    }
    public byte[] download(Release r) throws IOException {
        return get(URI.create(BASE + "/download/v" + r.version() + "/" + filename(r.version())), PluginJar.LIMIT);
    }

    private static byte[] get(URI uri, int limit) throws IOException {
        long end = System.nanoTime() + 12_000_000_000L;
        for (int hop = 0; hop < 4; hop++) {
            if (!"https".equals(uri.getScheme()) || uri.getHost() == null || !HOSTS.contains(uri.getHost())
                    || uri.getUserInfo() != null || (uri.getPort() != -1 && uri.getPort() != 443))
                throw new IOException("拒绝非 GitHub 下载地址");
            var c = (HttpURLConnection) uri.toURL().openConnection();
            c.setConnectTimeout(3500);
            c.setReadTimeout(4500);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", "ModernKnockBack-Loader/1.0");
            try {
                int status = c.getResponseCode();
                if (status >= 300 && status < 400 && c.getHeaderField("Location") != null) {
                    uri = uri.resolve(c.getHeaderField("Location"));
                    continue;
                }
                if (status != 200) throw new IOException("GitHub HTTP " + status);
                if (c.getContentLengthLong() > limit) throw new IOException("下载超出大小上限");
                try (var in = c.getInputStream(); var out = new ByteArrayOutputStream()) {
                    var buf = new byte[16384];
                    for (int n; (n = in.read(buf)) != -1;) {
                        if (System.nanoTime() > end) throw new IOException("下载超时");
                        if (out.size() + n > limit) throw new IOException("下载超出大小上限");
                        out.write(buf, 0, n);
                    }
                    return out.toByteArray();
                }
            } finally { c.disconnect(); }
        }
        throw new IOException("下载重定向过多");
    }
}
