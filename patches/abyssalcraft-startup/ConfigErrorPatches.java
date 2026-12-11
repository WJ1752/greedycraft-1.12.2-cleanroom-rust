package greedycraft.abyssalcraft;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

/** Corrections to vendor control flow; recipes, worldgen values and entity previews remain intact. */
public final class ConfigErrorPatches implements Opcodes {
    private static final String SELF = "greedycraft/abyssalcraft/ConfigErrorPatches";
    private static final String MATH = "guichaguri/betterfps/transformers/MathTransformer";
    private static final String CONFIG = "guichaguri/betterfps/BetterFpsConfig";
    private static final String ALGORITHM = CONFIG + "$AlgorithmType";
    private static final String VILLAGE = "astrotibs/villagenames/config/village/VillageGeneratorConfigHandler";
    private static final String RECIPES = "org/dave/compactmachines3/miniaturization/MultiblockRecipes";
    private static final String FACTORY = "crazypants/enderio/base/config/recipes/RecipeFactory";
    private static final String ENTITY_PAGE = "vazkii/patchouli/client/book/page/PageEntity";
    private static final String ENTITY_UTIL = "vazkii/patchouli/common/util/EntityUtil";
    private static final String CREATOR = "L" + ENTITY_UTIL + "$EntityCreator;";
    private static final String LAZY = "gc112$getEntityCreator";

    private ConfigErrorPatches() {}

    static boolean handles(String name) {
        return "guichaguri.betterfps.transformers.MathTransformer".equals(name)
                || "astrotibs.villagenames.config.village.VillageGeneratorConfigHandler".equals(name)
                || "org.dave.compactmachines3.miniaturization.MultiblockRecipes".equals(name)
                || "crazypants.enderio.base.config.recipes.RecipeFactory".equals(name)
                || "vazkii.patchouli.client.book.page.PageEntity".equals(name);
    }

    static boolean patch(ClassNode type) {
        if (ENTITY_PAGE.equals(type.name)) return lazyEntities(type);
        boolean changed = false;
        for (MethodNode method : type.methods) {
            if (MATH.equals(type.name) && "patchMath".equals(method.name) && "([B)[B".equals(method.desc)) {
                changed |= vanillaMath(type.name, method);
            } else if (VILLAGE.equals(type.name)) {
                changed |= villageFields(type.name, method);
            } else if (RECIPES.equals(type.name) && "loadRecipes".equals(method.name)) {
                changed |= disabledRecipes(method);
            } else if (FACTORY.equals(type.name) && "copyCore".equals(method.name)
                    && "(Ljava/lang/String;Ljava/lang/String;)V".equals(method.desc)) {
                changed |= missingDocumentation(type.name, method);
            }
        }
        return changed;
    }

