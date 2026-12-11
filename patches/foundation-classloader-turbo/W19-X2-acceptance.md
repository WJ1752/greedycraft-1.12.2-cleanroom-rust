# Wave 19-X2 acceptance

Completed 2026-12-11. No subagents or Git commit/push/fetch/clone commands were used. Writes were confined to this patch directory and the specified Foundation JAR.

- Recording-mode releaseIdleResources sets a volatile gameplay pause and requests one final snapshot only when startup recording is dirty. It takes no publishing monitor and performs no cache persistence on the caller. The existing daemon processes the request at its next two-second check, without the 15000-entry/quiet thresholds, and exits. Repeated callbacks cannot restart it.
- recordBytes continues appending gameplay classes. finish and publish(true) are unchanged, so shutdown persists late classes in the final bin/index. A failed final startup snapshot is not retried during gameplay; shutdown still handles remaining dirty recording.
- Playback release, compact open-addressed tables, wrapper normalization, empty-manifest dropping, VERSION 4, Object transformer boundary and zero IClassTransformer references are preserved. Only TransformedClassCache.class differs inside the installed JAR; DirectZipClassReader (including 120000000000 ns timeout and releaseIdleNow), TransformerDelegate and all other entries retain their previous contents.
- The v4 builder retains the existing raw ZIP overlay, validates the Wave 16 input hash, runs the complete suites once on JDK 25.0.5.1 with --release 22 (major 66), then fsyncs and atomically replaces the target from a staged file on the same filesystem. No other JAR was modified.

Validation: ClassCacheTests 302 checks (19 added); TurboTests 21615 checks; total 21917. Focused coverage includes caller independence from the publish monitor, exactly one daemon flush, dirty gameplay at the original quiet-flush threshold with no bin/index rewrite, repeat callbacks, shutdown persistence, fresh playback of startup and gameplay classes, and empty/already-persisted startup paths. The existing playback release/unmap/reopen and exact 120-second ZIP timeout tests passed.

ASM BasicVerifier verified cache/integration 6 classes and 140 methods, turbo Foundation 9 classes, and BetterFps 3 classes. JDK 25 java -Xverify:all was enabled. After installation, both ASM verifier functions and JVM reflection/source checks were run against the installed JAR (14 related classes). Installed SHA equals the fully tested candidate; no second full test round was run.

Input SHA-256: 727d2483ecfd35dee062c7f4897907860d936861f76f335a933de55935a80729

Installed SHA-256: f91dfb5c00dd9ed6be2d004f740cfaaa3754c34a96473b3077e54a66fd4a7d97

Evidence: classcache-v4-test-results.txt, classcache-v4-verification.json, wave19-x2-installed-verification.json. No live Minecraft startup timing or gameplay session was performed; the <=85-second startup target is not measured by these fixture tests.
