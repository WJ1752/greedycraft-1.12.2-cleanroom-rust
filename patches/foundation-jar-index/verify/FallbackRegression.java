import java.io.*;
import java.lang.reflect.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import top.outlands.foundation.boot.ActualClassLoader;
import top.outlands.foundation.boot.JarResourceIndex;

/** Production addURL regressions; uses the existing differential oracle. */
final class FallbackRegression {
    private static final int SAMPLE_SIZE = 6000;
    private static final String GENERATED = "__gc112_asmgen__/Generated.class";
    private static final String ENCODED = "__gc112_asmgen__/handler bytes #%.txt";

    static void run(Path work, URL[] production, List<String> existing,
            List<String> sameDirectoryMisses, List<String> newDirectoryMisses) throws Exception {
        IndexVerifier.same(646, production.length, "fallback regression production URL count");
        IndexVerifier.same(SAMPLE_SIZE, existing.size(), "fallback regression existing names");
        List<String> missing = new ArrayList<>(sameDirectoryMisses); missing.addAll(newDirectoryMisses);
        IndexVerifier.same(SAMPLE_SIZE, missing.size(), "fallback regression missing names");
        Path base = work.resolve("global-fallback-regression"); Files.createDirectories(base);
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("instrumentationPositiveControl", instrumentationControl(base));
        List<Map<String, Object>> cases = new ArrayList<>();
        cases.add(productionCase("asmgen-before-production", true, production, existing, missing));
        cases.add(productionCase("asmgen-after-production", false, production, existing, missing));
        unindexedCases(base, cases);
        long single = 0, multiple = 0;
        for (Map<String, Object> result : cases) {
            single += (long) result.get("superFindResourceCalls");
            multiple += (long) result.get("superFindResourcesCalls");
        }
        report.put("cases", cases); report.put("passed", true);
        report.put("instrumentedSuperFindResourceSites", MemoryAgent.superFindResourceSites);
        report.put("instrumentedSuperFindResourcesSites", MemoryAgent.superFindResourcesSites);
        report.put("superFindResourceCalls", single); report.put("superFindResourcesCalls", multiple);
        IndexVerifier.metrics.put("globalFallbackRegression", report);
        // These totals cover regression windows only; the null-name positive
        // control deliberately calls super. Dynamic replay uses ordered slots.
        IndexVerifier.metrics.put("superFindResourceCalls", single);
        IndexVerifier.metrics.put("superFindResourcesCalls", multiple);
        try (java.util.stream.Stream<Path> paths = Files.walk(base)) {
            for (Path path : paths.filter(Files::isRegularFile).toList()) Files.delete(path);
        }
        System.out.println("GLOBAL FALLBACK PASS productionJars=646 existingPerOrder=6000 missingPerOrder=6000"
                + " missingClassPathEntries=10 delegate=false superFindResourceCalls=" + single
                + " superFindResourcesCalls=" + multiple);
    }

    private static Map<String, Object> instrumentationControl(Path base) throws Exception {
        Path control = IndexVerifier.jar(base.resolve("instrumentation-control.jar"), IndexVerifier.manifest(null, false),
                Map.of("control.txt", IndexVerifier.text("super-call-positive-control")));
        try (IndexVerifier.Vanilla vanilla = new IndexVerifier.Vanilla(IndexVerifier.url(control));
                ActualClassLoader actual = new ActualClassLoader(new URL[]{IndexVerifier.url(control)})) {
            IndexVerifier.require(MemoryAgent.instrumentation != null, "regression requires -javaagent:memory-agent.jar");
            IndexVerifier.require(MemoryAgent.transformationFailure == null,
                    "super-call instrumentation failed: " + MemoryAgent.transformationFailure);
            IndexVerifier.require(MemoryAgent.class.getClassLoader() == JarResourceIndex.class.getClassLoader(),
                    "counter and candidate helper must share a class loader");
            IndexVerifier.require(MemoryAgent.superFindResourceSites > 0 && MemoryAgent.superFindResourcesSites > 0,
                    "agent did not instrument candidate helper superclass invocations");
            // Null names deliberately retain the JDK path even when rare
            // dynamic appearance is handled by ordered slots instead of super.
            Calls before = new Calls();
            IndexVerifier.same(nullLookup(vanilla, false), nullLookup(actual, false), "null-name findResource JDK outcome");
            IndexVerifier.same(nullLookup(vanilla, true), nullLookup(actual, true), "null-name findResources JDK outcome");
            IndexVerifier.same(1L, before.single(), "actual invokespecial findResource positive control");
            IndexVerifier.same(1L, before.multiple(), "actual invokespecial findResources positive control");
            return Map.of("superFindResourceCalls", before.single(), "superFindResourcesCalls", before.multiple());
        }
    }

