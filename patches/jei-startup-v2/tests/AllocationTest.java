import java.lang.reflect.*;
import java.util.*;
import mezz.jei.collect.ListMultiMap;
import mezz.jei.ingredients.Ingredients;

public final class AllocationTest {
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void main(String[] args) throws Exception {
        boolean patched = Boolean.parseBoolean(args[0]);
        Class<?> type = Class.forName(patched ? "NewRegistrationProbe" : "BaselineRegistrationProbe");
        Object probe = type.newInstance();
        ListMultiMap<String, Object> recipes = new ListMultiMap<String, Object>();
        type.getField("recipes").set(probe, recipes);
        type.getField("recipeCategoryUids").set(probe, new HashSet<String>(Arrays.asList("test")));
        Method add = type.getMethod("addRecipes", Collection.class, String.class);
        Object first = new Object(), second = new Object();
        add.invoke(probe, Arrays.asList(first, second, first), "test");
        if (!recipes.get("test").equals(Arrays.asList(first, second, first))) throw new AssertionError("order/duplicates");
        try { add.invoke(probe, Arrays.asList(second, null, first), "test"); throw new AssertionError("null accepted"); }
        catch (InvocationTargetException e) { if (!(e.getCause() instanceof NullPointerException)) throw e; }
        if (!recipes.get("test").equals(Arrays.asList(first, second, first, second))) throw new AssertionError("partial update");
        add.invoke(probe, Collections.emptyList(), "empty");
        if (recipes.containsKey("empty")) throw new AssertionError("empty category materialized");
        add.invoke(probe, Arrays.asList(first), "unknown");
        if (!recipes.get("unknown").equals(Arrays.asList(first))) throw new AssertionError("unknown category");
        ArrayList<Object> many = new ArrayList<Object>();
        for (int i = 0; i < 50000; i++) many.add(new Object());
        long start = System.nanoTime();
        for (int i = 0; i < 5; i++) add.invoke(probe, many, "test");
        double ms = (System.nanoTime() - start) / 1e6;
        Ingredients ingredients = new Ingredients();
        Field input = Ingredients.class.getDeclaredField("inputs"); input.setAccessible(true);
        Map map = (Map) input.get(ingredients);
        Object key = new Object();
        map.put(key, Arrays.asList(Arrays.asList("a", "b"), Arrays.asList("b", "c")));
        Map flattened = ingredients.getInputIngredients();
        if (!flattened.get(key).equals(Arrays.asList("a", "b", "b", "c"))) throw new AssertionError("flattening");
        Field table = IdentityHashMap.class.getDeclaredField("table"); table.setAccessible(true);
        int slots = ((Object[]) table.get(map)).length;
        if (slots != (patched ? 8 : 64)) throw new AssertionError("identity table size=" + slots);
        System.out.printf(Locale.ROOT, "PASS registration partial/null/empty/duplicate order; 250000 recipes %.3fms; identity slots=%d%n", ms, slots);
    }
}
