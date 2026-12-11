# Early model bake pool clear and signed class cache v2

Build both candidates and install after validation:

```text
python patches/foundation-classloader-turbo/build_classcache_v2.py --apply
```

The script requires the exact input hashes in `verification.json`. It reuses the
existing raw ZIP overlay and never re-runs PatchClassCache on the patched input.
Only ClientEventHandler changes in StellarCore; its 16 existing methods and all
1,326 other ZIP entries remain byte identical, including ClientProxy.loadComplete
and the embedded atlas. The added Java 8 method subscribes to ModelBakeEvent at
runtime-visible LOWEST priority and clears the three pools using existing guards.

Foundation only replaces TransformedClassCache and its nested classes. All 53
other ZIP entries, including ActualClassLoader and TransformerDelegate, remain
byte identical. Format v2 stores signer certificate paths and timestamps once
per URL/signer combination; playback retains shared CodeSigner arrays without
encoded signer or manifest byte buffers. Unsupported signer encoding skips only
that record. OptiFineClassTransformer joins the existing pure transformer set.

Validated on JDK 25 with helpers compiled for Java 21: ClassCacheTests 92 checks;
TurboTests 21,601 checks; ASM BasicVerifier and java -Xverify:all. StellarCore
verification covers 17 methods, major 52, original member linkage and reflection
of SubscribeEvent(priority=LOWEST), using isolated dependency stubs rather than
starting Minecraft. The signed fixture uses real verified Minecraft JAR
certificates, also exercising timestamp and multiple-signer serialization.

Both candidates are staged before installation. Each file is replaced atomically
and any caught failure restores the installed pair. Two separate paths cannot
be replaced in one filesystem operation: this is not a crash-atomic transaction
across both JARs. Backups remain in the ignored build directories.

The committed test result file records observed successful console checks. A
report-counter regex error was fixed after the JVM runs, then ZIP preservation
and installation resumed using the same tested artifacts without another full
test pass. No game startup time or peak RAM measurement was performed.
