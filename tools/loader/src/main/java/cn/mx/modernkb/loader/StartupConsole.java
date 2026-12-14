package cn.mx.modernkb.loader;

import java.io.PrintStream;
import java.net.*;
import java.nio.file.*;
import java.util.Locale;
import java.util.function.Consumer;

final class StartupConsole implements StartupEvents {
    private final PrintStream out;
    private final Consumer<String> sink;
    private final boolean zh, color, interactive, check;
    private final long start;
    private String platform, before, after;
    private Channel channel;
    private boolean details, partial;
    private long lastDraw;

    StartupConsole(PrintStream out, boolean zh, boolean color, boolean interactive, boolean check, long start) {
        this.out = out;
        this.sink = out::println;
        this.zh = zh;
        this.color = color;
        this.interactive = interactive;
        this.check = check;
        this.start = start;
    }

    StartupConsole(Consumer<String> sink, boolean zh, boolean color, long start) {
        this.sink = sink;
        this.out = null; // The server logger only receives complete lines.
        this.zh = zh;
        this.color = color;
        this.interactive = this.check = false;
        this.start = start;
    }

    private String tr(String en, String cn) { return zh ? cn : en; }

    private String ink(int code, String text) {
        String safe = text.replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]", " ");
        if (color && out==null) {
            char chat = switch (code) {
                case 34 -> '9'; case 90 -> '8'; case 91 -> 'c'; case 92 -> 'a';
                case 93 -> 'e'; case 95 -> 'd'; case 96 -> 'b'; case 97 -> 'f';
                default -> '7';
            };
            return "§"+chat+safe.replace('§',' ')+"§r";
        }
        return color ? "\033[" + code + "m" + safe + "\033[0m" : safe;
    }

    private String rail() { return ink(34, "  │"); }
    private void line(int code, String text) {
        endProgress();
        sink.accept(rail() + "  " + ink(code, text));
    }
    private void field(String key, String value) {
        sink.accept(rail() + "  " + ink(37, String.format(Locale.ROOT,"%-10s",key)) + ink(97, value));
    }

    void header() {
        sink.accept(ink(34,"  ┌─ ") + ink(96,"ModernKnockBack") + ink(97," Loader  ") + ink(90,"v1.1.0"));
        line(90,"Created by ImMengXin");
    }

    void context(Channel channel, String platform) {
        this.channel = channel;
        this.platform = platform;
        sink.accept(rail());
        field("Channel",channel.label());
    }

    @Override public void installed(String version) { before = version; }

    private void details() {
        endProgress();
        if (details || channel == null) return;
        details = true;
        if (before != null || after != null) {
            String versions = before == null ? after : after == null ? before : before + " → " + after;
            field("Version", versions);
        }
        field("Platform", platform);
        if (check || after != null || channel instanceof LocalChannel) sink.accept(rail());
        if (check) line(96, tr("Check only · no installation", "只检查版本，不安装"));
        if (channel instanceof LocalChannel local) {
            line(95, "◆ " + tr("Detected ", "已识别 ") + local.dependency());
            line(92, tr("✔ Selected local release channel", "✔ 已选择定制更新通道"));
            if (before != null && after == null)
                line(92,tr("✔ Required classes found", "✔ 已确认定制接口类存在"));
        }
    }

    @Override public void offered(String version) {
        after = version;
        details();
        if (!check && before != null) line(93,tr("↑ New version available", "↑ 发现新版本"));
    }

    @Override public void reading(boolean cached) {
        if (cached) line(96,tr("◆ Using verified cache", "◆ 使用已校验的缓存"));
        else if (channel instanceof LocalChannel)
            line(96,tr("◆ Reading approved local JAR", "◆ 正在读取已批准的本地安装包"));
        else line(96,tr("↓ Downloading ModernKnockBack ", "↓ 正在下载 ModernKnockBack ") + after);
    }

    @Override public void transferred(int bytes, long total, boolean finished) {
        long now = System.nanoTime();
        if (!finished && (!interactive || (partial && now-lastDraw < 80_000_000L))) return;
        lastDraw = now;
        String size = bytes < 1024 ? bytes + " B" : Math.round(bytes / 1024.0) + " KiB";
        String bar = "";
        if (total > 0 || finished) {
            int percent = finished ? 100 : (int)Math.min(99, (100L * bytes) / total);
            int filled = percent / 5;
            bar = ink(96, "█".repeat(filled)) + ink(90, "░".repeat(20-filled))
                    + ink(97, String.format(Locale.ROOT,"  %3d%%  ",percent));
        }
        if (out==null) {
            sink.accept(rail() + "    " + bar + ink(37,size));
            return;
        }
        if (partial) out.print('\r');
        out.print(rail() + "    " + bar + ink(37,size));
        partial = !finished;
        if (finished) out.println();
        out.flush();
    }

    private void endProgress() {
        if (partial) { out.println(); partial = false; }
    }

    @Override public void verified() {
        if (channel instanceof LocalChannel) line(92,tr("✔ Required classes found", "✔ 已确认定制接口类存在"));
    }

    @Override public void backedUp() {
        line(92,tr("✔ Previous version backed up", "✔ 旧版本已备份"));
    }

    private String reason(Exception error) {
        if (error instanceof LoaderProblem p) return p.message(zh);
        if (error instanceof javax.net.ssl.SSLException)
            return tr("Secure connection failed; check network and certificates", "安全连接失败，请检查网络和证书");
        if (error instanceof SocketTimeoutException) return tr("Connection timed out", "连接更新服务器超时");
        if (error instanceof UnknownHostException || error instanceof ConnectException)
            return tr("Cannot reach the update server", "无法连接至更新服务器");
        if (error instanceof NoSuchFileException e) {
            String file = e.getFile() == null ? "?" : e.getFile().replace('\\', '/');
            return tr("Missing file: ", "缺少文件：") + file.substring(file.lastIndexOf('/')+1);
        }
        if (error instanceof AccessDeniedException) return tr("Access denied; check file permissions", "访问被拒绝，请检查文件权限");
        if (error instanceof java.util.zip.ZipException) return tr("Invalid JAR archive", "JAR 文件损坏");
        if (error instanceof IllegalArgumentException && "Invalid SHA-256".equals(error.getMessage()))
            return tr("Invalid release SHA-256", "发布清单中的 SHA-256 无效");
        if (error instanceof IllegalArgumentException) return tr("Invalid release metadata or arguments", "发布信息或参数无效");
        if (error.getMessage()!=null && error.getMessage().matches("GitHub HTTP [0-9]{3}")) return error.getMessage();
        return tr("Check local files and the release source", "请检查本地文件和发布源")
                + " (" + error.getClass().getSimpleName() + ")";
    }

    private void footer(int code, String text) {
        endProgress();
        long ms = (System.nanoTime()-start)/1_000_000;
        String duration = ms<1000 ? ms+"ms" : String.format(Locale.ROOT,"%.2fs",ms/1000.0);
        sink.accept(rail());
        sink.accept(ink(34,"  └─ ") + ink(code,text) + ink(90," (" + duration + ")"));
    }

    void finish(Loader.Result result) {
        details();
        switch (result.status()) {
            case CURRENT -> footer(92,channel instanceof LocalChannel
                    ? tr("✔ Approved version is current", "✔ 已是批准的最新版本")
                    : tr("✔ Already up to date", "✔ 已是最新版本！"));
            case LOCAL_NEWER -> footer(92,tr("✔ Local version is newer; kept", "✔ 本地版本较新，保持不变"));
            case AVAILABLE -> footer(96,before==null ? tr("↓ Available to install", "↓ 可安装此版本")
                    : tr("↑ Update available", "↑ 有新版本可用"));
            case INSTALLED -> footer(92,tr("✔ Installed and ready", "✔ 安装完成，准备启动！"));
            case UPDATED -> footer(92,tr("✔ Updated and ready", "✔ 更新成功，准备启动！"));
            case FALLBACK -> {
                line(93, "⚠ " + reason(result.cause()));
                line(93, tr("⚠ Skipping this update", "⚠ 本次启动将跳过更新"));
                footer(92,tr("✔ Continuing with ", "✔ 继续使用本地版本 ") + before);
            }
        }
    }

    void failed(Exception failure) {
        details();
        line(91,"✘ " + reason(failure));
        footer(91,check ? tr("✘ Check failed", "✘ 检查失败") : tr("✘ Loader stopped", "✘ 更新器已停止"));
    }
}
