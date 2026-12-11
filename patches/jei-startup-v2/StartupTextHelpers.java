package mezz.jei.ingredients;

import net.minecraft.util.text.TextFormatting;

/** Stateless fast paths: keep Minecraft's formatter for strings containing section signs. */
public final class StartupTextHelpers {
    private StartupTextHelpers() {
    }

    public static String removeChatFormatting(String text) {
        if (text == null) {
            return "";
        }
        if (text.indexOf('§') < 0) {
            return text;
        }
        String stripped = TextFormatting.func_110646_a(text);
        return stripped == null ? "" : stripped;
    }

    /** Java's default, non-UNICODE_CHARACTER_CLASS \s is exactly these six ASCII characters. */
    public static String removeSpaces(String text) {
        int length = text.length();
        int first = 0;
        while (first < length && !isSpace(text.charAt(first))) {
            first++;
        }
        if (first == length) {
            return text;
        }
        StringBuilder result = new StringBuilder(length);
        result.append(text, 0, first);
        for (int i = first + 1; i < length; i++) {
            char c = text.charAt(i);
            if (!isSpace(c)) {
                result.append(c);
            }
        }
        return result.toString();
    }

    private static boolean isSpace(char c) {
        return c == ' ' || c >= '\t' && c <= '\r';
    }
}
