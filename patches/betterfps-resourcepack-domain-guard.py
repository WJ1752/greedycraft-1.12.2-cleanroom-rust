"""Patch the original BetterFps 1.4.8 JAR using Java 21 and the pack's ASM."""

import argparse
import hashlib
import subprocess
import tempfile
from pathlib import Path
from zipfile import ZipFile


ORIGINAL_JAR = "93f2496bded8f622d31d7b4b634766166c8d52dfca6e21cd9f46c445a468a381"
CLASS = "guichaguri/betterfps/gui/BetterFpsResourcePack.class"
ASM = (Path(__file__).resolve().parents[1] / "instance/libraries/org/ow2/asm"
       / "asm/9.10.1/asm-9.10.1.jar")
TRANSFORMER = """
import java.nio.file.Files;
import java.nio.file.Path;
import org.objectweb.asm.*;

class DomainGuard implements Opcodes {
    public static void main(String[] args) throws Exception {
        Path file = Path.of(args[0]);
        ClassReader reader = new ClassReader(Files.readAllBytes(file));
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_FRAMES);
        reader.accept(new ClassVisitor(ASM9, writer) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                MethodVisitor method = super.visitMethod(access, name, desc, signature, exceptions);
                if (!name.equals("b") || !desc.equals("(Lnf;)Z")) return method;
                return new MethodVisitor(ASM9, method) {
                    @Override
                    public void visitCode() {
                        super.visitCode();
                        Label lookup = new Label();
                        mv.visitLdcInsn("betterfps");
                        mv.visitVarInsn(ALOAD, 1);
                        mv.visitMethodInsn(INVOKEVIRTUAL, "nf", "b", "()Ljava/lang/String;", false);
                        mv.visitMethodInsn(INVOKEVIRTUAL, "java/lang/String", "equals",
                                "(Ljava/lang/Object;)Z", false);
                        mv.visitJumpInsn(IFNE, lookup);
                        mv.visitInsn(ICONST_0);
                        mv.visitInsn(IRETURN);
                        mv.visitLabel(lookup);
                    }
                };
            }
        }, 0);
        Files.write(file, writer.toByteArray());
    }
}
"""


def patch(original, output, asm):
    if original.resolve() == output.resolve():
        raise ValueError("Specify separate original and output JAR paths")
    if hashlib.sha256(original.read_bytes()).hexdigest() != ORIGINAL_JAR:
        raise ValueError(f"Unsupported BetterFps build: {original}")
    if not asm.is_file():
        raise FileNotFoundError(f"Supply the pack's ASM library via --asm: {asm}")

    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output.parent) as temp:
        work = Path(temp)
        helper = work / "DomainGuard.java"
        helper.write_text(TRANSFORMER, encoding="utf-8")
        bytecode = work / "BetterFpsResourcePack.class"
        patched = work / "patched.jar"
        with ZipFile(original) as source, ZipFile(patched, "w") as target:
            bytecode.write_bytes(source.read(CLASS))
            subprocess.run(["java", "-cp", str(asm), str(helper), str(bytecode)], check=True)
            target.comment = source.comment
            for entry in source.infolist():
                data = bytecode.read_bytes() if entry.filename == CLASS else source.read(entry)
                target.writestr(entry, data)
        patched.replace(output)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("original", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--asm", type=Path, default=ASM)
    args = parser.parse_args()
    patch(args.original, args.output, args.asm)
