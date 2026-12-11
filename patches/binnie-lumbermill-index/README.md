# Binnie lumbermill recipe candidates

Run `python patches/binnie-lumbermill-index/build.py` against an unpatched target JAR.
The build uses the specified JDK through Python subprocess, compiles every class
with `--release 8`, checks the installed Forge/Binnie ABI and SRG mappings, and
installs only after verification. It refuses to overwrite an already installed helper.

The manager retains its original constant-pool entries, fields, signatures, class
attributes, all nine unrelated method records, and the target method's non-Code
attributes. Only its Code attribute changes. The helper is the only added entry.
The raw overlay reuses the repository's ZIP record copier and classfile parser,
preserves all 6,074 unrelated local ZIP records without recompression, and retains
entry metadata, including the modified entry's data-descriptor flags. Both input
and output CRC checks pass. No other JAR or patch directory is written.

Acceptance uses the original and patched method bytecode in minimal executable
holders, fixture Minecraft/Forge APIs, and the actual compiled helper. The actual
patched manager is also loaded and its methods resolved without initialization.
ASM BasicVerifier checks every emitted manager/helper method; JDK 25 runs with
`-Xverify:all`. This is offline verification; Minecraft/JEI was not launched.

The suite has 5,000 standard-class fixtures (1,250 of each exact class), 95
additional recipes, 100 queries per benchmark batch, 134 differential comparisons,
9 invalidation checks, and 25 edge cases. It checks dynamic and placeholder
outputs, subclasses, ordering, empty results, null/empty static outputs, both
exception categories, world/NBT-dependent output, and inventory reset operations.

Measured matching calls drop from 505,405 to 5,405. The single measured batch
takes 3.9344 ms for the baseline, 0.4623 ms for a List-backed registry (8.51x),
and 3.7076 ms for a general Collection-backed registry (1.06x). Non-List
collections require an O(n) endpoint walk on every query for the requested cache
key. These synthetic timings do not establish an actual JEI startup saving.

Cache invalidation follows collection identity, size, first/last recipe identity
and plankWood ore count. As with the requested key, same-size interior recipe
replacement, recipe mutation, or same-count ore mutation requires another key
change to rebuild. Custom recipes must report canFit consistently with matches;
the suite does not claim equivalence for arbitrary inconsistent or side-effecting
implementations. Static-output filtering applies only to the four exact standard
classes; all other fitting classes and filter exceptions are retained.

See `verification.json` and `test-results.txt` for hashes and measured results.
The successful build removes `.work/` and retains no duplicate JAR.
