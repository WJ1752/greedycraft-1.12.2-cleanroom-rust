package greedycraft.abyssalcraft;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

/** Pack-specific vendor corrections; the existing offline policy is shared with the other patches. */
final class FinalSweepPatches implements Opcodes {
    private static final String QUARK = "vazkii/quark/base/client/ContributorRewardHandler";
    private static final String CCL = "codechicken/lib/internal/ModDescriptionEnhancer";
    private static final String AROMA = "aroma1997/core/client/MiscStuff";
    private static final String AMBIENCE = "vazkii/ambience/Util/Handlers/SoundHandler";
    private static final String MODULE = "com/teamacronymcoders/base/modulesystem/ModuleHandler";
    private static final String LOGGER = "com/teamacronymcoders/base/util/logging/ILogger";
    private static final String DEPENDENCY = "com/teamacronymcoders/base/modulesystem/dependencies/IDependency";
    private static final String MODULE_LOG = "gc112$logOptionalDependency";
    private static final String MODULE_LOG_DESC = "(L" + LOGGER + ";Ljava/lang/String;L" + DEPENDENCY + ";)V";

    private FinalSweepPatches() {}

    static boolean handles(String name) {
        return "vazkii.quark.base.client.ContributorRewardHandler$ThreadContributorListLoader".equals(name)
                || "codechicken.lib.internal.ModDescriptionEnhancer".equals(name)
                || "aroma1997.core.client.MiscStuff".equals(name)
                || "vazkii.ambience.Util.Handlers.SoundHandler".equals(name)
                || "com.teamacronymcoders.base.modulesystem.ModuleHandler".equals(name)
                || "net.minecraftforge.client.model.ModelLoaderRegistry".equals(name)
                || "xyz.phanta.fluiddrawers.client.model.FramedTextureModel".equals(name)
                || "reborncore.RebornCore".equals(name) || "com.robrit.snad.common.Snad".equals(name)
                || "logisticspipes.LogisticsPipes".equals(name)
                || "lykrast.jetif.compat.CompatFluxNetworks".equals(name)
                || "com.rwtema.extrautils2.backend.entries.XU2Entries$20".equals(name);
    }

    static boolean patch(ClassNode type) {
        boolean changed = false;
        for (MethodNode method : type.methods.toArray(new MethodNode[0])) {
            if ((QUARK + "$ThreadContributorListLoader").equals(type.name)
                    && "run".equals(method.name) && "()V".equals(method.desc)) {
                // The original failure path has already initialized this property set.
                InsnList local = new InsnList();
                local.add(new TypeInsnNode(NEW, "java/util/Properties"));
                local.add(new InsnNode(DUP));
                local.add(new MethodInsnNode(INVOKESPECIAL, "java/util/Properties", "<init>", "()V", false));
                local.add(new MethodInsnNode(INVOKESTATIC, QUARK, "access$002",
                        "(Ljava/util/Properties;)Ljava/util/Properties;", false));
                local.add(new InsnNode(POP));
                local.add(new InsnNode(RETURN));
                changed |= SupporterListPlugin.guardOffline(type.name, method, local);
            } else if ((CCL.equals(type.name) && "init".equals(method.name) && "()V".equals(method.desc))
                    || (AROMA.equals(type.name) && ("init".equals(method.name) || "load".equals(method.name))
                        && "()V".equals(method.desc))) {
                // These methods only initialize optional supporter/cape metadata.
                changed |= SupporterListPlugin.skipOffline(type.name, method);
            } else if (AMBIENCE.equals(type.name) && "registerSounds".equals(method.name)
                    && "()V".equals(method.desc)) {
                changed |= optionalMusicPack(method);
            } else if (MODULE.equals(type.name) && "printModuleDependencyOutcome".equals(method.name)) {
                changed |= optionalModule(type, method);
            } else if ("lykrast/jetif/compat/CompatFluxNetworks".equals(type.name)
                    && "shouldRegister".equals(method.name)) {
                for (AbstractInsnNode insn : method.instructions) {
                    if (insn instanceof LdcInsnNode && "fluxnetworks.FluxConfig".equals(((LdcInsnNode) insn).cst)) {
                        ((LdcInsnNode) insn).cst = "sonar.fluxnetworks.FluxConfig";
                        changed = true;
                    }
                }
            } else if ("com/rwtema/extrautils2/backend/entries/XU2Entries$20".equals(type.name)
                    && "addRecipes".equals(method.name)) {
                changed |= hopperOutput(method);
            } else if (("net/minecraftforge/client/model/ModelLoaderRegistry".equals(type.name)
                    && "getModel".equals(method.name))
                    || ("xyz/phanta/fluiddrawers/client/model/FramedTextureModel".equals(type.name)
                        && "getTextures".equals(method.name))) {
                changed |= textureDependencies(method);
            }
            changed |= fingerprintNotice(type.name, method);
        }
        return changed;
    }

