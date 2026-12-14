package cn.mx.modernkb.loader;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.server.ServerLoadEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginLoadOrder;
import org.bukkit.plugin.java.JavaPlugin;

import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.Locale;

/** Registers a conventional POSTWORLD Bukkit plugin during the STARTUP phase. */
public final class AutoLoaderPlugin extends JavaPlugin implements Listener {
    private ManagedCore store;
    private ManagedCore.Build selected;
    private Plugin core;
    private boolean zh;

    @Override public void onEnable() {
        zh = Main.defaultChinese() || "zh".equals(Locale.getDefault().getLanguage());
        var colors = LegacyComponentSerializer.legacySection();
        var view = new StartupConsole(line -> getComponentLogger().info(colors.deserialize(line)),
                zh,System.getenv("NO_COLOR")==null,System.nanoTime());
        view.header();
        var server = getServer();
        var manager = server.getPluginManager();
        try {
            if (!server.getWorlds().isEmpty())
                throw new LoaderProblem("Full startup required; no hot loading", "请完整重启，不能热加载本体");
            Path plugins=server.getPluginsFolder().toPath().toRealPath();
            if (manager.getPlugin("ModernKnockBack")!=null || manager.getPlugin("ModernKnockBack-SHAPSHOT")!=null
                    || !PluginJar.find(plugins).isEmpty() || !PluginJar.find(server.getUpdateFolderFile().toPath()).isEmpty())
                throw new LoaderProblem("Standalone or pending ModernKnockBack detected. Keep only the Loader JAR.",
                        "已有独立或待更新的 ModernKnockBack，本次不接管。使用自动加载时请只保留 Loader JAR。");
            Path data = getDataPath();
            Files.createDirectories(data);
            var hook=data.resolve("hook.properties");
            Channel channel = new GitHubReleases();
            if (Files.exists(hook,LinkOption.NOFOLLOW_LINKS)) {
                channel = LocalChannel.forPlugins(plugins, hook);
                if (!(channel instanceof LocalChannel))
                    throw new LoaderProblem("Local hook dependency missing", "本地规则所需依赖未安装");
            }
            view.context(channel,server.getName()+" "+server.getMinecraftVersion()+" · Java "+Runtime.version().feature());
            try (var file = FileChannel.open(data.resolve("boot.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);
                 var lock=file.tryLock()) {
                if (lock==null) throw new LoaderProblem("Another loader is active","另一个更新器正在运行");
                store = new ManagedCore(data.resolve("runtime"),channel,view);
                var choice = store.select();
                selected=choice.build();
                core = manager.loadPlugin(selected.file().toFile());
                if (core==null || !selected.name().equals(core.getName())
                        || !selected.release().version().equals(core.getPluginMeta().getVersion())
                        || !PluginJar.MAIN.equals(core.getClass().getName())
                        || core.getPluginMeta().getLoadOrder()!=PluginLoadOrder.POSTWORLD)
                    throw new LoaderProblem("Unexpected plugin registration","本体注册失败或加载阶段不匹配");
                manager.registerEvents(this,this);
                view.finish(choice.result());
            }
        } catch (Exception | LinkageError ex) {
            view.failed(ex instanceof Exception e ? e : new IOException("Unsupported plugin linkage"));
            manager.disablePlugin(this);
        }
    }

    @EventHandler(priority=EventPriority.MONITOR)
    public void started(ServerLoadEvent event) {
        if (event.getType()!=ServerLoadEvent.LoadType.STARTUP) return;
        if (core==null || !core.isEnabled()) {
            getLogger().severe(zh ? "本体未能启用，未确认本次更新。" : "Core did not enable. This update is not confirmed.");
            return;
        }
        try {
            store.confirm(selected);
            getLogger().info("ModernKnockBack "+selected.release().version()+(zh ? " 已启用" : " enabled"));
        } catch (IOException | RuntimeException failure) {
            getLogger().severe(zh ? "本体已启动，但未能保存本次启动结果。" : "Core started but could not be marked as working.");
        }
    }
}
