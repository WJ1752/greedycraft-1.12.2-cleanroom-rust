# Foundation startup index retirement

F3 installed-JAR recheck on 2026-12-10: `PASS comparisons=1046 retiredIndexCollected=true FileClassBytesPreserved=true`
against 514 production JARs. After adding ResourceFastpath, the focused isolated
graph measurement has **647 roots / 657 slots / 20,864 directory keys**,
**4,878,816 reachable bytes before retirement**, **4,660,336 bytes excluding known
shared metadata**, and **0 strongly retained index bytes after**, with the retired
referent collected. Current `memory-measurement.json` records this result; the
646-root figures below describe the original worker measurement.

Applied on 2026-12-10. Uses `FoundationFileCache.finish` -> existing `ActualClassLoader.gc112$finishFileClassBytes`, immediately after its original `FileClassBytes.finish` call. No StellarCore edit or new lifecycle listener is necessary.

The existing JarResourceIndex retains a ConcurrentHashMap of directory-to-slot arrays, visited strings, Slot/Scan arrays, Bloom filters, URL registration metadata and one private URLClassLoader per slot. It has no post-init transition. The current classpath is **646 roots**, **656 slots**, **20,863 directory keys** (not 531 permanent per-entry name tables). No per-resource-entry strings are retained.

The patch makes the existing index root volatile and clears it at that finish point. Further lookup delegates to ActualClassLoader's original URLClassLoader superclass, whose URL list is already maintained by the unmodified original addURL path. It keeps only a WeakReference to the retired index to support lazy enumerations created before retirement: they remain valid and observe subsequent addURL calls while alive. Existing lookups are not interrupted by closing an index under them. Once those callers release it, the entire index and private loader graph are collectible. Normal close still closes any live retired index and the original superclass. Startup behavior remains indexed.

`memory-measurement.json` records **4,877,528 bytes (4.651573181152344 MiB)** reachable through the index with the existing 646-root classpath before retirement, and **0 bytes strongly retained through the index field afterward**; the retired referent was collected. Subtracting objects also reachable from the input URLs, original superclass URLs and other ActualClassLoader instance fields gives **4,659,376 bytes** of bookkeeping excluding that known shared metadata. The remaining WeakReference wrapper is a few bytes outside that graph. Measurement uses Instrumentation.getObjectSize plus identity traversal, including collection capacity, strings and arrays. This is an isolated graph-size measurement, not a complete in-game dominator analysis. It excludes JDK URLClassLoader internals/shared ZIP/native storage; no total process WS saving is asserted. Exclusively index-owned Bloom word payloads alone are 876,728 bytes.

Build/apply once from repo root:

```powershell
python patches/memory-6gb-domination/foundation/build.py --apply
```

`measure.py` runs the isolated bookkeeping measurement; it launches no game. Its temporary classes, baseline, JAR agent and logs stay under `.work/`. Both new Java tools compile with `--release 8` and major 52. The existing ActualClassLoader remains major **69** and the existing index helper classes remain major **65**, byte-for-byte: lowering those already-Java-21/25 classes would violate preservation and their API requirements. The installed patch adds Java-8 instructions, not a claim the Foundation JAR runs on Java 8.

One focused verification pass used `-Xverify:all`, compared **1,046** real/synthetic resource queries across all **514** mod JARs before/after retirement, and checked duplicate resource ordering, manifest dependencies, MR overlays, punctuation names, missing resources, old lazy enumerations, late addURL, null addURL, repeated finish, unrelated ClassLoader, injected byte retention, FileClassBytes cache handoff, post-init concurrent reads and collection.

`verification.json` proves all **45** other original JAR entries, including **all seven JarResourceIndex classes and FileClassBytes**, retain exact raw local ZIP records and contents. **37** original method_info records, including both constructors and all class-byte read paths, are byte-identical. Only the existing loader's resource forwards, add/close null handling and finish hook change; four private lifecycle helpers are added. Raw packaging and method parsing reuse the existing patch frameworks.

Before SHA-256: `32f102183f5594e562c147ec40dcb4b9baec9e9108df768a15feb3acddd6e2cf`

After SHA-256: `25d9f065fa0e66c6d387aa842edf063a4ce7e36e9c316c1b533ad5a9bd0680ee`

Material tradeoff: post-init uncached resource lookup has standard URLClassLoader search cost. No full in-game throughput or memory benchmark was performed, so the startup index speedup and the measured graph release are the only quantitative claims.
