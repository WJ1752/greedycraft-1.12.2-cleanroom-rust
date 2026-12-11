import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.jar.JarFile;

import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

public final class VerifyDedupPreSize implements Opcodes {
    private static final Field TABLE;
    static {
        try {
            TABLE = IdentityHashMap.class.getDeclaredField("table");
            TABLE.setAccessible(true);
        } catch (ReflectiveOperationException failure) {
            throw new ExceptionInInitializerError(failure);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static byte[] normalized(ClassNode type) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        type.accept(writer);
        return writer.toByteArray();
    }

    private static AbstractInsnNode initializer(MethodNode constructor, int count) {
        AbstractInsnNode first = PatchDedupPreSize.field(constructor);
        for (int i = 0; i < count; i++) first = PatchDedupPreSize.previous(first);
        AbstractInsnNode receiver = PatchDedupPreSize.previous(first);
        require(receiver instanceof VarInsnNode v && v.getOpcode() == ALOAD && v.var == 0,
                "Unexpected initializer receiver");
        return first;
    }

    @SuppressWarnings("unchecked")
    private static int checkFactory(MethodNode constructor, int count) throws Exception {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(V1_8, ACC_PUBLIC | ACC_FINAL, "IdentitySetFactory", null, "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(ACC_PUBLIC | ACC_STATIC, "create",
                "()Ljava/util/Set;", null, null);
        method.visitCode();
        AbstractInsnNode end = PatchDedupPreSize.field(constructor);
        for (AbstractInsnNode n = initializer(constructor, count); n != end; n = n.getNext())
            if (n.getOpcode() >= 0) n.accept(method);
        method.visitInsn(ARETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();
        byte[] bytes = writer.toByteArray();
        Class<?> factory = new ClassLoader(VerifyDedupPreSize.class.getClassLoader()) {
            Class<?> define() { return defineClass("IdentitySetFactory", bytes, 0, bytes.length); }
        }.define();
        Set<Object> set = (Set<Object>) factory.getMethod("create").invoke(null);
        Field backing = set.getClass().getDeclaredField("m");
        backing.setAccessible(true);
        Object map = backing.get(set);
        require(map instanceof IdentityHashMap, "Initializer did not create identity map");
        int slots = ((Object[]) TABLE.get(map)).length;
        Object a = new String("equal");
        Object b = new String("equal");
        require(set.add(a) && set.add(b) && !set.add(a), "Identity/duplicate behavior changed");
        require(set.add(null) && !set.add(null) && set.size() == 3, "Null behavior changed");
        require(set.remove(a) && set.contains(b) && set.remove(null) && set.size() == 1,
                "Remove/contains behavior changed");
        return slots;
    }

    private record Sample(IdentityHashMap<Object, Boolean> map, long allocationNs,
                          long insertionNs, int initialSlots, int finalSlots) {
        long totalNs() { return allocationNs + insertionNs; }
        int resizes() { return Integer.numberOfTrailingZeros(finalSlots / initialSlots); }
    }

    private static Sample insert(Object[] keys, int count, boolean presized) throws Exception {
        long start = System.nanoTime();
        IdentityHashMap<Object, Boolean> map = presized
                ? new IdentityHashMap<>(PatchDedupPreSize.EXPECTED_SIZE) : new IdentityHashMap<>();
        long allocation = System.nanoTime() - start;
        int initial = ((Object[]) TABLE.get(map)).length;
        start = System.nanoTime();
        for (int i = 0; i < count; i++) map.put(keys[i], Boolean.TRUE);
        long elapsed = System.nanoTime() - start;
        return new Sample(map, allocation, elapsed, initial, ((Object[]) TABLE.get(map)).length);
    }

    public static void main(String[] args) throws Exception {
        ClassNode before;
        ClassNode after;
        int unchanged = 0;
        try (JarFile original = new JarFile(args[0]); JarFile patched = new JarFile(args[1])) {
            before = JeiFoamPatchIO.read(original, PatchDedupPreSize.TYPE);
            after = JeiFoamPatchIO.read(patched, PatchDedupPreSize.TYPE);
            List<String> originalNames = original.stream().map(e -> e.getName()).toList();
            require(originalNames.equals(patched.stream().map(e -> e.getName()).toList()),
                    "JAR inventory or order changed");
            for (String name : originalNames) {
                boolean equal;
                try (var a = original.getInputStream(original.getJarEntry(name));
                     var b = patched.getInputStream(patched.getJarEntry(name))) {
                    equal = Arrays.equals(a.readAllBytes(), b.readAllBytes());
                }
                require(equal != name.equals(PatchDedupPreSize.TYPE + ".class"),
                        "Unexpected changed/unchanged entry: " + name);
                if (equal) unchanged++;
            }
        }
        require(before.version == V1_8 && after.version == V1_8, "Runtime class must retain Java 8 version");
        for (MethodNode method : after.methods)
            new Analyzer<>(new BasicVerifier()).analyze(after.name, method);

        MethodNode originalConstructor = JeiFoamPatchIO.method(before, "<init>", "()V");
        MethodNode patchedConstructor = JeiFoamPatchIO.method(after, "<init>", "()V");
        int originalSlots = checkFactory(originalConstructor, 1);
        int patchedSlots = checkFactory(patchedConstructor, 5);
        require(originalSlots == 64 && patchedSlots == 2097152, "Unexpected initializer capacities");
        AbstractInsnNode first = initializer(patchedConstructor, 5);
        require(first instanceof TypeInsnNode t && t.getOpcode() == NEW
                && t.desc.equals("java/util/IdentityHashMap"), "Unexpected allocation");
        require(first.getNext().getNext() instanceof LdcInsnNode size
                && Integer.valueOf(PatchDedupPreSize.EXPECTED_SIZE).equals(size.cst), "Wrong expected size");
        // Undo exactly the five replacement instructions. Every other method, field,
        // optional-cache initializer and static initializer must normalize identically.
        AbstractInsnNode end = PatchDedupPreSize.field(patchedConstructor);
        int removed = 0;
        for (AbstractInsnNode n = first; n != end;) {
            AbstractInsnNode next = n.getNext();
            require(n.getOpcode() >= 0, "Unexpected metadata inside allocation");
            patchedConstructor.instructions.remove(n);
            n = next;
            removed++;
        }
        require(removed == 5, "Unexpected allocation length");
        patchedConstructor.instructions.insertBefore(end,
                initializer(originalConstructor, 1).clone(new HashMap<>()));
        require(Arrays.equals(normalized(before), normalized(after)), "Unrelated class behavior changed");

        Object[] keys = new Object[1_400_000];
        long hashChecksum = 0;
        for (int i = 0; i < keys.length; i++) {
            keys[i] = new Object();
            hashChecksum += System.identityHashCode(keys[i]);
        }
        for (int i = 0; i < 3; i++) {
            insert(keys, 50_000, false);
            insert(keys, 50_000, true);
        }
        Sample baseline = insert(keys, keys.length, false);
        Sample presized = insert(keys, keys.length, true);
        int mismatches = 0;
        for (Object key : keys) {
            if (baseline.map.get(key) != Boolean.TRUE || presized.map.get(key) != Boolean.TRUE
                    || baseline.map.put(key, Boolean.TRUE) != Boolean.TRUE
                    || presized.map.put(key, Boolean.TRUE) != Boolean.TRUE) mismatches++;
        }
        require(mismatches == 0 && baseline.map.size() == keys.length
                && presized.map.size() == keys.length, "Map contents/identity reinsertion mismatch");
        String json = String.format(Locale.ROOT, """
                {
                  "passed": true,
                  "java_version": "%s",
                  "runtime_class_major": 52,
                  "basic_verifier_methods": %d,
                  "unrelated_class_structure_unchanged": true,
                  "unchanged_jar_entries": %d,
                  "optional_and_static_caches_unchanged": true,
                  "factory_identity_null_duplicate_remove_checks": true,
                  "distinct_objects": %d,
                  "identity_hashes_precomputed": true,
                  "identity_hash_checksum": %d,
                  "identities_reused_between_variants": true,
                  "warmup_pairs_50000_objects": 3,
                  "measured_pairs": 1,
                  "measurement_order": ["default", "presized"],
                  "mismatches": %d,
                  "expected_max_size": 524288,
                  "default_allocation_ns": %d,
                  "default_insertion_ns": %d,
                  "default_total_ns": %d,
                  "presized_allocation_ns": %d,
                  "presized_insertion_ns": %d,
                  "presized_total_ns": %d,
                  "speedup_including_allocation": %.6f,
                  "default_initial_table_slots": %d,
                  "presized_initial_table_slots": %d,
                  "final_table_slots_both": %d,
                  "default_resizes_inferred_from_doubling": %d,
                  "presized_resizes_inferred_from_doubling": %d
                }
                """, System.getProperty("java.version"), before.methods.size(), unchanged,
                keys.length, hashChecksum, mismatches, baseline.allocationNs, baseline.insertionNs,
                baseline.totalNs(), presized.allocationNs, presized.insertionNs, presized.totalNs(),
                (double) baseline.totalNs() / presized.totalNs(), baseline.initialSlots,
                presized.initialSlots, baseline.finalSlots, baseline.resizes(), presized.resizes());
        require(baseline.finalSlots == presized.finalSlots, "Final table capacities differ");
        Files.writeString(Path.of(args[2]), json);
        System.out.print(json);
    }
}
