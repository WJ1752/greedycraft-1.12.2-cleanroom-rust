# W6-2: conservative duplicate CLS reload coalescing

The requested blanket suppression of reloads 2–5 was not implemented: the
installed bytecode contradicts the proposed lifecycle boundary. Offline tests
cannot establish identical rendering, language caches and mod callback state
after withholding arbitrary preinitialization callbacks. No Minecraft was run.

## Attribution

| Log line / time | Bytecode evidence and disposition |
| --- | --- |
| 1508 / 17:41:34 | CLS `ClsManager.load()` calls `Minecraft.func_110436_a()` before reading its configuration. First resource initialization retained. |
| 1570 / 17:41:35 | CLS `MinecraftDisplayerRenderer.<init>` constructs its own texture/font objects and calls `Minecraft.func_110436_a()`, then directly reloads its private texture and font managers. Only identical-pack duplicate broadcast coalesced. |
| 1709 / 17:41:40 | Cleanroom `FMLClientHandler.beginMinecraftLoading`: `Loader.loadMods` → `Minecraft.f()` → `MinecraftResourceUtils.resourceManagerInitializationFinished` → `Loader.preinitializeMods`. This is the actual Forge initial reload and MUST remain. |
| 2080 / 17:41:45 | Quark `ClientProxy.preInit()` explicitly requests Forge `refreshResources(TEXTURES)` after client module initialization. Retained. |
| 2343 / 17:41:51 | ChanceCubes `CustomSoundsLoader` adds a `FileResourcePack`, then explicitly requests Forge `refreshResources(SOUNDS)`. Retained. |
| 3254 / 17:42:02 | Additions `AdditionsMod.preInit()` calls `AddonLoader.loadAddons()`, `proxy.refreshResources()`, then `loadAdditionsPreInit()`. This is still preinit, not the proposed post-preinit boundary. Retained. |

The table is attribution from matching static call sites and log context, not a
runtime stack trace. The log itself does not record callers. Relevant javap
outputs, the 31 constant-pool candidate classes and original log excerpts are
saved alongside this report. The scan covered every installed top-level mod JAR
and Cleanroom, searching SRG/readable refresh/reload names; this is not proof
against reflective, generated, obfuscated or nested-JAR calls. CQR's initial
custom-texture path directly registers its pack; later refreshes are selective.
Other matches are runtime GUI/key/config/command/network paths or transformers.
ResourceLoader's transformer participates in pack setup rather than proving a
preinit refresh call. No direct refresh-name references were found in the
suspected SolarFlux, ContentTweaker, ModularMachinery, ArmoryExpansion or
FluidDrawers JARs by this scan.

Kirino is bundled inside Cleanroom. `MinecraftResourceUtils` changes resource
lookup behavior at the initialization-finished hook. The log shows McTTF
reloads at lines 1571, 1710, 2081, 2344 and 3255, more than the three stated in
the request. Even selective calls can still notify nonselective listeners.
These counts do not establish that withholding their callbacks is safe.

## Implementation and acceptance

`PreinitReloadPlugin` delegates the installed plugin's lifecycle and returns its
existing transformer followed by the new transformer. Only the manifest's
core-plugin entry changes; every original class, including the nested
`ResourcePathScope$Scope`, is preserved byte for byte from the specified SHA.

The new transformer changes only the resource manager's internal listener call.
It keeps its original clear/rebuild/registration code and all surrounding
Minecraft and Forge logic. A broadcast is coalesced only inside the exact CLS
renderer constructor, on the same thread and manager, after a successful
previous reload with the same ordered pack identities. First loads, changed
packs, mod reloads, selective calls and F3+T retain notifications. Unknown
bytecode shapes pass through unchanged. New listener registration remains
untouched and immediately initializes listeners.

`-Dgc112.resourceReload.disableCoalescing=true` disables coalescing.

PASS: 30 targeted checks, actual vanilla resource-manager differential execution,
pack registration visibility and precedence, pack removal/reordering, duplicate
CLS suppression, changed-pack fallback, final reload and F3+T fanout, opt-out,
all three injected Java 8 classes (major 52), ASM BasicVerifier and JDK 25
`-Xverify:all`. Tests use a local unsigned copy of vanilla solely to avoid signed
default-package conflicts; the installed Minecraft JAR is unchanged. This
does not exercise the complete live Mixin/OptiFine/Forge listener chain.

Estimated saving: one redundant CLS listener fanout, plausibly below one second
from the log's one-second timestamps; not measured. There is no evidence for
10–15 seconds from this safe subset, and no live zero-regression claim.

Installed SHA-256:
`f0d8beffb39b59d483ac5af29a98500b17a9337288b8f21c5ca21fe1528ab35f`.

Build: `python patches/resource-reload-speedup/build-preinit.py` requires the
exact original baseline installed; `baseline.jar` preserves that input.
No subagents, game launch, other mod JAR changes, commit or push performed.
Write-isolation exception: the first differential-test invocation used the
Cleanroom logging configuration before the test harness supplied its own quiet
configuration. At 17:57:37 it rotated repository `logs/debug.log` into
`logs/debug-2026-12-10-1.log.gz` and left an empty `logs/debug.log`. These
out-of-scope log side effects were not reverted, to avoid further edits outside
the permitted paths or overwriting concurrent work. Subsequent tests use the
owned `preinit/log4j2.xml` configuration.
The broader mission of proving and coalescing all four early reloads remains
unfulfilled because the proposed safety assumptions were disproven.
