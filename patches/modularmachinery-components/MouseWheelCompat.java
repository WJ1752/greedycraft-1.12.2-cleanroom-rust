package greedycraft.modularmachinery;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import org.lwjgl.input.Mouse;

/** Masks only the current event's wheel while JEI handles a blueprint mouse event. */
public final class MouseWheelCompat {
    private static final Field LEGACY_WHEEL;
    private static final Field CURRENT;
    private static final Field CARRY;
    private static final Constructor<?> EVENT;
    private static final Method[] VALUES;
    private static boolean captured;
    private static int savedWheel;
    private static long savedTime;
    private static float savedCarry;
    private static Object originalEvent;
    private static Object maskedEvent;

    static {
        LEGACY_WHEEL = field("event_dwheel", Integer.TYPE);
        if (LEGACY_WHEEL != null) {
            CURRENT = null;
            CARRY = null;
            EVENT = null;
            VALUES = null;
        } else {
            // LWJGLY 2.8.0 uses an immutable WindowBridge.MouseEvent, not an int field.
            CURRENT = requiredField("current", null);
            CARRY = requiredField("eventWheelCarry", Float.TYPE);
            Class<?> eventType = CURRENT.getType();
            try {
                EVENT = eventType.getConstructor(Integer.TYPE, Boolean.TYPE, Float.TYPE, Float.TYPE,
                        Float.TYPE, Float.TYPE, Float.TYPE, Long.TYPE);
                String[] names = {"button", "pressed", "x", "y", "dx", "dy", "wheel", "timestampNs"};
                VALUES = new Method[names.length];
                for (int i = 0; i < names.length; i++) VALUES[i] = eventType.getMethod(names[i]);
            } catch (ReflectiveOperationException exc) {
                throw new IllegalStateException("Unsupported LWJGL mouse event layout", exc);
            }
        }
    }

    private MouseWheelCompat() {}

    public static void initialize() {}

    public static int capture() {
        restore();
        try {
            if (LEGACY_WHEEL != null) {
                savedWheel = Mouse.getEventDWheel();
                savedTime = Mouse.getEventNanoseconds();
                LEGACY_WHEEL.setInt(null, 0);
            } else {
                Object event = CURRENT.get(null);
                if (event == null) return 0;
                Object[] values = new Object[VALUES.length];
                for (int i = 0; i < values.length; i++) values[i] = VALUES[i].invoke(event);
                values[6] = Float.valueOf(0.0F);
                Object masked = EVENT.newInstance(values);
                savedWheel = Mouse.getEventDWheel();
                // Advance fractional carry exactly once for this capture, so tiny successive
                // scrolls can accumulate into a zoom step, even if Forge omits Post.
                savedCarry = CARRY.getFloat(null);
                CURRENT.set(null, masked);
                originalEvent = event;
                maskedEvent = masked;
            }
            captured = true;
            return savedWheel;
        } catch (ReflectiveOperationException exc) {
            throw new IllegalStateException("Cannot capture the blueprint mouse wheel", exc);
        }
    }

    public static void restore() {
        if (!captured) return;
        try {
            if (LEGACY_WHEEL != null) {
                if (Mouse.getEventNanoseconds() == savedTime && LEGACY_WHEEL.getInt(null) == 0) {
                    LEGACY_WHEEL.setInt(null, savedWheel);
                }
            } else if (CURRENT.get(null) == maskedEvent) {
                CURRENT.set(null, originalEvent);
                CARRY.setFloat(null, savedCarry);
            }
        } catch (ReflectiveOperationException exc) {
            throw new IllegalStateException("Cannot restore the blueprint mouse wheel", exc);
        } finally {
            captured = false;
            originalEvent = null;
            maskedEvent = null;
        }
    }

    private static Field field(String name, Class<?> type) {
        for (Field field : Mouse.class.getDeclaredFields()) {
            if (field.getName().equals(name) && Modifier.isStatic(field.getModifiers())
                    && (type == null || field.getType() == type)) {
                field.setAccessible(true);
                return field;
            }
        }
        return null;
    }

    private static Field requiredField(String name, Class<?> type) {
        Field result = field(name, type);
        if (result == null) throw new IllegalStateException("Unsupported LWJGL mouse field: " + name);
        return result;
    }
}
