package cn.mx.modernkb.loader;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.zip.*;
import static org.junit.jupiter.api.Assertions.*;

class StartupConsoleTest {
    @TempDir Path root;
    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    private final PrintStream out = new PrintStream(bytes, true, StandardCharsets.UTF_8);
    private String text() { return bytes.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"); }

    private StartupConsole start(boolean interactive) {
        var ui = new StartupConsole(out, true, false, interactive, false, System.nanoTime());
        ui.header();
        ui.context(new GitHubReleases(), "Paper 1.21.11 · Java 25");
        ui.installed("3.7.0");
        return ui;
    }

    @Test void redirectedProgressPrintsOnlyOnceAndUsesReceivedSize() {
        var ui = start(false);
        ui.offered("3.8.0"); ui.reading(false);
        for (int i=0;i<100;i++) ui.transferred(i*1000,330845,false);
        assertFalse(text().contains("█"));
        ui.transferred(330845,330845,true);
        ui.verified(); ui.backedUp(); ui.finish(new Loader.Result(Loader.Status.UPDATED));
        assertTrue(text().contains("3.7.0 → 3.8.0"));
        assertTrue(text().contains("████████████████████  100%  323 KiB"));
        assertEquals(1, text().lines().filter(s->s.contains("%")).count());
        assertFalse(text().contains("\r"));
        assertFalse(text().contains("SHA-256"));
        assertTrue(text().contains("旧版本已备份"));
        assertTrue(text().contains("更新成功"));
    }

    @Test void silentVerificationDoesNotHideFailuresInEitherLanguage() {
        for (boolean zh : new boolean[]{false, true}) {
            bytes.reset();
            var ui = new StartupConsole(out, zh, false, false, false, System.nanoTime());
            ui.header();
            ui.context(new GitHubReleases(), "Java 21");
            ui.installed("3.7.0");
            ui.offered("3.8.0");
            ui.verified();
            assertFalse(text().contains("SHA-256"));
            ui.failed(new LoaderProblem("SHA-256 mismatch","下载包 SHA-256 不匹配"));
            assertTrue(text().contains(zh ? "下载包 SHA-256 不匹配" : "SHA-256 mismatch"));
        }
    }

    @Test void serverLoggerUsesChatColorsAndOnlyCompleteLines() {
        var lines=new java.util.ArrayList<String>();
        var ui=new StartupConsole(lines::add,true,true,System.nanoTime());
        ui.header();
        ui.context(new GitHubReleases(),"Paper 1.21.11");
        ui.installed(null);
        ui.offered("3.8.0");
        ui.reading(false);
        ui.transferred(30,100,false);
        ui.transferred(100,100,true);
        ui.verified();
        ui.finish(new Loader.Result(Loader.Status.INSTALLED));
        assertTrue(lines.getFirst().contains("§bModernKnockBack"));
        assertEquals(1,lines.stream().filter(s->s.contains("%")).count());
        assertTrue(lines.stream().noneMatch(s->s.contains("SHA-256") || s.contains("\033") || s.contains("\r")));
    }

    @Test void terminalShowsRealProgressAndOnlyFinishesAfterEof() {
        var ui = start(true);
        ui.transferred(256,1024,false);
        assertTrue(text().contains("25%"));
        ui.transferred(1024,1024,false);
        assertFalse(text().contains("100%"));
        ui.transferred(1024,1024,true);
        assertTrue(text().contains("\r  │"));
        assertTrue(text().contains("100%  1 KiB"));
    }

    @Test void interruptedUnknownLengthHasNoFalseSuccess() {
        var ui = start(true);
        ui.transferred(51,-1,false);
        ui.finish(new Loader.Result(Loader.Status.FALLBACK,new java.net.SocketTimeoutException()));
        assertTrue(text().contains("51 B\n"));
        assertTrue(text().contains("超时"));
        assertTrue(text().contains("继续使用本地版本 3.7.0"));
        assertFalse(text().contains("%") || text().contains("更新成功"));
    }

    @Test void tlsAndMissingFilesAreConcise() {
        start(false).failed(new javax.net.ssl.SSLHandshakeException("not for console"));
        assertTrue(text().contains("安全连接失败"));
        assertFalse(text().contains("not for console"));
        start(false).failed(new NoSuchFileException("/private/dirs/approved.properties"));
        assertTrue(text().contains("缺少文件：approved.properties"));
        assertFalse(text().contains("private"));
    }

    @Test void languagesAndColorOverrides() {
        int status=Main.execute(new String[]{"--lang","en","--color","--server"},out,false,false);
        assertEquals(2,status);
        assertTrue(text().contains("\033[96mModernKnockBack\033[0m"));
        assertTrue(text().contains("Missing value for --server"));
        bytes.reset();
        Main.execute(new String[]{"--lang","zh-CN","--color","--server"},out,true,true);
        assertFalse(text().contains("\033"));
        assertTrue(text().contains("缺少参数值"));
        bytes.reset();
        Main.execute(new String[]{"--lang","en","--no-color","--server"},out,true,false);
        assertFalse(text().contains("\033"));
    }

    @Test void noSpuriousDetailsOnCurrentOrCachedInstall() {
        start(false).finish(new Loader.Result(Loader.Status.CURRENT));
        assertTrue(text().contains("已是最新版本"));
        assertFalse(text().contains("→") || text().contains("下载"));
        var ui=start(false);
        ui.offered("3.8.0"); ui.reading(true);
        assertTrue(text().contains("缓存"));
        assertFalse(text().contains("下载"));
    }

    private Path bundle(String filename, String brand, String version) throws IOException {
        Path jar=root.resolve(filename);
        try (var zip=new ZipOutputStream(Files.newOutputStream(jar))) {
            zip.putNextEntry(new ZipEntry("META-INF/versions.list"));
            String list="hash\t"+version+"\t"+version+"/"+brand+"-"+version+".jar\n";
            zip.write(list.getBytes(StandardCharsets.UTF_8));
        }
        return jar;
    }

    @Test void realMetadataWinsOverFilenameAndAmbiguityIsNotGuessed() throws IOException {
        String runtime="Java "+Runtime.version().feature();
        assertEquals(runtime,Platform.describe(root,null));
        Path first=bundle("not-a-version.jar","paper","1.21.11");
        assertEquals("Paper 1.21.11 · "+runtime,Platform.describe(root,null));
        bundle("second.jar","leaf","1.21.10");
        assertEquals(runtime,Platform.describe(root,null));
        assertEquals("Paper 1.21.11 · "+runtime,Platform.describe(root,first.getFileName()));
        assertEquals(runtime,Platform.describe(root,Path.of("missing.jar")));
    }
}
