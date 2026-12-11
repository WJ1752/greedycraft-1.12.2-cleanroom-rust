package greedycraft.abyssalcraft;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

/** Only optional metadata fetchers; authentication and all gameplay hooks stay intact. */
final class MetadataNetworkPatches {
    private MetadataNetworkPatches() {}

    static boolean handles(String name) {
        return "technicianlp.reauth.VersionChecker".equals(name)
                || "com.therandomlabs.randomtweaks.client.CapeHandler".equals(name)
                || "shadows.placebo.patreon.PatreonManager".equals(name)
                || "hellfirepvp.astralsorcery.common.base.patreon.PatreonDataManager".equals(name)
                || "moze_intel.projecte.network.ThreadCheckUUID".equals(name);
    }

    static boolean patch(ClassNode type) {
        boolean changed = false;
        for (MethodNode method : type.methods) {
            if (type.name.equals("technicianlp/reauth/VersionChecker")
                    && (method.name.equals("run") || method.name.equals("update")) && method.desc.equals("()V")) {
                InsnList local = new InsnList();
                flag(local, type.name, "forgeCheck", false);
                flag(local, type.name, "isLatestVersion", true);
                flag(local, type.name, "isVersionAllowed", true);
                local.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/System", "currentTimeMillis", "()J", false));
                local.add(new FieldInsnNode(Opcodes.PUTSTATIC, type.name, "run", "J"));
                local.add(new InsnNode(Opcodes.RETURN));
                changed |= SupporterListPlugin.guardOffline(type.name, method, local);
            } else if (type.name.equals("com/therandomlabs/randomtweaks/client/CapeHandler")
                    && (method.name.equals("downloadPlayers") || method.name.equals("lambda$downloadPlayers$0"))
                    && method.desc.equals("()V")) {
                changed |= SupporterListPlugin.skipOffline(type.name, method);
            } else if (type.name.equals("shadows/placebo/patreon/PatreonManager")
                    && ((method.name.equals("init")
                            && method.desc.equals("(Lnet/minecraftforge/client/event/ModelRegistryEvent;)V"))
                        || (method.name.equals("lambda$init$0") && method.desc.equals("()V")))) {
                changed |= SupporterListPlugin.skipOffline(type.name, method);
            } else if (type.name.equals("hellfirepvp/astralsorcery/common/base/patreon/PatreonDataManager")
                    && (method.name.equals("loadPatreonEffects") || method.name.equals("lambda$loadPatreonEffects$1"))
                    && method.desc.equals("()V")) {
                InsnList local = new InsnList();
                flag(local, "hellfirepvp/astralsorcery/common/base/patreon/PatreonEffectHelper", "loadingFinished", true);
                local.add(new InsnNode(Opcodes.RETURN));
                changed |= SupporterListPlugin.guardOffline(type.name, method, local);
            } else if (type.name.equals("moze_intel/projecte/network/ThreadCheckUUID")
                    && method.name.equals("run") && method.desc.equals("()V")) {
                InsnList local = new InsnList();
                // Complete only this side, retaining UUIDs supplied locally or by other mods.
                for (String side : new String[] {"hasRunServer", "hasRunClient"}) {
                    local.add(new FieldInsnNode(Opcodes.GETSTATIC, type.name, side, "Z"));
                    local.add(new VarInsnNode(Opcodes.ALOAD, 0));
                    local.add(new FieldInsnNode(Opcodes.GETFIELD, type.name, "isServerSide", "Z"));
                    if (side.equals("hasRunClient")) {
                        local.add(new InsnNode(Opcodes.ICONST_1));
                        local.add(new InsnNode(Opcodes.IXOR));
                    }
                    local.add(new InsnNode(Opcodes.IOR));
                    local.add(new FieldInsnNode(Opcodes.PUTSTATIC, type.name, side, "Z"));
                }
                local.add(new InsnNode(Opcodes.RETURN));
                changed |= SupporterListPlugin.guardOffline(type.name, method, local);
            }
        }
        return changed;
    }

    private static void flag(InsnList code, String owner, String name, boolean value) {
        code.add(new InsnNode(value ? Opcodes.ICONST_1 : Opcodes.ICONST_0));
        code.add(new FieldInsnNode(Opcodes.PUTSTATIC, owner, name, "Z"));
    }
}
