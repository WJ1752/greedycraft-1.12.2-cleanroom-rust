package greedycraft.foamfix;

import java.util.Collections;
import java.util.Iterator;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

import pl.asie.foamfix.FoamFix;
import pl.asie.foamfix.coremod.patches.jei.SearchTreeJEIPatchGlue;
import pl.asie.foamfix.shared.FoamFixShared;
import pl.asie.patchy.TransformerFunction;

/** Reuse the installed JEI creative search adapter during Forge registry remaps. */
public final class CreativeSearchReuse implements TransformerFunction<ClassNode>, Opcodes {
    private static final String HOOK = "greedycraft/foamfix/CreativeSearchReuse";
    private static final String TREE = "net/minecraft/client/util/SearchTree";
    private static final String MANAGER = "net/minecraft/client/util/SearchTreeManager";
    private static final String KEY = "L" + MANAGER + "$Key;";
    private static final String ITEMS = "pl.asie.foamfix.client.jei.SearchTreeJEIItems";

    private static boolean delegated(Object tree) {
        return tree != null && ITEMS.equals(tree.getClass().getName());
    }

    public static Object selectItemTree(Object vanilla, Object installed) {
        if (delegated(installed) && FoamFixShared.config.clJeiCreativeSearch
                && SearchTreeJEIPatchGlue.src != null && SearchTreeJEIPatchGlue.isValid()) {
            FoamFix.getLogger().debug("Reusing the active JEI creative search tree");
            return installed;
        }
        return vanilla;
    }

    public static Iterator<?> itemVariants(Iterator<?> vanilla, Object selectedTree) {
        return delegated(selectedTree) ? Collections.emptyIterator() : vanilla;
    }

    @Override
    public ClassNode apply(ClassNode minecraft) {
        for (MethodNode method : minecraft.methods) {
            boolean srg = method.name.equals("func_193986_ar");
            if (!method.desc.equals("()V") || !(srg || method.name.equals("populateSearchTreeManager"))) continue;
            MethodInsnNode allocation = null;
            MethodInsnNode iteration = null;
            for (AbstractInsnNode insn : method.instructions.toArray()) {
                if (!(insn instanceof MethodInsnNode)) continue;
                MethodInsnNode call = (MethodInsnNode) insn;
                if (allocation == null && TREE.equals(call.owner) && "<init>".equals(call.name)) allocation = call;
                if ("iterator".equals(call.name) && "net/minecraft/util/registry/RegistryNamespaced".equals(call.owner)) {
                    if (iteration != null) return minecraft;
                    iteration = call;
                }
            }
            if (allocation == null || iteration == null) return minecraft;
            AbstractInsnNode store = allocation.getNext();
            while (store != null && store.getOpcode() < 0) store = store.getNext();
            if (!(store instanceof VarInsnNode) || store.getOpcode() != ASTORE
                    || method.instructions.indexOf(store) >= method.instructions.indexOf(iteration)) return minecraft;
            int treeSlot = ((VarInsnNode) store).var;

            // Leave the vanilla tree on the stack as the fallback. Query the same
            // manager that FoamFix patches. Recipe and third-party keys keep their usual lifecycle.
            InsnList select = new InsnList();
            select.add(new VarInsnNode(ALOAD, 0));
            select.add(new FieldInsnNode(GETSTATIC, MANAGER, srg ? "field_194011_a" : "ITEMS", KEY));
            select.add(new MethodInsnNode(INVOKEVIRTUAL, minecraft.name, srg ? "func_193987_a" : "getSearchTree",
                    "(" + KEY + ")Lnet/minecraft/client/util/ISearchTree;", false));
            select.add(new MethodInsnNode(INVOKESTATIC, HOOK, "selectItemTree",
                    "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;", false));
            select.add(new TypeInsnNode(CHECKCAST, TREE));
            method.instructions.insertBefore(store, select);
            InsnList filter = new InsnList();
            filter.add(new VarInsnNode(ALOAD, treeSlot));
            filter.add(new MethodInsnNode(INVOKESTATIC, HOOK, "itemVariants",
                    "(Ljava/util/Iterator;Ljava/lang/Object;)Ljava/util/Iterator;", false));
            method.instructions.insert(iteration, filter);
            break;
        }
        return minecraft;
    }
}
