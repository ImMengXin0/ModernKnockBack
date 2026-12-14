package cn.mx.modernkb.loader;

import java.io.IOException;
import java.util.regex.Pattern;

interface Channel {
    String label();
    Pattern versions();
    boolean accepts(PluginJar jar);
    Release latest() throws IOException;
    byte[] download(Release release, StartupEvents events) throws IOException;

    // A channel owns its version grammar; never compare versions lexicographically.
    default int compare(String a, String b) throws IOException {
        var x = versions().matcher(a);
        var y = versions().matcher(b);
        if (!x.matches() || !y.matches()) throw new LoaderProblem("Version does not match this channel", "版本格式不属于当前通道");
        for (int i = 1; i <= x.groupCount(); i++) {
            int c = Integer.compare(Integer.parseInt(x.group(i)), Integer.parseInt(y.group(i)));
            if (c != 0) return c;
        }
        return 0;
    }

    record Release(String version, String sha256) {
        public Release {
            if (version == null || sha256 == null || !sha256.matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException("Invalid SHA-256");
        }
    }
}
