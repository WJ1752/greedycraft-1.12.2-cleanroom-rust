# F2 acceptance record (2026-12-10)

Status: all code/config changes and offline verification complete; BetterFps installed.
Coremod install is blocked by Windows ERROR_ACCESS_DENIED (5). Read succeeds;
GENERIC_WRITE and DELETE fail. The file is not read-only. Original destination ACL
has a different session SID from newly writable files. Java has exited and the
access denial persists. No permission bypass or process termination attempted.
The installed coremod remains the old 8,378-byte JAR (SHA-256
ca0ac183fe6c60bd9beb81e392efdc42582fa401e3864aed7b38f2a35ff166a9).

Verified candidate: patches/abyssalcraft-startup/.build/gc112-abyssalcraft-startup-1.0.jar
(22,000 bytes), SHA-256
b5e4d58697dd41a5e5cae7bf50009b7fd70be9890782d055094f94033520fb4e.
BetterFps installed SHA-256:
df81b9ad035c6098054a2e6b4ada90e2dc8e7c7355c8b3406a94bbb8339f68ef.

## Resume installation

Run in a terminal permitted to replace the destination JAR, from the repository root:

~~~powershell
python patches/abyssalcraft-startup/build.py --install-verified
~~~

This verifies unchanged source/candidate hashes and installs without rerunning the
suite. Alternatively copy the candidate above over instance/game/mods/
gc112-abyssalcraft-startup-1.0.jar, then compare the full SHA-256 above.

## Results

- StartupPatchVerifier: 3,703 assertions, 17 modified methods, 16 idempotence cases,
  3,488 vanilla/OptiFine resource-path differential cases, offline zero HTTP.
- OptionalListPatchVerifier: 196 assertions across JECharacters FeedFetcher/JechConfig,
  ExtraBotany PersistentVariableHandler and both AdditionalStructures UpdateChecker classes.
- MetadataPatchVerifier: 227 assertions, 14 actual vendor classes, 22 modified methods,
  19 offline/online probes; ReAuth, randomtweaks, placebo, AstralSorcery Patreon,
  ProjectE UUID, CyclopsCore, ActuallyAdditions, iChunUtil and Versioner covered.
- ConfigErrorVerifier: 273 assertions; BetterFps, Village Names, CompactMachines,
  EnderIO and deferred Patchouli entity previews. Total: 4,399 passing assertions.
- 154 JSON, 22 CFG, 19 XML and 1 ZS are UTF-8 without BOM. Installed Forge parses CFG
  copies, installed CraftTweaker parses script grammar. Data audit contains hashes.
- 3 signed vendor SHA-256 baselines unchanged. The concurrent workspace now has 515
  mod JARs; the obsolete hardcoded 514 requirement was removed.

## Per-task resolution

- Four Nether/End Dilithium/Icestone drop flags false, leaving existing block fallback.
- Two explicit missing bucket entries commented; liquid ingredients use JEI.hide,
  avoiding a second implicit virtual bucket removal. Existing item staging kept.
- BetterFps checks VANILLA before invalid-algorithm branch. Only MathTransformer.class
  differs from the repository vendor JAR; no static-final field writes introduced.
- Village Names: exact keys Component: Modern Jungle Small House 3 and Component:
  Modern Swamp Horrible Secret already have valid five-double defaults. Vendor reads
  SmallHouse4/LargeHouse fields before initialization; coremod corrects both reads.
  The log's word "integers" is inaccurate: its parser is Double.parseDouble.
- CompactMachines' example.energycell.json, wallbreakable.json and example.zombieegg.json
  are valid JSON and intentionally disabled. Keep them unchanged; filter disabled
  JSON before deserialization so its null return never enters the ERROR path.
- EnderIO: GasConduits provides conduits-gas.xml but no conduits-gas.pdf. Skip only the
  absent documentation request in RecipeFactory; retain XML gameplay recipes.
- Existing Touhou Little Maid overlays in nine languages preserve every original field,
  adding inline altar data. Dimensions/mapping checked. No changes needed.
- Patchouli guide_hardmode_bosses page 1 / Twilight Forest ur_ghast page 0: eager
  registry lookup occurs during preInit resource reload. Defer creator resolution
  until preview display; retain text, page type, original entity model and cache.
- Existing rotm.cfg optional-ID fix retained and parsed. No F2 write to rotm.cfg.
- UUID e916f0fe011041368ee43e9779504d10 absent from 1,969 local config/script/book/resource
  files. Stack trace locates downloaded Versioner VersionData. Existing peripheral
  worker guards are now packaged/tested; no local UUID normalization required.
- Fixed existing AbyssalCraft fallback stack map to merge Chapter/null correctly.
- Builder now includes all six runtime Java classes and invokes every test verifier.

## Exact F2 modified/created files

- instance/game/config/Netherending Ores.cfg
- instance/game/scripts/misc/disabled_items.zs
- instance/game/mods/BetterFps-1.4.8.jar
- patches/abyssalcraft-startup/SupporterListPlugin.java
- patches/abyssalcraft-startup/ConfigErrorPatches.java
- patches/abyssalcraft-startup/build.py
- patches/abyssalcraft-startup/apply-configs.py
- patches/abyssalcraft-startup/verify-configs.py
- patches/abyssalcraft-startup/tests/StartupPatchVerifier.java
- patches/abyssalcraft-startup/tests/MetadataPatchVerifier.java
- patches/abyssalcraft-startup/tests/ConfigErrorVerifier.java
- patches/abyssalcraft-startup/tests/SyntaxVerifier.java
- patches/abyssalcraft-startup/README.md
- patches/abyssalcraft-startup/test-results.txt
- patches/abyssalcraft-startup/config-verification.json
- patches/abyssalcraft-startup/F2-acceptance.md
- patches/abyssalcraft-startup/F2-status.json

Ignored build artifacts and parser fixture copies are confined to
patches/abyssalcraft-startup/.build/. Existing W2 MetadataNetworkPatches.java,
OptionalListPatches.java, PeripheralNetworkPatches.java and SupporterList.java
are included in the candidate without F2 edits. No subagents spawned. Reference
Wave 3 logs were read only. Other active workers' files were not written.

## Remaining acceptance

Install the verified coremod, then run the parent integration client's startup
acceptance with -Dcleanroom.cache.offline=true. No post-install client run or remote
main push has been performed: installation remains incomplete and the shared
workspace contains other workers' unaccepted changes. Script game registry/type
binding is deliberately left to that one integration run.
