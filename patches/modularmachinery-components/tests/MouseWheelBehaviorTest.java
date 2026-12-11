import greedycraft.modularmachinery.MouseWheelCompat;
import hellfirepvp.modularmachinery.client.ClientMouseJEIGuiEventHandler;
import hellfirepvp.modularmachinery.client.util.DynamicMachineRenderContext;
import hellfirepvp.modularmachinery.common.integration.preview.StructurePreviewWrapper;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.jar.JarFile;
import mezz.jei.api.IRecipesGui;
import net.minecraft.client.gui.GuiScreen;
import net.minecraftforge.client.event.GuiScreenEvent.MouseInputEvent.Post;
import net.minecraftforge.client.event.GuiScreenEvent.MouseInputEvent.Pre;
import org.lwjgl.input.Mouse;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

/** Offline behavior tests use both installed Mouse implementations, without a native window. */
public final class MouseWheelBehaviorTest implements Opcodes {
    private static final GuiScreen RECIPES = new Recipes();
    private static final Field CURRENT = optional("current");
    private static int assertions;
    private static int scenarios;
    private static long timestamp = 1000L;
    private static Object consumer;
    private static Method draw;
    private static DynamicMachineRenderContext context;

    public static final class Recipes extends GuiScreen implements IRecipesGui {}

    public static void main(String[] args) throws Exception {
        check(args.length == 3, "Expected baseline candidate backend");
        ByteArrayOutputStream initOutput = new ByteArrayOutputStream();
        PrintStream previous = System.err;
        ClientMouseJEIGuiEventHandler handler;
        try {
            System.setErr(new PrintStream(initOutput, true, "UTF-8"));
            handler = new ClientMouseJEIGuiEventHandler();
        } finally {
            System.setErr(previous);
        }
        check(initOutput.size() == 0, "Handler initialization must not log an error/stack trace");
        createRealBlueprintConsumer(args[0]);
        for (int delta : new int[] {120, -120, 240, -240, 0}) {
            wheel(handler, delta / 120.0F, 0.0F, delta);
        }
        for (GuiScreen screen : new GuiScreen[] {new GuiScreen(), null, RECIPES}) {
            seed(1.0F, 0.0F);
            Object snapshot = snapshot();
            StructurePreviewWrapper.lastRenderMs = screen == RECIPES ? System.currentTimeMillis() - 500L
                    : System.currentTimeMillis();
            ClientMouseJEIGuiEventHandler.eventDWheelState = 120;
            handler.onMouseEventPre(new Pre(screen));
            check(ClientMouseJEIGuiEventHandler.eventDWheelState == 0, "Inactive GUI clears a stale blueprint delta");
            check(Mouse.getEventDWheel() == 120, "Ordinary GUI/JEI scrolling remains available");
            handler.onMouseEventPost(new Post(screen));
            restored(snapshot, 0.0F);
            scenarios++;
        }

        // drawInfo may consume the delta before Post. Restoration must not depend on that delta.
        seed(-1.0F, 0.0F);
        Object before = snapshot();
        active(handler);
        consume(true);
        check(ClientMouseJEIGuiEventHandler.eventDWheelState == 0, "Real drawInfo clears its delta");
        handler.onMouseEventPost(new Post(RECIPES));
        restored(before, 0.0F);
        check(Mouse.getEventDWheel() == -120, "Post restores even after the renderer consumed the delta");
        scenarios++;

        // A cancelled Forge input can skip Post. A later inactive Pre restores the same event.
        seed(1.0F, 0.0F);
        before = snapshot();
        active(handler);
        handler.onMouseEventPre(new Pre(new GuiScreen()));
        restored(before, 0.0F);
        check(Mouse.getEventDWheel() == 120, "Missing Post cannot leave the same event masked");
        scenarios++;

        // A late Post must not write an old nonzero delta into a new motion/button event.
        seed(-1.0F, 0.0F);
        active(handler);
        seed(0.0F, 0.375F);
        before = snapshot();
        handler.onMouseEventPost(new Post(RECIPES));
        restored(before, 0.375F);
        check(Mouse.getEventDWheel() == 0, "A new zero-wheel event is never overwritten");
        scenarios++;

        // Multiple native events before rendering must restore the most recent event only.
        seed(1.0F, 0.0F);
        active(handler);
        seed(-2.0F, 0.0F);
        before = snapshot();
        active(handler);
        check(ClientMouseJEIGuiEventHandler.eventDWheelState == -240, "Next event supplies its own signed delta");
        check(Mouse.getEventDWheel() == 0, "Second event is masked for JEI");
        handler.onMouseEventPost(new Post(RECIPES));
        restored(before, 0.0F);
        check(Mouse.getEventDWheel() == -240, "Rapid-event restoration keeps the latest wheel");
        scenarios++;

        if (CURRENT != null) {
            wheel(handler, 0.003F, 0.75F, 1);
            wheel(handler, -0.003F, -0.75F, -1);
            wheel(handler, 0.003F, 0.0F, 0);
            // No unmasked wheel reads between native events: capture must retain fractional carry.
            float carry = 0.0F;
            int steps = 0;
            int in = context.zoomInCalls;
            for (int i = 0; i < 4; i++) {
                seed(0.003F, carry);
                Object snapshot = snapshot();
                float total = 0.003F * 120.0F + carry;
                int expected = (int) total;
                carry = total - expected;
                active(handler);
                check(ClientMouseJEIGuiEventHandler.eventDWheelState == expected, "Tiny scrolls retain accumulated carry");
                check(Mouse.getEventDWheel() == 0, "Tiny scroll remains masked from JEI");
                handler.onMouseEventPost(new Post(RECIPES));
                restored(snapshot, carry);
                consume(true);
                if (expected > 0) steps++;
            }
            check(steps == 1 && context.zoomInCalls == in + 1, "Four tiny native scrolls produce exactly one zoom step");
            scenarios++;
            CURRENT.set(null, null);
            active(handler);
            check(ClientMouseJEIGuiEventHandler.eventDWheelState == 0, "No current event yields no zoom");
            handler.onMouseEventPost(new Post(RECIPES));
            check(CURRENT.get(null) == null, "No event is fabricated during restoration");
            scenarios++;
        }
        MouseWheelCompat.restore();
        check(new java.io.File(Mouse.class.getProtectionDomain().getCodeSource().getLocation().toURI()).isFile(),
                "Mouse must come from the installed backend JAR, not a fixture");
        System.out.println("PASS " + args[2] + ": " + scenarios + " scenarios, " + assertions
                + " assertions; real Mouse + original drawInfo wheel bytecode; no native window");
    }

