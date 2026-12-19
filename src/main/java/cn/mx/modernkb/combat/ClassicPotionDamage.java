package cn.mx.modernkb.combat;

import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.attribute.AttributeModifier.Operation;
import org.bukkit.entity.Player;

/** Adjust the attack attribute before vanilla calculates critical hits, enchantments and armour. */
final class ClassicPotionDamage {
    private static final NamespacedKey STRENGTH = NamespacedKey.minecraft("effect.strength");
    private static final NamespacedKey WEAKNESS = NamespacedKey.minecraft("effect.weakness");
    private static final NamespacedKey OFFSET = new NamespacedKey("modernknockback", "potion_offset");
    private static final NamespacedKey MULTIPLIER = new NamespacedKey("modernknockback", "potion_strength");

    private ClassicPotionDamage() {}

    static void reconcile(Player player, boolean active) {
        var damage = player.getAttribute(Attribute.ATTACK_DAMAGE);
        if (damage == null) return;
        double strength = active ? levels(damage.getModifier(STRENGTH), 3) : 0;
        double weakness = active ? levels(damage.getModifier(WEAKNESS), -4) : 0;
        // Cancel vanilla's +3/-4, leaving -0.5 per Weakness level. Only our two keys are ever removed.
        apply(damage, OFFSET, weakness * 3.5 - strength * 3, Operation.ADD_NUMBER);
        apply(damage, MULTIPLIER, strength * 1.3, Operation.ADD_SCALAR);
    }

    private static double levels(AttributeModifier vanilla, double perLevel) {
        if (vanilla == null || vanilla.getOperation() != Operation.ADD_NUMBER) return 0;
        double levels = vanilla.getAmount() / perLevel;
        return levels >= 1 && levels <= 256 && levels == Math.rint(levels) ? levels : 0;
    }

    private static void apply(AttributeInstance damage, NamespacedKey key, double amount, Operation operation) {
        var previous = damage.getModifier(key);
        if (previous != null) {
            if (previous.getAmount() == amount && previous.getOperation() == operation) return;
            damage.removeModifier(key);
        }
        if (amount != 0) damage.addTransientModifier(new AttributeModifier(key, amount, operation));
    }
}
