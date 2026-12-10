# GeckoLib hierarchy index (Wave 3, deliverable 1)

Applied to the current `instance/game/mods/forge-1.12.2-geckolib-3.0.0-beta.7.jar`; no Git commit/push or game launch. Only this directory and that unsigned JAR were modified. The before-image is `work/before.jar`, excluded by this directory's `.gitignore`.

## Implementation and exact semantics

`original-javap.txt` records the actual original tree, group, and loader bytecode. This version calls its public lookup `getGroupFromHierarchy`, not `getGroupFromName`. It scans the remaining bones backwards, retries forward parents, resets a failure counter after every insertion, and warns/returns the partial tree on the 10,001st consecutive failed attempt. `parseHierarchy` itself does not construct `GeoModelException`; the loader's format-version exception remains untouched.

`HierarchyIndex.java` handles exact built-in POJO classes with 1–10,000 unique names, existing parents, and an acyclic graph. It computes each bone's original sweep number: roots use zero; a child uses its parent's sweep plus one exactly when its original array index exceeds its parent's index. Stable counting sort by sweep and descending original position reproduces the original insertion order, including HashMap collision ordering. A `HashMap<String, RawBoneGroup>` sized to `bones.length * 2` then supplies parent lookups. Preflight, scheduling, and construction are expected O(N) time and O(N) space; no repeated ArrayList removal or recursive hierarchy search occurs.

A prefix added to the original `parseHierarchy` tries this helper. Duplicate names (including duplicate null names), missing parents, cycles, malformed input, POJO subclasses, empty arrays, and arrays above 10,000 fall through to the complete original parser body. This preserves duplicate traversal winners, warnings, unusual exceptions, and the watchdog cutoff; those fallback cases retain original performance. The existing public constructor, `hasParent`, `getGroupFromHierarchy`, and `traverse` remain intact. Tree maps keep their original default sizing and insertion order; properties and every `selfBone` retain the original object references.

`PatchGeckoTree.java` uses ASM 9.10.1 and the existing `patches/JeiFoamPatchIO.java` framework. Both injected runtime class outputs are major version 52, and the helper is compiled with `--release 8`. The test-only ResourceLocation fixture is never packaged.

## One completed verification run

All **539** JAR files recursively below `instance/game/mods` were scanned. Every `.geo.json` was extracted: **14** files, comprising 2 from Chocolate Quest Repoured and 12 from GeckoLib. All 14 decoded through the actual JAR's shaded-Jackson `Converter`; none were rejected. They contain **3,298** bones. The extraction manifest, source-JAR/entry names, hashes, and files are in `work/corpus.json` and `work/geo/`.

The original parser was loaded directly from `work/before.jar`, using a separate class loader from the candidate. It was not reimplemented in the verifier. Comparisons cover the full forest, exact map iteration order, all bone identities (therefore all bone data), properties identity, public traversal/lookup results, exception type/message, and captured real Log4j warning messages.

There were **283 comparisons, 0 mismatches**: 14 real models and **269 synthetic cases**, including 500-bone deep/wide/shuffled trees, 250 seeded randomized forests, equal-hash String names, duplicate names across roots/subtrees, missing parents, cycles, self-parents, null/empty inputs, null/empty names, and the 10,001-bone watchdog boundary. **7** cases threw matching exceptions. **270** cases used the fast path and **13** used the original fallback. ASM BasicVerifier passed on every method of both runtime class outputs.

| Workload | Original total ms | Patched total ms | Speedup |
| --- | ---: | ---: | ---: |
| All 14 real models, one pass | 761.094200 | 1.397700 | 544.533× |
| 500-bone deep chain, 5 iterations | 1970.661900 | 0.327700 | 6013.616× |
| 500-bone wide tree, 5 iterations | 9.191000 | 0.413500 | 22.227× |
| 500-bone shuffled chain, 5 iterations | 1068.886600 | 0.397200 | 2691.054× |

The three microbenchmarks each have two warmup iterations before their five measurements. The real-model timings are a single cold/mixed-JIT pass and exclude JSON decoding. These are standalone parser timings, not measured game startup improvements. There was one differential suite; compiler setup was corrected before the suite began to exclude embedded, unshaded `.java` sources from the dependency JAR.

Application followed successful verification. Only `RawGeometryTree.class` changed; `HierarchyIndex.class` was added. All **1,737 other entries** have identical uncompressed contents **and identical raw local ZIP records**, including their compressed data, descriptors, and extra fields. Central-directory offsets necessarily change. The candidate passed ZIP CRC validation and contains no duplicate entry names. Other JARs, including signed JARs, were only read while scanning.

