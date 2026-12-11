# Signed-safe wrapper fast skips

Run from the repository root with Python and the specified APPDATA JDK 25:

    python patches/asmwrapper-fastskip/inspect.py
    python patches/asmwrapper-fastskip/build.py
    python patches/asmwrapper-fastskip/acceptance.py

The builder saves the current Cleanroom baseline under ignored .work/, reuses the
existing Wave 1 raw ZIP copier and shared ASM patch utility, runs BasicVerifier
and a standalone differential verifier, checks every unrelated entry and the five
protected signed JAR hashes, then installs the verified candidate. Rebuilding from
the saved baseline accepts only that baseline or the recorded prior installation.
Injected helpers use --release 8; the existing wrapper retains its original
classfile version. No game entry point, Git commit or push is called.

Only ASMTransformerWrapper$TransformerWrapper.class changes. Its original
delegation and Throwable wrapper remain intact. WrapperFastSkip and its five
nested classes are added; all 2,656 other original entries are identical.

The saved javap inspections cover the full actual signed transformer methods.
InventoryTweaks has five hardcoded transform branches: GuiTextField, Container,
GuiContainerCreative$ContainerCreative, ContainerHorseInventory and
InvTweaksObfuscation. ContainerPlayer, Merchant, Repair, Hopper, Beacon,
BrewingStand, Workbench, Enchantment, Furnace, Dispenser, Chest and ShulkerBox
come from its live standardClasses map; configClasses is also read live.
Every remaining mutation requires a visible invtweaks/api/container annotation;
there is no superName/subclass mutation branch. The guard conservatively retains
every class containing that namespace and all unsupported ASM4 class features.

EnderCore reads the live plugin.mixins set. Both source names (which capture
bytecode) and target names always delegate. Once an interface target is learned,
any class containing its internal name delegates. Absence of the internal name
proves that none of that class's direct interfaces can match. Incidental string
occurrences only cause extra delegation. Reflection is cached by ClassValue;
live maps and registrations are read on each invocation. Lookup failures and
unusual interface names fail open. Other parent transformer types always delegate.
The guard assumes otherwise well-formed classfiles supplied by LaunchWrapper.

The verifier loads the REAL transformer classes from their untouched signed JARs,
uses the actual patched wrapper with each parent, discovers ten real EnderIO
mixin registrations, and compares output bytes plus captured-source/interface
state across 6,500 real classes (all vanilla classes, EnderCore, EnderIO and
InventoryTweaks, then other production classes). Seven additional fixtures cover
all three container annotations, mixin source capture, interface registration and
implementation rewriting, and same-size live compatibility-map mutation.
No original/patched mismatch or unexpected exception remains.

Test-only hierarchy resources use real class headers stripped to names, parents
and interfaces, plus the installed production TSRG mappings. This lets the old
EnderCore hierarchy visitor read JDK 25 resources without loading game classes or
encountering unrelated modern nest metadata. These headers do not replace any
of the 6,500 transformed input classes. Production JARs contain no test stubs.

Final single-pass timings after verification warm-up:

| Transformer | Skipped | Original ms | Patched ms | Speedup |
| --- | ---: | ---: | ---: | ---: |
| InventoryTweaks | 6,457 / 6,500 (99.338462%) | 46.322700 | 16.907700 | 2.739740x |
| EnderCore | 6,356 / 6,500 (97.784615%) | 98.576400 | 36.241200 | 2.720009x |

These are transformer microbenchmarks, not measured game startup savings.
verification.json records exact metrics, installed hash, changed entries and
all protected signed JAR SHA-256 values. wave3-acceptance.json records the final
independent entry/hash audit for all five deliverables. The verifier setup was
corrected for isolated classloader/mapping dependencies before final acceptance;
failed setup attempts are not presented as passing tests.
