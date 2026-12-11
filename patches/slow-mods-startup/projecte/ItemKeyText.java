package moze_intel.projecte.emc.json;

/** Stateless replacement for the two fixed %s format strings in NSSItem. */
public final class ItemKeyText {
    private ItemKeyText() {
    }

    public static String json(String itemName, int damage) {
        return text(itemName, damage, '|');
    }

    public static String display(String itemName, int damage) {
        return text(itemName, damage, ':');
    }

    private static String text(String itemName, int damage, char separator) {
        StringBuilder result = new StringBuilder();
        result.append(itemName).append(separator);
        if (damage == 32767) {
            result.append('*');
        } else {
            result.append(damage);
        }
        return result.toString();
    }
}
