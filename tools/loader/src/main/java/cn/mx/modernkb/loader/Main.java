package cn.mx.modernkb.loader;

import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class Main {
    static boolean defaultChinese() {
        var defaults = new Properties();
        try (var in = Main.class.getResourceAsStream("/loader.properties")) {
            if (in != null) defaults.load(in);
        } catch (IOException ignored) { return false; }
        return "zh".equals(defaults.getProperty("language"));
    }

    private static String value(String[] args, int i) throws LoaderProblem {
        if (i>=args.length || args[i].isBlank() || args[i].startsWith("--"))
            throw new LoaderProblem("Missing value for " + args[i-1], "缺少参数值：" + args[i-1]);
        return args[i];
    }

    public static void main(String[] args) {
        int status = execute(args, System.out, System.console()!=null, System.getenv("NO_COLOR")!=null);
        if (status != 0) System.exit(status);
    }

    static int execute(String[] args, PrintStream out, boolean terminal, boolean noColor) {
        long start = System.nanoTime();
        boolean zh=defaultChinese(), check=false, color=terminal && !"dumb".equals(System.getenv("TERM"));
        Path root=null, cache=null, rule=null, serverJar=null;
        StartupConsole view=null;
        try {
            boolean help=false;
            for (int i=0;i<args.length;i++) {
                switch (args[i]) {
                    case "--server" -> root=Path.of(value(args,++i));
                    case "--server-jar" -> serverJar=Path.of(value(args,++i));
                    case "--cache" -> cache=Path.of(value(args,++i));
                    case "--hook" -> rule=Path.of(value(args,++i));
                    case "--lang" -> zh=switch(value(args,++i).toLowerCase(Locale.ROOT)) {
                        case "zh", "zh-cn", "zh_cn" -> true;
                        case "en", "en-us", "en_us" -> false;
                        default -> throw new LoaderProblem("Use --lang en or zh", "语言请选择 --lang en 或 zh");
                    };
                    case "--check" -> check=true;
                    case "--color" -> color=true;
                    case "--no-color" -> color=false;
                    case "--help" -> help=true;
                    default -> throw new LoaderProblem("Unknown argument; see --help", "未知参数，请查看 --help");
                }
            }
            if (help || args.length==0) {
                out.println((zh ? "用法：" : "Usage: ") + "java -jar ModernKnockBack-Loader.jar --server <dir> "
                        + "[--server-jar <jar>] [--cache <dir>] [--hook <rule.properties>] "
                        + "[--check] [--lang en|zh] [--color|--no-color]");
                return help ? 0 : 2;
            }
            if (root==null) throw new LoaderProblem("Missing --server <dir>", "需要 --server <服务端目录>");
            if (cache==null) cache=root.resolve(".modernkb-loader/cache");
            view=new StartupConsole(out,zh,color && !noColor,terminal,check,start);
            view.header();
            var channel=LocalChannel.choose(root,rule);
            view.context(channel,Platform.describe(root,serverJar));
            view.finish(Loader.run(root,cache,channel,check,view));
            return 0;
        } catch (Exception failure) {
            if (view==null) {
                view=new StartupConsole(out,zh,color && !noColor,terminal,check,start);
                view.header();
            }
            view.failed(failure);
            return 2;
        }
    }
}
