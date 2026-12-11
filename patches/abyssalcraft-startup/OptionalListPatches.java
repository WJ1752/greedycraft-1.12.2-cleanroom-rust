package greedycraft.abyssalcraft;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

/** Offline guards for optional feeds; local lists and save operations stay intact. */
final class OptionalListPatches {
    private static final String OFFLINE = "cleanroom.cache.offline";
    private static final String FEED = "me/towdium/jecharacters/util/FeedFetcher";
    private static final String CONFIG = "me/towdium/jecharacters/JechConfig";
    private static final String VARIABLES = "com/meteor/extrabotany/common/core/handler/PersistentVariableHandler";
    private static final String UPDATES = "xxrexraptorxx/additionalstructures/util/UpdateChecker";
    private static final String UPDATE_WORKER = UPDATES + "$1";

    private OptionalListPatches() {}

    static boolean handles(String dottedName) {
        return "me.towdium.jecharacters.util.FeedFetcher".equals(dottedName)
                || "me.towdium.jecharacters.JechConfig".equals(dottedName)
                || "com.meteor.extrabotany.common.core.handler.PersistentVariableHandler".equals(dottedName)
                || "xxrexraptorxx.additionalstructures.util.UpdateChecker".equals(dottedName)
                || "xxrexraptorxx.additionalstructures.util.UpdateChecker$1".equals(dottedName);
    }

    static boolean patch(ClassNode type) {
        String name;
        if (FEED.equals(type.name)) name = "fetch";
        else if (CONFIG.equals(type.name)) name = "fetchOnline";
        else if (VARIABLES.equals(type.name)) name = "save";
        else if (UPDATES.equals(type.name)) name = "checkForUpdates";
        else if (UPDATE_WORKER.equals(type.name)) name = "run";
        else return false;
        int staticFlag = UPDATE_WORKER.equals(type.name) ? 0 : Opcodes.ACC_STATIC;
        for (MethodNode method : type.methods) {
            if (!name.equals(method.name) || !"()V".equals(method.desc)
                    || (method.access & Opcodes.ACC_STATIC) != staticFlag) continue;
            return VARIABLES.equals(type.name) ? patchSave(type.name, method) : SupporterListPlugin.skipOffline(type.name, method);
        }
        return false;
    }

    private static boolean patchSave(String owner, MethodNode method) {
        if (hasOfflineGuard(method)) return false;
        TryCatchBlockNode contributors = null, uuids = null;
        for (TryCatchBlockNode block : method.tryCatchBlocks) {
            if (!"java/lang/Exception".equals(block.type)) continue;
            int streams = 0;
            String list = null;
            for (AbstractInsnNode insn = block.start; insn != block.end; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) insn;
                    if (call.getOpcode() == Opcodes.INVOKEVIRTUAL && "java/net/URL".equals(call.owner)
                            && "openStream".equals(call.name) && "()Ljava/io/InputStream;".equals(call.desc)) streams++;
                } else if (insn instanceof FieldInsnNode) {
                    FieldInsnNode field = (FieldInsnNode) insn;
                    if (field.getOpcode() == Opcodes.GETSTATIC && owner.equals(field.owner)
                            && "Ljava/util/List;".equals(field.desc)
                            && ("contributors".equals(field.name) || "contributorsuuid".equals(field.name))) {
                        list = field.name;
                    }
                }
            }
            if (streams != 1 || list == null || resume(block) == null) continue;
            if ("contributors".equals(list)) {
                if (contributors != null) return false;
                contributors = block;
            } else {
                if (uuids != null) return false;
                uuids = block;
            }
        }
        // Validate both vendor fetch blocks before changing either one.
        if (contributors == null || uuids == null) return false;
        for (TryCatchBlockNode block : new TryCatchBlockNode[] {contributors, uuids}) {
            // Jump to the existing normal/catch join, outside the noisy exception handler.
            // Its frame already discards the remote reader locals; NBT serialization follows.
            method.instructions.insertBefore(block.start, offlineBranch(resume(block)));
        }
        return true;
    }

    private static LabelNode resume(TryCatchBlockNode block) {
        AbstractInsnNode insn = block.end.getNext();
        while (insn != null && insn.getOpcode() < 0) insn = insn.getNext();
        if (!(insn instanceof JumpInsnNode) || insn.getOpcode() != Opcodes.GOTO) return null;
        LabelNode target = ((JumpInsnNode) insn).label;
        // Reuse a real existing join frame instead of resolving Minecraft types.
        for (AbstractInsnNode next = target.getNext(); next != null && next.getOpcode() < 0; next = next.getNext()) {
            if (next instanceof FrameNode) {
                FrameNode frame = (FrameNode) next;
                return frame.type == Opcodes.F_NEW && (frame.stack == null || frame.stack.isEmpty()) ? target : null;
            }
        }
        return null;
    }

    private static boolean hasOfflineGuard(MethodNode method) {
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof LdcInsnNode && OFFLINE.equals(((LdcInsnNode) insn).cst)) return true;
        }
        return false;
    }

    private static InsnList offlineBranch(LabelNode target) {
        InsnList code = new InsnList();
        code.add(new LdcInsnNode(OFFLINE));
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Boolean", "getBoolean", "(Ljava/lang/String;)Z", false));
        code.add(new JumpInsnNode(Opcodes.IFNE, target));
        return code;
    }
}
