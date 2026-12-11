# TConstruct oredict melting candidate indexes

**Wave3 follow-up:** see [OPTIMIZATION.md](OPTIMIZATION.md) for the current
metadata index, build command and 3737-check three-way verification, and
[INTEGRATION.md](INTEGRATION.md) for the seven-class overlay. The builder now
uses patch-local scratch and candidate output only; every Java helper compiles
with `--release 8`. The initial-index design and measurements below are historical.

The installed `TinkerSmeltery.registerRecipeOredictMelting()` first scans every melting recipe for each crafting output. It then visits every fluid/ore-pair/ore-stack for each non-ignored ingredient. `ingredientMatches` invokes the original ingredient predicate, expanding wildcard ore stacks with `Item.getSubItems`. The generated lambda tests the configured ignore registry through Mantle's original single-stack varargs path.

`PatchOredictMelting.java` changes only candidate-selection sites in that registration method: construct a per-call `OredictMeltingIndex` instead of `RecipeMatchRegistry`, select indexed melting candidates, select indexed ore groups, and refresh after the existing registration call. The original blacklist checks, ignore lambda, ingredient matcher, recipe traversal, fluid accumulation/division, logging and `TinkerRegistry.registerMelting` call remain. The existing `gc112$pumpWindow` method and its two call sites are retained. No other pre-existing JAR entry is changed, including `MeltingRecipe` and `SingleStackCombination`. The two existing melting patch source files remain byte-for-byte unchanged.

Melting and ignore candidates use identity maps from Item to ordered recipe buckets. Only exact Mantle `RecipeMatch.Item`, `Oredict`, and `ItemCombination` implementations with usable inputs can be pruned. Custom matchers, custom `MeltingRecipe` subclasses, null/empty/unindexable inputs and all-empty combinations remain in an ordered fallback list. The fallback is merged with the item bucket by original ordinal before invoking the original matcher, preserving the first matching recipe. NBT, metadata, counts and wildcard semantics are decided by that matcher.

Ore candidates retain the original map/pair iteration ordinals and reconstruct ordered subsets. Every wildcard ore group remains a fallback because `getSubItems` can expose other Items. Custom Ingredient subclasses retain the full original map because their displayed stacks need not describe `apply`. Cleanroom's binary patch also makes vanilla Ingredient expose expanded display stacks, while its predicate still uses raw inputs. For the exact vanilla/Forge Ingredient implementations, the helper reads those raw inputs through optional reflected fields (`field_193371_b`/`matchingStacks`/`b`, and `OreIngredient.ores`). An unavailable field falls back to the original scan. This prevents missing wildcard ingredients whose creative variants are empty or have a different Item.

The indexes live only in the ignore-registry object created by one registration invocation. A temporary `AbstractList` adapter delegates to the existing private melting registry: successful appends update the index incrementally, cancellations add nothing, and removals/replacements invalidate it. Forge's existing `OreRegisterEvent` invalidates ore and dynamic Oredict memberships. A `finally` restores the original registry list identity and unregisters the listener on both normal and exceptional exits. When optional reflective access or event registration is unavailable, the conservative snapshot implementation remains available. Ordinary candidate lookup has expected O(1) item access plus the number of candidates/fallbacks; ordinary appends no longer rescan the entire registry. There is no permanent global recipe cache.

Run from the repository root with the supplied JDK 25:

```powershell
python patches/tconstruct-melting/build.py --input instance/tmp/w1-2/TConstruct-original.jar
```

`python patches/tconstruct-melting/inspect.py` reproduces the bytecode inspection, including reconstruction of the installed Ingredient patch with Cleanroom's existing `BinDelta.decode` after validating its input SHA-256. No dependency JAR is edited.

The input must be the baseline JAR from before this index, retaining the earlier melting/pump patches (SHA-256 `b245e3e6e2283e9d94554196a3e1627e3377935fcd8c5059176d85ec5e4defa1`). The ignored `instance/tmp/w1-2/TConstruct-original.jar` is retained locally. It can also be recovered from the repository revision preceding W1-2 with `git show <revision>:instance/game/mods/TConstruct-1.12.2-2.13.0.183.jar` using binary-safe redirection.

Use `--input original.jar --output patched.jar --jdk <jdk-directory>` to select explicit paths. The builder reuses `patches/JeiFoamPatchIO.java`, installed ASM and Mantle dependencies. It compiles runtime helpers and test-only named game APIs with `--release 8`, verifies the rewritten class with ASM, checks every unrelated archive entry, runs the standalone differential verifier with `-Xverify:all`, and only then replaces the output. On Windows an existing-file write is available if a scanner denies rename sharing; the installed SHA-256 must match the verified candidate. Test fixtures are never packaged. Minecraft is never launched.

Final verification: **3389 checks passed**, including actual original/patched registration bytecode, metadata/wildcards/NBT/custom matchers, blacklists/ignores, event cancellation/append/removal, ore changes, and restoration after an unchanged registration Error. The 4800-crafting / 4096-initial-melting / 2400-ore-group case registered the same 4800 recipes in the same order (8896 final recipes). One measured run took **839.628 ms original, 38.730 ms indexed: 21.68x**. This is an isolated algorithm benchmark, not an end-to-end startup measurement.
