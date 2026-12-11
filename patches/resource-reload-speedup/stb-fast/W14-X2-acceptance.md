# Wave 14-X2 acceptance — 2026-12-11

All seven startup fastpaths were implemented, built, verified, and atomically installed to `instance/game/mods/gc112-resource-fastpath-1.0.jar`. Work used one session without subagents. Java tools were invoked through Python subprocess using the requested Microsoft JDK 25.0.5.1; injected classes were compiled with `--release 8` and checked for class version 52.

Installed SHA-256: `bd6596e5e3615a6ac9e3d05a86384ecf2b6a629f7195c65b3fda378ab11e417e`

Input SHA-256: `713dcef903dbcdf7bee05759e67346c644285182d8f18418caa9aa3d9af30241`

All eight protected classes match the recorded hashes byte-for-byte. All 516 other JARs (514 other mod JARs, Foundation, and Cleanroom) retain their starting SHA-256. The replacement staging file was inside this patch directory, and installation used `os.replace` on the same volume. Existing W7–W13 branches remain and their regression suites pass.

| Verification | Exact result |
| --- | --- |
| Wave14Verifier | 3,342 counted checks |
| StartupSnapshotVerifier | 5,335 counted checks |
| StartupOptimizationVerifier | 5,040 counted checks |
| PreinitReloadVerifier | 30 counted checks |
| Total counted checks | 13,747 |
| Existing image regression | 3,000 PNG pixel comparisons; 2,189 STB eligible |
| Formatting differential | 500 strings against both actual vanilla bytecode and vanilla regex |
| SearchTree differential | 84 actual vanilla/transformed query comparisons across obfuscated, MCP and SRG variants |
| ZIP differential | 1,081 comparisons against the extracted original OptiFine method, including all 515 mod JARs |
| Existing ASM suite | 15 real classes; 352 concrete methods; transformation idempotency |
| Wave14 ASM suite | 9 real classes; 202 method analyses including aliases and fixtures; transformation idempotency |
| Distinct real class/method union | 23 classes; 438 concrete methods, including the preserved Tinker fallback |

All Java suites ran with `-Xverify:all -ea`. JVM execution covered actual SearchTree and TextFormatting classes, actual transformed FolderResourcePack, extracted original/transformed ZIP and Tinker methods, and tooltip handler guard fixtures. Full real mod classes were analyzed by ASM BasicVerifier; tooltip fixtures avoid initializing the game and its event bus.

The newly patched entry points are listed below; complete class names, every analyzed real method descriptor, and source JARs are in `wave14-method-inventory.json`. Raw hook/method-count logs are in `wave14-verifier-results.txt`.

| Class | Patched methods / descriptors |
| --- | --- |
| net.minecraft.client.util.SearchTree / cgw | recalculate / func_194040_a / a `()V`; add / func_194043_a / a `(Ljava/lang/Object;)V`; search / func_194038_a / a `(Ljava/lang/String;)Ljava/util/List;` |
| net.minecraft.util.text.TextFormatting / a | getTextWithoutFormattingCodes / func_110646_a / a `(Ljava/lang/String;)Ljava/lang/String;` |
| crafttweaker.mc1120.events.ClientEventHandler | onItemTooltip `(Lnet/minecraftforge/event/entity/player/ItemTooltipEvent;)V` |
| crafttweaker.api.util.IngredientMap | register `(Lcrafttweaker/api/item/IIngredient;Ljava/lang/Object;)Lcrafttweaker/api/util/IngredientMap$IngredientMapEntry;`; unregister `(Lcrafttweaker/api/util/IngredientMap$IngredientMapEntry;)V` |
| com.sosnitzka.taiga.traits.TraitWhirl | onItemTooltip `(Lnet/minecraftforge/event/entity/player/ItemTooltipEvent;)V` |
| c4.conarm.integrations.tinkertoolleveling.ModArmorLeveling | onTooltip `(Lnet/minecraftforge/event/entity/player/ItemTooltipEvent;)V` |
| net.minecraft.client.resources.FolderResourcePack / cek | getFile / func_191385_d / d `(Ljava/lang/String;)Ljava/io/File;`; existing hasResourceName / b `(Ljava/lang/String;)Z` retained |
| net.optifine.util.ResUtils | collectFilesZIP `(Ljava/io/File;[Ljava/lang/String;[Ljava/lang/String;)[Ljava/lang/String;` |
| slimeknights.tconstruct.smeltery.TinkerSmeltery | ingredientMatches and preserved gc112$ingredientMatchesOriginal `(Lnet/minecraft/item/crafting/Ingredient;Lnet/minecraft/item/ItemStack;)Z` |

The existing 15-class suite covers DirectoryResourcePack, NormalResourceLoader, SimpleReloadableResourceManager, TextureUtil, FolderResourcePack, DefaultResourcePack, Minecraft, RightClickAddToShulkerBox, LLibrary ClientProxy, ForgeResourcePacks, CCBlockStateLoader, AvaritiaRecipeManager, FoamFix Deduplicator, EnderCore BottleTweak, and TCompRegistry. Their full names and method lists appear in the inventory.

SearchTree tests verify that adds retain both contents and numeric contents, indexing is initially deferred, repeated searches do not rebuild, reload/language changes rebuild before querying, and a failed build propagates its exception and can retry. The state map uses weak keys.

CraftTweaker tests exercise all five maps, size mutations, identity lookup, null and non-Item keys, cleared tooltips, empty stacks and reflection fallback. Register/unregister hooks invalidate the item index, covering same-size changes through the public mutation API; reload clears the index as well. TraitWhirl bytecode only edits tooltips after its NBT trait check. The inspected ConArm inner Tooltips method exits when its modifier tag is empty.

Folder lookups distinguish cached files, definitive absence and unavailable snapshots. Tests cover exact case, traversal fallback, reuse of the same File object, reload, and JVM execution of the transformed private getter. The existing startup suite also tests the shared walker beyond its 20,000-entry cap. JVM verification exposed an existing existence-cache frame issue: vanilla drops dead argument locals at its final branch merge. The transformer now retains those locals because the return memoizer reads them.

OptiFine inspection established that the installed StrUtils returns false for null and empty filter arrays. This actual behavior takes precedence over the request's contradictory match-all suggestion. Lowercase filtering exactly uses Locale.ROOT, including Unicode; ZIP entry order and directory entries are preserved. Tests cover cache hits, metadata changes, missing ZIPs and reload clearing. Warnings are omitted as permitted by the request.

Tinker tests verify one wildcard enumeration per item per reload epoch, ordinary-stack behavior, actual original/transformed method results, release of cached subitems on reload, and propagation of predicate exceptions without invoking the predicate twice. The original method is retained as a cached MethodHandle fallback for unavailable optimization metadata.

`build-results.json` records installation, protected-class hashes and all suite output. `wave14-jar-integrity.json` records the 516 unchanged JAR hashes. No game launch or wall-clock startup saving is claimed. No commit or push was performed because the task's strict write scope excludes Git metadata.
