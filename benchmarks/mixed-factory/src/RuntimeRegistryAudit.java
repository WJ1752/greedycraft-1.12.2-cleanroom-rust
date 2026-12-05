package qa.flow;

import WayofTime.bloodmagic.BloodMagic;
import WayofTime.bloodmagic.ritual.Ritual;
import WayofTime.bloodmagic.ritual.imperfect.ImperfectRitual;
import WayofTime.bloodmagic.ritual.types.RitualRegeneration;
import arcaratus.bloodarsenal.ritual.RitualModifierRemove;
import com.shinoow.abyssalcraft.api.ritual.NecronomiconCreationRitual;
import com.shinoow.abyssalcraft.api.ritual.NecronomiconInfusionRitual;
import com.shinoow.abyssalcraft.api.ritual.NecronomiconRitual;
import com.shinoow.abyssalcraft.api.ritual.RitualRegistry;
import com.shinoow.abyssalcraft.common.ritual.NecronomiconBreedingRitual;
import com.shinoow.abyssalcraft.common.ritual.NecronomiconResurrectionRitual;
import com.teamdman.animus.rituals.RitualUnmaking;
import forestry.api.farming.IFarmLogic;
import forestry.api.farming.IFarmProperties;
import forestry.apiculture.ModuleApiculture;
import forestry.apiculture.blocks.BlockAlvearyType;
import forestry.farming.FarmRegistry;
import hellfirepvp.astralsorcery.common.base.WellLiquefaction;
import hellfirepvp.astralsorcery.common.constellation.ConstellationRegistry;
import hellfirepvp.astralsorcery.common.constellation.IConstellation;
import hellfirepvp.astralsorcery.common.constellation.IWeakConstellation;
import hellfirepvp.astralsorcery.common.constellation.effect.ConstellationEffectRegistry;
import hellfirepvp.astralsorcery.common.crafting.altar.AbstractAltarRecipe;
import hellfirepvp.astralsorcery.common.crafting.altar.AltarRecipeRegistry;
import hellfirepvp.astralsorcery.common.crafting.grindstone.GrindstoneRecipe;
import hellfirepvp.astralsorcery.common.crafting.grindstone.GrindstoneRecipeRegistry;
import hellfirepvp.astralsorcery.common.crafting.infusion.AbstractInfusionRecipe;
import hellfirepvp.astralsorcery.common.crafting.infusion.InfusionRecipeRegistry;
import hellfirepvp.astralsorcery.common.lib.Constellations;
import hellfirepvp.astralsorcery.common.lib.MultiBlockArrays;
import hellfirepvp.astralsorcery.common.structure.StructureRegistry;
import hellfirepvp.astralsorcery.common.tile.TileAltar.AltarLevel;
import hellfirepvp.modularmachinery.common.crafting.MachineRecipe;
import hellfirepvp.modularmachinery.common.machine.DynamicMachine;
import hellfirepvp.modularmachinery.common.machine.MachineRegistry;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamWriter;
import net.minecraft.block.Block;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

/** Read-only registry inventory. A related QA case is never a runtime PASS. */
final class RuntimeRegistryAudit {
    private final Set<String> expected;
    private final List<Entry> entries = new ArrayList<>();
    private final Map<String, String> errors = new TreeMap<>();
    private final Map<String, Integer> categoryCounts = new TreeMap<>();

    private RuntimeRegistryAudit(Set<String> expected) {
        this.expected = expected;
    }

