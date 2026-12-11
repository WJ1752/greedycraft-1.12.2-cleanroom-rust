# FoamFix deduplicator pre-size (Wave 3, deliverable 2)

Applied to the **current** unsigned `instance/game/mods/foamfix-0.10.14-1.12.2.jar`;
no Git restore, commit, push, signed-JAR modification, or Minecraft launch.

`javap -c -p` showed `deduplicatedObjects` is a `Set`, initialized in the constructor
by `Sets.newIdentityHashSet()`, rather than a direct map allocation. Only that call
is replaced with `Collections.newSetFromMap(new IdentityHashMap<>(524288))`.
`JAVA_OPTIONALS`, `GUAVA_OPTIONALS`, both function maps, `SHOULD_PROCESS_CLASS`,
and both static identity sets keep their original initializers. No runtime helper
is injected; the modified class retains Java 8 major version 52.

Reproduce from the repository root (JDK 25 from APPDATA, installed ASM 9.10.1,
installed Guava 21.0, Python standard library):

```powershell
pwsh -File patches/foamfix-dedup-presize/build-test-apply.ps1 -Apply
```

Omit `-Apply` to build and verify only. `.work/before.jar` is the saved, ignored
baseline and must be retained for repeat verification of this exact change.
The builder refuses an unexpected target hash and checks again before applying.
It reuses `patches/JeiFoamPatchIO.java`; Java 25 compilation is for build/test
tools only. Test-only extracted allocation factories use class version 52.

One verification run on JDK 25.0.5.1 passed all 51 methods through ASM
`BasicVerifier` and loaded both actual allocation sequences with `-Xverify:all`.
Identity equality, duplicate insertion, nulls, contains, and removal passed.
Undoing exactly the replacement allocation reproduces the entire normalized
baseline class, checking that all other code, including Wave 1/2 dedup fixes,
remains unchanged. All other **185 of 186 JAR entries** retain identical contents
and identical raw ZIP local records, including `FoamFixFastPath`,
`CreativeSearchReuse`, and `FoamFixTransformer`. ZIP CRC and entry order checks pass.

The benchmark uses 1,400,000 distinct objects, precomputes identity hashes, and
reuses the same identities for both variants. Three short 50,000-object warmup
pairs precede one measured pair. Every key is checked and reinserted afterward:
**0 mismatches**, unchanged sizes. No full test suite was repeated.

| Measurement | Default map | Expected size 524288 |
| --- | ---: | ---: |
| Allocation | 100 ns | 2,145,000 ns |
| Insertions | 135,011,100 ns | 108,461,700 ns |
| Total | 135.0112 ms | 110.6067 ms |
| Initial backing-array reference slots | 64 | 2,097,152 |
| Final backing-array reference slots | 8,388,608 | 8,388,608 |
| Resizes inferred from table-length doubling | 17 | 2 |

Measured speedup including allocation: **1.220642x**. JDK 25 allocates
`2^21` reference slots for the requested expected size, not `2^20`; key/value
slots are interleaved. This capacity still requires two expansions at 1.4 million
entries. This is a single standalone measurement (default first), not an estimate
of complete model-bake time. Object lifetime and JVM collection scheduling are
unchanged; immediate GC was not asserted or forced.

Exact machine-readable evidence is in `results.json` and `verification.json`.
Saved `javap` listings and tool logs are in ignored `.work/`. Baseline SHA-256:
`77e4871c08e321adae0a45ae3121170f7e6d943b8428174a3ddfd47a0d2688a6`.
Applied SHA-256:
`84a225b23c1a3c40b4fa95380ad27771736c6f173a57b6aa132ae9e799d51451`.

Changed files: `.gitignore`, `PatchDedupPreSize.java`, `VerifyDedupPreSize.java`,
`raw_jar.py`, `build-test-apply.ps1`, `results.json`, `verification.json`, this
`README.md`, and the target JAR's sole changed `Deduplicator.class` entry.
