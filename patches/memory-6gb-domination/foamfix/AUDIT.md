# FoamFix retained-memory audit — 2026-12-10

Applied one verified capacity-release fix at the existing `ModelLoaderCleanup.cleanup` lifecycle. No configuration changes, game launch, commits, pushes, index edits, or edits to another worker's files. Foundation and world/furniture investigation remain with their owners.

## Applied change and preservation

Only `pl/asie/foamfix/client/ModelLoaderCleanup.class` changed in the 186-entry current patched JAR. All other **185 entry payloads and raw ZIP local records are byte-for-byte identical**, including the previous dedup fixes, dedup pre-size, creative search reuse, transformer fast path and registrations. Entry inventory/order and CRC validation pass. `package_patch.py` imports the existing `patches/foamfix-dedup-presize/raw_jar.py` writer and selects this entry; it does not recompress unchanged entries. Central-directory offsets necessarily change.

| Artifact | SHA-256 |
| --- | --- |
| Baseline JAR | `84a225b23c1a3c40b4fa95380ad27771736c6f173a57b6aa132ae9e799d51451` |
| Applied JAR | `c41acec17f9d25e254f2d9a8f7287ed6a7101b7fa5dd9aa8540e132b0268a068` |
| Baseline cleanup entry | `372c3e15139752e190ab73c50f8ae25033a6b6fa1d8950f648f1692d9b1d999b` |
| Applied cleanup entry | `bded720bd77129e43b6715b1a1d5dfe234c014537aedb1411b071090d5e8e5f1` |
| Unchanged `foamfix.cfg` | `0643144780534561bfe229d4c975d3c9f41f0caa4d7ed7509e7227bf145ff326` |

`baseline-entries.json` records all baseline payload hashes; `entry-hashes.json` records before/after payload and raw local-record hashes for every entry. `verification.json` records the application result. Saved original JAR/config and complete disassembly are in ignored `.work/`.

## Verified retention and repair

Cleanroom 0.7.16-alpha `ModelLoader` constructs `stateModels` and `loadingExceptions` using `Maps.newHashMap`, at constructor offsets 8–11 and 36–39. Constructor offsets 94–105 pass the loader to the singleton vanilla and variant loaders. `VanillaLoader.loader` is a strong field: `setLoader` stores it at offset 2; `getLoader` returns it at offset 1. See `evidence/forge-lifecycle.javap.txt`, which preserves original listing line numbers.

Existing FoamFix cleanup reads those two maps and calls only `Map.clear()` at offsets 26 and 46. The existing `ModelLoaderCleanupPatch.apply` injects this cleanup before the resource-reload return; see original listing offsets 172–246 in the same evidence. The existing cleanup therefore removes entries but leaves `HashMap` bucket arrays retained by a loader with a singleton owner. The focused harness verifies the retained arrays rather than assuming that `clear()` shrinks them.

The patch preserves the configuration gate and the two independent `Throwable` handlers. Its private helper obtains each map using the original getter, records whether it is empty, and performs the original `clear()`. A previously nonempty map is replaced with a fresh, mutable, lazily allocated `HashMap` **only when `getClass() == HashMap.class`**. Subclasses, identity maps and other specialized maps are never replaced. Empty maps are left alone, so repeated cleanup does not repeatedly allocate replacements. Existing aliases observe the original map being cleared. Later writes through the loader field work normally.

Replacement reuses `MethodHandleHelper.findFieldSetter`, including Forge `ReflectionHelper` accessibility handling; no static cache or new runtime class is introduced. Lookup happens only at the existing reload cleanup. Setter failure retains the original, already-cleared map and uses the preexisting error handler; the next field still gets its own cleanup attempt. Private-final field replacement is verified against a fixture with the installed field shape using the **actual FoamFix helper and actual Cleanroom reflection helper**. Minecraft-facing loader/config/logger classes are small isolated test fixtures, not a game run.

The added helper and the changed calls appear in `evidence/after-javap.txt`. Undoing only those calls and removing the helper reproduces the entire normalized original cleanup class, including its static initialization and exception handling.

## Deduplicator, model event and transformer audit

`FoamFixModelDeduplicate.onModelBake` creates a new `Deduplicator` at offsets 186–193 and stores it only in local slot 3. The event singleton has no deduplicator field. `ProxyClient.onModelBake` delegates synchronously at offset 8; the deduplication method returns at offset 928. The event's `getModelRegistry()` is the active baked-model registry, not a disposable auxiliary map, and is untouched. `ModelLoaderRegistry.cache` is a distinct persistent IModel cache; its contents are also untouched.

`deduplicatedObjects`, `JAVA_OPTIONALS`, `GUAVA_OPTIONALS`, both function maps and the five deduplicating storages are **instance fields**. Capturing lambdas form references within the deduplicator's object graph, not an added static root. The static `SHOULD_PROCESS_CLASS`/immutable-class metadata are not caches of model/world instances. See numbered excerpts in `evidence/audit.javap.txt`; the whole-JAR type-reference scan is in `evidence/class-string-search.json`. This is bytecode/source lifetime evidence, not a heap-root measurement proving absence of all third-party retention.

