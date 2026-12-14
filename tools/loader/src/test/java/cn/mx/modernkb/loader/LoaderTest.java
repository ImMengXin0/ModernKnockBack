package cn.mx.modernkb.loader;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import static org.junit.jupiter.api.Assertions.*;

class LoaderTest {
    @TempDir Path root;
    Path plugins, feed, cache, rule, target;
    Channel local;

    @BeforeEach void setup() throws Exception {
        plugins=Files.createDirectory(root.resolve("plugins"));
        feed=Files.createDirectory(root.resolve("feed"));
        target=plugins.resolve("KB-renamed.jar");
        cache=root.resolve("cache");
        rule=Files.writeString(root.resolve("hook.properties"), """
                watch.name=TestVote
                watch.main=test.Vote
                watch.version=1
                plugin.name=ModernKnockBack
                flavor=test
                requires=test.Api
                feed=feed
                """);
        Files.write(plugins.resolve("renamed.jar"),jar("TestVote","test.Vote","1",false));
        local=LocalChannel.choose(root,rule);
    }
    byte[] jar(String name, String main, String version, boolean api) throws IOException {
        var bytes=new ByteArrayOutputStream();
        try (var out=new ZipOutputStream(bytes)) {
            out.putNextEntry(new ZipEntry("plugin.yml"));
            out.write(("name: "+name+"\nmain: "+main+"\nversion: '"+version+"'\n").getBytes());
            out.putNextEntry(new ZipEntry(main.replace('.','/')+".class")); out.write(1);
            if (api) { out.putNextEntry(new ZipEntry("test/Api.class")); out.write(1); }
        }
        return bytes.toByteArray();
    }
    byte[] kb(String version) throws IOException { return jar("ModernKnockBack",PluginJar.MAIN,version,true); }
    void publish(String version,byte[] bytes) throws IOException {
        Files.write(feed.resolve("ModernKnockBack-"+version+".jar"),bytes);
        Files.writeString(feed.resolve("approved.properties"),"version="+version+"\nsha256="+PluginJar.hash(bytes));
    }
    Loader.Result run() throws IOException { return Loader.run(root,cache,local,false); }