    private static boolean vanillaMath(String owner, MethodNode method) {
        LabelNode vanilla = null;
        AbstractInsnNode nullable = null;
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof JumpInsnNode && insn.getOpcode() == IF_ACMPEQ) return false;
            if (insn instanceof JumpInsnNode && insn.getOpcode() == IFNONNULL
                    && insn.getPrevious() instanceof VarInsnNode) nullable = insn.getPrevious();
            if (!(insn instanceof LdcInsnNode) || !"No algorithm for patching, Vanilla Algorithm will be used"
                    .equals(((LdcInsnNode) insn).cst)) continue;
            AbstractInsnNode log = insn.getPrevious();
            vanilla = new LabelNode();
            InsnList destination = new InsnList();
            destination.add(vanilla);
            destination.add(SupporterListPlugin.frame(new Object[] {owner, "[B", CONFIG, "java/lang/String"}, new Object[0]));
            method.instructions.insertBefore(log, destination);
            break;
        }
        if (nullable == null || vanilla == null) return false;
        InsnList guard = new InsnList();
        guard.add(new VarInsnNode(ALOAD, 2));
        guard.add(new FieldInsnNode(GETFIELD, CONFIG, "algorithm", "L" + ALGORITHM + ";"));
        guard.add(new FieldInsnNode(GETSTATIC, ALGORITHM, "VANILLA", "L" + ALGORITHM + ";"));
        guard.add(new JumpInsnNode(IF_ACMPEQ, vanilla));
        method.instructions.insertBefore(nullable, guard);
        return true;
    }

    private static boolean villageFields(String owner, MethodNode method) {
        FieldInsnNode assigned = null;
        boolean changed = false;
        for (AbstractInsnNode insn : method.instructions) {
            if (!(insn instanceof FieldInsnNode)) continue;
            FieldInsnNode field = (FieldInsnNode) insn;
            if (!owner.equals(field.owner) || !"Ljava/lang/String;".equals(field.desc)) continue;
            if (field.getOpcode() == PUTSTATIC) assigned = field;
            else if (field.getOpcode() == GETSTATIC && assigned != null
                    && (("componentModernJungleSmallHouse3_string".equals(assigned.name)
                            && "componentModernJungleSmallHouse4_string".equals(field.name))
                        || ("componentModernSwampHorribleSecret_string".equals(assigned.name)
                            && "componentModernSwampLargeHouse_string".equals(field.name)))) {
                field.name = assigned.name;
                changed = true;
            }
        }
        return changed;
    }

    private static boolean disabledRecipes(MethodNode method) {
        AbstractInsnNode first = null, last = null;
        JumpInsnNode loop = null;
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode) insn;
                if (SELF.equals(call.owner) && "enabledRecipe".equals(call.name)) return false;
                if ("com/google/gson/Gson".equals(call.owner) && "fromJson".equals(call.name)
                        && "(Lcom/google/gson/stream/JsonReader;Ljava/lang/reflect/Type;)Ljava/lang/Object;".equals(call.desc)) last = insn;
            }
            if (insn instanceof FieldInsnNode && "GSON".equals(((FieldInsnNode) insn).name)) first = insn;
            if (insn instanceof JumpInsnNode && insn.getOpcode() == GOTO && last == null) loop = (JumpInsnNode) insn;
            if (last != null) break;
        }
        if (first == null || last == null || loop == null) return false;
        InsnList read = new InsnList();
        read.add(new VarInsnNode(ALOAD, 4));
        read.add(new MethodInsnNode(INVOKESTATIC, SELF, "enabledRecipe", "(Ljava/io/InputStream;)Lcom/google/gson/JsonElement;", false));
        read.add(new VarInsnNode(ASTORE, 5));
        read.add(new VarInsnNode(ALOAD, 5));
        read.add(new JumpInsnNode(IFNULL, loop.label));
        read.add(first.clone(null));
        read.add(new VarInsnNode(ALOAD, 5));
        read.add(new LdcInsnNode(org.objectweb.asm.Type.getObjectType("org/dave/compactmachines3/miniaturization/MultiblockRecipe")));
        read.add(new MethodInsnNode(INVOKEVIRTUAL, "com/google/gson/Gson", "fromJson",
                "(Lcom/google/gson/JsonElement;Ljava/lang/reflect/Type;)Ljava/lang/Object;", false));
        method.instructions.insertBefore(first, read);
        for (AbstractInsnNode insn = first; ; ) {
            AbstractInsnNode next = insn.getNext();
            method.instructions.remove(insn);
            if (insn == last) break;
            insn = next;
        }
        return true;
    }

    /** The vendor reports its intentional disabled-null result as an error in the caller. */
    public static JsonElement enabledRecipe(InputStream input) {
        JsonElement data = new JsonParser().parse(new InputStreamReader(input, StandardCharsets.UTF_8));
        if (data.isJsonObject() && data.getAsJsonObject().has("disabled")
                && data.getAsJsonObject().get("disabled").getAsBoolean()) return null;
        return data;
    }

    private static boolean missingDocumentation(String owner, MethodNode method) {
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof LdcInsnNode && "recipes/conduits-gas.pdf".equals(((LdcInsnNode) insn).cst)) return false;
        }
        // This documentation asset is absent from every installed JAR. Keep the gas XML recipes.
        LabelNode present = new LabelNode();
        InsnList guard = new InsnList();
        guard.add(new LdcInsnNode("recipes/conduits-gas.pdf"));
        guard.add(new VarInsnNode(ALOAD, 1));
        guard.add(new MethodInsnNode(INVOKEVIRTUAL, "java/lang/String", "equals", "(Ljava/lang/Object;)Z", false));
        guard.add(new JumpInsnNode(IFEQ, present));
        guard.add(new InsnNode(RETURN));
        guard.add(present);
        guard.add(SupporterListPlugin.frame(new Object[] {owner, "java/lang/String", "java/lang/String"}, new Object[0]));
        method.instructions.insert(guard);
        return true;
    }

    private static boolean lazyEntities(ClassNode type) {
        MethodNode build = null, load = null;
        for (MethodNode method : type.methods) {
            if (LAZY.equals(method.name)) return false;
            if ("build".equals(method.name)) build = method;
            if ("loadEntity".equals(method.name) && "(Lnet/minecraft/world/World;)V".equals(method.desc)) load = method;
        }
        if (build == null || load == null) return false;
        MethodInsnNode create = null;
        FieldInsnNode get = null;
        for (AbstractInsnNode insn : build.instructions) {
            if (insn instanceof MethodInsnNode && ENTITY_UTIL.equals(((MethodInsnNode) insn).owner)
                    && "loadEntity".equals(((MethodInsnNode) insn).name)) create = (MethodInsnNode) insn;
        }
        for (AbstractInsnNode insn : load.instructions) {
            if (insn instanceof FieldInsnNode && "creator".equals(((FieldInsnNode) insn).name)
                    && insn.getOpcode() == GETFIELD) get = (FieldInsnNode) insn;
        }
        if (create == null || get == null) return false;
        InsnList defer = new InsnList();
        defer.add(new InsnNode(POP));
        defer.add(new InsnNode(ACONST_NULL));
        build.instructions.insertBefore(create, defer);
        build.instructions.remove(create);
        load.instructions.set(get, new MethodInsnNode(INVOKESPECIAL, type.name, LAZY, "()" + CREATOR, false));
        MethodNode lazy = new MethodNode(ACC_PRIVATE | ACC_SYNTHETIC, LAZY, "()" + CREATOR, null, null);
        LabelNode ready = new LabelNode();
        lazy.instructions.add(new VarInsnNode(ALOAD, 0));
        lazy.instructions.add(new FieldInsnNode(GETFIELD, type.name, "creator", CREATOR));
        lazy.instructions.add(new JumpInsnNode(IFNONNULL, ready));
        lazy.instructions.add(new VarInsnNode(ALOAD, 0));
        lazy.instructions.add(new VarInsnNode(ALOAD, 0));
        lazy.instructions.add(new FieldInsnNode(GETFIELD, type.name, "entityId", "Ljava/lang/String;"));
        lazy.instructions.add(new MethodInsnNode(INVOKESTATIC, ENTITY_UTIL, "loadEntity", "(Ljava/lang/String;)" + CREATOR, false));
        lazy.instructions.add(new FieldInsnNode(PUTFIELD, type.name, "creator", CREATOR));
        lazy.instructions.add(ready);
        lazy.instructions.add(SupporterListPlugin.frame(new Object[] {type.name}, new Object[0]));
        lazy.instructions.add(new VarInsnNode(ALOAD, 0));
        lazy.instructions.add(new FieldInsnNode(GETFIELD, type.name, "creator", CREATOR));
        lazy.instructions.add(new InsnNode(ARETURN));
        type.methods.add(lazy);
        return true;
    }
}