    /** Call once on the integrated server after all mod and script registration has finished. */
    static void write(File expectedCases, File destination) throws Exception {
        byte[] expectedBytes = Files.readAllBytes(expectedCases.toPath());
        Set<String> expected = new LinkedHashSet<>();
        for (String line : new String(expectedBytes, StandardCharsets.UTF_8).split("\\r?\\n")) {
            String id = line.trim();
            if (id.isEmpty()) continue;
            if (!expected.add(id)) throw new IOException("Duplicate expected QA case " + id);
        }
        if (expected.isEmpty()) throw new IOException("Expected QA case inventory is empty");
        RuntimeRegistryAudit audit = new RuntimeRegistryAudit(expected);
        audit.collect("modular-machinery", audit::modular);
        audit.collect("forestry-farm-mode", audit::forestry);
        audit.collect("forestry-alveary-module", audit::forestryAlvearyModules);
        audit.collect("astral-structure", audit::astralStructures);
        audit.collect("astral-constellation", audit::astralConstellations);
        audit.collect("astral-ritual", audit::astralRituals);
        audit.collect("astral-altar-recipe", audit::astralAltars);
        audit.collect("astral-infusion-recipe", audit::astralInfusion);
        audit.collect("astral-grindstone-recipe", audit::astralGrindstone);
        audit.collect("astral-lightwell", audit::astralLightwell);
        audit.collect("bloodmagic-ritual", audit::bloodRituals);
        audit.collect("bloodmagic-imperfect-ritual", audit::bloodImperfectRituals);
        audit.collect("abyssalcraft-ritual", audit::abyssalRituals);
        audit.collect("packaged-native-block", audit::packagedBlocks);
        audit.collect("forge-recipe-census", audit::forgeRecipeCensus);
        audit.entries.sort(Comparator.comparing((Entry e) -> e.category).thenComparing(e -> e.id));
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(expectedBytes);
        StringBuilder hash = new StringBuilder();
        for (byte value : digest) hash.append(String.format(Locale.ROOT, "%02x", value & 255));
        audit.save(destination.toPath(), expectedCases.getName(), hash.toString());
        FlowQa.log("REGISTRY_AUDIT file=" + destination.getName() + " expected=" + expected.size()
                + " entries=" + audit.entries.size() + " collector_errors=" + audit.errors.size()
                + " expected_sha256=" + hash);
    }

    private interface Collector {
        void collect() throws Exception;
    }

    private void collect(String category, Collector collector) {
        int before = entries.size();
        try {
            collector.collect();
        } catch (Exception | LinkageError failure) {
            errors.put(category, failure.toString());
        }
        categoryCounts.put(category, entries.size() - before);
    }

    private Entry entry(String category, String id, Object value, String source) {
        Entry entry = new Entry(category, id, value, source);
        entries.add(entry);
        return entry;
    }

    private final class Entry {
        final String category, id, implementation, source;
        final Map<String, String> details = new TreeMap<>();
        final Map<String, String> cases = new TreeMap<>();
        String enabled = "unknown";

        Entry(String category, String id, Object value, String source) {
            this.category = category;
            this.id = id;
            this.implementation = value == null ? "" : value.getClass().getName();
            this.source = source;
        }

        Entry detail(String name, Object value) {
            details.put(name, String.valueOf(value));
            return this;
        }

        Entry related(String id, String relation) {
            if (expected.contains(id)) cases.put(id, relation);
            return this;
        }
    }

    private static Map<?, ?> registryMap(Class<?> owner, Object instance, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        Object value = field.get(instance);
        if (!(value instanceof Map)) throw new IOException(owner.getName() + "." + name + " is not a map");
        return new LinkedHashMap<>((Map<?, ?>) value);
    }

    private static String stack(ItemStack stack) {
        if (stack == null || stack.func_190926_b()) return "empty";
        return stack.func_77973_b().getRegistryName() + "@" + stack.func_77960_j()
                + "x" + stack.func_190916_E() + " nbt=" + stack.func_77978_p();
    }

    private void modular() {
        for (DynamicMachine machine : MachineRegistry.getRegistry()) {
            String id = machine.getRegistryName().toString();
            Entry row = entry("modular-machine", id, machine, "MachineRegistry.getRegistry.iterator");
            row.enabled = "registered";
            row.related("modular/" + id, "structure-and-one-selected-recipe");
            int recipes = 0;
            for (MachineRecipe recipe : machine.getAvailableRecipes()) {
                entry("modular-recipe", id + "/" + recipe.getRegistryName(), recipe,
                        "DynamicMachine.getAvailableRecipes")
                        .detail("machine", id).detail("ticks", recipe.getRecipeTotalTickTime())
                        .related("modular/" + id, "representative-recipe-selection-only");
                recipes++;
            }
            row.detail("registered_recipes", recipes);
        }
    }

