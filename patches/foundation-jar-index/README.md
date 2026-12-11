# Foundation 0.22.2 directory resource index

This offline patch replaces repeated scans of the complete Foundation classpath
with a directory-to-candidate table. Only `ActualClassLoader` and the new
`JarResourceIndex` classes change in the Foundation JAR. The existing
`FileClassBytes.class`, its field, constructor initialization, read hooks and
finish hook are retained.

## Build and apply

From the repository root, with Python 3.9+ and the pinned launcher JDK installed:

```powershell
python patches/foundation-jar-index/build.py
python patches/foundation-jar-index/build.py --apply
```

Choose **one** of these commands: the first builds and verifies a candidate; the
second performs the same build and verification and then atomically replaces
`instance/libraries/top/outlands/foundation/0.22.2/foundation-0.22.2.jar`.
It never launches Minecraft, edits mods, commits or pushes. Application is refused
if any check fails or the target changes concurrently. A previously verified
candidate can be upgraded using its recorded SHA-256. All 514 production mods
are SHA-256 checked before and after verification. Differences already present
relative to the parent FML task's shared hash snapshot are recorded explicitly;
changes to any mod or classpath JAR during verification refuse application.

The baseline is pinned by SHA-256:
`c892cffeb5acdc78a178acae1f3f8ffd12b16f6a4b6cb4ef035ee9989c031449`.
The first build saves it as `.work/foundation-baseline.jar`. If `.work` was
removed after application, supply the exact original with `--baseline PATH`.
Do not use an already indexed JAR as the baseline.

`--synthetic-only` performs a short smoke test, including fresh JVMs for the MR
properties. `--build-only` only rebuilds the candidate, for binary reproducibility
checks. Neither can be combined with `--apply`. Normal usage needs only one full
verification run. The full run also executes the synthetic tests once in its
default JVM, then runs the small property fixtures in fresh JVMs.

The build reuses the pack's ASM 9.10.1. There are no downloads or new production
dependencies. Helpers and build/verification programs use `--release 21`;
helpers need the public Java 9+ `JarFile.runtimeVersion()` and `versionedStream()`
APIs. The original loader remains major **69**, new helpers are major **65**.
Compilation omits debug paths; JAR entry order and metadata are stable. Temporary
classes, binary baselines, fixtures, logs and candidates are ignored under
`.work/`. `verification.json` records the successful full result.

## Lookup semantics

* Central directories of initial URLs are scanned by at most eight workers.
  Registration and manifest expansion remain serial and ordered. `addURL` reads
  only the newly added JAR and newly discovered dependencies. Its hook executes
  inside Foundation's existing `addURLLock`.
* Manifest `Class-Path` is resolved relative to its declaring JAR and expanded
  depth first, before the next registered root. URL deduplication matches
  `URLUtil.urlNoFragString` in the optimized local-file domain. Cycles terminate;
  failed/missing URLs retain their ordered positions and are not deduplicated
  as successfully opened loaders.
* A directory map stores small ordered arrays of candidate JARs. No per-entry
  strings or class bytes are retained. Each JAR also has a compact three-probe
  Bloom filter for definite misses. Collisions only cause extra JDK probes;
  they cannot produce a resource hit or suppress a present entry. Directory
  aliases and effective MR names enter both the directory table and filter.
  Temporary `JarFile`s close immediately after scanning. A candidate uses a
  private, closable JDK `URLClassLoader`, which performs exact ZIP membership,
  effective MR selection and URL encoding. Manifest-dependency hits from that
  private loader are rejected: dependencies have their own global positions.
  JARs without manifest dependencies return the JDK result directly.
* The index includes raw ZIP directories, effective MR logical directories and
  the JDK's directory-entry aliases (`name` may resolve `name/`).
  `JarFile.runtimeVersion()` honors `jdk.util.jar.version` and
  `jdk.util.jar.enableMultiRelease`; explicit versioned resource paths still
  work. JDK 25 ignores `META-INF/INDEX.LIST` as loader metadata, so the index
  treats it as an ordinary resource too.
* Resource names are passed unchanged to the JDK, including leading `/`, `#`,
  `%`, `?`, spaces and Unicode. The returned URL is the actual JDK result, not
  a reconstructed URL. Consequently the existing `JarURLConnection`, manifest,
  `JarEntry`, code source and FileClassBytes `jar`/`file:` contracts remain valid.
* Directory URLs, custom protocols (including handler-bearing `asmgen:` URLs),
  file authorities/query/fragment URLs, non-JAR files and archives whose scans
  fail use individual unindexed slots. Each slot retains the original URL and
  its handler in a private one-URL JDK loader. These slots are merged with
  candidate JARs in original order; they never disable the global index.
  Non-JAR local archives and standard `jar:file:...!/` roots retain their
  manifest traversal and dependency order.
  Directory files can appear and disappear.
* Missing JARs are checked once at their first reachable position with
  `File.exists()`. An absent occurrence is permanently discarded without any
  superclass resource lookup. If a file appears before its first attempt, the
  ordered slots are replayed using existing scans/loaders; only that file and
  newly discovered dependencies are scanned. Subsequent work uses ordered
  slot traversal (`delegate=true` in this rare case), preserving discarded
  occurrences and lazy enumeration without using the superclass URLClassPath.
* Readers see immutable candidate arrays bounded by a published generation.
  Updates only append candidates. A new generation is published after all its
  manifest slots are indexed. Enumerations are lazy, preserve duplicates and
  order, and can observe subsequent `addURL` calls. Closing releases the
  private loaders and the fallback loader; the patched `close` also closes
  ActualClassLoader's original superclass.

