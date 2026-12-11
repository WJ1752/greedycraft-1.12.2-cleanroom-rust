package greedycraft.resourcefastpath;

import net.minecraft.launchwrapper.IClassTransformer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

/** Adds reload-scoped file existence memoization and the optional STB image path. */
public final class ResourceFastpathExtraTransformer implements IClassTransformer, Opcodes {
    private static final String INDEX = "greedycraft/resourcefastpath/ResourcePathIndex";
    private static final String IMAGE = "greedycraft/resourcefastpath/StbPngDecoder";
    private static final String HELPER = "greedycraft/resourcefastpath/StartupFastHelper";

    @Override public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null) return null;
        String target = transformedName == null ? name : transformedName;
        if (target.equals("slimeknights.tconstruct.library.client.model.ModifierModelLoader")) return patchModifierLoader(bytes);
        if (target.equals("net.optifine.shaders.Shaders")) return patchShaderSwitch(bytes);
        if (target.equals("com.lothrazar.cyclicmagic.util.UtilPlayerInventoryFilestorage")) return patchCyclicFirstJoin(bytes);
        if (target.equals("xyz.tcreopargh.memorycleaner.Events")) return patchMemoryCleanerJoin(bytes);
        if (target.equals("net.minecraftforge.fml.client.FMLClientHandler")) return patchStartupComplete(bytes);
        if (target.equals("net.minecraft.client.util.SearchTree") || target.equals("cgw")) return patchLazySearchTree(bytes);
        if (target.equals("net.minecraft.util.text.TextFormatting") || target.equals("a")
                || target.equals("crafttweaker.mc1120.events.ClientEventHandler")
                || target.equals("crafttweaker.api.util.IngredientMap")
                || target.equals("com.sosnitzka.taiga.traits.TraitWhirl")
                || target.equals("c4.conarm.integrations.tinkertoolleveling.ModArmorLeveling")
                || target.equals("net.optifine.util.ResUtils")
                || target.equals("slimeknights.tconstruct.smeltery.TinkerSmeltery")) return patchWave14(bytes, target);
        if (target.equals("com.teamacronymcoders.base.util.files.DirectoryResourcePack")
                || target.equals("lumien.resourceloader.loader.NormalResourceLoader"))
            return patchPack(bytes, target);
        if (target.equals("net.minecraft.client.resources.SimpleReloadableResourceManager") || target.equals("cev"))
            return patchReload(bytes);
        if (target.equals("net.minecraft.client.renderer.texture.TextureUtil") || target.equals("cdt"))
            return patchTexture(bytes);
        if (target.equals("net.minecraft.client.resources.FolderResourcePack") || target.equals("cek")
                || target.equals("net.minecraft.client.resources.DefaultResourcePack") || target.equals("ceg"))
            return patchPack(bytes, target);
        if (target.equals("net.minecraft.client.Minecraft") || target.equals("bib")) return patchSearchTree(bytes);
        if (target.equals("vazkii.quark.management.feature.RightClickAddToShulkerBox")) return patchQuarkShulker(bytes);
        if (target.equals("net.ilexiconn.llibrary.client.ClientProxy")) return patchLLibrary(bytes);
        if (target.equals("mods.Hileb.optirefine.optifine.resources.ForgeResourcePacks")) return patchDefiningPack(bytes);
        if (target.equals("codechicken.lib.model.loader.blockstate.CCBlockStateLoader"))
            return patchFactories(bytes, "cc_blockstates/_factories.json");
        if (target.equals("morph.avaritia.recipe.AvaritiaRecipeManager"))
            return patchFactories(bytes, "avaritia_recipes/_factories.json");
        if (target.equals("pl.asie.foamfix.client.deduplicator.Deduplicator")) return patchStartupGuard(bytes, false);
        if (target.equals("com.enderio.core.common.tweaks.BottleFluidCapability$BottleTweak")) return patchStartupGuard(bytes, true);
        if (target.equals("knightminer.tcomplement.library.TCompRegistry")) return patchOvenHidden(bytes);
        return bytes;
    }

    private static boolean matches(String name, String... names) {
        for (String candidate : names) if (name.equals(candidate)) return true;
        return false;
    }
    private static byte[] patchCyclicFirstJoin(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes); ClassNode type = new ClassNode(); reader.accept(type, ClassReader.EXPAND_FRAMES);
        MethodInsnNode matched = null; MethodNode owner = null;
        for (MethodNode method : type.methods) if (method.name.equals("loadPlayerInventory")
                && method.desc.equals("(Lnet/minecraft/entity/player/EntityPlayer;Ljava/io/File;)V")) {
            for (AbstractInsnNode insn : method.instructions.toArray()) if (insn instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode) insn;
                if (call.getOpcode() != INVOKEVIRTUAL || !call.owner.equals("com/lothrazar/cyclicmagic/ModLogger")
                        || !call.name.equals("error") || !call.desc.equals("(Ljava/lang/String;)V")) continue;
                int count = 0;
                for (AbstractInsnNode before = call.getPrevious(); before != null && count < 12; before = before.getPrevious()) {
                    if (before instanceof LabelNode || before instanceof JumpInsnNode || before instanceof TableSwitchInsnNode
                            || before instanceof LookupSwitchInsnNode || before.getOpcode() == ATHROW
                            || before.getOpcode() >= IRETURN && before.getOpcode() <= RETURN) break;
                    if (before.getOpcode() < 0) continue;
                    count++;
                    if (before instanceof LdcInsnNode && "Data not found for ".equals(((LdcInsnNode) before).cst)) {
                        if (matched != null) return bytes; // Unexpected ambiguity: preserve the original class.
                        matched = call; owner = method; break;
                    }
                }
            }
        }
        if (matched == null) return bytes;
        InsnList arguments = new InsnList(); arguments.add(new InsnNode(ICONST_0));
        arguments.add(new TypeInsnNode(ANEWARRAY, "java/lang/Object")); owner.instructions.insertBefore(matched, arguments);
        matched.name = "info"; matched.desc = "(Ljava/lang/String;[Ljava/lang/Object;)V";
        return write(reader, type);
    }
    private static byte[] patchMemoryCleanerJoin(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes); ClassNode type = new ClassNode(); reader.accept(type, ClassReader.EXPAND_FRAMES);
        for (MethodNode method : type.methods) if (method.name.equals("onPlayerLogin")
                && method.desc.equals("(Lnet/minecraftforge/event/entity/EntityJoinWorldEvent;)V")
                && (method.access & (ACC_STATIC | ACC_ABSTRACT | ACC_NATIVE)) == ACC_STATIC && !hasHelperHook(method)) {
            LabelNode proceed = new LabelNode(); InsnList guard = new InsnList();
            guard.add(new VarInsnNode(ALOAD, 0)); guard.add(helper("handleMemoryCleanerJoinWorld", "(Ljava/lang/Object;)Z"));
            guard.add(new JumpInsnNode(IFEQ, proceed)); guard.add(new InsnNode(RETURN));
            guard.add(proceed); guard.add(frame(new Object[] {"net/minecraftforge/event/entity/EntityJoinWorldEvent"}));
            method.instructions.insert(guard); return write(reader, type);
        }
        return bytes;
    }
    private static byte[] patchStartupComplete(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes); ClassNode type = new ClassNode(); reader.accept(type, ClassReader.EXPAND_FRAMES);
        boolean changed = false;
        for (MethodNode method : type.methods) if (method.name.equals("finishMinecraftLoading") && method.desc.equals("()V")
                && (method.access & (ACC_STATIC | ACC_ABSTRACT | ACC_NATIVE)) == 0 && !hasHelperHook(method)) {
            for (AbstractInsnNode insn : method.instructions.toArray()) if (insn.getOpcode() == RETURN) {
                method.instructions.insertBefore(insn, helper("onStartupComplete", "()V")); changed = true;
            }
        }
        return changed ? write(reader, type) : bytes;
    }
    private static MethodInsnNode helper(String name, String desc) {
        return new MethodInsnNode(INVOKESTATIC, HELPER, name, desc, false);
    }
    private static FrameNode frame(Object[] locals) { return new FrameNode(F_NEW, locals.length, locals, 0, null); }
    private static byte[] write(ClassReader reader, ClassNode type) {
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS); type.accept(writer); return writer.toByteArray();
    }
    private static byte[] patchLazySearchTree(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes); ClassNode type = new ClassNode(); reader.accept(type, ClassReader.EXPAND_FRAMES);
        MethodNode recalculate = null;
        for (MethodNode method : type.methods) if (method.desc.equals("()V")
                && matches(method.name, "func_194040_a", "recalculate", "a")) recalculate = method;
        if (recalculate == null) return bytes;
        boolean changed = false;
        for (MethodNode method : type.methods) {
            if (hasHelperHook(method) || (method.access & (ACC_STATIC | ACC_NATIVE | ACC_ABSTRACT)) != 0) continue;
            if (method == recalculate) {
                LabelNode proceed = new LabelNode(); InsnList guard = new InsnList();
                guard.add(new VarInsnNode(ALOAD, 0)); guard.add(helper("deferSearchTreeRecalculate", "(Ljava/lang/Object;)Z"));
                guard.add(new JumpInsnNode(IFEQ, proceed)); guard.add(new InsnNode(RETURN));
                guard.add(proceed); guard.add(frame(new Object[] {type.name})); method.instructions.insert(guard); changed = true;
            } else if (method.desc.equals("(Ljava/lang/Object;)V") && matches(method.name, "func_194043_a", "add", "a")) {
                for (AbstractInsnNode insn : method.instructions.toArray()) if (insn instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) insn;
                    if (call.getOpcode() != INVOKESPECIAL || !call.owner.equals(type.name)
                            || !call.desc.equals("(Ljava/lang/Object;)V") || !matches(call.name, "func_194042_b", "index", "b")) continue;
                    AbstractInsnNode item = previousCode(call), tree = previousCode(item);
                    if (!(item instanceof VarInsnNode) || item.getOpcode() != ALOAD || ((VarInsnNode) item).var != 1
                            || !(tree instanceof VarInsnNode) || tree.getOpcode() != ALOAD || ((VarInsnNode) tree).var != 0) continue;
                    LabelNode skip = new LabelNode(); InsnList guard = new InsnList();
                    guard.add(new VarInsnNode(ALOAD, 0)); guard.add(helper("deferSearchTreeIndex", "(Ljava/lang/Object;)Z"));
                    guard.add(new JumpInsnNode(IFNE, skip)); method.instructions.insertBefore(tree, guard);
                    InsnList end = new InsnList(); end.add(skip); end.add(frame(new Object[] {type.name, "java/lang/Object"}));
                    method.instructions.insert(call, end); changed = true; break;
                }
            } else if (method.desc.equals("(Ljava/lang/String;)Ljava/util/List;")
                    && matches(method.name, "func_194038_a", "search", "a")) {
                LabelNode start = new LabelNode(), end = new LabelNode(), failed = new LabelNode(), proceed = new LabelNode();
                Object[] locals = {type.name, "java/lang/String"}; InsnList guard = new InsnList();
                guard.add(new VarInsnNode(ALOAD, 0)); guard.add(helper("beginSearchTreeBuild", "(Ljava/lang/Object;)Z"));
                guard.add(new JumpInsnNode(IFEQ, proceed)); guard.add(start);
                guard.add(new VarInsnNode(ALOAD, 0)); guard.add(new MethodInsnNode(INVOKEVIRTUAL, type.name, recalculate.name, "()V", false));
                guard.add(end); guard.add(new VarInsnNode(ALOAD, 0)); guard.add(helper("finishSearchTreeBuild", "(Ljava/lang/Object;)V"));
                guard.add(new JumpInsnNode(GOTO, proceed)); guard.add(failed);
                guard.add(new FrameNode(F_NEW, locals.length, locals, 1, new Object[] {"java/lang/Throwable"}));
                guard.add(new VarInsnNode(ALOAD, 0)); guard.add(helper("abortSearchTreeBuild", "(Ljava/lang/Object;)V"));
                guard.add(new InsnNode(ATHROW)); guard.add(proceed); guard.add(frame(locals));
                method.instructions.insert(guard); method.tryCatchBlocks.add(0, new TryCatchBlockNode(start, end, failed, null)); changed = true;
            }
        }
        return changed ? write(reader, type) : bytes;
    }
    private static AbstractInsnNode previousCode(AbstractInsnNode node) {
        do { node = node.getPrevious(); } while (node != null && node.getOpcode() < 0);
        return node;
    }
    private static byte[] patchWave14(byte[] bytes, String target) {
        ClassReader reader = new ClassReader(bytes); ClassNode type = new ClassNode(); reader.accept(type, ClassReader.EXPAND_FRAMES);
        boolean changed = false; MethodNode original = null;
        for (MethodNode method : type.methods) {
            if (hasHelperHook(method) || (method.access & (ACC_ABSTRACT | ACC_NATIVE)) != 0) continue;
            if (target.equals("crafttweaker.api.util.IngredientMap")) {
                if (matches(method.name, "register", "unregister")) {
                    method.instructions.insert(helper("invalidateCraftTweakerTooltips", "()V")); changed = true;
                }
                continue;
            }
            String hook = null, desc = null; int count = 0, result = ARETURN;
            if (matches(target, "net.minecraft.util.text.TextFormatting", "a")
                    && matches(method.name, "func_110646_a", "getTextWithoutFormattingCodes", "a")
                    && method.desc.equals("(Ljava/lang/String;)Ljava/lang/String;") && (method.access & ACC_STATIC) != 0) {
                hook = "stripFormattingCodes"; desc = method.desc; count = 1;
            } else if (target.equals("net.optifine.util.ResUtils") && method.name.equals("collectFilesZIP")
                    && method.desc.equals("(Ljava/io/File;[Ljava/lang/String;[Ljava/lang/String;)[Ljava/lang/String;") && (method.access & ACC_STATIC) != 0) {
                hook = "collectFilesZip"; desc = method.desc; count = 3;
            } else if (target.equals("slimeknights.tconstruct.smeltery.TinkerSmeltery") && method.name.equals("ingredientMatches")
                    && method.desc.equals("(Lnet/minecraft/item/crafting/Ingredient;Lnet/minecraft/item/ItemStack;)Z") && (method.access & ACC_STATIC) != 0) {
                original = new MethodNode(ASM5, ACC_PRIVATE | ACC_STATIC | ACC_SYNTHETIC, "gc112$ingredientMatchesOriginal", method.desc, null, null);
                method.accept(original); original.name = "gc112$ingredientMatchesOriginal"; original.access = ACC_PRIVATE | ACC_STATIC | ACC_SYNTHETIC;
                hook = "tinkerIngredientMatches"; desc = "(Ljava/lang/Object;Ljava/lang/Object;)Z"; count = 2; result = IRETURN;
            }
            if (hook != null) {
                method.instructions.clear(); method.tryCatchBlocks.clear(); method.localVariables = null;
                for (int i = 0; i < count; i++) method.instructions.add(new VarInsnNode(ALOAD, i));
                method.instructions.add(helper(hook, desc)); method.instructions.add(new InsnNode(result)); method.maxLocals = count; changed = true;
            } else if (method.desc.equals("(Lnet/minecraftforge/event/entity/player/ItemTooltipEvent;)V")
                    && (method.access & ACC_STATIC) == 0 && (target.equals("crafttweaker.mc1120.events.ClientEventHandler")
                    ? method.name.equals("onItemTooltip") : target.equals("com.sosnitzka.taiga.traits.TraitWhirl")
                    ? method.name.equals("onItemTooltip") : target.equals("c4.conarm.integrations.tinkertoolleveling.ModArmorLeveling") && method.name.equals("onTooltip"))) {
                LabelNode proceed = new LabelNode(); InsnList guard = new InsnList();
                guard.add(new VarInsnNode(ALOAD, 1)); guard.add(new MethodInsnNode(INVOKEVIRTUAL,
                        "net/minecraftforge/event/entity/player/ItemTooltipEvent", "getItemStack", "()Lnet/minecraft/item/ItemStack;", false));
                guard.add(helper(target.startsWith("crafttweaker.") ? "mayHaveCraftTweakerTooltip" : "hasItemStackTag", "(Ljava/lang/Object;)Z"));
                guard.add(new JumpInsnNode(IFNE, proceed)); guard.add(new InsnNode(RETURN)); guard.add(proceed);
                guard.add(frame(new Object[] {type.name, "net/minecraftforge/event/entity/player/ItemTooltipEvent"}));
                method.instructions.insert(guard); changed = true;
            }
        }
        if (original != null) type.methods.add(original);
        return changed ? write(reader, type) : bytes;
    }

    private static byte[] patchStartupGuard(byte[] bytes, boolean bottle) {
        ClassReader reader = new ClassReader(bytes); ClassNode type = new ClassNode();
        reader.accept(type, ClassReader.EXPAND_FRAMES);
        String name = bottle ? "attachCapabilities" : "deduplicateObject";
        String desc = bottle ? "(Lnet/minecraftforge/event/AttachCapabilitiesEvent;)V" : "(Ljava/lang/Object;I)Ljava/lang/Object;";
        for (MethodNode method : type.methods) if (method.name.equals(name) && method.desc.equals(desc)
                && (method.access & (ACC_STATIC | ACC_ABSTRACT | ACC_NATIVE)) == 0 && !hasHelperHook(method)) {
            LabelNode proceed = new LabelNode(); InsnList guard = new InsnList();
            guard.add(new VarInsnNode(ALOAD, 1));
            if (bottle) guard.add(new MethodInsnNode(INVOKEVIRTUAL, "net/minecraftforge/event/AttachCapabilitiesEvent",
                    "getObject", "()Ljava/lang/Object;", false));
            guard.add(new MethodInsnNode(INVOKESTATIC, HELPER,
                    bottle ? "isVanillaBottleOrPotionStack" : "skipFoamFixDeduplicate", "(Ljava/lang/Object;)Z", false));
            guard.add(new JumpInsnNode(bottle ? IFNE : IFEQ, proceed));
            if (!bottle) guard.add(new VarInsnNode(ALOAD, 1));
            guard.add(new InsnNode(bottle ? RETURN : ARETURN)); guard.add(proceed);
            Object[] locals = bottle ? new Object[] {type.name, "net/minecraftforge/event/AttachCapabilitiesEvent"}
                    : new Object[] {type.name, "java/lang/Object", INTEGER};
            guard.add(new FrameNode(F_NEW, locals.length, locals, 0, null));
            method.instructions.insert(guard);
            ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS); type.accept(writer); return writer.toByteArray();
        }
        return bytes;
    }

    private static byte[] patchOvenHidden(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes); ClassNode type = new ClassNode();
        reader.accept(type, ClassReader.EXPAND_FRAMES);
        for (MethodNode method : type.methods) if (method.name.equals("isOvenHidden")
                && method.desc.equals("(Lslimeknights/tconstruct/library/smeltery/MeltingRecipe;)Z")
                && (method.access & ACC_STATIC) != 0 && !hasHelperHook(method)) {
            method.instructions.clear(); method.tryCatchBlocks.clear(); method.localVariables = null;
            method.instructions.add(new VarInsnNode(ALOAD, 0));
            method.instructions.add(new FieldInsnNode(GETSTATIC, type.name, "highOvenOverrides", "Ljava/util/List;"));
            method.instructions.add(new MethodInsnNode(INVOKESTATIC, HELPER, "isOvenHidden",
                    "(Ljava/lang/Object;Ljava/util/List;)Z", false));
            method.instructions.add(new InsnNode(IRETURN)); method.maxLocals = 1;
            ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS); type.accept(writer); return writer.toByteArray();
        }
        return bytes;
    }

    private static byte[] patchDefiningPack(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes); ClassNode type = new ClassNode();
        reader.accept(type, ClassReader.EXPAND_FRAMES);
        for (MethodNode method : type.methods) if (method.name.equals("findDefiningPack")
                && (method.desc.equals("(Lnet/minecraft/util/ResourceLocation;)Lnet/minecraft/client/resources/IResourcePack;")
                || method.desc.equals("(Lnf;)Lceq;")) && (method.access & ACC_STATIC) != 0 && !hasHelperHook(method)) {
            method.instructions.clear(); method.tryCatchBlocks.clear(); method.localVariables = null;
            method.instructions.add(new VarInsnNode(ALOAD, 0));
            method.instructions.add(new MethodInsnNode(INVOKESTATIC, type.name, "activePacks", "()Ljava/util/List;", false));
            method.instructions.add(new MethodInsnNode(INVOKESTATIC, HELPER, "findDefiningPack", "(Ljava/lang/Object;Ljava/util/List;)Ljava/lang/Object;", false));
            method.instructions.add(new TypeInsnNode(CHECKCAST, Type.getReturnType(method.desc).getInternalName()));
            method.instructions.add(new InsnNode(ARETURN)); method.maxLocals = 1;
            ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS); type.accept(writer); return writer.toByteArray();
        }
        return bytes;
    }

    private static byte[] patchFactories(byte[] bytes, String path) {
        ClassReader reader = new ClassReader(bytes); ClassNode type = new ClassNode();
        reader.accept(type, ClassReader.EXPAND_FRAMES);
        for (MethodNode method : type.methods) if (method.name.equals("loadFactories")
                && method.desc.equals("(Lnet/minecraftforge/fml/common/ModContainer;)V")
                && (method.access & ACC_STATIC) != 0 && !hasHelperHook(method)) {
            LabelNode proceed = new LabelNode(); InsnList guard = new InsnList();
            guard.add(new VarInsnNode(ALOAD, 0)); guard.add(new LdcInsnNode(path));
            guard.add(new MethodInsnNode(INVOKESTATIC, HELPER, "skipFactoryScan", "(Ljava/lang/Object;Ljava/lang/String;)Z", false));
            guard.add(new JumpInsnNode(IFEQ, proceed)); guard.add(new InsnNode(RETURN)); guard.add(proceed);
            guard.add(new FrameNode(F_NEW, 1, new Object[] {"net/minecraftforge/fml/common/ModContainer"}, 0, null));
            method.instructions.insert(guard);
            ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS); type.accept(writer); return writer.toByteArray();
        }
        return bytes;
    }

    private static byte[] patchPack(byte[] bytes, String target) {
        ClassReader reader = new ClassReader(bytes); ClassNode type = new ClassNode();
        reader.accept(type, ClassReader.EXPAND_FRAMES);
        boolean directory = target.contains("DirectoryResourcePack") || target.contains("FolderResourcePack") || target.equals("cek");
        String expected = directory ? "(Ljava/lang/String;)Z" : null;
        boolean changed = false;
        for (MethodNode method : type.methods) {
            if ((target.equals("net.minecraft.client.resources.FolderResourcePack") || target.equals("cek"))
                    && matches(method.name, "func_191385_d", "getFile", "d")
                    && method.desc.equals("(Ljava/lang/String;)Ljava/io/File;") && !hasIndexHook(method)) {
                LabelNode miss = new LabelNode(); InsnList guard = new InsnList();
                guard.add(new VarInsnNode(ALOAD, 0)); guard.add(new VarInsnNode(ALOAD, 1));
                guard.add(new MethodInsnNode(INVOKESTATIC, INDEX, "lookupFolderFile", "(Ljava/lang/Object;Ljava/lang/String;)Ljava/io/File;", false));
                guard.add(new InsnNode(DUP)); guard.add(new FieldInsnNode(GETSTATIC, INDEX, "UNINDEXED_FILE", "Ljava/io/File;"));
                guard.add(new JumpInsnNode(IF_ACMPEQ, miss)); guard.add(new InsnNode(ARETURN)); guard.add(miss);
                guard.add(new FrameNode(F_NEW, 2, new Object[] {type.name, "java/lang/String"}, 1, new Object[] {"java/io/File"}));
                guard.add(new InsnNode(POP)); method.instructions.insert(guard); changed = true; continue;
            }
            boolean descriptorMatches = directory ? method.desc.equals(expected)
                    : method.desc.equals("(Lnet/minecraft/util/ResourceLocation;)Z") || method.desc.equals("(Lnf;)Z");
            if (!descriptorMatches || (method.access & (ACC_STATIC | ACC_ABSTRACT | ACC_NATIVE)) != 0) continue;
            if (directory ? !(method.name.equals("func_110593_b") || method.name.equals("hasResourceName") || method.name.equals("b"))
                    : !(method.name.equals("func_110589_b") || method.name.equals("resourceExists") || method.name.equals("b"))) continue;
            if (method.instructions.size() == 0 || hasIndexHook(method)) continue;
            for (AbstractInsnNode insn : method.instructions.toArray()) if (insn.getOpcode() == IRETURN) {
                InsnList memo = new InsnList(); memo.add(new InsnNode(DUP)); memo.add(new VarInsnNode(ALOAD, 0));
                memo.add(new VarInsnNode(ALOAD, 1));
                memo.add(new MethodInsnNode(INVOKESTATIC, INDEX, "remember", "(ZLjava/lang/Object;Ljava/lang/Object;)V", false));
                method.instructions.insertBefore(insn, memo);
            }
            LabelNode miss = new LabelNode(); InsnList prefix = new InsnList();
            prefix.add(new VarInsnNode(ALOAD, 0)); prefix.add(new VarInsnNode(ALOAD, 1));
            prefix.add(new MethodInsnNode(INVOKESTATIC, INDEX, "lookup", "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Boolean;", false));
            prefix.add(new InsnNode(DUP)); prefix.add(new JumpInsnNode(IFNULL, miss));
            prefix.add(new MethodInsnNode(INVOKEVIRTUAL, "java/lang/Boolean", "booleanValue", "()Z", false));
            prefix.add(new InsnNode(IRETURN)); prefix.add(miss);
            String argument = Type.getArgumentTypes(method.desc)[0].getInternalName();
            // Vanilla drops dead parameter locals at its final branch merge. The
            // return memoization makes those locals live again; retain them in frames.
            for (AbstractInsnNode insn : method.instructions) if (insn instanceof FrameNode) {
                FrameNode existing = (FrameNode) insn;
                while (existing.local.size() < 2) existing.local.add(TOP);
                existing.local.set(0, type.name); existing.local.set(1, argument);
            }
            prefix.add(new FrameNode(F_NEW, 2, new Object[] {type.name, argument}, 1, new Object[] {"java/lang/Boolean"}));
            prefix.add(new InsnNode(POP)); method.instructions.insert(prefix);
            changed = true;
        }
        if (!changed) return bytes; ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS); type.accept(writer); return writer.toByteArray();
    }

    private static byte[] patchSearchTree(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes); ClassNode type = new ClassNode(); reader.accept(type, ClassReader.EXPAND_FRAMES);
        for (MethodNode method : type.methods) {
            if (!(method.name.equals("ar") || method.name.equals("func_193986_ar") || method.name.equals("populateSearchTreeManager"))
                    || !method.desc.equals("()V") || hasHelperHook(method)) continue;
            AbstractInsnNode firstStore = null, secondNew = null; int news = 0;
            for (AbstractInsnNode insn : method.instructions) {
                if (insn instanceof TypeInsnNode && insn.getOpcode() == NEW && isSearchTree(((TypeInsnNode) insn).desc)) news++;
                if (news == 1 && insn instanceof VarInsnNode && insn.getOpcode() == ASTORE && ((VarInsnNode) insn).var == 1) firstStore = insn;
                if (news == 2 && insn instanceof TypeInsnNode && insn.getOpcode() == NEW && isSearchTree(((TypeInsnNode) insn).desc)) { secondNew = insn; break; }
            }
            if (firstStore == null || secondNew == null) continue;
            String tree = ((TypeInsnNode) secondNew).desc; LabelNode skip = new LabelNode();
            InsnList hook = new InsnList(); hook.add(new MethodInsnNode(INVOKESTATIC, HELPER, "shouldSkipVanillaItemSearchTree", "()Z", false));
            hook.add(new JumpInsnNode(IFNE, skip)); method.instructions.insert(firstStore, hook);
            InsnList targetLabel = new InsnList(); targetLabel.add(skip); targetLabel.add(new FrameNode(F_NEW, 2, new Object[] {type.name, tree}, 0, null));
            method.instructions.insertBefore(secondNew, targetLabel);
            ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS); type.accept(writer); return writer.toByteArray();
        }
        return bytes;
    }
    private static boolean isSearchTree(String name) { return name.equals("cgw") || name.equals("net/minecraft/client/util/SearchTree"); }
    private static boolean hasHelperHook(MethodNode method) {
        for (AbstractInsnNode insn : method.instructions) if (insn instanceof MethodInsnNode && ((MethodInsnNode) insn).owner.equals(HELPER)) return true;
        return false;
    }
    private static byte[] patchQuarkShulker(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes); ClassNode type = new ClassNode(); reader.accept(type, ClassReader.EXPAND_FRAMES);
        for (MethodNode method : type.methods) if (method.name.equals("isShulkerBox")
                && (method.desc.equals("(Lnet/minecraft/util/ResourceLocation;Ljava/util/List;Z)Z") || method.desc.equals("(Lnf;Ljava/util/List;Z)Z"))
                && (method.access & ACC_STATIC) != 0 && !hasHelperHook(method)) {
            method.instructions.clear(); method.tryCatchBlocks.clear(); method.localVariables = null;
            method.instructions.add(new VarInsnNode(ALOAD, 0)); method.instructions.add(new VarInsnNode(ALOAD, 1)); method.instructions.add(new VarInsnNode(ILOAD, 2));
            method.instructions.add(new MethodInsnNode(INVOKESTATIC, HELPER, "isShulkerBox", "(Ljava/lang/Object;Ljava/util/List;Z)Z", false)); method.instructions.add(new InsnNode(IRETURN));
            method.maxStack = 3; method.maxLocals = 3;
            ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS); type.accept(writer); return writer.toByteArray();
        } return bytes;
    }
    private static byte[] patchLLibrary(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes); ClassNode type = new ClassNode(); reader.accept(type, ClassReader.EXPAND_FRAMES);
        for (MethodNode method : type.methods) if (method.name.equals("onPreInit") && method.desc.equals("()V")) {
            for (AbstractInsnNode insn : method.instructions.toArray()) if (insn instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode) insn; AbstractInsnNode prev = insn.getPrevious();
                while (prev != null && (prev.getType() == AbstractInsnNode.LABEL || prev.getType() == AbstractInsnNode.LINE || prev.getType() == AbstractInsnNode.FRAME)) prev = prev.getPrevious();
                if (call.getOpcode() == INVOKESTATIC && call.owner.equals("net/ilexiconn/llibrary/server/util/WebUtils") && call.name.equals("readURLAsync")
                        && call.desc.equals("(Ljava/lang/String;)Lcom/google/common/util/concurrent/ListenableFuture;")
                        && prev instanceof LdcInsnNode && ((LdcInsnNode) prev).cst.toString().contains("llibrary_patrons.json")) {
                    InsnList replacement = new InsnList(); replacement.add(new MethodInsnNode(INVOKESTATIC, HELPER, "offlinePatronsFuture", "(Ljava/lang/String;)Ljava/lang/Object;", false));
                    replacement.add(new TypeInsnNode(CHECKCAST, "com/google/common/util/concurrent/ListenableFuture")); method.instructions.insertBefore(insn, replacement); method.instructions.remove(insn);
                    ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS); type.accept(writer); return writer.toByteArray();
                }
            }
        } return bytes;
    }

    private static boolean hasIndexHook(MethodNode method) {
        for (AbstractInsnNode insn : method.instructions) if (insn instanceof MethodInsnNode
                && ((MethodInsnNode) insn).owner.equals(INDEX)) return true;
        return false;
    }

    private static byte[] patchModifierLoader(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes); ClassNode type = new ClassNode(); reader.accept(type, ClassReader.EXPAND_FRAMES);
        boolean changed = false;
        // loadModel publishes and mutates a lazy Trove cache. All writers must share its monitor.
        for (MethodNode method : type.methods) {
            if ((method.access & (ACC_STATIC | ACC_NATIVE | ACC_ABSTRACT)) != 0) continue;
            boolean load = method.name.equals("loadModel") && method.desc.equals("(Lnet/minecraft/util/ResourceLocation;)Lnet/minecraftforge/client/model/IModel;");
            boolean reload = matches(method.name, "func_110549_a", "onResourceManagerReload") && method.desc.equals("(Lnet/minecraft/client/resources/IResourceManager;)V");
            if (!load && !reload && !(method.name.equals("registerModifierFile") && method.desc.equals("(Ljava/lang/String;Lnet/minecraft/util/ResourceLocation;)V"))) continue;
            if ((method.access & ACC_SYNCHRONIZED) == 0) { method.access |= ACC_SYNCHRONIZED; changed = true; }
            String hook = reload ? "resetModifierCacheLoaded" : "repairModifierCacheState";
            boolean hooked = false;
            for (AbstractInsnNode insn : method.instructions) if (insn instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode) insn;
                if (call.owner.equals(HELPER) && call.name.equals(hook)) hooked = true;
            }
            if ((!load && !reload) || hooked) continue;
            if (load) {
                InsnList guard = new InsnList(); guard.add(new VarInsnNode(ALOAD, 0));
                guard.add(new MethodInsnNode(INVOKESTATIC, HELPER, hook, "(Ljava/lang/Object;)V", false));
                method.instructions.insert(guard);
            } else for (AbstractInsnNode insn : method.instructions.toArray()) if (insn.getOpcode() == RETURN) {
                // RETURN survives a later Mixin HEAD injection; reset under the same monitor as cache=null.
                InsnList reset = new InsnList(); reset.add(new VarInsnNode(ALOAD, 0));
                reset.add(new MethodInsnNode(INVOKESTATIC, HELPER, hook, "(Ljava/lang/Object;)V", false));
                method.instructions.insertBefore(insn, reset);
            }
            changed = true;
        }
        return changed ? write(reader, type) : bytes;
    }

    private static byte[] patchShaderSwitch(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes); ClassNode type = new ClassNode(); reader.accept(type, ClassReader.EXPAND_FRAMES);
        for (MethodNode method : type.methods) if (method.name.equals("loadShaderPack") && method.desc.equals("()V")
                && (method.access & ACC_STATIC) != 0 && !hasHelperHook(method)) {
            method.instructions.insert(helper("onShaderPackSwitch", "()V"));
            for (AbstractInsnNode insn : method.instructions.toArray()) if (insn instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode) insn;
                if ((call.owner.equals("bib") || call.owner.equals("net/minecraft/client/Minecraft"))
                        && (matches(call.name, "A", "func_175603_A", "scheduleResourcesRefresh")
                        && call.desc.equals("()Lcom/google/common/util/concurrent/ListenableFuture;")
                        || matches(call.name, "func_110436_a", "refreshResources", "a") && call.desc.equals("()V")))
                    method.instructions.insertBefore(call, helper("onShaderPackSwitch", "()V"));
            }
            return write(reader, type);
        }
        return bytes;
    }

    private static byte[] patchReload(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes); ClassNode type = new ClassNode(); reader.accept(type, ClassReader.EXPAND_FRAMES);
        boolean changed = false; MethodNode bridge = null;
        for (MethodNode method : type.methods) {
            if (matches(method.name, "func_110541_a", "reloadResources", "a") && method.desc.equals("(Ljava/util/List;)V")
                    && (method.access & (ACC_STATIC | ACC_ABSTRACT | ACC_NATIVE)) == 0 && !hasIndexHook(method)) {
                method.instructions.insert(new MethodInsnNode(INVOKESTATIC, INDEX, "clear", "()V", false)); changed = true;
            }
            // Match the real notification loop by its call, including vanilla cev.c().
            if (!method.desc.equals("()V") || (method.access & (ACC_STATIC | ACC_ABSTRACT | ACC_NATIVE)) != 0) continue;
            for (AbstractInsnNode insn : method.instructions.toArray()) if (insn instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode) insn;
                if (call.getOpcode() != INVOKEINTERFACE || !matches(call.owner, "ceq", "net/minecraft/client/resources/IResourceManagerReloadListener")
                        || !matches(call.name, "a", "func_110549_a", "onResourceManagerReload")
                        || !matches(call.desc, "(Lcep;)V", "(Lnet/minecraft/client/resources/IResourceManager;)V")) continue;
                String manager = Type.getArgumentTypes(call.desc)[0].getInternalName();
                if (bridge == null) {
                    bridge = new MethodNode(ACC_PRIVATE | ACC_STATIC | ACC_SYNTHETIC, "gc112$reloadListener",
                            "(L" + call.owner + ";L" + manager + ";)V", null, null);
                    LabelNode done = new LabelNode();
                    bridge.instructions.add(new VarInsnNode(ALOAD, 0));
                    bridge.instructions.add(helper("shouldRunReloadListener", "(Ljava/lang/Object;)Z"));
                    bridge.instructions.add(new JumpInsnNode(IFEQ, done));
                    bridge.instructions.add(new VarInsnNode(ALOAD, 0)); bridge.instructions.add(new VarInsnNode(ALOAD, 1));
                    bridge.instructions.add(new MethodInsnNode(INVOKEINTERFACE, call.owner, call.name, call.desc, true));
                    bridge.instructions.add(done); bridge.instructions.add(frame(new Object[] {call.owner, manager}));
                    bridge.instructions.add(new InsnNode(RETURN));
                }
                method.instructions.set(call, new MethodInsnNode(INVOKESTATIC, type.name, bridge.name, bridge.desc, false)); changed = true;
            }
        }
        if (bridge != null) type.methods.add(bridge);
        return changed ? write(reader, type) : bytes;
    }

    private static byte[] patchTexture(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes); ClassNode type = new ClassNode(); reader.accept(type, ClassReader.EXPAND_FRAMES);
        for (MethodNode method : type.methods) {
            if (!method.desc.equals("(Ljava/io/InputStream;)Ljava/awt/image/BufferedImage;")
                    || !(method.name.equals("a") || method.name.equals("func_177053_a") || method.name.equals("readBufferedImage"))
                    || (method.access & (ACC_STATIC | ACC_ABSTRACT | ACC_NATIVE)) != ACC_STATIC) continue;
            if (hasImageHook(method)) return bytes;
            method.instructions.clear(); method.tryCatchBlocks.clear(); method.localVariables = null;
            method.instructions.add(new VarInsnNode(ALOAD, 0));
            method.instructions.add(new MethodInsnNode(INVOKESTATIC, IMAGE, "decode", "(Ljava/io/InputStream;)Ljava/awt/image/BufferedImage;", false));
            method.instructions.add(new InsnNode(ARETURN)); method.maxStack = 1; method.maxLocals = 1;
            ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS); type.accept(writer); return writer.toByteArray();
        }
        return bytes;
    }
    private static boolean hasImageHook(MethodNode method) {
        for (AbstractInsnNode insn : method.instructions) if (insn instanceof MethodInsnNode && ((MethodInsnNode) insn).owner.equals(IMAGE)) return true;
        return false;
    }
}
