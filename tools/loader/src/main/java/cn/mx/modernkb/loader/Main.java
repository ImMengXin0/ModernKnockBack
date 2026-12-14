package cn.mx.modernkb.loader;

import java.nio.file.Path;
import java.util.*;

public final class Main {
    private static boolean color;
    private static void print(int code, String line) {
        String text = line.replaceAll("\\p{Cntrl}", " ");
        System.out.println(color ? "\033[" + code + "m" + text + "\033[0m" : text);
    }

    public static void main(String[] args) {
        if (args.length==0 || Arrays.asList(args).contains("--help")) {
            System.out.println("java -jar ModernKnockBack-Loader.jar --server <dir> [--cache <dir>] [--hook <rule.properties>] [--check] [--color]");
            if (args.length==0) System.exit(2);
            return;
        }
        long start=System.nanoTime();
        try {
            Path root=null, cache=null, rule=null;
            boolean check=false;
            for (int i=0;i<args.length;i++) {
                switch (args[i]) {
                    case "--server" -> root=Path.of(args[++i]);
                    case "--cache" -> cache=Path.of(args[++i]);
                    case "--hook" -> rule=Path.of(args[++i]);
                    case "--check" -> check=true;
                    case "--color" -> color=System.getenv("NO_COLOR")==null;
                    default -> throw new IllegalArgumentException("未知参数，请查看 --help");
                }
            }
            if (root==null) throw new IllegalArgumentException("需要 --server <服务端目录>");
            if (cache==null) cache=root.resolve(".modernkb-loader/cache");
            print(96,"  ✦ ModernKnockBack Loader  1.0.0");
            var channel=LocalChannel.choose(root,rule);
            print(37,"  │ " + channel.label() + (check ? " · 只检查" : ""));
            var result=Loader.run(root,cache,channel,check);
            print(result.fallback()?93:92,(result.fallback()?"  ! ":"  ✓ ") + result.message());
            print(90,"  └ " + (System.nanoTime()-start)/1_000_000 + " ms");
        } catch (Exception error) {
            print(91,"  ✗ " + Objects.toString(error.getMessage(), "无法安全更新，请检查参数和插件目录"));
            System.exit(2);
        }
    }
}
