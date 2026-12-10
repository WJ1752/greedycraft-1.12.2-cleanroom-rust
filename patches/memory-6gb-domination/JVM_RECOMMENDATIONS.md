# Standard six-chunk memory preset (Java 25 / Windows)

Verified on 2026-12-10 with Microsoft OpenJDK 25.0.5.1+2-LTS. Use the same fixed
preset on both 16-GiB and 32-GiB machines, render distance 6. Preserve existing
launcher module/agent/application arguments.

```text
-Xms1536M
-Xmx4352M
-XX:+UnlockExperimentalVMOptions
-XX:+UseG1GC
-XX:+UseCompressedOops
-XX:+UseCompactObjectHeaders
-XX:+ParallelRefProcEnabled
-XX:+ExplicitGCInvokesConcurrent
-XX:+UseStringDeduplication
-XX:MaxDirectMemorySize=512M
-XX:ReservedCodeCacheSize=192M
-XX:G1HeapRegionSize=8M
-XX:G1ReservePercent=15
-XX:InitiatingHeapOccupancyPercent=30
-XX:MaxGCPauseMillis=100
-XX:MinHeapFreeRatio=10
-XX:MaxHeapFreeRatio=20
-XX:G1PeriodicGCInterval=20000
-XX:+G1PeriodicGCInvokesConcurrent
-XX:G1PeriodicGCSystemLoadThreshold=0
-XX:MinMetaspaceFreeRatio=15
-XX:MaxMetaspaceFreeRatio=30
```

**Heap:** Xms1536M / Xmx4352M (1.5 / 4.25 GiB). Avoid Xms=Xmx and AlwaysPreTouch.
**Collector:** G1, 100-ms pause target, 20-second concurrent periodic collection,
15% evacuation reserve. A pause target is not a hard pause limit.
**Direct memory:** MaxDirectMemorySize=512M limits NIO buffers, not all native or
OpenGL/driver memory and not the process working set.
**SoftMaxHeapSize:** omit it for G1. Its verified default is 4,563,402,752 bytes,
equal to Xmx4352M. A lower SoftMax is not a separate enforced G1 working-set cap;
JDK 25 G1 capacity sizing uses MaxHeapSize and free ratios.

## Measured savings and remaining acceptance

jvm-flag-verification.json records successful parsing and effective values.
**These are candidate budget settings, not a measured <=6.0-GiB gameplay result.**
F3 did not edit launch/config files or start Minecraft.

Installed OptiRefine: initial direct allocation in the real offline constructor
fell from **115,343,360 to 73,400,320 bytes (110 to 70 MiB)**. The existing worker
budget and explicit builder counts remain intact.

Installed Foundation: isolated 647-root graph measurement found **4,878,816 bytes
reachable before post-init, 0 strongly retained index bytes afterward**, and the
retired referent was collected. This excludes JDK ZIP/native internals. Neither
measurement establishes a process working-set saving.

The 6144-MiB ceiling leaves **1792 MiB** beyond a fully resident 4352-MiB heap.
Provisional MiB allowances: direct 512, metaspace 480, code 192, other VM/native/GL
480, margin 128. Historical boot27 residual was about **2097 MiB**: these flags
and two patches alone cannot establish the ceiling. See
cache-audit/MEMORY-BASELINE.md for the original measurements.

Accept once in the integrated game session: settle in-world, explore new chunks
and make Overworld/Nether/End roundtrips with the standard resource/shader profile.
Use validate_memory.py to sample both WS and PrivateWS; all samples must be
<= **6,442,450,944 bytes**. Reject OOM, allocation/evacuation failures, repeating
Full GC, or sustained ineffective GC; retain GC/frame-time and direct/native
memory evidence. Do not trim the Windows working set to force a pass.
**This in-world acceptance is still pending.**

Primary sizing source: OpenJDK jdk-25-ga,
src/hotspot/share/gc/g1/g1HeapSizingPolicy.cpp:202-264, fetched read-only for this
review; ignored local copy: .work/g1HeapSizingPolicy-jdk25.cpp.
