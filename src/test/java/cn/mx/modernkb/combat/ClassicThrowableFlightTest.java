package cn.mx.modernkb.combat;

import java.util.Random;
import org.bukkit.Location;
import org.bukkit.util.Vector;
import org.junit.Test;
import static org.junit.Assert.*;

public class ClassicThrowableFlightTest {
    private static final Random ZERO = new Random() { @Override public double nextGaussian() { return 0; } };
    private static void close(Vector a, Vector b) { assertTrue(a + " != " + b, a.distance(b) < 1e-7); }
    @Test public void horizontalAndVerticalShotsUseTheSameRightHandOriginAtAnyPitch() {
        Location eye = new Location(null, 10, 70, 20, -90, 0);
        var flat = ClassicProjectileLaunch.throwable(eye, ZERO);
        close(new Vector(10, 69.9, 20.16), flat.origin().toVector());
        close(new Vector(1.5, 0, 0), flat.firstStep());
        eye.setPitch(-90);
        var up = ClassicProjectileLaunch.throwable(eye, ZERO);
        close(flat.origin().toVector(), up.origin().toVector()); close(new Vector(0, 1.5, 0), up.firstStep());
        close(new Vector(10, 70, 20), eye.toVector());
    }
    @Test public void gaussianOffsetsAreIndependentAndNotRenormalized() {
        Random noise = new Random() { int n; final double[] draws = {2, -3, .5};
            @Override public double nextGaussian() { return draws[n++]; } };
        var shot = ClassicProjectileLaunch.throwable(new Location(null, 0, 0, 0, 0, 0), noise);
        close(new Vector(.0225, -.03375, 1.505625), shot.firstStep());
    }
    @Test public void bowUsesCurvedForceOnceAndOffsetsTheOriginEvenWhenAimingUp() {
        Location eye = new Location(null, 5, 70, 5, 0, 0);
        var halfDraw = ClassicProjectileLaunch.arrow(eye, 5F / 12F, ZERO); // 10 ticks
        close(new Vector(4.84, 69.9, 5), halfDraw.origin().toVector());
        close(new Vector(0, 0, 1.25), halfDraw.firstStep());
        eye.setPitch(-90);
        var fullDraw = ClassicProjectileLaunch.arrow(eye, 1F, ZERO);
        close(halfDraw.origin().toVector(), fullDraw.origin().toVector());
        close(new Vector(0, 3, 0), fullDraw.firstStep());
    }
    @Test public void arrowSpreadUsesIndependentSignsAndPreservesSpeedVariation() {
        Random noise = new Random() {
            int n;
            @Override public double nextGaussian() { return ++n; }
            @Override public boolean nextBoolean() { return n == 2; }
        };
        var shot = ClassicProjectileLaunch.arrow(new Location(null, 0, 0, 0, -90, 0), 1F, noise);
        close(new Vector(3.0225, -.045, .0675), shot.firstStep());
    }
    @Test public void nativeSweptSegmentMatchesLegacyBeforeAndAfterWaterTransitions() {
        for (boolean submerged : new boolean[]{false,true}) {
            Vector legacy = new Vector(1.22, .6, -.56), actualPosition = new Vector(), reference = new Vector();
            // The native water flag of a just-constructed projectile can still be false under water.
            double nativeDrag = .99F, drag = submerged ? .8F : .99F;
            Vector raw = ClassicThrowableFlight.beforeFirst(legacy, nativeDrag);
            for (int tick = 0; tick < 48; tick++) {
                Vector actualStep = raw.clone().subtract(new Vector(0, .03, 0)).multiply(nativeDrag);
                close(reference.add(legacy), actualPosition.add(actualStep));
                legacy.multiply(drag).setY(legacy.getY() - .03F);
                nativeDrag = (tick + 1 < 11 ? submerged : tick + 1 < 20) ? .8F : .99F;
                raw = ClassicThrowableFlight.beforeNext(actualStep, drag, nativeDrag);
                drag = nativeDrag;
            }
        }
    }
}
