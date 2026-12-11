package greedycraft.reskillable;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.Map;
import net.minecraft.item.crafting.CraftingManager;
import net.minecraft.util.ResourceLocation;

/** Keep advancement criteria while omitting rewards for four deliberately removed recipes. */
public final class RemovedRecipeRewards {
    private RemovedRecipeRewards() {}

    public static JsonObject filterAdvancement(JsonObject input) {
        JsonObject result = input;
        JsonElement rewards = input.get("rewards");
        JsonElement filtered = filter(rewards);
        if (filtered != rewards) {
            result = input.deepCopy();
            result.add("rewards", filtered);
        }
        JsonElement criteria = input.get("criteria");
        if (criteria == null || !criteria.isJsonObject()) return result;
        for (Map.Entry<String, JsonElement> entry : criteria.getAsJsonObject().entrySet()) {
            if (!entry.getValue().isJsonObject()) continue;
            JsonObject criterion = entry.getValue().getAsJsonObject();
            JsonElement trigger = criterion.get("trigger");
            JsonElement conditions = criterion.get("conditions");
            if (trigger == null || !trigger.isJsonPrimitive() || !trigger.getAsJsonPrimitive().isString()
                    || !(trigger.getAsString().equals("minecraft:recipe_unlocked")
                        || trigger.getAsString().equals("recipe_unlocked"))
                    || conditions == null || !conditions.isJsonObject()) continue;
            JsonElement recipe = conditions.getAsJsonObject().get("recipe");
            if (recipe == null || !recipe.isJsonPrimitive() || !recipe.getAsJsonPrimitive().isString()
                    || !missingPackRecipe(recipe.getAsString())) continue;
            if (result == input) result = input.deepCopy();
            JsonObject disabled = result.getAsJsonObject("criteria").getAsJsonObject(entry.getKey());
            // An absent recipe cannot be unlocked. Keep this criterion unsatisfiable and preserve
            // its name and every requirements AND/OR group, rather than broadening the unlock.
            disabled.addProperty("trigger", "minecraft:impossible");
            disabled.remove("conditions");
        }
        return result;
    }

    public static JsonElement filter(JsonElement input) {
        if (input == null || !input.isJsonObject()) return input;
        JsonObject rewards = input.getAsJsonObject();
        JsonElement recipes = rewards.get("recipes");
        if (recipes == null || !recipes.isJsonArray()) return input;
        JsonArray remaining = new JsonArray();
        boolean changed = false;
        for (JsonElement recipe : recipes.getAsJsonArray()) {
            if (recipe.isJsonPrimitive() && recipe.getAsJsonPrimitive().isString()
                    && missingPackRecipe(recipe.getAsString())) {
                changed = true;
                continue;
            }
            remaining.add(recipe);
        }
        if (!changed) return input;
        JsonObject result = rewards.deepCopy();
        result.add("recipes", remaining);
        return result;
    }

    private static boolean removedByPack(String name) {
        if (name.startsWith("minecraft:")) name = name.substring("minecraft:".length());
        return name.equals("iron_trapdoor") || name.equals("beacon")
                || name.equals("enchanting_table") || name.equals("crafting_table");
    }

    private static boolean missingPackRecipe(String name) {
        return removedByPack(name) && CraftingManager.func_193373_a(new ResourceLocation(name)) == null;
    }
}