    private void forestry() throws Exception {
        FarmRegistry registry = FarmRegistry.getInstance();
        for (Map.Entry<?, ?> item : registryMap(FarmRegistry.class, registry, "farmInstances").entrySet()) {
            String name = String.valueOf(item.getKey());
            IFarmProperties properties = (IFarmProperties) item.getValue();
            for (boolean manual : new boolean[]{false, true}) {
                IFarmLogic logic = properties.getLogic(manual);
                Entry row = entry("forestry-farm-mode", name + (manual ? "/manual" : "/managed"), logic,
                        "FarmRegistry.farmInstances + IFarmProperties.getLogic");
                row.enabled = logic == null ? "absent" : "registered";
                row.detail("manual_argument", manual).detail("properties_class", properties.getClass().getName())
                        .detail("farmables", properties.getFarmables().size()).detail("soils", properties.getSoils().size());
                if (logic != null) row.detail("logic_is_manual", logic.isManual());
                String modeCase = null;
                switch (name) {
                    case "farmInfernal": modeCase = "infernal"; break;
                    case "farmPoales": modeCase = "poales"; break;
                    case "farmSucculentes": modeCase = "succulentes"; break;
                    case "farmGourd": modeCase = "gourd"; break;
                    default: break;
                }
                if (modeCase != null) row.related("forestry-modes/forestry/" + modeCase
                        + (manual ? "-manual" : "-managed"), "mode-harvest-case");
                String remainingCase = null;
                switch (name) {
                    case "farmArboreal": remainingCase = "arboreal"; break;
                    case "farmCocoa": remainingCase = "cocoa"; break;
                    case "farmEnder": remainingCase = "ender"; break;
                    case "farmOrchid": remainingCase = "red-orchid"; break;
                    case "farmPeat": remainingCase = "peat"; break;
                    case "farmShroom": remainingCase = "mushroom"; break;
                    default: break;
                }
                if (remainingCase != null) row.related("forestry-remaining/forestry/" + remainingCase
                        + (manual ? "-manual" : "-managed"), "mode-harvest-case");
                if ("farmOrchard".equals(name)) {
                    row.related("forestry-lifecycle/forestry/orchard" + (manual ? "-manual" : "-managed"),
                            "fruit-farm-lifecycle-case");
                }
                if ("farmCrops".equals(name) && !manual) {
                    row.related("forestry-lifecycle/forestry/crops-managed", "managed-crop-farm-lifecycle-case");
                }
                if ("farmCrops".equals(name) && manual) {
                    for (String size : new String[]{"3x3", "3x4", "3x5", "4x4", "5x5"}) {
                        row.related("forestry-foundry/forestry/multifarm-" + size + "-wheat", "wheat-only-mode-exercise");
                    }
                }
            }
        }
    }

    private void forestryAlvearyModules() {
        for (BlockAlvearyType type : new BlockAlvearyType[]{BlockAlvearyType.STABILISER, BlockAlvearyType.SWARMER}) {
            Object block = ModuleApiculture.getBlocks().getAlvearyBlock(type);
            Entry row = entry("forestry-alveary-module", type.name(), block,
                    "ModuleApiculture.getBlocks().getAlvearyBlock");
            row.enabled = block == null ? "absent" : "registered";
            if (type == BlockAlvearyType.STABILISER) {
                row.related("forestry-lifecycle/forestry/alveary-stabiliser-offspring", "registered-module-offspring-case");
            } else {
                row.related("forestry-natural-swarm/forestry/alveary-natural-swarm", "registered-module-swarm-case");
            }
        }
    }