    @Test void readsOnlyRealReleaseTagAndExactChecksum() throws Exception {
        assertEquals("3.8.0",GitHubReleases.tag("/ImMengXin0/ModernKnockBack/releases/tag/v3.8.0"));
        assertThrows(IOException.class,()->GitHubReleases.tag("https://example.org/v3.8.0"));
        assertThrows(IOException.class,()->GitHubReleases.tag("/ImMengXin0/ModernKnockBack/releases/tag/v3.8.0-rc1"));
        String s="a".repeat(64)+"  ModernKnockBack-3.8.0-SHAPSHOT.jar\n";
        assertEquals("a".repeat(64),GitHubReleases.parse("3.8.0",s).sha256());
        assertThrows(IOException.class,()->GitHubReleases.parse("3.8.1",s));
        assertThrows(IOException.class,()->GitHubReleases.parse("3.8.0",s+s));
    }
    @Test void automaticSelectionWithRenamedExtension() throws Exception {
        assertInstanceOf(LocalChannel.class,local);
        assertInstanceOf(GitHubReleases.class, LocalChannel.choose(root,null));
        Files.move(plugins.resolve("renamed.jar"),root.resolve("disabled"));
        assertInstanceOf(GitHubReleases.class, LocalChannel.choose(root,rule));
    }
    @Test void unexpectedHookCannotSilentlySelectUpstream() throws Exception {
        Files.write(plugins.resolve("renamed.jar"),jar("TestVote","test.Vote","2",false));
        assertThrows(IOException.class,()->LocalChannel.choose(root,rule));
    }
    @Test void upstreamCannotReplaceCustomizedJar() throws Exception {
        var old=kb("3.8.0-test.1"); Files.write(target,old);
        assertThrows(IOException.class,()->Loader.run(root,cache,new GitHubReleases(),false));
        assertArrayEquals(old,Files.readAllBytes(target));
    }
    @Test void localCannotReplaceUpstreamJar() throws Exception {
        Files.write(target,jar("ModernKnockBack-SHAPSHOT",PluginJar.MAIN,"3.8.0",false));
        assertThrows(IOException.class,this::run);
    }
    @Test void newerVersionBackedUpThenReplaced() throws Exception {
        var old=kb("3.9.0-test.2"); var next=kb("3.10.0-test.1");
        Files.write(target,old);publish("3.10.0-test.1",next);
        assertFalse(run().fallback()); assertArrayEquals(next,Files.readAllBytes(target));
        assertArrayEquals(old,Files.readAllBytes(root.resolve(".modernkb-loader/backup-"+PluginJar.hash(old)+".jar")));
        assertFalse(run().fallback());
    }
    @Test void neverDowngrades() throws Exception {
        var old=kb("3.9.0-test.10"); Files.write(target,old);publish("3.9.0-test.9",kb("3.9.0-test.9"));
        assertFalse(run().fallback());assertArrayEquals(old,Files.readAllBytes(target));
    }
    @Test void offlineRequiresGoodExistingPlugin() throws Exception {
        assertThrows(IOException.class,this::run);
        Files.write(target,kb("3.7.0-test.1"));assertTrue(run().fallback());
    }
    @Test void refusesMissingApiEvenWithCorrectDigest() throws Exception {
        var old=kb("3.7.0-test.1");Files.write(target,old);
        publish("3.8.0-test.1",jar("ModernKnockBack",PluginJar.MAIN,"3.8.0-test.1",false));
        assertTrue(run().fallback());assertArrayEquals(old,Files.readAllBytes(target));
    }
    @Test void wrongHashNeverPublished() throws Exception {
        publish("3.8.0-test.1",kb("3.8.0-test.1"));
        Files.writeString(feed.resolve("ModernKnockBack-3.8.0-test.1.jar"),"broken");
        assertThrows(IOException.class,this::run);assertTrue(PluginJar.find(plugins).isEmpty());
    }
    @Test void duplicateOrPendingJarStopsBeforeDownload() throws Exception {
        Files.write(target,kb("3.7.0-test.1"));
        Files.write(plugins.resolve("another.jar"),kb("3.7.0-test.2"));
        assertThrows(IOException.class,this::run);
        Files.move(plugins.resolve("another.jar"),Files.createDirectory(plugins.resolve("update")).resolve("new.jar"));
        assertThrows(IOException.class,this::run);
    }
    @Test void checkOnlyDoesNotInstall() throws Exception {
        publish("3.8.0-test.1",kb("3.8.0-test.1"));
        Loader.run(root,cache,local,true);assertTrue(PluginJar.find(plugins).isEmpty());
    }
    ManagedCore managed() throws IOException {
        return new ManagedCore(root.resolve("runtime"),local,StartupEvents.QUIET);
    }
    @Test void firstBootOnlyBecomesOfflineCapableAfterConfirmation() throws Exception {
        ManagedCore store=managed();
        assertThrows(IOException.class,store::select);
        publish("3.8.0-test.1",kb("3.8.0-test.1"));
        var first=store.select();
        assertEquals(Loader.Status.INSTALLED,first.result().status());
        assertFalse(Files.exists(root.resolve("runtime/active.properties")));
        Files.move(feed.resolve("approved.properties"),root.resolve("paused"));
        assertThrows(IOException.class,store::select);
        store.confirm(first.build());
        var offline=store.select();
        assertTrue(offline.result().fallback());
        assertEquals(first.build(),offline.build());
    }
    @Test void unconfirmedUpdateIsNotRetriedOverTheLastWorkingBuild() throws Exception {
        var store=managed();
        publish("3.7.0-test.1",kb("3.7.0-test.1"));
        var old=store.select().build();
        store.confirm(old);
        publish("3.8.0-test.1",kb("3.8.0-test.1"));
        var attempt=store.select();
        assertEquals(Loader.Status.UPDATED,attempt.result().status());
        assertNotEquals(old.file(),attempt.build().file());
        // Simulate a failed enable: no ServerLoadEvent confirmation.
        var fallback=managed().select();
        assertTrue(fallback.result().fallback());
        assertEquals(old,fallback.build());
        store.confirm(old);
        assertEquals(old,managed().select().build());
        publish("3.8.1-test.1",kb("3.8.1-test.1"));
        var working=store.select().build();
        store.confirm(working);
        assertEquals(Loader.Status.CURRENT,managed().select().result().status());
        assertTrue(Files.isRegularFile(old.file()));
        assertTrue(Files.readString(root.resolve("runtime/previous.properties")).contains("3.7.0-test.1"));
        publish("3.7.0-test.1",kb("3.7.0-test.1"));
        var newer=managed().select();
        assertEquals(Loader.Status.LOCAL_NEWER,newer.result().status());
        assertEquals(working,newer.build());
    }
    @Test void corruptCacheNeverRunsOfflineAndCanBeRepaired() throws Exception {
        var store=managed();
        byte[] bytes=kb("3.8.0-test.1");
        publish("3.8.0-test.1",bytes);
        var first=store.select().build();
        store.confirm(first);
        Files.writeString(first.file(),"broken");
        Files.move(feed.resolve("approved.properties"),root.resolve("paused"));
        assertThrows(IOException.class,store::select);
        Files.move(root.resolve("paused"),feed.resolve("approved.properties"));
        assertArrayEquals(bytes,Files.readAllBytes(store.select().build().file()));
    }
    @Test void wrongReleaseCannotDisplaceKnownGoodCore() throws Exception {
        var store=managed();
        publish("3.7.0-test.1",kb("3.7.0-test.1"));
        var original=store.select().build();
        store.confirm(original);
        publish("3.8.0-test.1",kb("3.8.0-test.1"));
        Files.writeString(feed.resolve("ModernKnockBack-3.8.0-test.1.jar"),"broken");
        var selection=store.select();
        assertTrue(selection.result().fallback());
        assertEquals(original,selection.build());
        publish("3.8.0-test.1",jar("Other",PluginJar.MAIN,"3.8.0-test.1",true));
        assertTrue(store.select().result().fallback());
    }
    @Test void pluginScannerDoesNotTreatAutoLoaderAsTheCore() throws Exception {
        Files.write(plugins.resolve("ModernKnockBack-Loader.jar"),jar("ModernKnockBackLoader",
                "cn.mx.modernkb.loader.AutoLoaderPlugin","1.1.0",false));
        assertTrue(PluginJar.find(plugins).isEmpty());
        Files.write(plugins.resolve("anything.jar"),kb("3.8.0-test.1"));
        assertEquals(1,PluginJar.find(plugins).size());
    }
    @Test void sharedCacheCanServeSecondInstallation() throws Exception {
        publish("3.8.0-test.1",kb("3.8.0-test.1")); run();
        Path second=Files.createDirectory(root.resolve("second"));
        Files.createDirectory(second.resolve("plugins"));
        Files.move(feed.resolve("ModernKnockBack-3.8.0-test.1.jar"),root.resolve("moved"));
        assertFalse(Loader.run(second,cache,local,false).fallback());
        assertEquals(1,PluginJar.find(second.resolve("plugins")).size());
    }
}