    private static void wheel(ClientMouseJEIGuiEventHandler handler, float wheel, float carry, int expected)
            throws Exception {
        seed(wheel, carry);
        Object original = snapshot();
        int in = context.zoomInCalls;
        int out = context.zoomOutCalls;
        active(handler);
        check(ClientMouseJEIGuiEventHandler.eventDWheelState == expected, "Capture uses the real signed wheel accessor");
        check(Mouse.getEventDWheel() == 0 && Mouse.getEventDWheel() == 0, "JEI sees zero on repeated wheel reads");
        preserved(original);
        handler.onMouseEventPost(new Post(RECIPES));
        float residual = CURRENT == null ? carry : wheel * 120.0F + carry - expected;
        restored(original, residual);
        int reread = CURRENT == null ? expected : (int) (wheel * 120.0F + residual);
        check(Mouse.getEventDWheel() == reread, "Post restores the original event with the getter's updated carry");
        consume(false);
        check(ClientMouseJEIGuiEventHandler.eventDWheelState == expected, "Outside-preview draw does not consume wheel");
        consume(true);
        check(context.zoomInCalls == in + (expected > 0 ? 1 : 0), "Original positive branch zooms in once");
        check(context.zoomOutCalls == out + (expected < 0 ? 1 : 0), "Original negative branch zooms out once");
        check(ClientMouseJEIGuiEventHandler.eventDWheelState == 0, "Original renderer consumes the delta");
        consume(true);
        check(context.zoomInCalls == in + (expected > 0 ? 1 : 0)
                && context.zoomOutCalls == out + (expected < 0 ? 1 : 0), "Repeated frames do not repeat zoom");
        handler.onMouseEventPost(new Post(RECIPES));
        preserved(original);
        scenarios++;
    }

