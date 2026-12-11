import java.nio.file.Paths;
import java.util.jar.JarFile;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

/** Apply only the additional recipe allocation change to the installed wave4 JAR. */
public final class PatchJeiW6 implements Opcodes {
    public static void main(String[] args) throws Exception {
        try (JarFile jar = new JarFile(args[0])) {
            ClassNode type = JeiFoamPatchIO.read(jar, "mezz/jei/recipes/RecipeMap");
            int changed = 0;
            for (MethodNode method : type.methods) {
                if (!method.name.equals("addRecipe")) continue;
                for (AbstractInsnNode insn : method.instructions.toArray()) {
                    if (!(insn instanceof TypeInsnNode) || insn.getOpcode() != NEW) continue;
                    TypeInsnNode allocation = (TypeInsnNode) insn;
                    if (!allocation.desc.equals("java/util/HashSet")) continue;
                    allocation.desc = "it/unimi/dsi/fastutil/objects/ObjectOpenHashSet";
                    AbstractInsnNode next = insn.getNext();
                    while (!(next instanceof MethodInsnNode)) next = next.getNext();
                    MethodInsnNode ctor = (MethodInsnNode) next;
                    if (!ctor.owner.equals("java/util/HashSet") || !ctor.desc.equals("()V"))
                        throw new IllegalStateException("Unexpected recipe set constructor");
                    method.instructions.insertBefore(ctor, new InsnNode(ICONST_2));
                    ctor.owner = allocation.desc;
                    ctor.desc = "(I)V";
                    changed++;
                }
            }
            if (changed != 1) throw new IllegalStateException("Expected one local recipe UID set: " + changed);
            JeiFoamPatchIO.write(type, Paths.get(args[1]));
        }
        System.out.println("PASS installed-wave4 additive local UID set allocation patch");
    }
}
