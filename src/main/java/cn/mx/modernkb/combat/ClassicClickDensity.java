package cn.mx.modernkb.combat;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Attack attempts measured on the clicker's entity clock. Each incoming hit reads one bounded reduction. */
final class ClassicClickDensity {
    static final double MAX_REDUCTION = 0.20;
    private static final int MAX_BURST_CLICKS = 5;
    private static final int WINDOW_TICKS = 10;
    private static final int WINDOW_MASK = (1 << WINDOW_TICKS) - 1;
    private static final int IDLE_RESET_TICKS = 4;
    // Bit 0 is the latest attack tick. Two ten-bit masks count at most two attempts per tick for sustained play.
    private record Sample(Object configuration, int tick, int current, int previous, int firstClicks, int secondClicks) {}
    private final Map<UUID, Sample> samples = new ConcurrentHashMap<>();

    void record(UUID player, int tick, Object configuration) {
        samples.compute(player, (id, old) -> {
            // Unsigned subtraction handles the entity tick counter wrapping around.
            long age = old == null ? IDLE_RESET_TICKS : Integer.toUnsignedLong(tick - old.tick);
            if (age >= IDLE_RESET_TICKS || old.configuration != configuration)
                return new Sample(configuration, tick, 1, 0, 1, 0);
            if (age == 0) {
                if (old.current == MAX_BURST_CLICKS) return old;
                return new Sample(configuration, tick, old.current + 1, old.previous, old.firstClicks, old.secondClicks | 1);
            }
            int first = ((old.firstClicks << (int) age) & WINDOW_MASK) | 1;
            int second = (old.secondClicks << (int) age) & WINDOW_MASK;
            return new Sample(configuration, tick, 1, age == 1 ? old.current : 0, first, second);
        });
    }

    double reduction(UUID player, int tick, Object configuration) {
        Sample sample = samples.get(player);
        if (sample == null) return 0;
        long age = Integer.toUnsignedLong(tick - sample.tick);
        if (sample.configuration != configuration || age >= IDLE_RESET_TICKS) {
            samples.remove(player, sample);
            return 0;
        }
        int burstClicks = age == 0 ? Math.max(sample.current, sample.previous) : age == 1 ? sample.current : 0;
        double burst = Math.max(0, burstClicks - 1) * 0.05;
        int recentClicks = Integer.bitCount(sample.firstClicks) + Integer.bitCount(sample.secondClicks);
        double sustained = Math.min(MAX_REDUCTION, Math.max(0, recentClicks - 4) * 0.02);
        if (age > 1) sustained *= (IDLE_RESET_TICKS - age) / (double) (IDLE_RESET_TICKS - 1);
        return Math.max(burst, sustained);
    }

    void clear(UUID player) { samples.remove(player); }
    void clear() { samples.clear(); }
}