    private static void active(ClientMouseJEIGuiEventHandler handler) {
        StructurePreviewWrapper.lastRenderMs = System.currentTimeMillis();
        handler.onMouseEventPre(new Pre(RECIPES));
    }

    private static void consume(boolean inside) throws Exception {
        draw.invoke(consumer, 0, 160, 94, inside ? 50 : -1, 40);
    }

    private static void seed(float wheel, float carry) throws Exception {
        timestamp++;
        if (CURRENT != null) {
            Constructor<?> constructor = CURRENT.getType().getConstructor(Integer.TYPE, Boolean.TYPE,
                    Float.TYPE, Float.TYPE, Float.TYPE, Float.TYPE, Float.TYPE, Long.TYPE);
            CURRENT.set(null, constructor.newInstance(1, true, 123.25F, 456.5F, -4.5F, 3.25F, wheel, timestamp));
            optional("eventWheelCarry").setFloat(null, carry);
            optional("wheelCarry").setFloat(null, -0.625F);
        } else {
            optional("event_dwheel").setInt(null, Math.round(wheel * 120.0F));
            optional("event_nanos").setLong(null, timestamp);
            optional("event_x").setInt(null, 123);
            optional("event_y").setInt(null, 456);
            optional("event_dx").setInt(null, -4);
            optional("event_dy").setInt(null, 3);
            optional("eventButton").setInt(null, 1);
            optional("eventState").setBoolean(null, true);
            optional("dwheel").setInt(null, 77);
        }
    }

    private static Object snapshot() throws Exception {
        if (CURRENT != null) return CURRENT.get(null);
        Map<String, Object> values = new LinkedHashMap<String, Object>();
        for (String name : new String[] {"event_x", "event_y", "event_dx", "event_dy", "eventButton",
                "eventState", "event_nanos", "dwheel"}) values.put(name, optional(name).get(null));
        return values;
    }

    private static void preserved(Object original) throws Exception {
        if (CURRENT != null) {
            Object now = CURRENT.get(null);
            for (String name : new String[] {"button", "pressed", "x", "y", "dx", "dy", "timestampNs"}) {
                Method accessor = CURRENT.getType().getMethod(name);
                check(accessor.invoke(original).equals(accessor.invoke(now)), "Mouse event attribute preserved: " + name);
            }
            check(optional("wheelCarry").getFloat(null) == -0.625F, "Polled wheel accumulator is untouched");
        } else {
            check(original.equals(snapshot()), "Position/button/motion/time/polled wheel remain unchanged");
        }
    }

    private static void restored(Object original, float carry) throws Exception {
        preserved(original);
        if (CURRENT != null) {
            check(CURRENT.get(null) == original, "Exact immutable event identity restored");
            check(Float.floatToIntBits(optional("eventWheelCarry").getFloat(null)) == Float.floatToIntBits(carry),
                    "Fractional carry restored exactly");
        }
    }

    private static Field optional(String name) {
        for (Field field : Mouse.class.getDeclaredFields()) {
            if (field.getName().equals(name)) {
                field.setAccessible(true);
                return field;
            }
        }
        return null;
    }

    private static void check(boolean condition, String message) {
        assertions++;
        if (!condition) throw new AssertionError(message);
    }

