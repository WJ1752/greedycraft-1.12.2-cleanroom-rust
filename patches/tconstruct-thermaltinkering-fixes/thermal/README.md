ThermalTinkering missing-ingot compatibility fix (F4, 2026-12-10)

The installed mod originally constructs an ore name by capitalizing only the
first character of the fluid name. For example, electrical_steel becomes
ingotElectrical_steel, although its provider registers ingotElectricalSteel.
Other providers use unrelated aliases, suffixes, or script-defined ore names.
Eight logged materials are food, gems, or blocks and have no ingot form.

The existing IngotLookup implementation uses the installed Material.matches API
and OreDictionary rather than a hardcoded alias table. It checks the legacy name
first, then deterministically checks registered ingot names. A candidate must
match exactly Material.VALUE_Ingot (144), have concrete metadata and no NBT, and
be nonempty. Returned stacks are copied, normalized to one item, and deduplicated
by item, metadata, and tags. Missing ore names are queried without registration.
No valid ingot causes the existing material loop to continue without an ERROR.
The tool-part loop remains independent, so non-ingot part recipes are retained.

PatchThermalTinkering embeds three private static methods in the original class.
It replaces one lookup and the missing-ingot error branch. All existing recipe
generation, configuration, temperature calculations and blacklist logic remain
in the original bytecode. No helper or fixture class is packaged in the mod.

Reproduce and install with the bundled Java 25 JDK:

    python -B patches/tconstruct-thermaltinkering-fixes/thermal/build.py --install

An already installed matching candidate is a no-op. A differently modified
target is rejected to avoid overwriting another change. The original JAR is
retained next to the patch sources. The shared JeiFoamPatchIO ASM framework, its
existing Java 8 syntax lowering, existing named-game test fixtures, real Mantle
RecipeMatchRegistry, and existing raw-ZIP overlay implementation are reused.
All newly compiled classes use --release 8 (major 52). ASM BasicVerifier and
the JVM's -Xverify:all validate the emitted bytecode.

The single offline suite executed the actual original and patched PostInit
methods. It checked 15 legacy parity cases (including recipe order, quantities,
energy, tool parts, blacklist, noncastable and absent-fluid cases); camelCase
fallback, aliases, deduplication, copies, unchanged registry/provider stacks,
non-ingot filtering, wildcard/NBT safety, and preservation of non-ingot tool
parts. It reconstructed the 86 log cases from provider bytecode and pack scripts.
This corpus is offline evidence, not a live ore-registry dump.

Exact test output is in test-results.txt. Results: PASS, 129 assertions, 15 parity
cases, 78 ingot cases and 8 non-ingot cases; original ERRORs 86, patched ERRORs 0.
One full suite was run; Minecraft was not launched. verification.json records
the original and installed SHA-256, ZIP preservation, class versions and corpus.

Installed JAR SHA-256:

    daadaa8bb4a19f5f7855e5330e483b1d27570523b2986942d8f25f60c57a5a9c

F4-REPORT.md contains the combined acceptance report, every installed resource
path, the exact suite outputs, and final runtime artifact SHA-256s.
