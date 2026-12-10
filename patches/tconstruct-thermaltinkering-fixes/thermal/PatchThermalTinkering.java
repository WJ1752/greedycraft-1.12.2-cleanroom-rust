import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.jar.JarFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

/** Reuses the shared ASM verifier/writer and the original recipe-generation body. */
public final class PatchThermalTinkering implements Opcodes {
    static final String TYPE = "me/samboycoding/thermaltinkering/ThermalTinkering";
    static final String MATERIAL = "slimeknights/tconstruct/library/materials/Material";
    static final String LIST = "Lnet/minecraft/util/NonNullList;";

    public static void main(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException("Expected original.jar IngotLookup.class output");
        try (JarFile jar = new JarFile(args[0])) {
            ClassNode type = JeiFoamPatchIO.read(jar, TYPE);
            if (type.version != V1_8) throw new IllegalStateException("Expected Java 8 original class");
            for (MethodNode m : type.methods) {
                if (m.name.startsWith("gc112$")) throw new IllegalStateException("Use the preserved original JAR");
            }
            MethodNode method = JeiFoamPatchIO.method(type, "PostInit",
                    "(Lnet/minecraftforge/fml/common/event/FMLPostInitializationEvent;)V");
            MethodInsnNode ores = JeiFoamPatchIO.call(method, "net/minecraftforge/oredict/OreDictionary", "getOres");
            if (ores.getOpcode() != INVOKESTATIC || !ores.desc.equals("(Ljava/lang/String;)" + LIST)) {
                throw new IllegalStateException("Unexpected ore lookup");
            }
            AbstractInsnNode store = next(ores);
            if (!(store instanceof VarInsnNode) || store.getOpcode() != ASTORE
                    || ((VarInsnNode) store).var != 13) throw new IllegalStateException("Unexpected ingot list local");
            MethodInsnNode castable = null;
            for (AbstractInsnNode insn : method.instructions) {
                if (insn instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) insn;
                    if (call.owner.equals(MATERIAL) && call.name.equals("isCastable")) { castable = call; break; }
                }
            }
            AbstractInsnNode jump = next(castable);
            if (!(jump instanceof JumpInsnNode) || jump.getOpcode() != IFEQ)
                throw new IllegalStateException("Unexpected material loop");
            LabelNode nextMaterial = ((JumpInsnNode) jump).label;
            AbstractInsnNode emptyCall = next(next(store));
            if (!(emptyCall instanceof MethodInsnNode)
                    || !((MethodInsnNode) emptyCall).name.equals("isEmpty"))
                throw new IllegalStateException("Unexpected absence guard");
            AbstractInsnNode emptyJump = next(emptyCall);
            if (!(emptyJump instanceof JumpInsnNode) || emptyJump.getOpcode() != IFEQ)
                throw new IllegalStateException("Unexpected absence branch");
            LabelNode nonempty = ((JumpInsnNode) emptyJump).label;
            boolean expectedMessage = false;
            int errors = 0;
            for (AbstractInsnNode node = emptyJump.getNext(); node != nonempty; node = node.getNext()) {
                if (node == null) throw new IllegalStateException("Missing ingot loop label");
                if (node instanceof LdcInsnNode && ((LdcInsnNode) node).cst instanceof String
                        && ((String) ((LdcInsnNode) node).cst).contains("should have at least one ingot"))
                    expectedMessage = true;
                if (node instanceof MethodInsnNode && ((MethodInsnNode) node).name.equals("error")) errors++;
            }
            if (!expectedMessage || errors != 1) throw new IllegalStateException("Unexpected missing-ingot block");
            for (AbstractInsnNode node = emptyJump.getNext(); node != nonempty;) {
                AbstractInsnNode following = node.getNext();
                method.instructions.remove(node);
                node = following;
            }
            method.instructions.insert(emptyJump, new JumpInsnNode(GOTO, nextMaterial));
            method.instructions.insertBefore(ores, new VarInsnNode(ALOAD, 9));
            ores.owner = TYPE;
            ores.name = "gc112$ingots";
            ores.desc = "(Ljava/lang/String;L" + MATERIAL + ";)" + LIST;

            ClassNode lookup = new ClassNode();
            new ClassReader(Files.readAllBytes(Paths.get(args[1]))).accept(lookup, 0);
            if (lookup.version != V1_8 || !lookup.fields.isEmpty())
                throw new IllegalStateException("Lookup must be stateless Java 8 bytecode");
            Set<String> expected = new HashSet<String>(Arrays.asList("ingots", "addIngots", "contains"));
            for (MethodNode helper : lookup.methods) {
                if (helper.name.equals("<init>")) continue;
                if (!expected.remove(helper.name) || (helper.access & ACC_STATIC) == 0)
                    throw new IllegalStateException("Unexpected helper " + helper.name);
                for (AbstractInsnNode node : helper.instructions) {
                    if (node instanceof MethodInsnNode && ((MethodInsnNode) node).owner.equals(lookup.name)) {
                        MethodInsnNode call = (MethodInsnNode) node;
                        call.owner = TYPE;
                        call.name = "gc112$" + call.name;
                    }
                }
                helper.name = "gc112$" + helper.name;
                helper.access = ACC_PRIVATE | ACC_STATIC | ACC_SYNTHETIC;
                type.methods.add(helper);
            }
            if (!expected.isEmpty()) throw new IllegalStateException("Missing lookup methods " + expected);
            JeiFoamPatchIO.write(type, Paths.get(args[2]));
            System.out.println("PATCH: one ore lookup replaced; missing-ingot path skips material; three embedded Java 8 helpers");
        }
    }

    private static AbstractInsnNode next(AbstractInsnNode node) {
        if (node == null) throw new IllegalStateException("Missing bytecode anchor");
        do { node = node.getNext(); } while (node != null && node.getOpcode() < 0);
        return node;
    }
}
