package net.minecraft.launchwrapper.blitz;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.security.ProtectionDomain;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

/** Acceptance-only agent. Never installed into the game/mods directory. */
public final class StartupProbe implements ClassFileTransformer, Opcodes {
    // LaunchWrapper's existing parent-first exclusion shares this acceptance-only
    // agent with transformed game classes; avoids duplicate timing singletons.
    static final String HOOK = "net/minecraft/launchwrapper/blitz/StartupProbe";
    static final long START = System.nanoTime();
    static final ThreadLocal<Deque<Timing>> ACTIVE = new ThreadLocal<Deque<Timing>>() {
        @Override protected Deque<Timing> initialValue() { return new ArrayDeque<Timing>(); }
    };
    static final Map<String, long[]> TOTALS = new LinkedHashMap<String, long[]>();
    static final Map<String, Integer> SAMPLES = new HashMap<String, Integer>();
    static volatile long menuAt;
    static volatile boolean finished;
    static final class Timing {
        final String key; final long start = System.nanoTime();
        Timing(String key) { this.key = key; }
    }
    static void print(String message) {
        System.out.printf(Locale.ROOT, "[BLITZ-PROBE +%.3fs] %s%n", (System.nanoTime() - START) / 1e9, message);
    }
    public static void enter(String key) {
        ACTIVE.get().push(new Timing(key));
        if (key.startsWith("reload")) {
            print("ENTER " + key + " ImageIO.disk=" + javax.imageio.ImageIO.getUseCache());
            for (StackTraceElement e : Thread.currentThread().getStackTrace())
                if (!e.getClassName().equals(StartupProbe.class.getName())) print("CALLER " + e);
        }
    }
    public static void exit(String key) {
        Deque<Timing> active = ACTIVE.get(); if (active.isEmpty()) return;
        Timing timing = active.pop();
        if (!timing.key.equals(key)) { print("UNBALANCED " + timing.key + " / " + key); return; }
        long elapsed = System.nanoTime() - timing.start;
        synchronized (TOTALS) {
            long[] totals = TOTALS.get(key); if (totals == null) { totals = new long[2]; TOTALS.put(key, totals); }
            totals[0]++; totals[1] += elapsed;
        }
        if (elapsed > 100000000L || key.startsWith("reload"))
            print("EXIT " + key + " ms=" + elapsed / 1e6);
    }
    public static void modEnter(Object container, Object event) {
        String id;
        try { id = String.valueOf(container.getClass().getMethod("getModId").invoke(container)); }
        catch (Exception e) { id = container.getClass().getSimpleName(); }
        enter("mod " + id + " " + event.getClass().getSimpleName());
    }
    public static void modExit() {
        Deque<Timing> active = ACTIVE.get(); if (!active.isEmpty()) exit(active.peek().key);
    }
    public static void gui(Object gui) {
        if (gui == null || menuAt != 0) return;
        String name = gui.getClass().getName();
        if (name.equals("net.minecraft.client.gui.GuiMainMenu") || name.equals("lumien.custommainmenu.gui.GuiCustom")) {
            menuAt = System.nanoTime(); print("MENU " + name);
        }
    }
    public static void summary() {
        if (finished) return; finished = true;
        synchronized (TOTALS) {
            for (Map.Entry<String, long[]> entry : TOTALS.entrySet())
                if (!entry.getKey().startsWith("mod ") || entry.getValue()[1] > 100000000L)
                    print("TOTAL " + entry.getKey() + " calls=" + entry.getValue()[0] + " ms=" + entry.getValue()[1] / 1e6);
        }
        List<Map.Entry<String, Integer>> samples;
        synchronized (SAMPLES) { samples = new ArrayList<Map.Entry<String, Integer>>(SAMPLES.entrySet()); }
        Collections.sort(samples, (a, b) -> Integer.compare(b.getValue(), a.getValue()));
        for (int i = 0; i < Math.min(50, samples.size()); i++) print("SAMPLE " + samples.get(i));
        print("ACCEPTANCE " + (menuAt != 0 ? "MENU_REACHED" : "NO_MENU"));
    }
    public static void premain(String ignored, Instrumentation instrumentation) {
        instrumentation.addTransformer(new StartupProbe());
        Runtime.getRuntime().addShutdownHook(new Thread(StartupProbe::summary, "BlitzSummary"));
        Thread sampler = new Thread(() -> {
            Thread client = null;
            while (!finished) {
                try {
                    if (client == null) for (Thread t : Thread.getAllStackTraces().keySet())
                        if (t.getName().equals("Client thread")) { client = t; break; }
                    if (client != null) {
                        StackTraceElement[] stack = client.getStackTrace();
                        StringBuilder key = new StringBuilder();
                        for (int i = 0; i < Math.min(7, stack.length); i++) key.append(stack[i]).append(" <- ");
                        synchronized (SAMPLES) { SAMPLES.put(key.toString(), SAMPLES.getOrDefault(key.toString(), 0) + 1); }
                    }
                    if (menuAt != 0 && System.nanoTime() - menuAt > 5000000000L) {
                        summary(); System.exit(0); return;
                    }
                    Thread.sleep(50);
                } catch (InterruptedException e) { return; }
            }
        }, "BlitzStartupSampler");
        sampler.setDaemon(true); sampler.start();
        print("Agent started; 50ms main-thread sampling");
    }
    static InsnList hook(String method, String key) {
        InsnList list = new InsnList(); list.add(new LdcInsnNode(key));
        list.add(new MethodInsnNode(INVOKESTATIC, HOOK, method, "(Ljava/lang/String;)V", false)); return list;
    }
    @Override public byte[] transform(ClassLoader loader, String name, Class<?> redef, ProtectionDomain domain, byte[] bytes) {
        if (name == null || !(name.equals("net/minecraft/client/Minecraft")
                || name.equals("net/minecraft/client/resources/SimpleReloadableResourceManager")
                || name.equals("net/minecraftforge/fml/common/FMLModContainer")
                || name.equals("slimeknights/tconstruct/smeltery/OredictMeltingIndex")
                || name.equals("net/minecraft/client/renderer/texture/TextureMap"))) return null;
        try {
            ClassReader reader = new ClassReader(bytes); ClassNode type = new ClassNode(); reader.accept(type, 0);
            boolean changed = false;
            for (MethodNode m : type.methods) {
                String key = null; boolean mod = false;
                if (name.endsWith("/Minecraft")) {
                    if (m.desc.equals("()V") && (m.name.equals("func_110436_a") || m.name.equals("refreshResources"))) key = "reload Minecraft";
                    if ((m.name.equals("func_147108_a") || m.name.equals("displayGuiScreen")) && Type.getArgumentTypes(m.desc).length == 1) {
                        InsnList list = new InsnList(); list.add(new VarInsnNode(ALOAD, 1));
                        list.add(new MethodInsnNode(INVOKESTATIC, HOOK, "gui", "(Ljava/lang/Object;)V", false));
                        m.instructions.insert(list); changed = true;
                    }
                } else if (name.endsWith("/SimpleReloadableResourceManager")
                        && (m.name.equals("func_110541_a") || m.name.equals("reloadResources"))) key = "reload ResourceManager";
                else if (name.endsWith("/FMLModContainer") && m.name.equals("handleModStateEvent")) { key = "mod"; mod = true; }
                else if (name.endsWith("/OredictMeltingIndex") && m.name.equals("refreshMelting")) key = "melting.refresh";
                else if (name.endsWith("/TextureMap") && (m.name.equals("func_110571_b") || m.name.equals("loadTextureAtlas"))) key = "texture.atlas";
                if (key == null) continue;
                for (AbstractInsnNode n : m.instructions.toArray()) if (n.getOpcode() >= IRETURN && n.getOpcode() <= RETURN) {
                    if (mod) m.instructions.insertBefore(n, new MethodInsnNode(INVOKESTATIC, HOOK, "modExit", "()V", false));
                    else m.instructions.insertBefore(n, hook("exit", key));
                }
                if (mod) {
                    InsnList list = new InsnList(); list.add(new VarInsnNode(ALOAD, 0)); list.add(new VarInsnNode(ALOAD, 1));
                    list.add(new MethodInsnNode(INVOKESTATIC, HOOK, "modEnter", "(Ljava/lang/Object;Ljava/lang/Object;)V", false)); m.instructions.insert(list);
                } else m.instructions.insert(hook("enter", key));
                new Analyzer<BasicValue>(new BasicVerifier()).analyze(type.name, m); changed = true;
            }
            if (!changed) return null;
            ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS); type.accept(writer);
            print("Instrumented " + name); return writer.toByteArray();
        } catch (Throwable error) { print("INSTRUMENTATION_FAILED " + name + " " + error); return null; }
    }
}
