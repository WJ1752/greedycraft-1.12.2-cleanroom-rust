package greedycraft.drawers;

import java.util.Arrays;
import java.util.Locale;

/** Reuses the original formatter's result for repeated K/M/G quantities. */
public final class DrawerCountLabels {
    private static final int SLOTS = 1024;
    private static final ThreadLocal<DrawerCountLabels> CACHE =
            ThreadLocal.withInitial(DrawerCountLabels::new);

    private final String[] patterns = new String[SLOTS];
    private final int[] values = new int[SLOTS];
    private final String[] labels = new String[SLOTS];
    private Locale locale;

    public static String format(String pattern, float scaledAmount) {
        DrawerCountLabels cache = CACHE.get();
        Locale locale = Locale.getDefault(Locale.Category.FORMAT);
        if (!locale.equals(cache.locale)) {
            Arrays.fill(cache.patterns, null);
            cache.locale = locale;
        }
        int bits = Float.floatToIntBits(scaledAmount);
        int hash = bits * 0x9e3779b9 + pattern.hashCode();
        int slot = (hash ^ (hash >>> 16)) & (SLOTS - 1);
        if (cache.patterns[slot] == pattern && cache.values[slot] == bits)
            return cache.labels[slot];
        String text = String.format(locale, pattern, scaledAmount);
        cache.patterns[slot] = pattern;
        cache.values[slot] = bits;
        cache.labels[slot] = text;
        return text;
    }
}
