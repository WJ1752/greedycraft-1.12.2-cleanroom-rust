package greedycraft.modularmachinery;

import hellfirepvp.modularmachinery.common.crafting.helper.ComponentRequirement;
import hellfirepvp.modularmachinery.common.crafting.helper.ProcessingComponent;
import hellfirepvp.modularmachinery.common.crafting.helper.RecipeCraftingContext;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class MatchingComponents {
    private MatchingComponents() {}

    public static List<ProcessingComponent<?>> collect(List<ProcessingComponent<?>> components,
            RecipeCraftingContext context, ComponentRequirement<?, ?> requirement) {
        ProcessingComponent<?> first = null;
        List<ProcessingComponent<?>> matches = null;
        for (ProcessingComponent<?> component : components) {
            if (!requirement.isValidComponent(component, context)) continue;
            if (first == null) {
                first = component;
            } else {
                if (matches == null) {
                    matches = new ArrayList<>();
                    matches.add(first);
                }
                matches.add(component);
            }
        }
        if (matches != null) return matches;
        return first == null ? Collections.emptyList() : Collections.singletonList(first);
    }
}