    private void astralStructures() throws Exception {
        Map<?, ?> registry = registryMap(StructureRegistry.class, StructureRegistry.INSTANCE, "matcherRegistry");
        for (Map.Entry<?, ?> item : registry.entrySet()) {
            Entry row = entry("astral-structure", String.valueOf(item.getKey()), item.getValue(),
                    "StructureRegistry.matcherRegistry");
            row.enabled = "registered";
            for (Field field : MultiBlockArrays.class.getFields()) {
                if (!Modifier.isStatic(field.getModifiers()) || field.get(null) != item.getValue()) continue;
                row.detail("native_field", field.getName());
                switch (field.getName()) {
                    case "patternAltarAttunement":
                        row.related("altars/astralsorcery:altar_attunement", "structure"); break;
                    case "patternAltarConstellation":
                        row.related("altars/astralsorcery:altar_constellation_craft", "structure"); break;
                    case "patternAltarTrait":
                        row.related("altars/astralsorcery:altar_trait_craft", "structure"); break;
                    case "patternStarlightInfuser":
                        row.related("magic/astralsorcery:starlight_infuser", "structure"); break;
                    case "patternCelestialGateway":
                        row.related("magic/astralsorcery:celestial_gateway", "structure"); break;
                    case "patternAttunementFrame":
                        row.related("astral-coverage/astralsorcery:crystal_attunement", "crystal-only-attunement"); break;
                    case "patternRitualPedestal":
                        row.related("astral-coverage/astralsorcery:ritual_aevitas", "aevitas-only-ritual"); break;
                    case "patternCollectorEnhancement":
                        row.related("astral-infrastructure/astralsorcery:collector_enhancement", "enhancement-input-and-removal"); break;
                    case "patternFountain":
                        row.related("astral-infrastructure/astralsorcery:fountain_liquid", "liquid-mode-production"); break;
                    case "patternCollectorRelay":
                        row.related("astral-infrastructure/astralsorcery:collector_relay", "relay-repair-and-input"); break;
                    default: break;
                }
            }
        }
    }

    private void astralConstellations() {
        for (IConstellation constellation : ConstellationRegistry.getAllConstellations()) {
            Entry row = entry("astral-constellation", constellation.getUnlocalizedName(), constellation,
                    "ConstellationRegistry.getAllConstellations");
            row.enabled = "registered";
            row.detail("simple_name", constellation.getSimpleName())
                    .detail("weak_constellation", constellation instanceof IWeakConstellation);
            if (constellation instanceof IWeakConstellation) {
                row.related("astral-coverage/astralsorcery:crystal_attunement", "one-native-active-constellation-selection-only");
            }
        }
    }

    private void astralRituals() throws Exception {
        Map<?, ?> providers = registryMap(ConstellationEffectRegistry.class, null, "providerMap");
        Map<?, ?> instances = registryMap(ConstellationEffectRegistry.class, null, "singleRenderInstances");
        for (Map.Entry<?, ?> item : providers.entrySet()) {
            IConstellation constellation = (IConstellation) item.getKey();
            Entry row = entry("astral-ritual", constellation.getUnlocalizedName(), item.getValue(),
                    "ConstellationEffectRegistry.providerMap");
            row.detail("simple_name", constellation.getSimpleName());
            Object effect = instances.get(item.getKey());
            if (effect != null) {
                row.detail("existing_effect_class", effect.getClass().getName());
                try {
                    Field enabled = effect.getClass().getField("enabled");
                    if (Modifier.isStatic(enabled.getModifiers()) && enabled.getType() == boolean.class) {
                        row.enabled = String.valueOf(enabled.getBoolean(null));
                        row.detail("enabled_source", enabled.getDeclaringClass().getName() + ".enabled");
                    }
                } catch (NoSuchFieldException absent) {
                    row.detail("enabled_source", "no public boolean enabled flag on existing effect");
                }
            } else row.detail("enabled_source", "no existing render instance; provider was not invoked");
            if (constellation == Constellations.aevitas) {
                row.related("astral-coverage/astralsorcery:ritual_aevitas", "aevitas-cow-regeneration-only");
            }
            if (constellation == Constellations.armara) {
                row.related("ritual-variants/astralsorcery:ritual_armara_resistance", "armara-player-damage-reduction");
            }
        }
    }