    private static String nullLookup(URLClassLoader loader, boolean enumerate) throws Exception {
        try {
            return enumerate ? IndexVerifier.urls(loader.findResources(null)).toString()
                    : IndexVerifier.external(loader.findResource(null));
        } catch (RuntimeException failure) {
            return failure.getClass().getName();
        }
    }

    static void protocolAliases() throws Exception {
        GeneratedHandler handler = new GeneratedHandler(Map.of(GENERATED, IndexVerifier.text("alias-handler")), 8173);
        URL anonymous = new URL("asmgen", null, -1, "/", handler);
        // Relative parsing can replace a null host with ""; vary only the fragment.
        URL anonymousFragment = new URL("asmgen", null, -1, "/#fragment-only-alias", handler);
        URL host = new URL("asmgen", "LOCALHOST", -1, "/", handler);
        URL explicitPort = new URL("asmgen", "localhost", 8173, "/#explicit-default-port", handler);
        URL upperHost = new URL("asmgen", "LOCALHOST", 8173, "/#same-host-case-alias", handler);
        List<Map<String, Object>> report = new ArrayList<>();
        for (URL[] roots : Arrays.asList(new URL[]{anonymous, anonymousFragment}, new URL[]{host, explicitPort, upperHost})) {
            String label = roots.length == 2 ? "asmgen-fragment-aliases" : "asmgen-host-and-default-port-aliases";
            Calls before = new Calls();
            try (IndexVerifier.Vanilla vanilla = new IndexVerifier.Vanilla();
                    ActualClassLoader actual = new ActualClassLoader(new URL[0])) {
                for (URL root : roots) add(vanilla, actual, root);
                IndexVerifier.same(roots.length, vanilla.getURLs().length, label + " aliases must reach URLClassPath");
                IndexVerifier.same(roots.length, actual.getURLs().length, label + " registered root count");
                IndexVerifier.compare(vanilla, actual, GENERATED); IndexVerifier.compare(vanilla, actual, "alias-missing.class");
                IndexVerifier.same(1, Collections.list(actual.findResources(GENERATED)).size(), label + " deduplicated enumeration");
                active(actual, 0, label);
                IndexVerifier.same(0L, before.single(), label + " actual superclass findResource calls");
                IndexVerifier.same(0L, before.multiple(), label + " actual superclass findResources calls");
                report.add(Map.of("scenario", label, "registeredRoots", roots.length, "enumeratedResources", 1,
                        "delegate", false, "superFindResourceCalls", before.single(), "superFindResourcesCalls", before.multiple()));
            }
        }
        IndexVerifier.metrics.put("customProtocolAliases", report);
    }

    private static Map<String, Object> productionCase(String label, boolean first, URL[] production,
            List<String> existing, List<String> missing) throws Exception {
        Map<String, byte[]> resources = new LinkedHashMap<>();
        resources.put(GENERATED, IndexVerifier.text("asmgen-generated-bytes"));
        resources.put(ENCODED, IndexVerifier.text("asmgen-handler-with-encoded-path"));
        for (String name : existing.subList(0, 3)) resources.put(name, IndexVerifier.text("asmgen-shadow:" + name));
        GeneratedHandler handler = new GeneratedHandler(resources);
        // Deliberately use FML's constructor form; no global protocol factory.
        URL generated = new URL("asmgen", null, -1, "/", handler);
        Calls before = new Calls();
        try (IndexVerifier.Vanilla vanilla = new IndexVerifier.Vanilla();
                ActualClassLoader actual = new ActualClassLoader(new URL[0])) {
            if (first) add(vanilla, actual, generated);
            for (URL root : production) add(vanilla, actual, root);
            if (!first) add(vanilla, actual, generated);
            active(actual, 10, label + " after addURL");
            IndexVerifier.same(Arrays.stream(vanilla.getURLs()).map(IndexVerifier::external).toList(),
                    Arrays.stream(actual.getURLs()).map(IndexVerifier::external).toList(), label + " root order");
            IndexVerifier.require(actual.getURLs()[first ? 0 : production.length] == generated,
                    label + " addURL must retain the handler-bearing root URL object");
            handlerSlot(actual, generated, handler);
            IndexVerifier.compare(vanilla, actual, GENERATED); IndexVerifier.compare(vanilla, actual, ENCODED);
            IndexVerifier.same(first, "asmgen".equals(actual.findResource(existing.get(0)).getProtocol()),
                    label + " indexed/custom overlap must honor urlOrder");
            int checked = 0;
            for (String name : existing) {
                IndexVerifier.require(vanilla.findResource(name) != null, label + " existing sample: " + name);
                IndexVerifier.compare(vanilla, actual, name);
                if (++checked % 1500 == 0) System.out.println("FALLBACK REGRESSION " + label + " existing=" + checked);
            }
            for (String name : missing) {
                IndexVerifier.require(vanilla.findResource(name) == null, label + " generated miss exists: " + name);
                IndexVerifier.compare(vanilla, actual, name);
            }
            Map<String, Object> result = result(label, actual, before);
            result.put("productionJars", production.length); result.put("existingNames", existing.size());
            result.put("missingNames", missing.size()); result.put("handlerRootIdentityPreserved", true);
            result.put("slotHandlerAndOpenStreamVerified", true);
            return result;
        }
    }

