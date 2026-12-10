# Historical memory evidence (read-only audit, 2026-12-10)

This is evidence for the parent integration/JVM-budget task, not a measurement of the current patched build. No game was launched. All units below are binary MiB (1,048,576 bytes) or KiB.

## Available process and heap sample

Source: `F:/反重力项目/GCR/.cache/greedycraft-1.12.2-cleanroom/diagnostics/boot-27-metrics.txt`.

| Quantity | Recorded value | MiB | Evidence |
| --- | ---: | ---: | --- |
| Working set | 6,124,789,760 bytes | 5841.0546875 | line 6, 2026-12-02T18:56:30.7326545+08:00 |
| Private working set | 6,060,744,704 bytes | 5779.9765625 | line 6, same sample |
| Private Bytes (private committed process memory) | 6,403,530,752 bytes | 6106.8828125 | line 6, same sample |
| G1 heap committed | 3,833,856 KiB | 3744 | lines 7-10, jcmd at 18:56:33.142220+08:00 |
| G1 heap used | 3,342,826 KiB | 3264.478515625 | lines 7-10, same heap-info sample |
| Heap reserved / MaxHeapSize | 5,242,880 KiB / 5,368,709,120 bytes | 5120 | lines 10 and 15 |
| InitialHeapSize | 1,610,612,736 bytes | 1536 | line 15 |

**The used value is not proven live after GC.** The capture shows `GC.heap_info`, not a preceding completed GC or a measured live-set collection. Process counters precede heap-info by about 2.410 seconds. The menu timestamp is 18:55:54+08:00 (line 5); this is one historical settled-menu sample, not startup/ingame peak coverage.

Arithmetic, not additional measurements:

- 6 GiB = 6144 MiB; observed WS has 302.9453125 MiB margin to that threshold.
- WS minus PrivateWS = 61.078125 MiB resident shared memory.
- Heap committed minus used = 479.521484375 MiB. This is free space within the committed heap, not proof that the JVM can uncommit that amount immediately.
- WS minus heap committed = 2097.0546875 MiB; PrivateWS minus heap committed = 2035.9765625 MiB. **Neither subtraction is a measured nonheap/native/GL breakdown:** committed heap is not identical to resident heap; sampling times differ.

No metaspace, code-cache used, direct-buffer used, thread-stack committed, native/GL allocation, or NMT category breakdown appears in this file. `MaxDirectMemorySize=1024M` and `ReservedCodeCacheSize=192M` (line 15) are limits/reservations, not measured use. Private Bytes and PrivateWS are different counters and must not be interchanged.

## Specified QA runs

Only files directly in the two named QA directories were checked; copied instance trees were not recursively scanned for memory evidence. QA root: `F:/反重力项目/GCR/.cache/launch-60s-qa/`.

| Run / primary root file | Available evidence | Missing breakdown |
| --- | --- | --- |
| `v135-final-qa-01/latest.log:882-883` | Early `Memory:` free 826,203,152 / total 1,610,612,736 / max 10,737,418,240 bytes; derived used 748.0712738 MiB; flags Xms1536M, Xmx10G | No process WS, PrivateWS, Private Bytes, nonheap/metaspace/nativeGL sample |
| `startup-wave3-final/latest.log:902-903` | Early `Memory:` free 2,455,813,072 / total 3,221,225,472 / max 10,737,418,240 bytes; derived used 729.9541473 MiB; flags Xms3G, Xmx10G | Same missing categories |
| `startup-wave3-final/menu-jfr-summary.json:1-12` | Run 2026-12-06T10:12:33.618490+00:00 through 10:14:26.755301+00:00; `jfr_exists=false`, `jfr_bytes=0` | No memory time series or JFR recording established by this summary |

The first `Memory:` column is **free**, not used. Read-only `javap -p -c` of `b$5.class` in `instance/versions/1.12.2/1.12.2.jar` shows maxMemory at offset 5, totalMemory at 10, freeMemory at 16; output appends the free value at offsets 63-65, total at 83-85, max at 103-104. This exact formatter entry has SHA-256 `25182f751ad4c761d0c32cae228db65930010f54ad084e2872b3edfed5afdbc6` in the repository and both named QA copies (three explicit JAR reads, no recursive copied-instance scan). Used above is total minus free.

Neither early `Memory:` line establishes post-GC live heap or the menu/ingame peak. The two QA runs have different initial-heap/GC flags and must not be merged with each other or with boot27 as if measured concurrently.

## Consequences for the parent's JVM recommendation

The historical 5-GiB-Xmx boot27 process already reached 5841.05 MiB WS. A nominal 6-GiB heap limit cannot enforce a 6-GiB process working-set budget. The supplied evidence does not determine a safe smaller Xmx, a live-set floor, or an exact nonheap/native allowance. It also does not measure savings from the newly implemented Foundation patch or any cache change.

The parent has separately verified the JDK 25 G1 source: heap sizing uses MaxHeapSize and free ratios; G1 does not consult SoftMaxHeapSize for this purpose. Treat SoftMax as unsuitable for enforcing the requested G1/process budget. This is parent-provided source verification, not a new JDK-source audit by this worker. No JVM setting was changed here.
