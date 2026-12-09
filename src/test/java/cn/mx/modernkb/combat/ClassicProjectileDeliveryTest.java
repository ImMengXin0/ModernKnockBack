package cn.mx.modernkb.combat;

import org.bukkit.util.Vector;
import org.junit.Test;
import static org.junit.Assert.*;

public class ClassicProjectileDeliveryTest {
    @Test public void recognizesMeasuredPre264TrackerStepWithoutChangingModernOrUnrelatedMotion() {
        Vector hit = new Vector(.4,.36075,0);
        Vector aged = new Vector(.21840002536773684,.2751350053548813,0);
        double groundDrag = .91F * .6F;
        assertTrue(ClassicProjectileDelivery.oneOrdinaryStep(hit, aged, groundDrag, .08));
        assertFalse(ClassicProjectileDelivery.oneOrdinaryStep(hit, hit, groundDrag, .08));
        assertFalse(ClassicProjectileDelivery.oneOrdinaryStep(hit, aged.clone().setZ(.01), groundDrag, .08));
        assertFalse(ClassicProjectileDelivery.oneOrdinaryStep(hit, aged.clone().setY(0), groundDrag, .08));
        assertFalse(ClassicProjectileDelivery.oneOrdinaryStep(hit, aged, .91F, .08));
        assertFalse(ClassicProjectileDelivery.oneOrdinaryStep(hit, aged, groundDrag, .04));
    }
}
