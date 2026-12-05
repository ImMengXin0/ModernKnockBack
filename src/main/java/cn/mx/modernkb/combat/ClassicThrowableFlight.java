package cn.mx.modernkb.combat;

import java.util.random.RandomGenerator;
import org.bukkit.Location;
import org.bukkit.util.Vector;

/** Server-side equations for hand-thrown 1.8.9 eggs and snowballs (not arrows or rods). */
final class ClassicThrowableFlight {
    static final double AIR = .99F, WATER = .8F;
    private static final double OLD_GRAVITY = .03F, NATIVE_GRAVITY = .03D;
    private ClassicThrowableFlight() {}

    record Launch(Location origin, Vector firstStep) {}
    static Launch launch(Location eye, RandomGenerator random) {
        float yaw = eye.getYaw() / 180F * (float)Math.PI, pitch = eye.getPitch() / 180F * (float)Math.PI;
        float sy = sine(yaw, 0), cy = sine(yaw, 16384), sp = sine(pitch, 0), cp = sine(pitch, 16384);
        Location origin = eye.clone().subtract(cy * .16F, .1F, sy * .16F);
        double x = -sy * cp * .4F, y = -sp * .4F, z = cy * cp * .4F;
        float length = (float)Math.sqrt(x*x + y*y + z*z);
        // 1.8 adds independent gaussian noise after normalizing and does not normalize again.
        return new Launch(origin, new Vector(x/length + random.nextGaussian() * .0075F,
                y/length + random.nextGaussian() * .0075F, z/length + random.nextGaussian() * .0075F).multiply(1.5));
    }
    private static float sine(float radians, int phase) {
        int index = (int)(radians * 10430.378F + phase) & 65535;
        return (float)Math.sin(index * Math.PI * 2 / 65536);
    }
    // 1.21.11 moves by D*(v-g); 1.8.9 moves by v, then stores D*v-g for the next tick.
    static Vector beforeFirst(Vector step, double nativeDrag) {
        return step.clone().multiply(1 / nativeDrag).setY(step.getY() / nativeDrag + NATIVE_GRAVITY);
    }
    static Vector beforeNext(Vector previousStep, double previousDrag, double nativeDrag) {
        return beforeFirst(previousStep.clone().multiply(previousDrag).subtract(new Vector(0, OLD_GRAVITY, 0)), nativeDrag);
    }
}
