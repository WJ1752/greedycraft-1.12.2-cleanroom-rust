# GC112 offline startup and configuration error fixes

This extends the existing greedycraft.abyssalcraft coremod. All six runtime classes
use classfile version 52 and existing Forge/LaunchWrapper, ASM and Gson APIs. The
manifest, mod filename and plugin name stay the same. Signed vendor JARs remain
unchanged. BetterFps is unsigned; only its MathTransformer class is replaced.

## Build, verify and install

From the repository root with Python 3.10+ and the supplied JDK 25:

~~~powershell
python patches/abyssalcraft-startup/apply-configs.py --apply
python patches/abyssalcraft-startup/build.py --verify --apply
~~~

GC112_JDK overrides the JDK under %APPDATA%/sunrise/launcher/minecraft/runtime/
java-runtime-epsilon/windows-x64/java-runtime-epsilon. Compilation uses
--release 8. Coremod ZIP ordering and timestamps are fixed. Verification does
not start Minecraft or contact real HTTP endpoints. Installation uses atomic
replacement and checks the three signed vendor SHA-256 baselines.

If Windows prevents replacement, the verified candidates remain in .build/.
After the file becomes writable, install those exact candidates without rerunning
the suite:

~~~powershell
python patches/abyssalcraft-startup/build.py --install-verified
~~~

That command checks candidate/source hashes against .build/verified-build.json.
--apply installs only the coremod and BetterFps JARs. apply-configs.py changes
only Netherending Ores.cfg and disabled_items.zs; default mode checks those edits.
It never writes Xaero, ChanceCubes, Forge, launcher or another worker's files.

## Runtime behavior

Network guards take effect only with -Dcleanroom.cache.offline=true. Original
online bodies remain available when false or absent.

| Target | Offline behavior |
| --- | --- |
| AbyssalCraft and ACIntegration supporter lists | Reuse vendor fallback text and chapters without failed requests |
| Xaero Patreon and version checks | Keep local cape settings, completion flags and monitor cleanup |
| HammerLib daylength splashes | Load vendor internal JSON; keep RNG and date parser initialization |
| ChanceCubes | Keep disk/default rewards, skip remote reward sections, return an empty remote list |
| ReAuth version checker | Mark optional version check complete; preserve authentication code |
| randomtweaks / placebo | Skip only remote cape/Patreon lists |
| AstralSorcery Patreon | Complete loadingFinished without fetching remote cosmetics |
| ProjectE UUID worker | Complete requested client/server side; retain the other side and local data |
| JECharacters FeedFetcher / JechConfig | Keep local settings and avoid the remote feed/reload |
| ExtraBotany PersistentVariableHandler | Skip contributor requests; retain local lists and NBT save |
| AdditionalStructures UpdateChecker | Skip remote update worker |
| CyclopsCore, ActuallyAdditions, iChunUtil, Versioner | Skip isolated metadata workers; retain caller gameplay initialization |

Configuration and book fixes are independent of the offline property:

| Fix | Exact behavior |
| --- | --- |
| Netherending Ores | Four End/Nether Dilithium/Icestone item-drop flags false; existing block fallback preserved |
| disabled_items.zs | Skip two nonexistent bucket entries; JEI.hide liquid ingredients rather than remove virtual bucket items |
| BetterFps 1.4.8 | Check VANILLA before invalid-algorithm branch; log INFO and return identical class bytes; genuine invalid values still log ERROR |
| Village Names | Fix two wrong GETSTATIC names; read just-loaded Jungle Small House 3 / Swamp Horrible Secret config value |
| CompactMachines | Filter disabled JSON before vendor deserializer; enabled recipes and actual errors retained |
| EnderIO | Skip only absent recipes/conduits-gas.pdf; keep GasConduits XML and other documentation copies |
| Patchouli entity pages | Build text during early reload; resolve/cache same entity creator when displaying preview after registration |

Village Names' two affected CFG keys already contain valid defaults
10.1111, 0.2473, 0.0748, 0.3644, 0.5986. The vendor error says integers but its
implementation parses doubles. Changing generation parameters would not fix the
null field reads, so configuration values remain unchanged. CompactMachines'
three named JSONs are syntactically valid; their intentional disabled:true result
caused the caller's misleading ERROR. They remain disabled.

The nine existing Touhou Little Maid overlays are checked against vendor entries:
every original field is retained, with only an inline 6x8x8 altar pattern added.
All languages retain their original text. The guide's Frostmaw error and Twilight
Forest's early entity-page error share the registry-timing cause and use the
deferred preview fix, retaining page contents and models.

The hyphenless UUID was absent from 1,969 local configuration/script/book/resource
files. Wave 3 identifies Versioner's network thread parsing downloaded VersionData;
its worker is guarded offline. No unrelated local UUID or Versioner config changed.
The existing RotM optional-ID fix is checked and its Forge configuration parses.

## Verification and evidence

The passing suite records 4,399 assertions: 3,703 existing startup/resource cases,
196 optional-list cases, 227 metadata/peripheral cases and 273 config/book cases.
The JVM runs with -Xverify:all, ASM checks modified vendor methods, transforms are
idempotent, and 3,488 differential resource-path cases include vanilla and OptiFine
bytecode/mapping variants. The actual Cleanroom sorting comparator confirms
OptiFine (-1000) before this coremod (1001).

The separate data audit checks 154 JSON, 22 CFG, 19 XML and the modified ZS file,
all UTF-8 without BOM. Installed Forge parses CFG copies under .build/; installed
CraftTweaker parses script grammar. Full game registry/type binding and a
post-install client startup remain for the integration acceptance run.

- test-results.txt: consolidated passing verifier output.
- config-verification.json: exact file hashes and data audit counts.
- F2-acceptance.md: per-task results, modified files and installation status.

Verified coremod: 22,000 bytes; SHA-256
b5e4d58697dd41a5e5cae7bf50009b7fd70be9890782d055094f94033520fb4e.
Verified BetterFps: SHA-256
df81b9ad035c6098054a2e6b4ada90e2dc8e7c7355c8b3406a94bbb8339f68ef.
