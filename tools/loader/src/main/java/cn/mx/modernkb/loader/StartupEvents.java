package cn.mx.modernkb.loader;

interface StartupEvents {
    StartupEvents QUIET = new StartupEvents() {};

    default void installed(String version) {}
    default void offered(String version) {}
    default void reading(boolean fromCache) {}
    default void transferred(int bytes, long total, boolean finished) {}
    default void verified() {}
    default void backedUp() {}
}