    private static void handlerSlot(ActualClassLoader actual, URL root, GeneratedHandler handler) throws Exception {
        Field slots = JarResourceIndex.class.getDeclaredField("slots"); slots.setAccessible(true);
        Object found = null;
        for (Object slot : (List<?>) slots.get(IndexVerifier.index(actual))) {
            Field origin = slot.getClass().getDeclaredField("url"); origin.setAccessible(true);
            if (origin.get(slot) == root) { found = slot; break; }
        }
        IndexVerifier.require(found != null, "handler-bearing custom URL must have its own ordered Slot");
        Method find = found.getClass().getDeclaredMethod("findResource", String.class); find.setAccessible(true);
        try (IndexVerifier.Vanilla vanilla = new IndexVerifier.Vanilla(root)) {
            for (String name : Arrays.asList(GENERATED, ENCODED)) {
                URL expected = vanilla.findResource(name), indexed = (URL) find.invoke(found, name);
                IndexVerifier.require(expected != null && indexed != null, "custom Slot resource: " + name);
                IndexVerifier.same(expected, indexed, "custom Slot URL equality: " + name);
                IndexVerifier.same(IndexVerifier.external(expected), IndexVerifier.external(indexed), "custom Slot exact URL: " + name);
                URLConnection connection = indexed.openConnection();
                IndexVerifier.require(connection instanceof GeneratedConnection && ((GeneratedConnection) connection).handler == handler,
                        "custom Slot resource must retain the original URLStreamHandler instance");
                try (InputStream left = expected.openStream(); InputStream right = indexed.openStream()) {
                    byte[] expectedBytes = left.readAllBytes(), actualBytes = right.readAllBytes();
                    IndexVerifier.require(Arrays.equals(handler.resources.get(name), expectedBytes), "custom oracle bytes: " + name);
                    IndexVerifier.require(Arrays.equals(expectedBytes, actualBytes), "custom Slot openStream bytes: " + name);
                }
            }
        }
    }