    private void astralAltars() {
        for (AltarLevel level : AltarLevel.values()) {
            Collection<AbstractAltarRecipe> recipes = AltarRecipeRegistry.getRecipesForLevel(level);
            for (AbstractAltarRecipe recipe : recipes) {
                Entry row = entry("astral-altar-recipe", level.name() + "/" + recipe.getNativeRecipe().getRegistryName(),
                        recipe, "AltarRecipeRegistry.getRecipesForLevel");
                row.enabled = "registered";
                row.detail("level", level.name()).detail("native_recipe_id", recipe.getNativeRecipe().getRegistryName())
                        .detail("output", stack(recipe.getOutputForMatching()));
                row.related("altars/astralsorcery:altar_" + level.name().toLowerCase(Locale.ROOT),
                        "one-runtime-selected-recipe-only");
            }
        }
    }

    private void astralInfusion() throws Exception {
        Field field = InfusionRecipeRegistry.class.getDeclaredField("compiledRecipes");
        field.setAccessible(true);
        AbstractInfusionRecipe[] recipes = (AbstractInfusionRecipe[]) field.get(null);
        if (recipes == null) throw new IOException("Astral infusion registry is not compiled");
        for (AbstractInfusionRecipe recipe : recipes.clone()) {
            Entry row = entry("astral-infusion-recipe", String.valueOf(recipe.getUniqueRecipeId()), recipe,
                    "InfusionRecipeRegistry.compiledRecipes");
            row.enabled = "registered";
            row.detail("output", stack(recipe.getOutputForMatching()))
                    .related("magic/astralsorcery:starlight_infuser", "one-runtime-selected-recipe-only");
        }
    }

    private void astralGrindstone() {
        int index = 0;
        for (GrindstoneRecipe recipe : GrindstoneRecipeRegistry.getValidRecipes()) {
            Entry row = entry("astral-grindstone-recipe", "registry-index-" + index++, recipe,
                    "GrindstoneRecipeRegistry.getValidRecipes");
            row.enabled = "registered-valid";
            row.detail("id_kind", "snapshot-position-no-native-id").detail("output", stack(recipe.getOutputForMatching()));
        }
    }

    private void astralLightwell() {
        int index = 0;
        for (WellLiquefaction.LiquefactionEntry recipe : WellLiquefaction.getRegisteredLiquefactions()) {
            String fluid = recipe.producing.getName();
            Entry row = entry("astral-lightwell", "registry-index-" + index++, recipe,
                    "WellLiquefaction.getRegisteredLiquefactions");
            row.enabled = "registered";
            row.detail("id_kind", "snapshot-position-no-native-id").detail("fluid", fluid)
                    .detail("catalyst", stack(recipe.catalyst)).detail("production_multiplier", recipe.productionMultiplier)
                    .related("magic-functional/astralsorcery:lightwell_chalice_" + fluid,
                            "one-selected-catalyst-and-chalice-fluid-route");
        }
    }

    private void bloodRituals() {
        for (Ritual ritual : BloodMagic.RITUAL_MANAGER.getRituals()) {
            String id = BloodMagic.RITUAL_MANAGER.getId(ritual);
            Entry row = entry("bloodmagic-ritual", id, ritual, "BloodMagic.RITUAL_MANAGER.getRituals");
            row.enabled = String.valueOf(BloodMagic.RITUAL_MANAGER.enabled(id, false));
            row.detail("enabled_source", "RitualManager.enabled(id,false)")
                    .detail("activation_lp", ritual.getActivationCost()).detail("crystal_level", ritual.getCrystalLevel())
                    .detail("animus_implementation", ritual.getClass().getName().startsWith("com.teamdman.animus."));
            if (ritual instanceof RitualRegeneration) {
                row.related("magic-functional/bloodmagic:ritual_regeneration", "living-target-regeneration-and-lp-cost");
            }
            if (ritual instanceof RitualUnmaking) {
                row.related("ritual-variants/animus:ritual_unmaking", "native-enchantment-transfer-and-lp-cost");
            }
            if (ritual instanceof RitualModifierRemove) {
                row.related("ritual-variants/bloodarsenal:upgrade_remove", "native-modifier-removal-and-lp-cost");
            }
        }
    }

