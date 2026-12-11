# Java 25 AOT and native preflight integration

Validated on December 10, 2026 with the installed Microsoft OpenJDK
25.0.5.1+2-LTS, Windows x64. All paths below are relative to the repository root
unless a JVM argument says otherwise. No launcher or game configuration was edited.

## Native preflight

The rebuilt executable supports the existing command unchanged. It now caches
scan results by file path, length, modification time and creation time. Changed
files are verified synchronously, and every run rediscovers and audits the current
mod/script inventory. The DLL's existing ABI and full-scan semantics are unchanged.

Run this immediately before the existing launcher to enable the faster foreground
path; the explicit cache location keeps generated files inside this patch directory:

```powershell
& ./bin/gc112-preflight.exe --game-dir ./instance/game --cache-dir ./patches/jvm-aot-boot/benchmarks/preflight-cache --async-warm --json
if ($LASTEXITCODE -ne 0) { throw "Preflight failed: $LASTEXITCODE" }
# Then invoke the normal launcher with -NoPreflight to avoid scanning twice.
```

Use `--no-cache` for a fresh complete hash/ZIP scan, `--verify-only` to omit
ZenScripts, and omit `--async-warm` to finish all warming before returning.
JSON separates bytes already warmed from bytes scheduled in the background;
`warm_status_file` records successful completion or a failure. Metadata reuse does
not rehash unchanged files; use `--no-cache` when a fresh content check is required.

The benchmark compares the same 540 JARs and 151 scripts with matching 691 file
digests, counts and findings. Three-sample median foreground wall time:

| Mode | Wall ms | Internal ms |
| --- | ---: | ---: |
| Original executable, hot OS cache | 157.209 | 122 |
| Rebuilt, cache bypassed | 203.382 | 167 |
| Rebuilt, cached synchronous warming | 149.699 | 105 |
| Rebuilt, cached background warming | 85.195 | 57 |

Background mode is 1.845x faster than the original foreground result on this host.
The uncached path is slower because it also validates file snapshots. Background
I/O still runs afterward. Measurements include process creation/redirection and
do not flush the OS page cache. The benchmark uses root-process `WaitForExit()`;
Windows `Start-Process -Wait` would include descendant completion and distort
the foreground comparison. All detached completion receipts passed.

## AOT viability and exact flags

`python -B patches/jvm-aot-boot/check-aot.py` compiled a Java 8 probe JAR, created
a cache using Java 25, then mapped and used it with strict `AOTMode=on`.
These heap/GC/object-header flags worked for both recording and reuse:

```text
-Xms64m -Xmx512m -XX:+UseG1GC -XX:+UseCompactObjectHeaders
```

From `patches/jvm-aot-boot/benchmarks/fixtures/aot`, the exact probe commands are:

```text
java -Xms64m -Xmx512m -XX:+UseG1GC -XX:+UseCompactObjectHeaders -XX:AOTCacheOutput=probe.aot -cp probe.jar AotProbe
java -Xms64m -Xmx512m -XX:+UseG1GC -XX:+UseCompactObjectHeaders -XX:AOTMode=on -XX:AOTCache=probe.aot -cp probe.jar AotProbe
```

Logs confirmed `Opened AOT cache probe.aot` and `Using AOT-linked classes: true`.
The custom URLClassLoader payload came from `shared objects file`; the probe's main
class came from its JAR. Adding a classpath entry still exited successfully on this
JDK, so exit code alone does not establish that every application class was reused.
Three interleaved short-process samples measured median 104.161 ms without the
cache and 47.726 ms with it (2.183x). This is a probe, not a GreedyCraft startup run.

For the existing launcher, add the following single recording flag on one training
launch. JVM relative paths resolve from `instance/game`:

```text
-XX:AOTCacheOutput=../../patches/jvm-aot-boot/greedycraft-java25.aot
```

Example using the launcher's existing extra-argument interface:

```powershell
./scripts/launch-greedycraft-112.ps1 -Profile low60 -GC g1 -NoPreflight -NoAOT -Wait -ExtraJvmArgs @('-XX:AOTCacheOutput=../../patches/jvm-aot-boot/greedycraft-java25.aot')
```

Let the training game reach the main menu and exit normally. Confirm that the cache
file exists and the recording process completed. For subsequent launches, replace
the recording flag with these reuse flags, retaining the same Java executable,
profile, heap size, GC, compact headers and application classpath:

```text
-XX:AOTMode=auto
-XX:AOTCache=../../patches/jvm-aot-boot/greedycraft-java25.aot
```

```powershell
./scripts/launch-greedycraft-112.ps1 -Profile low60 -GC g1 -NoPreflight -NoAOT -Wait -ExtraJvmArgs @('-XX:AOTMode=auto', '-XX:AOTCache=../../patches/jvm-aot-boot/greedycraft-java25.aot')
```

Here `-NoAOT` disables the launcher's automatic selection; the explicit
`ExtraJvmArgs` still reach Java. The launcher supplies normal game heap/GC flags;
the probe's 512 MB heap is not a recommended game setting. Use `AOTMode=on` instead
of `auto` for strict cache diagnostics. Re-record after changing the JDK, classpath,
patched JARs or relevant VM options. Full Foundation/FML/Mixin startup and rendered
game textures were not exercised by this offline task.

## Astral Sorcery override

Mandatory textures and SpriteLibrary initialization remain eager. Optional preloads
use Astral's original first-use allocation and resource reload paths. To restore
the original full eager routine, add:

```text
-Dgc112.astral.eagerPreload=true
```

All modified mod classes and added runtime helpers have class major version 52.