The retained pre-size initializer remains exactly `new IdentityHashMap(524288)` / `Collections.newSetFromMap` at constructor offsets 112–125. The earlier verified allocation has 2,097,152 reference slots (about 8 MiB of slot payload with 4-byte references, 16 MiB with 8-byte references). It is temporary per-bake storage and can grow during traversal. Clearing it mid-pass would invalidate traversal/deduplication behavior; clearing it after the local object becomes unreachable would not establish additional long-term savings. **No savings are credited to changing this cache.** The entire entry remains SHA-256 `54972af9b89ff23376218faaea58080bfaa58e185da6a5eb5ae213db64c4e05b`.

The transformer helper stores a static `byte[][] markers` containing `BlockPos`, `Vec3i` and discovered mutable-owner name encodings. `canSkip` scans the caller's bytes without retaining them. These names supplement the original `BlockPosPatch.mutableOwners` set and are required for subsequently loaded subclass users. They are class-name metadata, not a retained transformed-class byte cache. Clearing them at model bake/world unload would compromise the existing guard. No transformer memory change or unmeasured saving is claimed. Its unchanged entry SHA-256 is `41435006f2c2bf4eca9e5e604d427407d8f9308cf07d1b03227aeba78a86d57e`.

## Configuration handoff to parent

The current config already enables the audited established memory options: `deduplicate=true`, `deduplicateModels=true`, `deduplicateModelBakers=true`, `clearCachesOnWorldUnload=true`, `clearDuplicateModelRegistry=true`, `modelLoaderCleanup=true`, `smallPropertyStorage=true`, `smallModelConditions=true`, `jeiCreativeSearch=true`, and weak LaunchWrapper resource values. `unpackBakedQuads=false` avoids its explicitly documented additional RAM use. **No further safe configuration-only win was verified.** This is not proof of a globally optimal configuration or proof that every compatibility-gated option is active at runtime.

`wipeModelCache=false` is preserved. Its bytecode would remove most entries from the persistent registry cache, with builtin/generated exceptions. This audit has no pack-wide compatibility evidence authorizing that behavior change. It is not needed for the verified bucket-capacity fix.

`weakWorld`, `clearUnloadedWorlds`, and `parallelModelBaking` are absent from this FoamFix JAR's class strings and from its config. They are not added as invented settings. The corresponding installed behavior uses `WorldNuller.UnloadEntry.worldRef` as a `WeakReference`, not a strong world field. `clearCachesOnWorldUnload` is the real config name and registers the animation-model cache cleanup (transformer offsets 1481–1515). The existing `smallPropertyStorage` code keeps property/state metadata needed during play; no verified disposable-cache lifecycle was found there. World-leak investigation beyond this handoff belongs to the other worker; no overlapping fix was made.

## One focused verification round and safe bounds

Run from the repo root: `python patches/memory-6gb-domination/foamfix/build_test_apply.py --apply`. Omitting `--apply` builds/tests without replacing the target. Baseline/current hashes are checked and concurrent target changes are rejected before application. Temporary files stay in `.work/`. No launcher or shared scripts were changed.

All patch tools, the shared ASM I/O syntax adapter, tests and stubs compile with **`javac --release 8`**. The adapter is generated under `.work/` from the existing `JeiFoamPatchIO.java`; it only substitutes Java-8-compatible syntax/API calls and never edits the shared source. All **14** generated class files, including the emitted cleanup class, are major **52**; see `class-versions.json`. Build/test execution used installed JDK 25.0.5.1. Retaining earlier patches byte-for-byte also retains their earlier API choices; this work does not claim that the complete modpack runs on a Java 8 JVM.

`results.json` and `focused-lifecycle.log` record the single test round: ASM `BasicVerifier` passes all four output methods; `-Xverify:all` loads/executes the real before/after cleanup. Eight scenarios cover nonempty maps/cleared aliases, repeated cleanup, refilling, initially empty maps, disabled config, subclass maps, identity maps, and one failing cache without blocking the other. No fullsuite, game launch or forced GC was performed.

| Synthetic fixture measurement | Original after cleanup | Patched after cleanup |
| --- | ---: | ---: |
| Map input counts | 4,096 + 32,768 | 4,096 + 32,768 |
| Bucket slots reachable through loader fields | 73,728 | 0 |
| Bucket-array shallow bytes, `Instrumentation.getObjectSize` | 294,944 | 0 |

The measurement establishes **294,944 fewer bucket-array bytes referenced by the synthetic loader fields**. The test deliberately keeps original aliases to check they were cleared; it does not measure collection or an OS working-set reduction. Old arrays become eligible for reclamation only once no other roots retain the old maps. Pack capacities were not measured. For actual eligible map capacities `C1,C2`, the conditional reclaimable bucket allocation is their measured array sizes, approximately `align(header + referenceWidth*C1) + align(header + referenceWidth*C2)`; the unconditional demonstrated pack saving is **0 bytes**. Never-populated/specialized maps and remaining aliases can yield zero benefit.

There is no 200–500 MiB claim, post-GC-live heap measurement, or actual ≤6 GiB acceptance. `heapUsed` alone is not post-GC-live memory. Existing `logs/latest.log` was empty and `logs/debug.log` contained Foundation bootstrap diagnostics rather than model-bake memory measurements; no game-log savings inference is made.
