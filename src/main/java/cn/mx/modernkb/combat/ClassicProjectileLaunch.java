package cn.mx.modernkb.combat;

import java.util.random.RandomGenerator;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.util.Vector;

/** 1.8.9 hand position and first movement, before drag or gravity. */
record ClassicProjectileLaunch(Location origin, Vector firstStep) {
    static Location eye(Player shooter) {
        Location eye = shooter.getEyeLocation();
        if (shooter.getPose() == Pose.SNEAKING) {
            // Modern crouching eyes are at 1.27 instead of 1.54. Preserve modern player scale.
            eye.setY(shooter.getY() + (1.62F - .08F) * (shooter.getEyeHeight() / 1.27F));
        }
        return eye;
    }

    boolean canPlace() {
        return Bukkit.isOwnedByCurrentRegion(origin)
                && origin.getWorld().isChunkLoaded(origin.getBlockX() >> 4, origin.getBlockZ() >> 4);
    }

    static ClassicProjectileLaunch throwable(Location eye, RandomGenerator random) {
        return launch(eye, .4F, 1.5F, false, random);
    }

    static ClassicProjectileLaunch arrow(Location eye, float force, RandomGenerator random) {
        // Paper supplies the curved draw force, not the fraction of ticks spent drawing.
        return launch(eye, 1F, force * 3F, true, random);
    }

    static ClassicProjectileLaunch splash(Location eye, RandomGenerator random) {
        return launch(eye, .4F, .5F, false, random, -20F);
    }

    private static ClassicProjectileLaunch launch(Location eye, float scale, float speed, boolean arrow, RandomGenerator random) {
        return launch(eye, scale, speed, arrow, random, 0);
    }

    private static ClassicProjectileLaunch launch(Location eye, float scale, float speed, boolean arrow,
                                                   RandomGenerator random, float verticalOffset) {
        float yaw = eye.getYaw() / 180F * (float)Math.PI, pitch = eye.getPitch() / 180F * (float)Math.PI;
        float sy = sine(yaw, 0), cy = sine(yaw, 16384), cp = sine(pitch, 16384);
        float sp = sine((eye.getPitch() + verticalOffset) / 180F * (float)Math.PI, 0);
        Location origin = eye.clone().subtract(cy * .16F, .1F, sy * .16F);
        double x = -sy * cp * scale, y = -sp * scale, z = cy * cp * scale;
        float length = (float)Math.sqrt(x*x + y*y + z*z);
        // Each component is spread independently. Do not normalize the result or add shooter motion.
        Vector step = new Vector(x/length + spread(random, arrow), y/length + spread(random, arrow),
                z/length + spread(random, arrow)).multiply(speed);
        return new ClassicProjectileLaunch(origin, step);
    }

    private static double spread(RandomGenerator random, boolean arrow) {
        return random.nextGaussian() * (arrow && random.nextBoolean() ? -1 : 1) * .0075F;
    }

    private static float sine(float radians, int phase) {
        int index = (int)(radians * 10430.378F + phase) & 65535;
        return (float)Math.sin(index * Math.PI * 2 / 65536);
    }
}
