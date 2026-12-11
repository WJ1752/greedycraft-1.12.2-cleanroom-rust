# Mekanism sawmill Item index (Wave 3)

Run from the repository root with the APPDATA JDK 25 installed:

    python patches/mekanism-sawmill-index/build.py

The builder snapshots the **currently installed** unsigned Mekanism JAR into ignored work/wave3/Mekanism.before.jar. It compiles the injected helper with --release 8, upgrades the existing Wave 2 call descriptors using ASM 9.10.1 and patches/JeiFoamPatchIO.java, runs BasicVerifier and one differential/benchmark process, compares every unrelated entry payload, then atomically applies the verified JAR. It refuses to overwrite a changed installation. To reproduce verification after applying, use the saved baseline without applying it:

    python patches/mekanism-sawmill-index/build.py --baseline patches/mekanism-sawmill-index/work/wave3/Mekanism.before.jar --verify-only

The index is a local snapshot for the synchronous addLogRecipes loop, not a global cache. Exact ShapedRecipes, ShapelessRecipes, ShapedOreRecipe and ShapelessOreRecipe objects with one nonempty exact Ingredient or exact OreIngredient are indexed by Item identity. Each Item stores a sorted, duplicate-free int[] of original registry ordinals. Unknown recipe classes/subclasses are fallback without inspecting their ingredients. Custom ingredient classes (including OreIngredient subclasses), null/empty ingredient lists and empty matching-stack enumerations stay fallback. Multi-input recipes with custom predicates stay fallback because a predicate may accept empty shaped slots. Known multi-input recipes remain excluded as in Wave 2. Matching merges the Item ordinals with fallback ordinals in ascending order and calls the original matches method; it allocates no merged list.

Inspected production bytecode confirms that Mekanism calls CraftingManager.func_192413_b to select an IRecipe and then IRecipe.func_77571_b (getRecipeOutput). That existing output behavior is retained, including the empty-result path; getCraftingResult is not substituted. The new calls use runtime SRG names func_193365_a, func_77973_b and func_70301_a, checked against this installation's deobf_data-1.12.2.tsrg. Wave3.before.javap.txt, Wave3.after.javap.txt and Wave3.oreingredient.javap.txt record the inspection. Actual OreIngredient bytecode builds an array from the live ore list and expands wildcard stacks; it does not directly return the live list.

One test process compared original ordered scanning, the **actual installed Wave 2 helper bytecode** (renamed for loading alongside the upgrade) and the new helper. It used 15,000 fixture recipes, including 1,500 representative one-input conversions, 300 log Items, all four exact recipe classes, ore membership, wildcard and exact metadata, duplicate stacks, custom ingredients, all four recipe subclasses, custom IRecipe behavior, absent items, both ordinal-merge directions and a previously empty ore gaining an entry. Every selected recipe and getRecipeOutput object matched in **13,207 cases: 0 mismatches**. Runtime helper loading also passed -Xverify:all. All emitted methods passed BasicVerifier, and both installed class files have Java 8 major version 52.

One benchmark process used four warm-up passes and eight measured passes per path, interleaving path order. Every measured pass processes 300 logs and includes fresh filtering/index construction. Totals: original **242.670600 ms**, Wave 2 **20.263700 ms**, Wave 3 **7.147700 ms**; **33.950865x** faster than original and **2.834996x** faster than Wave 2. Wave 2 retained 1,520 candidates; Wave 3 stores 1,500 indexed Items, 1,802 Item/ordinal links, at most 3 indexed candidates per Item, and 17 fallback ordinals. Machine-readable results are in results.json; integrity checks and SHA-256 values are in verification.json.

Exact source/report files written for this upgrade (all in this directory): SawmillRecipeIndex.java, PatchMekanismSawmill.java, DifferentialTest.java, build.py, README.md, results.json, results.txt, verification.json, Wave3.before.javap.txt, Wave3.after.javap.txt, Wave3.oreingredient.javap.txt. Generated fixtures, classes, the before baseline and intermediate JAR stay under ignored work/wave3/.

Only these two JAR entries changed:

- mekanism/common/integration/OreDictManager.class (existing Wave 2 descriptors/local types upgraded).
- mekanism/common/integration/SawmillRecipeIndex.class (Item index and ordered fallback merge).

All **3,264 other entry payloads** are byte-for-byte identical to the saved current baseline, preserving the existing PullScan patches. Baseline SHA-256: da3e73035176028969fd4aec418676537d565eaa4536d12eaaf62c52e2cc5d2b. Applied JAR SHA-256: aa66a82e52614cd56e8886cb75b5f9e8645c2d829dcb477affdf830c1f11f2e7.

Limitations: recipe behavior is exercised through concise SRG API fixtures, not a bootstrapped Forge registry or real game objects. The actual Wave 2 bytecode is exercised, but the production OreDictManager is verified statically rather than executed. Ore membership and standard ingredient enumerations are assumed stable during this synchronous registration loop; changes to already indexed nonempty ore lists after construction require a fresh snapshot. Benchmark speedups describe this synthetic workload including index construction, not measured Minecraft startup time. No Minecraft process, signed JAR edits, git commit or push is involved. Work was confined to this patch directory and the one Mekanism JAR.
