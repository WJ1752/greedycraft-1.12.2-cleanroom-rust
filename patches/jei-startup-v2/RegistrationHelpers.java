package mezz.jei.startup;

import java.util.Collection;
import java.util.ArrayList;
import java.util.List;
import mezz.jei.collect.ListMultiMap;
import mezz.jei.util.ErrorUtil;

/** Keep incremental null validation and registration order; resolve the target list once. */
public final class RegistrationHelpers {
    private RegistrationHelpers() { }

    public static void addRecipes(ListMultiMap<String, Object> recipes, Collection<?> values, String category) {
        List<Object> target = null;
        for (Object value : values) {
            ErrorUtil.checkNotNull(value, "recipe");
            if (target == null) {
                target = recipes.get(category);
                if (target instanceof ArrayList && values.size() <= Integer.MAX_VALUE - target.size()) {
                    ((ArrayList<?>) target).ensureCapacity(target.size() + values.size());
                }
            }
            target.add(value);
        }
    }
}
