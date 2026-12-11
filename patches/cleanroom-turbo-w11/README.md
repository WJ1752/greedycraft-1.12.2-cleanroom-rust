# Cleanroom turbo w11 overlay

Layers exactly three class replacements and one flat Java 8 helper over input SHA-256
`b71eef69b99719bc718712b6fa66ddd962286a489dcd261c4ceb782fa7109e07`.
All other local ZIP records are copied raw and checked byte for byte; entry order,
metadata, archive comment and CRCs are verified. No w7 source is edited. The
temporary w7 `*.w11.javap.txt` inspection files are removed after acceptance.

`ParallelModDiscoverer` assigns candidates dynamically to at most eight daemon
workers. Each worker writes only its candidate's table and result slots. Futures
publish results before the caller merges them in candidate order. Loader failures
are logged in that order; other worker failures retain their identity on the
caller. The disable property and batches below eight use the original sequential
loop, including its null-input behavior. Interrupted waits restore the flag and
shut down workers. Failed candidates' partial tables are intentionally discarded.

`CraftingJarIndex` retains its bounded, attribute-validated cache across begin/clear
and starts active. Its redundant ZipFS validation block is removed. Query methods,
archive validation, accounting and eviction remain intact. As requested, ZipFile
validation replaces the previous additional ZipFS validation; malformed archives
accepted differently by those two providers can consequently behave differently.

The original discovery classes have major 69. The three output classes and helper
have major 52; all Java sources compile with `--release 8`. To preserve annotation
access after dropping Java 25 nestmate semantics, the outer table calls the nested
ASMData's existing public `getCandidate()` instead of directly reading its private
field. Other ModDiscoverer methods are copied directly from the input class reader.
This is an overlay for Cleanroom on JDK 25, not a claim that the entire existing
Cleanroom distribution can execute on Java 8.

Build and test from the workspace root:

```text
python patches/cleanroom-turbo-w11/build.py --install
```

After installation, rebuild from the retained local input backup:

```text
python patches/cleanroom-turbo-w11/build.py --input patches/cleanroom-turbo-w11/input-cleanroom.jar
```

The build installs only after every test passes, via a sibling temporary file and
`os.replace`. Java and javac are always invoked by Python subprocess. No javap,
subagents, or modification of real mod JARs is involved. `.work` is removed after
success. Input/output JAR copies are ignored by Git.

Acceptance: 149,995 assertions, 40 synthetic JAR candidates, 515 real top-level mod
JARs, 523 discovered containers, 212 positive and 515 negative real index probes.
The synthetic differential baseline executes the original ModDiscoverer method
through a child class loader. Comparison covers container/library order, all
annotation keys, candidate packages and per-container annotations. Annotation
values are normalized recursively, including arrays and enum holders. Concurrency
checks cover daemon workers, overlap, error propagation and interruption. Index
checks cover startup, retained entries across clear/begin, file rewrites, memory
limits and absence of ZipFS calls in scan. All four output classes (36 methods) pass
ASM BasicVerifier and JDK 25 `-Xverify:all`.

Single measured all-mod scan pair: 3540.884 ms sequential / 740.418 ms parallel =
4.7823x. Real Forge JarDiscoverer, ASMModParser and ASMDataTable run unmodified
except this overlay; the factory registers OfflineMod containers to omit the game
lifecycle. This measures actual archive discovery, not full Minecraft boot time or
cold filesystem performance. See verification.json and test-results.txt.
