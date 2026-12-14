package cn.mx.modernkb.combat;

import org.bukkit.util.Vector;

/** Server-side equations for hand-thrown 1.8.9 eggs and snowballs (not arrows or rods). */
final class ClassicThrowableFlight {
    static final double AIR = .99F, WATER = .8F;
    private static final double OLD_GRAVITY = .03F, NATIVE_GRAVITY = .03D;
    private ClassicThrowableFlight() {}

    // 1.21.11 moves by D*(v-g); 1.8.9 moves by v, then stores D*v-g for the next tick.
    static Vector beforeFirst(Vector step, double nativeDrag) {
        return step.clone().multiply(1 / nativeDrag).setY(step.getY() / nativeDrag + NATIVE_GRAVITY);
    }
    static Vector beforeNext(Vector previousStep, double previousDrag, double nativeDrag) {
        return beforeFirst(previousStep.clone().multiply(previousDrag).subtract(new Vector(0, OLD_GRAVITY, 0)), nativeDrag);
    }
}
