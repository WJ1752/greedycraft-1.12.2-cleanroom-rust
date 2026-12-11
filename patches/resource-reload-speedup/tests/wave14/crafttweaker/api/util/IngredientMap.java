package crafttweaker.api.util;
import java.util.*;
public class IngredientMap {
    public final HashMap<Object, List<?>> entries = new HashMap<Object, List<?>>();
    public void register(Object key, List<?> value) { entries.put(key, value); }
    public void unregister(Object key) { entries.remove(key); }
}
