# W6-3: verified bounded changes, remaining hotspots unclaimed

2026-12-10. No subagents. No Minecraft launch. Only two installed JARs changed by this worker. This does **not** establish the requested 7–11 second startup improvement, or a live <250 ms melting time.

## Installed

| JAR | SHA-256 | Edit |
| --- | --- | --- |
| TConstruct | `555016c8081c6b15dd603790d433a1e7fd2dfb7319dd78ab164f0b9930423437` | Throttle existing `gc112$pumpWindow` to one dispatch per 16 ms, preserving its client-side check and actual window-message implementation. |
| Astral Sorcery | `cb030ac41b60786ae11d634b887c1cc9378132e60b527c7d8ff69d22bca64250` | Skip zero histogram buckets in `MMCQ$VBox.avg`; retain all nonzero arithmetic, rounding, ordering and empty-histogram fallback. |
| FoamFix (unchanged) | `c41acec17f9d25e254f2d9a8f7287ed6a7101b7fa5dd9aa8540e132b0268a068` | Not patched. Existing ModelLoaderCleanup changes preserved. |
| Chisel (unchanged) | `64c62f20a89939db2c03d47737c7bd371d8bd8c10ae42e2e8c63432ae89db2c7` | Not patched. |

TConstruct baseline is exactly `e1fca9a40e5979df9f1f667212570e38c470fd9de7f34b31e31ef826dc7ac39a`. Its registration loop invokes the existing message pump once per recipe and again per candidate ore group. This is a concrete additional source of work outside the melting index; native dispatch costs were not measured. All recipe-registration instructions and existing index classes are unchanged.

Astral rebuilds its in-memory item/metadata table on the resource reload callback so current texture-pack colors are used. Its helper constructs a `TYPE_4BYTE_ABGR` image directly from already loaded sprite frames, then calls ColorThief/MMCQ. It does not decode a PNG at this point. The optimization changes only the mean calculation inside the quantizer. Texture preload classes remain byte-for-byte identical.

## Verification and measured limits

- JDK 25; all compiled classes use `javac --release 8`, major 52.
- ASM BasicVerifier: all 20 TinkerSmeltery methods and all 8 VBox methods pass. JVM `-Xverify:all` executes both modified actual method bodies in isolated loaders.
- Astral: 256 sparse/random histogram mean comparisons plus 128 complete ColorThief comparisons; identical results. Sparse-histogram mean benchmark: 29.452 → 2.924 ms (10.07×), a component benchmark rather than a full cache rebuild measurement.
- Window pump: 20,000 invocations produce 20,000 → 1 dispatches; first-call and overdue-deadline resume checks pass. Fixture timing 3.941 → 1.869 ms excludes native dispatch and cannot substantiate a 1.9-second startup saving.
- Reused existing actual-bytecode melting differential suite: 3,737 checks pass, including metadata/NBT/wildcards, dynamic ore edits, ordering, cancellation and exception restoration. Only its old pump-byte-equality assertion is omitted because this is the intentionally edited method; pump behavior is tested separately. Recipe harness deliberately stubs window dispatch in both versions, so its timing is **not** evidence of this change's speedup.
- All unrelated method_info bytes are identical. All other 3,400 TConstruct and 2,540 Astral ZIP local records, including compressed payloads, are copied verbatim using the existing `foamfix-dedup-presize/raw_jar.py` implementation.

## Inspected, not modified

FoamFix `SearchTreeJEIManagerInject.func_110549_a` replaces the ITEMS map value with an empty JEI-backed adapter before calling the original resource reload. The adapter's add/recalculate methods are already no-ops; injection does not build JEI's search index. Two log lines therefore do not establish two expensive index constructions. Suppressing the early injection could instead leave vanilla's expensive tree reload active. Deduplicator builds per-class functions, uses cached MethodHandles for object fields and the existing presized identity set; no validated additional >=1-second optimization was established in this bounded pass. ModelLoaderCleanup is untouched.

Chisel `Features.loadRecipes` iterates enabled features once and delegates recipe creation to Forge's existing shaped/shapeless ore recipe APIs. Inspected feature implementations and carving lookup maps did not establish the alleged quadratic work or a safe >=1-second improvement. Chisel remains untouched rather than claiming savings from adjacent log timestamps.

## Reproduction

`python patches/startup-blitz-v3/build-hotspots.py` builds candidates atop the stated installed baseline, reuses the existing raw ZIP overlay and differential framework, verifies, and installs. It recognizes already installed verified hashes without repeating tests. Temporary snapshots, classes and JAR candidates are removed after success. `.work/` and `.build/` are ignored.

Raw evidence: `hotspot-test-results.txt`, `hotspot-melting-differential.txt`, per-JAR JSON audits and `hotspot-verification.json`. No git commit or push: this worker's strict write scope excludes Git metadata; the parent integration session owns the final combined acceptance and main push.