    private void bloodImperfectRituals() {
        for (ImperfectRitual ritual : BloodMagic.RITUAL_MANAGER.getImperfectRituals()) {
            String id = BloodMagic.RITUAL_MANAGER.getId(ritual);
            Entry row = entry("bloodmagic-imperfect-ritual", id, ritual,
                    "BloodMagic.RITUAL_MANAGER.getImperfectRituals");
            row.enabled = String.valueOf(BloodMagic.RITUAL_MANAGER.enabled(id, true));
            row.detail("enabled_source", "RitualManager.enabled(id,true)")
                    .detail("activation_lp", ritual.getActivationCost())
                    .detail("animus_implementation", ritual.getClass().getName().startsWith("com.teamdman.animus."));
        }
    }

    private void abyssalRituals() {
        int index = 0;
        for (NecronomiconRitual ritual : RitualRegistry.instance().getRituals()) {
            Entry row = entry("abyssalcraft-ritual", "registry-index-" + index++, ritual,
                    "RitualRegistry.instance.getRituals");
            row.enabled = "registered-conditional";
            row.detail("id_kind", "snapshot-position-no-native-id").detail("native_name", ritual.getUnlocalizedName())
                    .detail("book_type", ritual.getBookType()).detail("dimension", ritual.getDimension())
                    .detail("required_pe", ritual.getReqEnergy()).detail("sacrifice_required", ritual.requiresSacrifice())
                    .detail("unlock_condition", ritual.getUnlockCondition() == null
                            ? "none" : ritual.getUnlockCondition().getClass().getName());
            if (ritual instanceof NecronomiconCreationRitual) {
                ItemStack output = ((NecronomiconCreationRitual) ritual).getItem();
                row.detail("output", stack(output));
                if (ritual instanceof NecronomiconInfusionRitual && !output.func_190926_b()
                        && new ResourceLocation("abyssalcraft:abyore").equals(output.func_77973_b().getRegistryName())) {
                    row.related("summoning-altars/abyssalcraft:abyssalite", "this-output-infusion-selection-only");
                }
            }
            if (ritual instanceof NecronomiconBreedingRitual) {
                row.related("abyssal-life/abyssalcraft:ritual_breeding", "registered-breeding-ritual-functional-case");
            }
            if (ritual instanceof NecronomiconResurrectionRitual) {
                row.related("abyssal-life/abyssalcraft:ritual_resurrection", "registered-resurrection-ritual-functional-case");
            }
        }
    }

    private void packagedBlocks() {
        for (ResourceLocation id : ForgeRegistries.BLOCKS.getKeys()) {
            if (!"packagedauto".equals(id.func_110624_b()) && !"packagedavaritia".equals(id.func_110624_b())) continue;
            Block block = ForgeRegistries.BLOCKS.getValue(id);
            Entry row = entry("packaged-native-block", id.toString(), block, "ForgeRegistries.BLOCKS");
            row.enabled = "registered";
            if ("thelm.packagedauto.block.BlockPackager".equals(block.getClass().getName())
                    || "thelm.packagedauto.block.BlockUnpackager".equals(block.getClass().getName())) {
                row.related("technical-functional/packagedauto/package-roundtrip", "material-package-roundtrip-only");
            }
        }
    }