    private static void createRealBlueprintConsumer(String baseline) throws Exception {
        ClassNode source;
        try (JarFile jar = new JarFile(baseline, false)) { source = PatchMouseWheel.read(jar, PatchMouseWheel.PREVIEW); }
        MethodNode original = null;
        for (MethodNode method : source.methods) if (method.name.equals("drawInfo")) original = method;
        check(original != null, "Real StructurePreviewWrapper.drawInfo found");
        AbstractInsnNode wheel = null;
        for (AbstractInsnNode node : original.instructions) {
            if (node instanceof FieldInsnNode && node.getOpcode() == GETSTATIC
                    && ((FieldInsnNode) node).owner.equals(PatchMouseWheel.HANDLER)
                    && ((FieldInsnNode) node).name.equals("eventDWheelState")) { wheel = node; break; }
        }
        check(wheel != null, "Real renderer reads the handler's pending delta");
        AbstractInsnNode guard = wheel.getPrevious();
        while (!(guard instanceof MethodInsnNode) || !((MethodInsnNode) guard).name.equals("isMouseOver")) {
            guard = guard.getPrevious();
            check(guard != null, "Original hover guard found");
        }
        AbstractInsnNode branch = next(guard);
        check(branch instanceof JumpInsnNode && branch.getOpcode() == IFEQ, "Original hover branch found");
        LabelNode end = ((JumpInsnNode) branch).label;
        AbstractInsnNode start = guard;
        for (int i = 0; i < 5; i++) start = previous(start);
        check(start.getOpcode() == ALOAD && ((VarInsnNode) start).var == 0, "Original wheel region boundary");
        String name = "gc112tests/OriginalBlueprintWheel";
        ClassNode target = new ClassNode();
        target.version = V1_8; target.access = ACC_PUBLIC | ACC_SUPER; target.name = name;
        target.superName = "java/lang/Object";
        target.fields.add(new FieldNode(ACC_PUBLIC, "dynamnicContext",
                "Lhellfirepvp/modularmachinery/client/util/DynamicMachineRenderContext;", null, null));
        MethodNode init = new MethodNode(ACC_PUBLIC, "<init>", "()V", null, null);
        init.instructions.add(new VarInsnNode(ALOAD, 0));
        init.instructions.add(new MethodInsnNode(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false));
        init.instructions.add(new InsnNode(RETURN));
        target.methods.add(init);
        MethodNode originalHover = PatchMouseWheel.method(source, "isMouseOver", "(IIII)Z");
        MethodNode hover = new MethodNode(originalHover.access, originalHover.name, originalHover.desc,
                originalHover.signature, originalHover.exceptions.toArray(new String[0]));
        originalHover.accept(hover);
        target.methods.add(hover);
        MethodNode copied = new MethodNode(ACC_PUBLIC, "drawWheel", "(IIIII)V", null, null);
        Map<LabelNode, LabelNode> labels = new HashMap<LabelNode, LabelNode>();
        for (AbstractInsnNode node : original.instructions) {
            if (node instanceof LabelNode) labels.put((LabelNode) node, new LabelNode());
        }
        int zoomCalls = 0;
        int consumption = 0;
        for (AbstractInsnNode node = start; node != null; node = node.getNext()) {
            if (!(node instanceof FrameNode) && !(node instanceof LineNumberNode)) {
                AbstractInsnNode clone = node.clone(labels);
                if (clone instanceof FieldInsnNode) {
                    FieldInsnNode field = (FieldInsnNode) clone;
                    if (field.owner.equals(source.name)) field.owner = name;
                    if (field.owner.equals(PatchMouseWheel.HANDLER) && field.getOpcode() == PUTSTATIC) consumption++;
                } else if (clone instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) clone;
                    if (call.owner.equals(source.name)) call.owner = name;
                    if (call.name.equals("zoomIn") || call.name.equals("zoomOut")) zoomCalls++;
                }
                copied.instructions.add(clone);
            }
            if (node == end) break;
        }
        check(zoomCalls == 2 && consumption == 1, "Copied real positive/negative/consume branches");
        copied.instructions.add(new InsnNode(RETURN));
        target.methods.add(copied);
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        target.accept(writer);
        Class<?> type = new ConsumerLoader().define(name.replace('/', '.'), writer.toByteArray());
        consumer = type.getConstructor().newInstance();
        context = new DynamicMachineRenderContext();
        type.getField("dynamnicContext").set(consumer, context);
        draw = type.getMethod("drawWheel", Integer.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE);
    }

    private static AbstractInsnNode previous(AbstractInsnNode node) {
        do { node = node.getPrevious(); } while (node != null && node.getOpcode() < 0);
        return node;
    }

    private static AbstractInsnNode next(AbstractInsnNode node) {
        do { node = node.getNext(); } while (node != null && node.getOpcode() < 0);
        return node;
    }

    private static final class ConsumerLoader extends ClassLoader {
        Class<?> define(String name, byte[] bytes) { return defineClass(name, bytes, 0, bytes.length); }
    }
}
