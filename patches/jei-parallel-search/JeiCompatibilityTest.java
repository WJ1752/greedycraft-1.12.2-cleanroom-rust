import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.jar.JarFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;
import me.towdium.jecharacters.JechConfig;
import me.towdium.jecharacters.transform.transformers.TransformerJei;

public final class JeiCompatibilityTest {
    public static void main(String[] args) throws Exception {
        ClassNode patched = new ClassNode();
        new ClassReader(Files.readAllBytes(Paths.get(args[1]))).accept(patched, 0);
        try (JarFile original = new JarFile(args[0])) {
            ClassNode before = JeiFoamPatchIO.read(original, patched.name);
            MethodNode old = JeiFoamPatchIO.method(before, "addIngredient", "(Lmezz/jei/gui/ingredients/IIngredientListElement;)V");
            MethodNode now = JeiFoamPatchIO.method(patched, "addIngredient", old.desc);
            int extractionsBefore = 0, extractionsAfter = 0, pumps = 0;
            for (AbstractInsnNode i : old.instructions) if (i instanceof MethodInsnNode && ((MethodInsnNode)i).owner.contains("IIngredientListElement")) extractionsBefore++;
            for (AbstractInsnNode i : now.instructions) if (i instanceof MethodInsnNode && ((MethodInsnNode)i).owner.contains("IIngredientListElement")) extractionsAfter++;
            if (extractionsBefore != extractionsAfter) throw new AssertionError("extraction changed");
            MethodNode batch = JeiFoamPatchIO.method(patched, "gc112$addIngredients", "(Lnet/minecraft/util/NonNullList;)V");
            for (AbstractInsnNode i : batch.instructions) if (i instanceof MethodInsnNode && ((MethodInsnNode)i).name.equals("processWindowMessages")) pumps++;
            if (pumps != 1) throw new AssertionError("window pump lost");
        }
        JechConfig.enableForceQuote = true;
        new TransformerJei().transform(patched);
        int fake = 0, quoted = 0;
        for (MethodNode method : patched.methods) {
            new Analyzer<BasicValue>(new BasicVerifier()).analyze(patched.name, method);
            for (AbstractInsnNode i : method.instructions) if (i instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode)i;
                if (call.owner.endsWith("TransformerJei$FakeTree") && call.name.equals("<init>")) fake++;
                if (call.owner.endsWith("TransformerJei") && call.name.equals("wrap")) quoted++;
            }
        }
        if (fake != 2 || quoted != 1) throw new AssertionError("JEC injections lost: " + fake + "/" + quoted);
        System.out.println("Actual TransformerJei applied: 2 FakeTree constructors, quote hook, all-method ASM verification and original Client extraction/window pump PASS");
    }
}