    private static boolean textureDependencies(MethodNode method) {
        String helper = "greedycraft/abyssalcraft/FinalSweepResources";
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof MethodInsnNode && helper.equals(((MethodInsnNode) insn).owner)) return false;
        }
        boolean changed = false;
        for (AbstractInsnNode insn : method.instructions.toArray()) {
            if (insn instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode) insn;
                if ("net/minecraftforge/client/model/IModel".equals(call.owner) && "getTextures".equals(call.name)
                        && "()Ljava/util/Collection;".equals(call.desc)) {
                    method.instructions.insert(call, new MethodInsnNode(INVOKESTATIC, helper, "fileTextures",
                            "(Ljava/util/Collection;)Ljava/util/Collection;", false));
                    changed = true;
                }
            }
            // FramedTextureModel also appends its default textures after the backing collection.
            if ("getTextures".equals(method.name) && insn.getOpcode() == ARETURN) {
                method.instructions.insertBefore(insn, new MethodInsnNode(INVOKESTATIC, helper, "fileTextures",
                        "(Ljava/util/Collection;)Ljava/util/Collection;", false));
                changed = true;
            }
        }
        return changed;
    }

    private static boolean optionalMusicPack(MethodNode method) {
        AbstractInsnNode first = null;
        LabelNode builtins = null;
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof MethodInsnNode && "java/io/File".equals(((MethodInsnNode) insn).owner)
                    && "isFile".equals(((MethodInsnNode) insn).name)) return false;
            if (insn instanceof TypeInsnNode && insn.getOpcode() == NEW
                    && "java/io/FileInputStream".equals(((TypeInsnNode) insn).desc)) first = insn;
            if (insn instanceof MethodInsnNode && "java/io/FileNotFoundException".equals(((MethodInsnNode) insn).owner)
                    && "printStackTrace".equals(((MethodInsnNode) insn).name)) {
                AbstractInsnNode next = insn.getNext();
                while (next != null && !(next instanceof LabelNode)) next = next.getNext();
                builtins = (LabelNode) next;
            }
        }
        if (first == null || builtins == null) return false;
        InsnList guard = new InsnList();
        guard.add(new TypeInsnNode(NEW, "java/io/File"));
        guard.add(new InsnNode(DUP));
        guard.add(new FieldInsnNode(GETSTATIC, "vazkii/ambience/Ambience", "resourcesDir", "Ljava/io/File;"));
        guard.add(new LdcInsnNode("sounds.json"));
        guard.add(new MethodInsnNode(INVOKESPECIAL, "java/io/File", "<init>", "(Ljava/io/File;Ljava/lang/String;)V", false));
        guard.add(new MethodInsnNode(INVOKEVIRTUAL, "java/io/File", "isFile", "()Z", false));
        guard.add(new JumpInsnNode(IFEQ, builtins));
        method.instructions.insertBefore(first, guard);
        return true;
    }

    private static boolean optionalModule(ClassNode type, MethodNode method) {
        for (MethodNode existing : type.methods) if (MODULE_LOG.equals(existing.name)) return false;
        MethodInsnNode log = null;
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode) insn;
                if (LOGGER.equals(call.owner) && "error".equals(call.name)
                        && "(Ljava/lang/String;)V".equals(call.desc)) log = call;
            }
        }
        if (log == null) return false;
        method.instructions.insertBefore(log, new VarInsnNode(ALOAD, 2));
        method.instructions.set(log, new MethodInsnNode(INVOKESTATIC, type.name, MODULE_LOG, MODULE_LOG_DESC, false));
        MethodNode helper = new MethodNode(ACC_PRIVATE | ACC_STATIC | ACC_SYNTHETIC, MODULE_LOG, MODULE_LOG_DESC, null, null);
        LabelNode required = new LabelNode();
        helper.instructions.add(new VarInsnNode(ALOAD, 2));
        helper.instructions.add(new TypeInsnNode(INSTANCEOF, "com/teamacronymcoders/base/modulesystem/dependencies/ModDependency"));
        helper.instructions.add(new JumpInsnNode(IFEQ, required));
        helper.instructions.add(new VarInsnNode(ALOAD, 0));
        helper.instructions.add(new VarInsnNode(ALOAD, 1));
        helper.instructions.add(new MethodInsnNode(INVOKEINTERFACE, LOGGER, "info", "(Ljava/lang/String;)V", true));
        helper.instructions.add(new InsnNode(RETURN));
        helper.instructions.add(required);
        helper.instructions.add(SupporterListPlugin.frame(new Object[] {LOGGER, "java/lang/String", DEPENDENCY}, new Object[0]));
        helper.instructions.add(new VarInsnNode(ALOAD, 0));
        helper.instructions.add(new VarInsnNode(ALOAD, 1));
        helper.instructions.add(new MethodInsnNode(INVOKEINTERFACE, LOGGER, "error", "(Ljava/lang/String;)V", true));
        helper.instructions.add(new InsnNode(RETURN));
        type.methods.add(helper);
        return true;
    }

    private static boolean fingerprintNotice(String owner, MethodNode method) {
        boolean reborn = "reborncore/RebornCore".equals(owner) && "onFingerprintViolation".equals(method.name);
        boolean snad = "com/robrit/snad/common/Snad".equals(owner) && "invalidFingerprint".equals(method.name);
        boolean logistics = "logisticspipes/LogisticsPipes".equals(owner);
        if (!reborn && !snad && !logistics) return false;
        boolean changed = false;
        for (AbstractInsnNode insn : method.instructions) {
            if (!(insn instanceof MethodInsnNode)) continue;
            MethodInsnNode call = (MethodInsnNode) insn;
            AbstractInsnNode argument = insn.getPrevious();
            while (argument != null && argument.getOpcode() < 0) argument = argument.getPrevious();
            if (!(argument instanceof LdcInsnNode)) continue;
            Object message = ((LdcInsnNode) argument).cst;
            if ((reborn && "reborncore/common/util/LogHelper".equals(call.owner) && "error".equals(call.name)
                    && "Invalid fingerprint detected for RebornCore!".equals(message))
                || (snad && "com/robrit/snad/common/util/LogHelper".equals(call.owner) && "error".equals(call.name)
                    && "No fingerprint found!".equals(message))
                || (logistics && "org/apache/logging/log4j/Logger".equals(call.owner) && "fatal".equals(call.name)
                    && ("Certificate not correct".equals(message) || "This in not a LogisticsPipes version from RS485.".equals(message)))) {
                call.name = "info";
                changed = true;
            }
        }
        return changed;
    }

    private static boolean hopperOutput(MethodNode method) {
        for (AbstractInsnNode insn : method.instructions) {
            if (!(insn instanceof FieldInsnNode)) continue;
            FieldInsnNode field = (FieldInsnNode) insn;
            if (field.getOpcode() == GETSTATIC && "net/minecraft/init/Blocks".equals(field.owner)
                    && "field_150438_bZ".equals(field.name)) {
                // Resolve the registered block after replacement mods have installed their hopper.
                method.instructions.insertBefore(insn, new LdcInsnNode("minecraft:hopper"));
                method.instructions.set(insn, new MethodInsnNode(INVOKESTATIC, "net/minecraft/block/Block",
                        "func_149684_b", "(Ljava/lang/String;)Lnet/minecraft/block/Block;", false));
                return true;
            }
        }
        return false;
    }
}
