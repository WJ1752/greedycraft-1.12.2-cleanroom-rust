# W4-4b memory gate audit — 2026-12-10

Scope: single-session review of the verifier, mixed-factory probe and independent
memory sampler. No mod JAR, launcher, packager or production configuration was
modified by this worker. No Minecraft session was launched by this worker.

## Actual render settings

| File | Key | Observed value |
| --- | --- | --- |
| instance/game/options.txt:7 | renderDistance | 6 |
| instance/game/optionsof.txt:2 | ofRenderDistanceChunks | 6 |

The two files agree. The verifier reads every occurrence of both keys and
rejects conflicting values, including duplicate keys that disagree. An
options.txt primary value is required; OptiFine alone cannot establish it.
Live QA saves settings before and after each invocation and compares them with
the in-world telemetry value. Neither QA nor the standalone sampler rewrites
the render distance.

Other observed settings: mipmapLevels=0, fancyGraphics=true, particles=1,
useVbo=true, ofLazyChunkLoading=false, ofSmartAnimations=true and
ofFastRender=false. These describe the current comparison baseline; lowering
visibility, removing textures/mods or changing the visual workload to pass the
gate is outside this acceptance.

## Gate and audit fixes

Use the default --max-memory-mib 6144 for six-GiB acceptance. Both process
working set and private working set must be at most **6,442,450,944 bytes**,
inclusively. PrivateUsage/commit is reported separately and never substituted
for EX2 PrivateWorkingSetSize. Total WS also includes the OS lifetime
PeakWorkingSetSize; Private WS is a sampled peak, not an OS lifetime counter.
One-second live QA sampling cannot exclude Private WS spikes between samples.

The verifier rejects missing, zero, nonnumeric, nonfinite, negative or
inconsistent counters, sampling errors, malformed settings evidence and
render distances other than integer 6. Smoke acceptance needs at least two
distinct in-world sample times and periodic JVM heap/nonheap/metaspace/direct
buffer/chunk/dimension/render-distance telemetry. Duplicate JVM timestamps or
negative usage counters cannot satisfy telemetry acceptance; dimension -1 is
valid. The inclusive launcher-to-menu default is 90000 ms.

This audit fixed malformed settings causing exceptions, inconsistent summary
Private WS, duplicate/invalid JVM telemetry, a stale intermediate-parent PID
ancestry hole, and non-idempotent sampler cleanup. Every ancestor's creation
time must now fall between the launcher's birth and its child's birth. The
standalone validator reuses the existing render-settings reader and Win32
wrapper, checks both option files, rejects nonfinite timing arguments, includes
the OS lifetime WS peak and exits nonzero for a memory-budget failure.

## Non-cheating memory levers

- Reuse the existing G1 sizing recommendation in JVM_RECOMMENDATIONS.md:
  Xms1536M / Xmx4352M, compressed references/object headers, bounded direct
  buffers and code cache, and concurrent periodic reclamation. This is a
  candidate budget, not proof that gameplay stays below 6 GiB. A fully
  resident 4352-MiB heap leaves 1792 MiB for all other resident allocations.
  Count metaspace, code, stacks, buffers, JVM/native and GL/driver overhead.
  Preserve the actual launcher's compatibility arguments and verify effective
  flags in the integrated run; this worker did not change launcher presets.
- Retire temporary loader/model indices after their lifecycle ends, release
  model-loading caches after upload, and remove strong references to unloaded
  worlds. Existing Foundation, FoamFix, OptiRefine and world-lifecycle patches
  provide the implementation paths; use their existing interfaces. Isolated
  retained-byte/direct-allocation savings are not process-WS measurements.
- Preserve existing legitimate deduplication and cleanup settings. Observed
  FoamFix settings include deduplicateModels=true, deduplicateModelBakers=true,
  modelLoaderCleanup=true, clearDuplicateModelRegistry=true,
  clearCachesOnWorldUnload=true and weakenResourceCache=true. StellarCore
  currently has AutoCleanRenderCache=true, WipeModelCache=true and
  TextureCleanup=true. Measure retained objects and functional behavior rather
  than enabling conflicting cache strategies without evidence.