Before SHA-256: `308ee429d4134645b52c28129c64760b20d1b0040149ae2c22d96f2a9d7ffaf5`

Applied SHA-256: `cf80eb407d0117fb617a6a8768a3e5ef69f53bdd106a26d304108c3cde957018`

## Reproduce

From the repository root, with Python 3 and the supplied APPDATA JDK 25 installed:

```powershell
# On an unpatched current target: save it, build, test, then apply.
python patches/geckolib-tree-index/run.py --apply

# After application: rebuild/retest the saved current-JAR baseline, without applying.
python patches/geckolib-tree-index/run.py --rebuild
```

The second command writes regenerated test results under `work/`, retaining the applied-run `results.json` and `verification.json`. Normal application refuses a target that differs from the saved baseline and checks for concurrent target changes again immediately before copying the verified candidate. No source is restored from Git or from an earlier wave.

## Files

The deliverable contains `.gitignore`, `HierarchyIndex.java`, `PatchGeckoTree.java`, `VerifyGeckoTree.java`, `test-stubs/net/minecraft/util/ResourceLocation.java`, `run.py`, `original-javap.txt`, `results.json`, `verification.json`, and this `README.md`. `work/converter-rejections.txt` is empty because every real JSON decoded. Generated classes, baseline/candidate JARs, extracted JSON, and test output live under ignored `work/`.

## Animation format guard (startup ERROR repair, December 10, 2026)

The animation repair extends this tooling with `--animations-only`; the tree implementation, original tree patcher, historical results and before-image above are retained. The existing tree verifier accepts an optional `--skip-benchmarks` argument so this repair can reuse its differential cases without repeating performance measurements. The hashes in the earlier sections describe the historical tree-only patch. The currently installed JAR includes both that patch and this format guard.

The supplied read-only `startup-wave3-final/latest.log` and `smoke-client.log` identify `mobends:animations/player_anim_harvest.json` as the source of repeated GeckoLib ERROR/NPE messages. Inspection of the actual Mo' Bends JAR confirms that this Blender export has only the top-level `meta` and `bones` fields. `GeckoLibCache` scans each resource pack's `animations/` directory for every `.json` file. Its `AnimationFileLoader` passes each JSON root to `JsonAnimationUtils.getAnimations`, which previously called `getObjectListAsArray(json.getAsJsonObject("animations"))` unconditionally. The absent member became null and `getObjectListAsArray` called `entrySet()` on it.

`PatchGeckoAnimations.java` uses the existing `JeiFoamPatchIO` ASM framework to prefix only `JsonAnimationUtils.getAnimations` with the equivalent of:

```java
if (json == null || !(json.get("animations") instanceof JsonObject)) {
    return java.util.Collections.emptySet();
}
// Continue through the complete original method body.
```

This is a structural check with no namespace, filename, format-version or animation-name restriction. The existing loader skips animation iteration for unrelated formats and returns its normal empty `AnimationFile`; the unchanged cache can store that empty container without entering its exception/ERROR path. A genuine `animations` object follows the original code, retaining every entry, JSON value identity, live entry-set behavior, deserializer, Molang expression, keyframe and genuine malformed-animation error. Empty `animations` objects remain valid. Literal JSON null is still subject to the unchanged resource JSON reader's syntax/type validation; the direct null-root guard protects callers of `getAnimations`.

The animation patcher, verifier, their nested classes and all test-only fixtures were compiled with `--release 8`; the changed runtime class is major 52. The unchanged shared `JeiFoamPatchIO.java` framework is built separately with the supplied JDK, as in the existing tooling. Only `JsonAnimationUtils.class` changed in this repair. No runtime helper, test fixture or new resource was added to the JAR. All **1,738 other entries** retain identical contents and identical raw local ZIP records, including `RawGeometryTree.class` and `HierarchyIndex.class`. Their central-directory records are also identical except for the required local-record offset fields. ZIP CRC validation, ASM BasicVerifier and duplicate-entry checks passed. BasicVerifier runs on both newly patched and already guarded classes. Running the class transformation twice gives identical class bytes; passing the actual repeated class replacement to the existing ZIP framework now preserves the entire JAR because equal payloads retain their original raw records. The runner recognizes its previously applied SHA-256 and checks archive preservation before treating another `--apply` as a no-op.