    private void forgeRecipeCensus() {
        Map<String, Integer> byMod = new TreeMap<>();
        for (IRecipe recipe : ForgeRegistries.RECIPES.getValuesCollection()) {
            ResourceLocation id = recipe.getRegistryName();
            if (id != null) byMod.merge(id.func_110624_b(), 1, Integer::sum);
        }
        for (Map.Entry<String, Integer> mod : byMod.entrySet()) {
            entry("forge-recipe-census", mod.getKey(), null, "ForgeRegistries.RECIPES")
                    .detail("registered_recipe_count", mod.getValue())
                    .detail("scope", "registered vanilla crafting recipes; functional structures are not inferred");
        }
    }

    private void save(Path destination, String expectedFile, String expectedHash) throws Exception {
        Path target = destination.toAbsolutePath();
        Files.createDirectories(target.getParent());
        Path temporary = Files.createTempFile(target.getParent(), target.getFileName().toString(), ".tmp");
        try {
            try (OutputStream output = Files.newOutputStream(temporary)) {
                XMLStreamWriter xml = XMLOutputFactory.newFactory().createXMLStreamWriter(output, "UTF-8");
                xml.writeStartDocument("UTF-8", "1.0");
                xml.writeStartElement("runtime-registry-audit");
                xml.writeAttribute("schema", "1");
                xml.writeAttribute("generated-at", Instant.now().toString());
                xml.writeAttribute("collector-complete", String.valueOf(errors.isEmpty()));
                xml.writeAttribute("scope", "explicit registries only; case relation does not imply execution or exhaustive coverage");
                xml.writeAttribute("expected-file", expectedFile);
                xml.writeAttribute("expected-sha256", expectedHash);
                xml.writeStartElement("expected-cases");
                xml.writeAttribute("count", String.valueOf(expected.size()));
                List<String> ids = new ArrayList<>(expected);
                Collections.sort(ids);
                for (String id : ids) {
                    xml.writeEmptyElement("case");
                    xml.writeAttribute("id", id);
                }
                xml.writeEndElement();
                xml.writeStartElement("collectors");
                for (Map.Entry<String, Integer> category : categoryCounts.entrySet()) {
                    xml.writeEmptyElement("collector");
                    xml.writeAttribute("id", category.getKey());
                    xml.writeAttribute("emitted", category.getValue().toString());
                    xml.writeAttribute("complete", String.valueOf(!errors.containsKey(category.getKey())));
                    if (errors.containsKey(category.getKey())) xml.writeAttribute("error", errors.get(category.getKey()));
                }
                xml.writeEndElement();
                xml.writeStartElement("entries");
                xml.writeAttribute("count", String.valueOf(entries.size()));
                Set<String> linked = new LinkedHashSet<>();
                for (Entry row : entries) {
                    xml.writeStartElement("entry");
                    xml.writeAttribute("category", row.category);
                    xml.writeAttribute("id", row.id);
                    xml.writeAttribute("implementation", row.implementation);
                    xml.writeAttribute("source", row.source);
                    xml.writeAttribute("enabled", row.enabled);
                    xml.writeAttribute("case-relation", row.cases.isEmpty() ? "unmapped" : "related-case-present");
                    for (Map.Entry<String, String> detail : row.details.entrySet()) {
                        xml.writeEmptyElement("detail");
                        xml.writeAttribute("name", detail.getKey());
                        xml.writeAttribute("value", detail.getValue());
                    }
                    for (Map.Entry<String, String> related : row.cases.entrySet()) {
                        xml.writeEmptyElement("related-case");
                        xml.writeAttribute("id", related.getKey());
                        xml.writeAttribute("relation", related.getValue());
                        linked.add(related.getKey());
                    }
                    xml.writeEndElement();
                }
                xml.writeEndElement();
                xml.writeStartElement("expected-cases-outside-mapped-registry-scope");
                for (String id : ids) {
                    if (linked.contains(id)) continue;
                    xml.writeEmptyElement("case");
                    xml.writeAttribute("id", id);
                }
                xml.writeEndElement();
                xml.writeEndElement();
                xml.writeEndDocument();
                xml.flush();
                xml.close();
            }
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}

