# Isolated TConstruct differential verifier

All files in this directory are test-only. Do not package any fixture class. The
runtime index must compile against real Mantle and TConstruct plus these Minecraft
and Forge SRG API fixtures, using `javac --release 8`.

The parent builder may recursively compile `tests/**/*.java` together with
`../OredictMeltingIndex.java`. The default-package entry point is:

```text
java -Xmx1g -Xverify:all -cp <compiled-tests-and-real-libraries> MeltingDifferentialTest original.jar candidate.jar [previous-index.jar]
```

For a standalone fixture-only classpath:

```text
python patches/tconstruct-melting/tests/verify.py --compile-fixtures
```

This writes `build/fixture-classes/` and `build/fixture-classpath.txt`. The
classpath includes the actual Mantle, TConstruct, Guava 21, Commons Lang 3.5,
Log4j API 2.8.1 and ASM 9.10.1 JARs already in the repository. The fixtures do not
replace `RecipeMatch`, `RecipeMatchRegistry`, `SingleStackCombination`,
`MeltingRecipe` or `ListUtil`. They expose both the SRG methods needed by these
actual classes and minimal deterministic registry/event storage.

To compile and execute exactly one differential round after coordinating the
parent build:

```text
python patches/tconstruct-melting/tests/verify.py original.jar candidate.jar
```

The verifier extracts the actual `registerRecipeOredictMelting`,
`ingredientMatches` and lambda bytecode from each input JAR into independent
minimal classes. Only `isSmelteryLoaded` and `gc112$pumpWindow` are stubbed; the
real game initializer is never loaded. It also reverses the four documented
index edits and lifecycle begin/close instrumentation in memory, validates the
added catch-all cleanup handler, and requires all remaining main-method bytecode and both
support methods to match the baseline. Registry lookup remains the original
linear algorithm in the fixture; all final match decisions run the real Mantle
and MeltingRecipe implementations.

Coverage includes ordered registrations and output counts, metadata/wildcards,
NBT, opaque matchers with empty/incomplete/throwing display inputs, subclass
matching, blacklist/ignore rules, empty recipes/slots, conflicting fluids,
registration cancellation, appended event recipes, removals/reordering and
OreDictionary/map mutations. Every invocation checks restoration of the original
registry list identity. A small actual-bytecode scenario verifies the tracked
list is installed during registration, an Error from a registration callback is
rethrown unchanged, and the original list plus successful prior registrations
are restored on exceptional exit. The registry field is non-final, matching the
production field's mutability. Direct helper checks continue without begin/close
to cover the fallback synchronization path. A separate single large differential scenario
reports original/patched wall time and the achieved speedup; timing is diagnostic
because JIT and machine load affect a one-shot measurement.

The OreIngredient fixture deliberately retains private `ores`, tests raw ore
matching, and expands wildcard display inputs through `getSubItems`, including
cross-item and empty display regressions.

The optional third JAR is the Wave3 index input. The same suite also compares
its actual registration method against the original and candidate. Preservation
checks allow only index helper entries to change relative to that input. The
builder supplies it automatically with `--baseline`.

Metadata regressions cover stored/query wildcards, literal ItemCombination
32767, NBT/counts, same-Item ore metadata edits, repeated raw inputs, first-fluid
and pair ordering, and raw wildcard ingredients. A 3072-crafting shared-Item
metadata case exposes quadratic bucket scanning. Test-only counters assert at
most four candidate predicate checks per recipe; all registrations and order
must match. The distinct-Item large case remains in the same single suite.
Last complete round: 3737 checks passed. Timings are diagnostic.
