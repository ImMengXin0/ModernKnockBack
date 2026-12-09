package cn.mx.modernkb.compat;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Resolve verified Mojang names at startup; the packet path never guesses by field order. */
final class ServerSymbols {
    private ServerSymbols() {}
    static Method getter(Class<?> type, String legacy, String recordName) throws NoSuchMethodException {
        try { return type.getMethod(legacy); }
        catch (NoSuchMethodException missing) { return type.getMethod(recordName); }
    }
    static Field velocityDirty(Class<?> type) throws NoSuchFieldException {
        Field field;
        try { field = type.getField("syncVelocity"); }
        catch (NoSuchFieldException missing) { field = type.getField("hurtMarked"); }
        if (field.getType() != boolean.class) throw new NoSuchFieldException(field.toString());
        return field;
    }
}