- Keep the six-chunk workload, assets, shaders and content constant. Exercise
  new chunks and Overworld/Nether/End returns, including unloading and a settled
  period. The appended probe route is 0,-1,0,1,0, with real Forge transfers and
  client chunk observations. Its travel check is not a portal-functionality
  test; existing portal suites retain that responsibility.
- Do not trim the process working set, call forced GC from the sampler, replace
  real counters with heap usage, hide startup peaks, discard failing cold
  evidence or increase the memory ceiling for a six-GiB claim. Warm reruns keep
  the same isolated instance, preserve cold evidence and inventory inherited
  caches instead of fabricating a warm-cache result.

Full gameplay acceptance still requires real GC/frame-time evidence with no
OOM, allocation/evacuation failure, repeated ineffective Full GC or sustained
thrashing. The current tests establish sampler/gate behavior, not that this
modpack has passed the gameplay budget.

## Validation performed

- Built every benchmarks/mixed-factory/src/*.java through run.py's existing
  full_jdk/inputs/build helpers, using the requested sunrise runtime JDK
  25.0.5.1 and --release 8. Output: benchmarks/mixed-factory/.work/w4-4b-build/.
  Compilation succeeded with 20 missing dependency-annotation enum warnings
  (info.loenwind.autosave.util.NBTAction), and no compile errors.
- Java -Xverify:all offline checks passed against the compiled probe and actual
  installed dependencies: class verification, real JVM management beans,
  dimension route, phase boundaries and frame statistics. The existing
  mixed-factory validate() contract passed positive and missing/failure-record
  fixtures. This starts no game and does not simulate gameplay completion.
- **55 Python tests passed:** verifier 30, Windows sampler 17, standalone
  validator 6, existing benchmark report contract 2. Cases include both six-GiB
  boundaries, lifetime peaks, corrupt evidence, render-distance conflicts,
  90000-ms timing, --warm-rerun parsing, cold evidence archiving and a complete
  synthetic smoke evidence CLI run. These fixtures are explicitly synthetic.
- Real Windows child-process checks passed: native EX2 layout, creation time,
  command-line query, two descendant samples, positive WS/Private WS/commit and
  exclusion of another same-name child. Last observed dummy counters:
  WS=42,450,944; PrivateWS=36,839,424; commit=38,002,688 bytes. No 6-GiB allocation
  was needed for boundary tests. Python syntax and scoped git diff whitespace
  checks also passed.

Reproduction (from repository root; supply the same full JDK path to --jdk):

    python -B -m unittest discover -s scripts/tests -p test_verify_v136.py -v
    python -B -m unittest discover -s benchmarks/mixed-factory/tests -p test_windows_memory.py -v
    python -B -m unittest discover -s patches/memory-6gb-domination/tests -p test_validate_memory.py -v
    python -B benchmarks/mixed-factory/tests/run_offline_checks.py --build benchmarks/mixed-factory/.work/w4-4b-build --jdk <JDK_ROOT>

## Static check and concurrent edits

Ran python scripts/verify-v136.py --check-static. The initial snapshot passed
Rust preflight, encoding and package checks, but the launcher then had a
PowerShell syntax error at lines 465–466. Another worker subsequently edited
that file; this worker left it untouched. A justified static recheck after
that edit passed all ten launcher dry runs (all five profiles in Windows
PowerShell and pwsh), Rust preflight and both package checks. Neither snapshot
reported a corrupt/blocker JAR; no mid-write JAR failure was observed.

The latest static result remains **FAIL: modified_utf8_no_bom** because another
worker created the untracked isolated instance
patches/zero-errors-final-sweep/live-menu-01/ during this audit. Its copied
instance contains eight strict-JSON failures under config/ (JustEnoughCalculation,
ProjectE, armoryexpansion, codechicken, hookt, invMove_1_12, spiceoflife and
teamreborn) and one non-UTF-8 minemenu/menu.json. These nine files are outside
this worker's write scope and were left intact; the verifier's scan was not
weakened to hide them. Integrating workers must resolve staging-artifact
tracking/ignoring or the underlying file formats before declaring static PASS.

Full machine-readable snapshots and human reports are preserved locally in
benchmarks/mixed-factory/.work/w4-4b-static{,-current}.{json,txt}. No final
release acceptance or push is claimed by this subtask.