As with a normal class loader, existing open JARs must remain immutable. Changing
or replacing an indexed JAR in place needs a fresh loader. Generic protocols use
their own JDK loader and receive no local index speedup. Common resource directories
such as `META-INF/` can have many candidates: expected lookup cost is O(1 + k),
where k is candidate JARs plus live directory URLs, rather than all JARs. There
is no claim of constant worst-case cost for a resource duplicated in every JAR.

## Verification and measurements

`verify/IndexVerifier.java` loads all 514 mod JARs plus all 132 classpath JARs
into both a vanilla URLClassLoader and the **actual patched ActualClassLoader**.
The fixed-seed sample contains at least 6,000 real class/resource names, with
classes and resources sampled from every input JAR and additional MR cases.
It compares 6,000 misses split equally between existing and absent directories,
100 leading-slash names and the duplicate manifest/mod/pack/INDEX resources.
For every name it checks first URL, enumeration count/order, bytes, JarFile
manifest, JarURLConnection origin and JarEntry names.

Synthetic fixtures cover Chinese/space/punctuation paths and entry names,
leading slashes, directories and their slashless aliases, duplicate resources
across JARs, manifest cycles and missing references, manifest traversal order,
directory and custom-protocol precedence, MR overlays and version-only entries,
future versions, explicit version paths, dynamic directories/missing JARs,
both constructors, null/duplicate addURL behavior, lazy enumeration updates,
FileClassBytes cache handoff, code-source connections, six concurrent readers,
close behavior and Windows deletion after closing. Deliberately invalid JDK
resource URLs are compared by their identical open failure as well.
The verifier agent also counts actual superclass `findResource`/`findResources`
call sites in the index. Targeted production checks add a custom handler URL
before and after all 646 JARs, then compare 6,000 hits and 6,000 misses in each
order while all ten missing Class-Path occurrences remain absent. These checks
require `delegate=false` and zero superclass resource calls. Instrumentation
exists only in the verifier JVM; the installed JAR contains no counters.

If a sampled production resource has a stale signed-JAR digest, the verifier
compares the original SecurityException and raw ZIP bytes as well. Production
signature checks remain enabled; this verification does not edit any mod.

Hits, same-directory misses and new-directory misses are timed separately.
Both loaders get equal warmup; four measurement batches alternate which loader
runs first. Results are warm resource lookups, not startup or Minecraft benchmark
predictions. Index construction time is reported separately. A volatile checksum
consumes lookup results. Applying requires each measured category to exceed 10x.

The verifier agent measures retained index bookkeeping (including directory
strings, arrays, collection capacity and registration URLs) by object identity.
The metric excludes JDK URLClassLoader internals and shared ZIP/native storage;
it is not total process memory or a claim about total JAR-handle memory.
`-Xverify:all` validates patched bytecode. A separate structural check preserves
every original JAR entry except the target class, 37 untouched original
method_info records, and the entire original constructor code prefix before its
final return. This includes all pre-existing FileClassBytes integration code.

## Recorded result

See `verification.json` for exact values and pinned binary fingerprints. On
Microsoft JDK `25.0.5.1+2-LTS` the completed run measured:

| Category | Operations | Vanilla | Indexed | Speedup |
| --- | ---: | ---: | ---: | ---: |
| Existing resources | 24,000 | 384.7067 ms | 22.7811 ms | 16.8871x |
| Misses in existing directories | 12,000 | 373.9022 ms | 3.4829 ms | 107.3537x |
| Misses in absent directories | 12,000 | 388.4642 ms | 0.7661 ms | 507.0672x |

All 646 real inputs remained indexed: 68 MR JARs, 11 manifest references,
10 missing reference occurrences, 656 ordered slots and 20,861 directory keys.
There were 36,253 name comparisons, 28,467 enumerated-resource comparisons,
46,585 byte comparisons and 46,535 JAR manifest comparisons: **0 mismatches**.
Both custom-handler insertion orders and mixed unindexed URL cases retained
`delegate=false`, with **superFindResourceCalls=0** and
**superFindResourcesCalls=0**, despite ten missing manifest entries. Handler
identity, direct `openStream()` bytes, URL aliases, non-JAR archive manifests,
`jar:file:` manifests and both missing-graph replay cases passed. The counter
positive control observed one real superclass invocation for each API.
The sample included 670 MR names. Index construction took **91.8822 ms**.
Measured retained bookkeeping was **4,877,200 bytes**, of which **876,728
bytes** were filter word arrays (excluding JDK loaders/native ZIP storage).
Default, disabled MR, MR version 9 and forced MR fixtures all passed.

Five unrelated mod changes relative to the shared baseline already existed
when this verification started: Mekanism, TConstruct, FoamFix, the AbyssalCraft
startup patch and JEI. Their baseline and observed hashes are recorded in
`verification.json`. All 514
mods and 132 classpath JARs were unchanged throughout this successful run.
This patch writes only its own directory and the Foundation target.
The installed JAR SHA-256 is
`32f102183f5594e562c147ec40dcb4b9baec9e9108df768a15feb3acddd6e2cf`.

## Integration

No FML, StellarCore or production-mod changes are required. The parent FML patch
can be built and verified independently. Keep classpath JAR contents fixed during
the full resource differential run, and retain the existing FileClassBytes finish
hook when combining other Foundation patches. Production benchmark runs remain a
separate, visible-window task after W1-1 and W1-2.
