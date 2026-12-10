import com.google.gson.*;
import java.io.ByteArrayInputStream;
import java.lang.reflect.*;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.apache.logging.log4j.core.layout.PatternLayout;
import software.bernie.geckolib3.file.AnimationFile;
import software.bernie.geckolib3.molang.MolangRegistrar;
import software.bernie.shadowed.eliotlash.mclib.math.IValue;
import software.bernie.shadowed.eliotlash.molang.MolangParser;

/** One offline suite against the real JAR's loader, JSON utilities and deserializer. */
public final class VerifyGeckoAnimations {
    static final String JSON = "software.bernie.geckolib3.util.json.JsonAnimationUtils";
    static final String LOADER = "software.bernie.geckolib3.file.AnimationFileLoader";
    static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    static int validFiles, animations, skippedFiles, syntheticChecks, malformedInputs, errorLogs;

    static final class IsolatedAnimations extends URLClassLoader {
        IsolatedAnimations(URL url) { super(new URL[] { url }, VerifyGeckoAnimations.class.getClassLoader()); }
        @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.equals(JSON) || name.equals(LOADER)) {
                synchronized (getClassLoadingLock(name)) {
                    Class<?> type = findLoadedClass(name);
                    if (type == null) type = findClass(name);
                    if (resolve) resolveClass(type);
                    return type;
                }
            }
            return super.loadClass(name, resolve);
        }
    }
    static final class Capture extends AbstractAppender {
        Capture() { super("animation-format", null, PatternLayout.createDefaultLayout(), false, Property.EMPTY_ARRAY); }
        @Override public void append(LogEvent event) {
            if (event.getLevel().isMoreSpecificThan(Level.ERROR)) errorLogs++;
        }
    }
    static final class Parser {
        final Method entries, load;
        final Object loader;
        Parser(ClassLoader classes) throws Exception {
            entries = classes.loadClass(JSON).getMethod("getAnimations", JsonObject.class);
            Class<?> type = classes.loadClass(LOADER);
            loader = type.getConstructor().newInstance();
            load = type.getMethod("loadAllAnimations", MolangParser.class, ResourceLocation.class, IResourceManager.class);
        }
        @SuppressWarnings("unchecked")
        Set<Map.Entry<String, JsonElement>> entries(JsonObject root) throws Exception {
            return (Set<Map.Entry<String, JsonElement>>) invoke(entries, null, root);
        }
        AnimationFile load(String location, String content) throws Exception {
            final byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
            IResourceManager manager = resource -> new IResource() {
                @Override public java.io.InputStream func_110527_b() { return new ByteArrayInputStream(bytes); }
            };
            MolangParser parser = new MolangParser();
            MolangRegistrar.registerVars(parser);
            parser.setValue("query.anim_time", 1.25);
            return (AnimationFile) invoke(load, loader, parser, new ResourceLocation(location), manager);
        }
    }
    static Object invoke(Method method, Object receiver, Object... args) throws Exception {
        try { return method.invoke(receiver, args); }
        catch (InvocationTargetException error) {
            Throwable cause = error.getCause();
            if (cause instanceof Exception) throw (Exception) cause;
            if (cause instanceof Error) throw (Error) cause;
            throw new AssertionError(cause);
        }
    }
    static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
    static JsonObject root(String content) { return GSON.fromJson(content, JsonObject.class); }

    // Include every animation field and every keyframe; evaluate Molang values with the same registered variables.
    static JsonElement snapshot(Object value) throws Exception {
        if (value == null) return JsonNull.INSTANCE;
        if (value instanceof String) return new JsonPrimitive((String) value);
        if (value instanceof Number) return new JsonPrimitive((Number) value);
        if (value instanceof Boolean) return new JsonPrimitive((Boolean) value);
        if (value instanceof Enum<?>) return new JsonPrimitive(((Enum<?>) value).name());
        if (value instanceof IValue) {
            JsonObject result = new JsonObject();
            result.addProperty("type", value.getClass().getName());
            result.addProperty("value", ((IValue) value).get());
            return result;
        }
        if (value instanceof Map<?, ?>) {
            JsonObject result = new JsonObject();
            Map<String, Object> sorted = new TreeMap<>();
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) sorted.put((String) entry.getKey(), entry.getValue());
            for (Map.Entry<String, Object> entry : sorted.entrySet()) result.add(entry.getKey(), snapshot(entry.getValue()));
            return result;
        }
        if (value instanceof Iterable<?>) {
            JsonArray result = new JsonArray();
            for (Object item : (Iterable<?>) value) result.add(snapshot(item));
            return result;
        }
        require(value.getClass().getName().startsWith("software.bernie."), "Unexpected snapshot type: " + value.getClass());
        Map<String, Object> fields = new TreeMap<>();
        for (Class<?> type = value.getClass(); type != Object.class; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) continue;
                field.setAccessible(true);
                fields.put(field.getName(), field.get(value));
            }
        }
        return snapshot(fields);
    }
    static void valid(Parser original, Parser patched, String location, String content) throws Exception {
        JsonObject root = root(content);
        Set<Map.Entry<String, JsonElement>> expected = original.entries(root);
        Set<Map.Entry<String, JsonElement>> actual = patched.entries(root);
        require(expected.equals(actual), "Changed animation entries: " + location);
        for (Map.Entry<String, JsonElement> entry : actual) {
            require(entry.getValue() == root.getAsJsonObject("animations").get(entry.getKey()), "Changed JSON identity");
        }
        AnimationFile left = original.load(location, content);
        AnimationFile right = patched.load(location, content);
        require(right.getAllAnimations().size() == expected.size(), "Lost animations: " + location);
        require(snapshot(left).equals(snapshot(right)), "Changed animation/keyframe data: " + location);
    }
    static void skipped(Parser patched, String location, String content) throws Exception {
        JsonObject root = root(content);
        String before = GSON.toJson(root);
        require(patched.entries(root).isEmpty(), "Unrelated entries were not skipped: " + location);
        require(GSON.toJson(root).equals(before), "Mutated unrelated JSON");
        require(patched.load(location, content).getAllAnimations().isEmpty(), "Unrelated animation loaded");
    }
    static String failure(Parser parser, String content) throws Exception {
        try { parser.load("custom:animations/malformed.json", content); }
        catch (RuntimeException error) { return error.getClass().getName() + ":" + error.getMessage(); }
        throw new AssertionError("Malformed genuine animation was silently discarded");
    }
    public static void main(String[] args) throws Exception {
        org.apache.logging.log4j.core.Logger logger = (org.apache.logging.log4j.core.Logger) LogManager.getRootLogger();
        Capture capture = new Capture(); capture.start(); logger.addAppender(capture);
        boolean reproduced = false;
        try (IsolatedAnimations oldClasses = new IsolatedAnimations(Paths.get(args[0]).toUri().toURL());
             IsolatedAnimations newClasses = new IsolatedAnimations(Paths.get(args[1]).toUri().toURL())) {
            Parser original = new Parser(oldClasses), patched = new Parser(newClasses);
            JsonArray corpus = GSON.fromJson(new String(Files.readAllBytes(Paths.get(args[2])), StandardCharsets.UTF_8), JsonArray.class);
            for (JsonElement item : corpus) {
                JsonObject entry = item.getAsJsonObject();
                String location = entry.get("location").getAsString();
                String content = new String(Files.readAllBytes(Paths.get(entry.get("file").getAsString())), StandardCharsets.UTF_8);
                if (entry.get("gecko_format").getAsBoolean()) {
                    valid(original, patched, location, content);
                    validFiles++; animations += root(content).getAsJsonObject("animations").size();
                } else {
                    try { original.entries(root(content)); }
                    catch (NullPointerException expected) {
                        if (location.equals("mobends:animations/player_anim_harvest.json")) reproduced = true;
                    }
                    skipped(patched, location, content); skippedFiles++;
                }
            }
            require(reproduced, "Original Mo' Bends NPE was not reproduced");
            require(validFiles > 0 && animations > 0 && skippedFiles > 0, "Incomplete real resource corpus");
            require(patched.entries(null).isEmpty(), "Null JSON root was not skipped"); syntheticChecks++;
            for (String content : new String[] { "{}", "{\"meta\":\"Blender\",\"bones\":{}}",
                    "{\"animations\":null}", "{\"animations\":[]}", "{\"animations\":\"other format\"}",
                    "{\"animations\":5}", "{\"animations\":false}" }) {
                skipped(patched, "any_namespace:animations/unrelated.json", content); syntheticChecks++;
            }
            String sample = "{\"animations\":{\"animation.regression\":{\"loop\":true,\"animation_length\":2,"
                    + "\"bones\":{\"root\":{\"position\":[1,2,3],\"rotation\":[0,45,90],\"scale\":1}},"
                    + "\"sound_effects\":{\"0.5\":{\"effect\":\"test\"}},"
                    + "\"particle_effects\":{\"1\":{\"effect\":\"spark\",\"locator\":\"root\"}},"
                    + "\"timeline\":{\"1.5\":[\"custom_instruction\"]}}}}";
            for (String location : new String[] { "mobends:animations/valid.json", "custom:animations/valid.json" }) {
                valid(original, patched, location, sample); syntheticChecks++;
            }
            valid(original, patched, "custom:animations/empty.json", "{\"animations\":{}}"); syntheticChecks++;
            JsonObject live = root("{\"animations\":{}}");
            Set<Map.Entry<String, JsonElement>> oldEntries = original.entries(live), newEntries = patched.entries(live);
            live.getAsJsonObject("animations").add("live", new JsonObject());
            require(oldEntries.equals(newEntries) && newEntries.size() == 1, "Changed live animation entries");
            newEntries.clear();
            require(live.getAsJsonObject("animations").size() == 0, "Changed entry-set mutation behavior"); syntheticChecks++;
            for (String value : new String[] { "5", "null", "[]", "true", "\"bad\"" }) {
                String malformed = "{\"animations\":{\"broken\":" + value + "}}";
                require(patched.entries(root(malformed)).size() == 1, "Filtered a genuine animation entry");
                require(failure(original, malformed).equals(failure(patched, malformed)), "Changed genuine format errors");
                syntheticChecks++; malformedInputs++;
            }
            for (String malformed : new String[] { "{\"animations\":{", "[]" }) {
                require(failure(original, malformed).equals(failure(patched, malformed)), "Changed JSON reader errors");
                syntheticChecks++; malformedInputs++;
            }
            require(errorLogs == 0, "Unexpected ERROR logs: " + errorLogs);
        } finally { logger.removeAppender(capture); capture.stop(); }
        JsonObject result = new JsonObject();
        result.addProperty("suite", "PASS");
        result.addProperty("original_mobends_npe_reproduced", reproduced);
        result.addProperty("real_valid_animation_files", validFiles);
        result.addProperty("real_animations_preserved", animations);
        result.addProperty("real_unrelated_files_skipped", skippedFiles);
        result.addProperty("synthetic_checks", syntheticChecks);
        result.addProperty("malformed_inputs_preserved", malformedInputs);
        result.addProperty("animation_or_keyframe_mismatches", 0);
        result.addProperty("error_logs", errorLogs);
        result.addProperty("test_suite_passes", 1);
        Files.write(Paths.get(args[3]), (GSON.toJson(result) + "\n").getBytes(StandardCharsets.UTF_8));
        System.out.println(GSON.toJson(result));
    }
}