The December 10 review ran one combined targeted offline suite directly against the already installed JAR, using `--animations-only --verify-installed`. It first rebuilt the guard from the saved tree-patched baseline and required its class bytes to equal the installed class. It scanned **539 mod JARs** and extracted all **13** JSON files under `assets/<namespace>/animations/`. It reproduced the original Mo' Bends NPE specifically for `mobends:animations/player_anim_harvest.json` and verified the real patched `AnimationFileLoader` skips that unrelated resource without an exception or ERROR log. All **12** genuine files loaded all **50** animations. Original and patched loaders run in separate class loaders; comparisons cover every animation field, every bone/keyframe field, event data, and Molang values with the same registered variables. There were **0 differences and 0 ERROR logs**. Another **19 focused checks** cover the direct null-root guard, missing/null/array/string/number/boolean `animations`, Blender-shaped data, valid data in both `mobends` and a custom namespace, an empty valid object, live entry-set mutation, and **7 malformed inputs** whose exception types/messages remain unchanged (five malformed genuine entries, invalid JSON syntax and an array root).

The same invocation reused `VerifyGeckoTree.java` against the original tree baseline and the installed combined JAR. All **283 differential cases** passed with **0 mismatches**, including **14 real models / 3,298 bones**, **270 fast-path cases** and **13 fallback cases**. The saved geometry corpus and its current source JAR entries were verified by SHA-256 before reuse. Existing benchmarks were skipped. The installed JAR was unchanged throughout verification; the tested patch was already installed. No game launch or full modpack suite was performed.

The animation before-image is `work/animations/before.jar`; all generated animation classes, candidate/idempotence JARs, extracted JSON, the corpus manifest and captured test output are under ignored `work/animations/`. Historical installation evidence remains in `animation-results.json` and `animation-verification.json`. Current review results are `work/animations/installed-results.json`, `work/animations/installed-verification.json`, `work/animations/test-output.txt` and `work/animations/tree/{results.json,test-output.txt}`. The installed verification includes class and raw-local-record hashes for both tree-index classes. Neither the supplied logs nor other workers' files were changed. No commit or push was performed.

Animation baseline SHA-256 (includes the existing tree optimization):
`cf80eb407d0117fb617a6a8768a3e5ef69f53bdd106a26d304108c3cde957018`

Applied combined JAR SHA-256:
`e1ea5fd161a0c0470f291a2b8c6df4bc51e33d2b5c9666d0384c2a538cf7c8aa`

```powershell
$env:PYTHONDONTWRITEBYTECODE = '1'

# Exact review command: one offline suite against the installed JAR; exit code 0.
python -B patches/geckolib-tree-index/run.py --animations-only --verify-installed

# Build the animation extension, run its one targeted offline suite, then apply.
# When the recorded patch is already installed, this validates preservation and exits without a suite.
python -B patches/geckolib-tree-index/run.py --animations-only --apply

# Rebuild/retest the saved animation baseline; retain installed JAR and original reports.
python -B patches/geckolib-tree-index/run.py --animations-only --rebuild
```

Review stdout reported `Animation format guard and BasicVerifier: PASS, runtime class major 52` twice (baseline transformation and repeated transformation), followed by the complete animation results and installed-verification JSON listed above. The result summary was `suite: PASS`, `synthetic_checks: 19`, `malformed_inputs_preserved: 7`, `animation_or_keyframe_mismatches: 0`, `error_logs: 0`, `idempotent_class_bytes: true`, `idempotent_jar_bytes: true`, and tree differential `cases: 283, mismatches: 0`.

Files changed by this review are `run.py`, `animation_regression.py`, `PatchGeckoAnimations.java`, `VerifyGeckoAnimations.java`, `VerifyGeckoTree.java` and this `README.md`, all under `patches/geckolib-tree-index/`. Scratch and evidence writes stay under that directory's ignored `work/`. The allowed installed JAR already matched the tested output and was not rewritten. The earlier animation repair's deliverables are listed below for historical context.

Exact deliverable files changed by the animation repair:

- `patches/geckolib-tree-index/run.py`
- `patches/geckolib-tree-index/README.md`
- `patches/geckolib-tree-index/PatchGeckoAnimations.java` (new)
- `patches/geckolib-tree-index/VerifyGeckoAnimations.java` (new)
- `patches/geckolib-tree-index/animation_regression.py` (new)
- `patches/geckolib-tree-index/animation-results.json` (new)
- `patches/geckolib-tree-index/animation-verification.json` (new)
- `patches/geckolib-tree-index/test-stubs/net/minecraft/client/resources/IResource.java` (new)
- `patches/geckolib-tree-index/test-stubs/net/minecraft/client/resources/IResourceManager.java` (new)
- `patches/geckolib-tree-index/test-stubs/net/minecraft/client/util/JsonException.java` (new)
- `patches/geckolib-tree-index/test-stubs/net/minecraft/util/JsonUtils.java` (new)
- `instance/game/mods/forge-1.12.2-geckolib-3.0.0-beta.7.jar`