    private static void unindexedCases(Path base, List<Map<String, Object>> cases) throws Exception {
        List<String> missing = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            String name = "optional-" + i + ".jar"; Files.deleteIfExists(base.resolve(name)); missing.add(name);
        }
        Path indexed = IndexVerifier.jar(base.resolve("indexed.jar"), IndexVerifier.manifest(String.join(" ", missing), false),
                Map.of("shared.txt", IndexVerifier.text("indexed"), "indexed-only.txt", IndexVerifier.text("indexed-only")));
        Path archive = IndexVerifier.jar(base.resolve("local-archive.data"), IndexVerifier.manifest("archive-child.jar", false),
                Map.of("shared.txt", IndexVerifier.text("non-jar"), "archive-only.txt", IndexVerifier.text("archive-only")));
        IndexVerifier.jar(base.resolve("archive-child.jar"), IndexVerifier.manifest(null, false),
                Map.of("shared.txt", IndexVerifier.text("archive-child"), "archive-child-only.txt", IndexVerifier.text("archive-child-only")));
        Path directory = base.resolve("loose/"); Files.createDirectories(directory);
        Files.write(directory.resolve("shared.txt"), IndexVerifier.text("directory"));
        Files.write(directory.resolve("directory-only.txt"), IndexVerifier.text("directory-only"));
        Path failed = base.resolve("failed-central-directory.jar"); Files.write(failed, IndexVerifier.text("not a ZIP central directory"));
        Path wrapped = IndexVerifier.jar(base.resolve("jar-url.jar"), IndexVerifier.manifest("jar-url-child.jar", false),
                Map.of("shared.txt", IndexVerifier.text("jar-url"), "jar-url-only.txt", IndexVerifier.text("jar-url-only")));
        IndexVerifier.jar(base.resolve("jar-url-child.jar"), IndexVerifier.manifest(null, false),
                Map.of("jar-url-child-only.txt", IndexVerifier.text("jar-url-child-only")));
        URL jarUrl = new URL("jar:" + IndexVerifier.url(wrapped) + "!/");
        URL[] order = {IndexVerifier.url(directory), IndexVerifier.url(indexed), IndexVerifier.url(archive), IndexVerifier.url(failed), jarUrl};
        List<String> names = Arrays.asList("shared.txt", "indexed-only.txt", "archive-only.txt", "archive-child-only.txt",
                "directory-only.txt", "jar-url-only.txt", "jar-url-child-only.txt", "META-INF/MANIFEST.MF", "missing.txt", "missing/Absent.class");
        for (int reverse = 0; reverse < 2; reverse++) {
            String label = "unindexed-mixed-" + (reverse == 0 ? "forward" : "reverse");
            Calls before = new Calls();
            try (IndexVerifier.Vanilla vanilla = new IndexVerifier.Vanilla();
                    ActualClassLoader actual = new ActualClassLoader(new URL[0])) {
                for (int i = 0; i < order.length; i++) add(vanilla, actual, order[reverse == 0 ? i : order.length - 1 - i]);
                active(actual, 10, label + " after addURL");
                for (String name : names) IndexVerifier.compare(vanilla, actual, name);
                Map<String, Object> result = result(label, actual, before);
                result.put("nonJarArchiveWithManifestClassPath", true); result.put("directory", true);
                result.put("failedCentralDirectory", true); result.put("jarProtocolUrl", true);
                result.put("comparedNames", names.size()); cases.add(result);
            }
        }
    }

    private static void add(IndexVerifier.Vanilla vanilla, ActualClassLoader actual, URL url) {
        vanilla.addURL(url); actual.addURL(url);
    }

    private static String active(ActualClassLoader actual, int missing, String label) throws Exception {
        JarResourceIndex index = IndexVerifier.index(actual);
        Field delegate = JarResourceIndex.class.getDeclaredField("delegate"); delegate.setAccessible(true);
        String statistics = index.statistics();
        IndexVerifier.require(!delegate.getBoolean(index), label + " must keep delegate=false: " + statistics);
        IndexVerifier.require(Arrays.asList(statistics.split(",")).contains("missing=" + missing),
                label + " missing Class-Path count must remain " + missing + ": " + statistics);
        return statistics;
    }

    private static Map<String, Object> result(String label, ActualClassLoader actual, Calls before) throws Exception {
        String statistics = active(actual, 10, label + " after lookup");
        IndexVerifier.same(0L, before.single(), label + " actual URLClassLoader.super.findResource calls");
        IndexVerifier.same(0L, before.multiple(), label + " actual URLClassLoader.super.findResources calls");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("scenario", label); result.put("delegate", false); result.put("missingClassPathEntries", 10);
        result.put("superFindResourceCalls", before.single()); result.put("superFindResourcesCalls", before.multiple());
        result.put("statistics", statistics); return result;
    }

    private static final class Calls {
        final long single = MemoryAgent.superFindResourceCalls(), multiple = MemoryAgent.superFindResourcesCalls();
        long single() { return MemoryAgent.superFindResourceCalls() - single; }
        long multiple() { return MemoryAgent.superFindResourcesCalls() - multiple; }
    }

    private static final class GeneratedHandler extends URLStreamHandler {
        final Map<String, byte[]> resources;
        private final int defaultPort;
        GeneratedHandler(Map<String, byte[]> resources) { this(resources, -1); }
        GeneratedHandler(Map<String, byte[]> resources, int defaultPort) { this.resources = resources; this.defaultPort = defaultPort; }
        @Override protected int getDefaultPort() { return defaultPort; }
        @Override protected URLConnection openConnection(URL location) { return new GeneratedConnection(this, location); }
    }

    private static final class GeneratedConnection extends URLConnection {
        final GeneratedHandler handler;
        private byte[] bytes;
        GeneratedConnection(GeneratedHandler handler, URL location) { super(location); this.handler = handler; }
        @Override public void connect() throws IOException {
            if (connected) return;
            try { bytes = handler.resources.get(url.toURI().getPath().substring(1)); }
            catch (URISyntaxException e) { throw new IOException(e); }
            if (bytes == null) throw new FileNotFoundException(url.toExternalForm());
            connected = true;
        }
        @Override public InputStream getInputStream() throws IOException { connect(); return new ByteArrayInputStream(bytes); }
    }
}
