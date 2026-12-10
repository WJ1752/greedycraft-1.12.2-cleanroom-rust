# Resource path fastpath: F3 acceptance

Built and installed on 2026-12-10. Reuses one resource name and one metadata name
only during an existing FallbackResourceManager lookup. Resource-pack dispatch,
streams, priority, exceptions and reload ordering stay in the original methods.
Exact ResourceLocation classes only; subclasses always use their original getters.
The outer scope is restored on nested calls and removed on success or exception.

F3 fixed the exception-handler stack map: original Minecraft frames can mark
receiver/resource locals TOP after their last use. The added catch-all now accepts
TOP for all original slots and reads only its appended cleanup token. The previous
candidate failed JVM verification; the installed candidate passes -Xverify:all.

Reproduce from the repository root:

```powershell
python -B patches/resource-reload-speedup/build.py --verify --apply
```

Installation requires the full verifier and all three benchmark median speedups
>=1. Existing ASM/Cleanroom/Foundation libraries are reused. Runtime classes use
--release 8 / major 52; the JAR contains four classes and its FML coremod manifest.

## Exact acceptance output

```text
PASS helper: 32 checks; identity, two slots, subclasses, nesting, threads, null, cleanup
PASS transformer: real vanilla classes, ASM BasicVerifier, unknown shapes, idempotence, immutable exact-class getter proof
PASS lookup differential: 60 cases; obfuscated/SRG/named, priority, metadata, misses, exceptions, subclasses, nesting; 0 mismatches
PASS corpus: 33946 real resource queries across 405 archives; 0 mismatches; names, metadata, ZIP sizes/CRCs, misses; 0 retained resource references
PASS total assertions=305734; JVM -Xverify:all; no game launched
PASS benchmark checksums identical; 0 retained resource/cache references after each scope; all archives closed
```

The inventory covers 557 archives; the 33,946 sampled resource queries come from
405 archives with applicable resources. Corpus verification checks actual ZipFile
entries, sizes, CRCs and missing names. Lookup differential fixtures retain actual
Minecraft formatter and manager method bodies; external game services are stubbed.

| Warm-cache microbenchmark | Original median ms | Patched median ms | Speedup |
| --- | ---: | ---: | ---: |
| Single-pack hit | 14.876 | 14.011 | 1.062x |
| Eight pack probes, hit | 70.553 | 28.546 | 2.472x |
| Eight pack probes, miss | 66.814 | 21.372 | 3.126x |

Each case has 33,946 queries, three warmups and five alternating measured samples.
Times include scope allocation/cleanup, actual original formatter bytecode and
real ZipFile.getEntry. The eight-probe model repeats queries against each selected
archive to isolate name reuse; it is not a measured traversal of eight distinct
packs or a full resource reload. Single-pack ranges overlap (noise); multi-probe
ranges separate in this run. No end-to-end reload-speed claim is made. Full ranges
and checksums are in benchmark-results.txt.

No resource objects, names or metadata are retained after a scope. Zero here means
zero retained resource/cache entries, excluding loaded helper classes and the
static ThreadLocal object. There is no permanent map, ZIP index or byte cache.

Installed SHA-256:
1395dd587c981c9a9aae48576183273da679d2342215353112ed829452cd9af6
