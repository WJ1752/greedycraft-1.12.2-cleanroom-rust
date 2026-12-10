# Optimizer #6: startup-wave3-final resource timeline

Reproduce (Python 3.10+, no dependencies):

```powershell
python -B patches/resource-reload-speedup/analysis/optimizer6_timeline.py --check
```

Only the two named logs are read; outputs stay in this analysis directory. JSON contains complete messages, hashes, exclusions, and lossless ordered pack lists/deltas. Times have no logged calendar date. Line references count physical LF lines; each log has six embedded CRs that would shift naive splitlines() references by six.

## Critical findings

- **6 resource-manager start markers**, all in latest.log; client.log contains no reload-start INFO records. No matching resource-manager completion markers or individual vanilla listener timers are logged.
- Surge reports **approximately 105.624 s** at latest.log:16650 (18:14:22). First captured log to this marker is a different interval; this marker does not establish main-menu presentation time.
- One SoundSystem start request (18:13:18), one engine-started marker (18:13:19), and one shutdown request (18:14:25). Their 1 s startup timestamp difference is quantized; exact audio initialization, complete sound reload, and shutdown durations are **unknown**. Six resource reloads do not imply six sound restarts.
- **LanguageManager: no direct event/timer.** Language loading/configuration and Gendustry zh_cn notifications are separate observations. **FontRenderer:** only class transforms are logged, not reload callbacks. Kirino McTTF helper timers (73, 67, 61, 58, 63 ms; later refresh 78 ms) measure that helper, not all font work.
- **SearchTree:** class transformations and JEI injection messages do not measure rebuild duration. ModelLoader reports block load 1142 ms, item load 903 ms, bake 1549 ms, and cache cleanup 23 ms. The final reload-to-atlas and reload-to-cleanup spans include uninstrumented work and must not be reported as those task durations.
- **RAM:** latest.log:902 is untimed: `Memory: 2455813072 bytes (2342 MB) / 3221225472 bytes (3072 MB) up to 10737418240 bytes (10240 MB)`. latest.log:903 logs `-Xms3G -Xmx10G -XX:MaxDirectMemorySize=1024M`. The first Memory value is not labeled used RAM; no peak RSS or post-startup RAM is evidenced. Nearby timestamped lines are context only.

## Reload starts, packs, and observation boundaries

Window ends below are indexing boundaries, not measured completion/latency or guaranteed duration upper bounds; nested calls are not instrumented. Even same-second starts are preserved. Pack counts are logged display entries split on comma-space, with delimiter ambiguity such as `FMLFileResourcePack:Bigger Packets, please !`.

| # | Start / reference | Pack set / entries | Window boundary | Timestamp delta |
|---|---|---|---|---|
| 1 | 18:12:49 / latest.log:1543 | packs-1 / 553 | 18:12:49 / latest.log:1605 | 0 s |
| 2 | 18:12:49 / latest.log:1605 | packs-1 / 553 | 18:12:52 / latest.log:1729 | 3 s |
| 3 | 18:12:52 / latest.log:1729 | packs-2 / 554 | 18:12:57 / latest.log:2101 | 5 s |
| 4 | 18:12:57 / latest.log:2101 | packs-3 / 556 | 18:13:03 / latest.log:2422 | 6 s |
| 5 | 18:13:03 / latest.log:2422 | packs-4 / 557 | 18:13:12 / latest.log:3585 | 9 s |
| 6 | 18:13:12 / latest.log:3585 | packs-5 / 561 | 18:14:25 / latest.log:16715 | 73 s |

Pack changes (ordered lists are reproducible from JSON):

- packs-1: 553 entries. Initial entries without the FML prefix (includes any ambiguous split suffix): BetterFps; Default; please !; Model Loader; resources; Better Foliage generated; Blur dummy resource pack; HammerCore Connected Models; CustomResources; Default Improved 1.12 - Storage Drawers Addon.zip; Default Improved 1.12 - Storage Drawers Extras Addon.zip; Default Improved PBR 1.12 - Biomes+O' Plenty.zip; Default Improved PBR 1.12 - Quark.zip; Default Improved PBR 1.12.zip; Default Improved PBR 1.12 Base Metals_thermalfoundation.zip; chocolate_quest_lang.zip; Minecraft-Mod-Language-Package.zip; Dark Mode.zip; Dark Modern GUIs - 1.0.2.zip; 1616lb.zip; AudioCraftV1.6.zip; de16x - 1.11.2-1.4.zip; Tinker's Tables.zip; VanillaTweaks_r994246.zip; GreedyColors.zip; CustomOverridingResources.
- packs-2: 554 entries; added libnine magic pi pack; removed none.
- packs-3: 556 entries; added quark-texture-proxy; quark-emote-pack; removed none.
- packs-4: 557 entries; added CustomSounds-Resourcepack.zip; removed none.
- packs-5: 561 entries; added SolarFluxReborn Builtin; FMLFileResourcePack:Just A Ore Processing Compatibility Attempt: Additions; FMLFileResourcePack:§6Village Names; CQR-NPC-Textures; GreedyCraft; TCreopargh_Sponsors_mod; removed FMLFileResourcePack:JAOPCAAdditions; FMLFileResourcePack:Village Names.

## Measured timings and observed intervals

Only explicit `took`/`Time taken` values are self-reported task durations. Do not sum timers into a reload or startup total: scopes differ and work can overlap.

| Measured scope / message | Self-reported ms | Reference |
|---|---|---|
| Finished initializing ICS. Time taken: 86ms | 86 | latest.log:878 |
| McTTF font runtime reloaded. Time taken: 73ms | 73 | latest.log:1608 |
| McTTF font runtime reloaded. Time taken: 67ms | 67 | latest.log:1732 |
| McTTF font runtime reloaded. Time taken: 61ms | 61 | latest.log:2104 |
| McTTF font runtime reloaded. Time taken: 58ms | 58 | latest.log:2425 |
| McTTF font runtime reloaded. Time taken: 63ms | 63 | latest.log:3588 |
| [StellarCore-ParallelModelLoader] Loaded 7524 block models, took 1142ms. | 1142 | latest.log:5048 |
| [StellarCore-ParallelModelLoader] Loaded 14459 items models, took 903ms. | 903 | latest.log:6716 |
| [StellarCore-MixinStitcher] Stitched 47472 texture sprites (cached + 0 extra), cache state: AVAILABLE, took 213ms. | 213 | latest.log:7429 |
| [StellarCore-MixinStitcher] Stored stitcher cache, took 211ms. | 211 | latest.log:7562 |
| [StellarCore-ParallelModelLoader] Baked 98543 models, took 1549ms. | 1549 | latest.log:7615 |
| [StellarCore-ParallelModelLoader] Removed 120782 (Before: 125512) model cache, took 23ms. | 23 | latest.log:7621 |
| [StellarCore-MixinStitcher] Stitched 21 texture sprites, cache state: UNAVAILABLE, took 1ms. | 1 | latest.log:7834 |
| [StellarCore-MixinStitcher] Stored stitcher cache, took 1ms. | 1 | latest.log:7838 |
| Elapsed time parsing font: 52ms | 52 | latest.log:10201 |
| Refreshed McTTF font. Time taken: 78ms | 78 | latest.log:16662 |
| Elapsed time wrapping font: 45ms | 45 | latest.log:16670 |

| Observed marker interval | Timestamp delta | Endpoint quantization range | References |
|---|---|---|---|
| First captured log to Surge loaded marker; not a process-start timer. | 108 s | [107, 109) s | latest.log:1 -> latest.log:16650 |
| Observed latest.log span, including shutdown; not startup duration. | 111 s | [110, 112) s | latest.log:1 -> latest.log:16715 |
| Audio start-request to engine-started markers; asynchronous, second-resolution; not a SoundHandler reload measurement. | 1 s | [0, 2) s | latest.log:5037 -> latest.log:5047 |
| Last reload start to observed textures-atlas marker; no resource-manager completion is instrumented. | 19 s | [18, 20) s | latest.log:3585 -> latest.log:7431 |
| Last reload start to observed Cleaning up ModelLoader marker; no resource-manager completion is instrumented. | 28 s | [27, 29) s | latest.log:3585 -> latest.log:7620 |

Ranges describe elapsed time between displayed timestamp buckets under a shared stable clock; they are not exact listener timers or proven reload completion bounds. Sound/lang/FontRenderer/SearchTree exact durations remain null in JSON.

## Coverage and excluded evidence

| Component | Logical events | Source-line observations |
|---|---|---|
| ResourceManagerReload | 6 | 6 |
| Audio | 16 | 24 |
| LanguageManager | 0 | 0 |
| FontRenderer | 3 | 3 |
| ModelLoader | 77 | 87 |
| TextureMap | 31 | 52 |
| SearchTree | 5 | 5 |
| LanguageResources | 9 | 10 |
| FontRuntime | 41 | 41 |
| TextureStitcher | 16 | 16 |
| ResourceCache | 20 | 20 |
| TextureReload | 3 | 3 |

- latest.log: 16715 physical lines; SHA-256 `6ee99b9620484e07070e882bea7dcf310ac20ef10825edf39a6efcb93a191c74`; excluded 627 untimed component references, 18 timestamped forwarded stack frames, and 2 incidental mod-ID lists. Inclusive exclusion line ranges are in JSON.
- client.log: 3215 physical lines; SHA-256 `12e42ad5672d1329a0bfe750423e31c032c8789798cc9392a1333c1190046f04`; excluded 631 untimed component references, 0 timestamped forwarded stack frames, and 0 incidental mod-ID lists. Inclusive exclusion line ranges are in JSON.

## Every timestamped component event

Cross-log copies share a row with both references. Repeated records within a source retain separate rows. Long messages are shortened here; the JSON retains their full message. Helper/configuration/transform events are explicitly typed and are not listener timing evidence.

| Time | Component | Kind | Reference(s) | Message |
|---|---|---|---|---|
| 18:12:37 | LanguageResources | mixin_configuration | latest.log:199 | [StellarCore-MixinLoader] Adding mixins.stellar_core_forge_language_loading.json to mixin configuration. |
| 18:12:37 | TextureMap | mixin_configuration | latest.log:242 | [StellarCore-MixinLoader] Adding mixins.stellar_core_minecraft_texturemap_concurrent.json to mixin configuration. |
| 18:12:37 | TextureMap | mixin_configuration | latest.log:243 | [StellarCore-MixinLoader] Mixin config mixins.stellar_core_minecraft_texturemap_forge.json is disabled by config or mod is not loaded. |
| 18:12:37 | ModelLoader | mixin_configuration | latest.log:252 | [StellarCore-MixinLoader] Adding mixins.stellar_core_forge_modelloader.json to mixin configuration. |
| 18:12:39 | SearchTree | class_transform | latest.log:505 | [pl.asie.foamfix.coremod.FoamFixTransformer:spliceClasses:114]: Spliced in METHOD: net.minecraft.client.util.SearchTreeManager.func_110549_a |
| 18:12:41 | FontRuntime | font_helper_start | latest.log:833 | Starts constructing ImmediateClientServices. |
| 18:12:41 | FontRuntime | observation | latest.log:834 | Loaded FreeType 2.14.3 Lib Pointer: 0x247dcf1d570 |
| 18:12:41 | FontRuntime | observation | latest.log:865 | Skipping font download due to a previous failure. |
| 18:12:41 | FontRuntime | observation | latest.log:866 | Finished constructing ImmediateClientServices. |
| 18:12:41 | FontRuntime | observation | latest.log:867 | INITIALIZING. The first launch typically takes longer... |
| 18:12:41 | FontRuntime | observation | latest.log:870 | Loaded Minecraft font from cache: F:\反重力项目\GCR\.cache\launch-60s-qa\startup-wave3-final\instance\game\cache\kirino\mcttf_fonts\7ee69d46fad617a491a39850f479ba3aca220c89ac657b96db0cf4d94af5be52.bin |
| 18:12:41 | ModelLoader | class_transform | latest.log:872 | [pl.asie.foamfix.coremod.patches.ModelLoaderCleanupPatch:apply:99]: Added ModelLoader cleanup patch (1 occurences). |
| 18:12:41 | ModelLoader | class_transform | latest.log:873 | [pl.asie.foamfix.coremod.patches.ModelLoaderCleanupPatch:apply:99]: Added ModelLoader cleanup patch (1 occurences). |
| 18:12:41 | FontRuntime | observation | latest.log:874 | Module "text" availability: TRUE |
| 18:12:41 | FontRuntime | observation | latest.log:875 | Module "gui" availability: TRUE |
| 18:12:41 | FontRuntime | observation | latest.log:876 | Module "dummyVao" availability: TRUE |
| 18:12:41 | FontRuntime | observation | latest.log:877 | Module "textVanilla" availability: TRUE |
| 18:12:41 | FontRuntime | self_reported_timing | latest.log:878 | Finished initializing ICS. Time taken: 86ms |
| 18:12:41 | LanguageResources | class_transform | latest.log:879 | Minecraft <Locale.class> patched! |
| 18:12:41 | LanguageResources | class_transform | latest.log:880 | Minecraft <Locale.class> patched! |
| 18:12:41 | LanguageResources | diagnostic | latest.log:881, client.log:56 | Static binding violation: PRIVATE @Overwrite method func_135021_a in mixins.stellar_core_forge_language_loading.json:resources.MixinLocaleParsing from mod stellarcore cannot reduce visibiliy of PUBLIC target... |
| 18:12:42 | FontRenderer | class_transform | latest.log:1097 | Transforming Minecraft.FontRenderer |
| 18:12:42 | FontRenderer | class_transform | latest.log:1098 | Transforming Minecraft.FontRenderer |
| 18:12:46 | TextureMap | class_transform | latest.log:1258 | [pl.asie.foamfix.coremod.patches.ReturnIfBooleanTruePatch:apply:89]: Added return if option true in net/minecraft/client/renderer/texture/TextureMap func_94248_c |
| 18:12:46 | TextureMap | class_transform | latest.log:1259 | [team.chisel.ctm.client.asm.CTMTransformer:preTransform:230]: Transforming Class [net.minecraft.client.renderer.texture.TextureMap], Method [registerSprite] |
| 18:12:46 | TextureMap | class_transform | latest.log:1260 | [team.chisel.ctm.client.asm.CTMTransformer:finishTransform:242]: Transforming net.minecraft.client.renderer.texture.TextureMap Finished. |
| 18:12:46 | TextureMap | class_transform | latest.log:1261 | [pl.asie.foamfix.coremod.patches.ReturnIfBooleanTruePatch:apply:89]: Added return if option true in net/minecraft/client/renderer/texture/TextureMap func_94248_c |
| 18:12:46 | TextureMap | class_transform | latest.log:1262 | [team.chisel.ctm.client.asm.CTMTransformer:preTransform:230]: Transforming Class [net.minecraft.client.renderer.texture.TextureMap], Method [registerSprite] |
| 18:12:46 | TextureMap | class_transform | latest.log:1263 | [team.chisel.ctm.client.asm.CTMTransformer:finishTransform:242]: Transforming net.minecraft.client.renderer.texture.TextureMap Finished. |
| 18:12:46 | ModelLoader | class_inspection | latest.log:1373 | Found method net.minecraftforge.client.model.ModelLoader.func_177570_a ()Lnet/minecraft/util/registry/IRegistry; (matching setupModelRegistry) |
| 18:12:46 | ModelLoader | class_transform | latest.log:1374 | [BetterFoliageLoader] Applying ModelLoader lifecycle callback |
| 18:12:46 | ModelLoader | class_inspection | latest.log:1375 | Found method net.minecraftforge.client.model.ModelLoader.func_177570_a ()Lnet/minecraft/util/registry/IRegistry; (matching setupModelRegistry) |
| 18:12:46 | ModelLoader | class_transform | latest.log:1376 | [BetterFoliageLoader] Applying ModelLoader lifecycle callback |
| 18:12:47 | ModelLoader | class_transform | latest.log:1447 | Applying transform "Custom Material Render" to class: slimeknights.tconstruct.library.client.model.ToolModelLoader |
| 18:12:47 | ModelLoader | class_transform | latest.log:1448 | Applying transform "Custom Material Render" to class: slimeknights.tconstruct.library.client.model.MaterialModelLoader |
| 18:12:49 | ResourceCache | observation | latest.log:1541 | [StellarCore-ResourceExistingCache] Resource cache enabled. |
| 18:12:49 | ResourceCache | observation | latest.log:1542 | [StellarCore-ResourceExistingCache] Resource cache cleared. |
| 18:12:49 | ResourceManagerReload | reload_start | latest.log:1543 | Reloading ResourceManager: packs-1 (553 display entries; full ordered list/delta in pack_sets). |
| 18:12:49 | ResourceCache | observation | latest.log:1549 | [StellarCore-ResourceExistingCache] Resource cache disabled. |
| 18:12:49 | FontRenderer | class_transform | latest.log:1602 | Transforming CLS.FontRendererSeparate |
| 18:12:49 | ResourceCache | observation | latest.log:1603 | [StellarCore-ResourceExistingCache] Resource cache enabled. |
| 18:12:49 | ResourceCache | observation | latest.log:1604 | [StellarCore-ResourceExistingCache] Resource cache cleared. |
| 18:12:49 | ResourceManagerReload | reload_start | latest.log:1605 | Reloading ResourceManager: packs-1 (553 display entries; full ordered list/delta in pack_sets). |
| 18:12:49 | FontRuntime | font_helper_start | latest.log:1606 | Starts reloading McTTF font runtime. |
| 18:12:49 | FontRuntime | observation | latest.log:1607 | Loaded Minecraft font from cache: F:\反重力项目\GCR\.cache\launch-60s-qa\startup-wave3-final\instance\game\cache\kirino\mcttf_fonts\974a5ad6d4df5c0f603a56890884fb9552ff5b915a868664b7f53b8627af3380.bin |
| 18:12:49 | FontRuntime | self_reported_timing | latest.log:1608 | McTTF font runtime reloaded. Time taken: 73ms |
| 18:12:50 | ResourceCache | observation | latest.log:1613 | [StellarCore-ResourceExistingCache] Resource cache disabled. |
| 18:12:50 | TextureReload | observation | latest.log:1614 | [OptiFine] *** Reloading textures *** |
| 18:12:50 | FontRuntime | observation | latest.log:1618 | [OptiFine] Loading textures/font/ascii.properties |
| 18:12:50 | ModelLoader | model_loader_registration | latest.log:1674 | [StellarCore-ParallelModelLoader] Registered model loader: net.minecraftforge.client.model.b3d.B3DLoader, AsyncBlackListed: false |
| 18:12:50 | ModelLoader | model_loader_registration | latest.log:1675 | [StellarCore-ParallelModelLoader] Registered model loader: net.minecraftforge.client.model.obj.OBJLoader, AsyncBlackListed: false |
| 18:12:50 | ModelLoader | model_loader_registration | latest.log:1676 | [StellarCore-ParallelModelLoader] Registered model loader: net.minecraftforge.client.model.ModelFluid$FluidLoader, AsyncBlackListed: false |
| 18:12:50 | ModelLoader | model_loader_registration | latest.log:1677 | [StellarCore-ParallelModelLoader] Registered model loader: net.minecraftforge.client.model.ItemLayerModel$Loader, AsyncBlackListed: false |
| 18:12:50 | ModelLoader | model_loader_registration | latest.log:1678 | [StellarCore-ParallelModelLoader] Registered model loader: net.minecraftforge.client.model.MultiLayerModel$Loader, AsyncBlackListed: false |
| 18:12:50 | ModelLoader | model_loader_registration | latest.log:1679 | [StellarCore-ParallelModelLoader] Registered model loader: net.minecraftforge.client.model.ModelDynBucket$LoaderDynBucket, AsyncBlackListed: false |
| 18:12:50 | ModelLoader | model_loader_registration | latest.log:1680 | [StellarCore-ParallelModelLoader] Registered model loader: io.github.phantamanta44.libnine.client.model.ParameterizedItemModelLoader, AsyncBlackListed: false |
| 18:12:50 | ModelLoader | model_loader_registration | latest.log:1681 | [StellarCore-ParallelModelLoader] Registered model loader: io.github.phantamanta44.libnine.client.model.SumItemModel$Loader, AsyncBlackListed: false |
| 18:12:50 | ModelLoader | model_loader_registration | latest.log:1682 | [StellarCore-ParallelModelLoader] Registered model loader: xyz.phanta.fluiddrawers.client.model.FramedTextureModel$Loader, AsyncBlackListed: false |
| 18:12:51 | ModelLoader | model_loader_registration | latest.log:1683 | [StellarCore-ParallelModelLoader] Registered model loader: thelm.jaopca.model.ModelFluidTextured$FluidTexturedLoader, AsyncBlackListed: false |
| 18:12:52 | ResourceCache | observation | latest.log:1727 | [StellarCore-ResourceExistingCache] Resource cache enabled. |
| 18:12:52 | ResourceCache | observation | latest.log:1728 | [StellarCore-ResourceExistingCache] Resource cache cleared. |
| 18:12:52 | ResourceManagerReload | reload_start | latest.log:1729 | Reloading ResourceManager: packs-2 (554 display entries; full ordered list/delta in pack_sets). |
| 18:12:52 | FontRuntime | font_helper_start | latest.log:1730 | Starts reloading McTTF font runtime. |
| 18:12:52 | FontRuntime | observation | latest.log:1731 | Loaded Minecraft font from cache: F:\反重力项目\GCR\.cache\launch-60s-qa\startup-wave3-final\instance\game\cache\kirino\mcttf_fonts\974a5ad6d4df5c0f603a56890884fb9552ff5b915a868664b7f53b8627af3380.bin |
| 18:12:52 | FontRuntime | self_reported_timing | latest.log:1732 | McTTF font runtime reloaded. Time taken: 67ms |
| 18:12:53 | ResourceCache | observation | latest.log:1735 | [StellarCore-ResourceExistingCache] Resource cache disabled. |
| 18:12:54 | ModelLoader | model_loader_registration | latest.log:1747 | [StellarCore-ParallelModelLoader] Registered model loader: team.chisel.ctm.client.model.parsing.ModelLoaderCTM, AsyncBlackListed: false |
| 18:12:56 | ModelLoader | model_loader_registration | latest.log:1766 | [StellarCore-ParallelModelLoader] Registered model loader: codechicken.lib.model.loader.cube.CCCubeLoader, AsyncBlackListed: false |
| 18:12:56 | ModelLoader | model_loader_registration | latest.log:1767 | [StellarCore-ParallelModelLoader] Registered model loader: codechicken.lib.model.loader.bakery.CCBakeryModelLoader, AsyncBlackListed: false |
| 18:12:57 | ResourceCache | observation | latest.log:2099 | [StellarCore-ResourceExistingCache] Resource cache enabled. |
| 18:12:57 | ResourceCache | observation | latest.log:2100 | [StellarCore-ResourceExistingCache] Resource cache cleared. |
| 18:12:57 | ResourceManagerReload | reload_start | latest.log:2101 | Reloading ResourceManager: packs-3 (556 display entries; full ordered list/delta in pack_sets). |
| 18:12:57 | FontRuntime | font_helper_start | latest.log:2102 | Starts reloading McTTF font runtime. |
| 18:12:57 | FontRuntime | observation | latest.log:2103 | Loaded Minecraft font from cache: F:\反重力项目\GCR\.cache\launch-60s-qa\startup-wave3-final\instance\game\cache\kirino\mcttf_fonts\974a5ad6d4df5c0f603a56890884fb9552ff5b915a868664b7f53b8627af3380.bin |
| 18:12:57 | FontRuntime | self_reported_timing | latest.log:2104 | McTTF font runtime reloaded. Time taken: 61ms |
| 18:12:57 | ResourceCache | observation | latest.log:2105 | [StellarCore-ResourceExistingCache] Resource cache disabled. |
| 18:12:58 | ModelLoader | model_loader_registration | latest.log:2136 | [StellarCore-ParallelModelLoader] Registered model loader: slimeknights.tconstruct.library.client.model.ToolModelLoader, AsyncBlackListed: false |
| 18:12:58 | ModelLoader | model_loader_registration | latest.log:2137 | [StellarCore-ParallelModelLoader] Registered model loader: slimeknights.tconstruct.library.client.model.MaterialModelLoader, AsyncBlackListed: false |
| 18:12:58 | ModelLoader | model_loader_registration | latest.log:2138 | [StellarCore-ParallelModelLoader] Registered model loader: slimeknights.tconstruct.library.client.model.ModifierModelLoader, AsyncBlackListed: false |
| 18:12:58 | ModelLoader | model_loader_registration | latest.log:2191 | [StellarCore-ParallelModelLoader] Registered model loader: appeng.client.render.model.BuiltInModelLoader, AsyncBlackListed: false |
| 18:12:59 | ModelLoader | model_loader_registration | latest.log:2209 | [StellarCore-ParallelModelLoader] Registered model loader: com.creativemd.creativecore.client.rendering.model.CreativeCustomModelLoader, AsyncBlackListed: false |
| 18:13:00 | ModelLoader | model_loader_registration | latest.log:2284 | [StellarCore-ParallelModelLoader] Registered model loader: c4.conarm.client.utils.ArmorModelLoader, AsyncBlackListed: false |
| 18:13:00 | ModelLoader | model_loader_registration | latest.log:2310 | [StellarCore-ParallelModelLoader] Registered model loader: aroma1997.core.client.models.CustomModelLoader, AsyncBlackListed: false |
| 18:13:01 | ModelLoader | model_loader_registration | latest.log:2370 | [StellarCore-ParallelModelLoader] Registered model loader: hellfirepvp.astralsorcery.client.util.item.DummyModelLoader, AsyncBlackListed: false |
| 18:13:02 | ModelLoader | model_loader_registration | latest.log:2392 | [StellarCore-ParallelModelLoader] Registered model loader: forestry.storage.models.ModelLoaderCrate, AsyncBlackListed: false |
| 18:13:02 | ModelLoader | model_loader_registration | latest.log:2393 | [StellarCore-ParallelModelLoader] Registered model loader: forestry.arboriculture.models.WoodModelLoader, AsyncBlackListed: false |
| 18:13:03 | ModelLoader | model_loader_registration | latest.log:2419 | [StellarCore-ParallelModelLoader] Registered model loader: com.direwolf20.buildinggadgets.common.blocks.Models.BakedModelLoader, AsyncBlackListed: false |
| 18:13:03 | ResourceCache | observation | latest.log:2420 | [StellarCore-ResourceExistingCache] Resource cache enabled. |
| 18:13:03 | ResourceCache | observation | latest.log:2421 | [StellarCore-ResourceExistingCache] Resource cache cleared. |
| 18:13:03 | ResourceManagerReload | reload_start | latest.log:2422 | Reloading ResourceManager: packs-4 (557 display entries; full ordered list/delta in pack_sets). |
| 18:13:03 | FontRuntime | font_helper_start | latest.log:2423 | Starts reloading McTTF font runtime. |
| 18:13:03 | FontRuntime | observation | latest.log:2424 | Loaded Minecraft font from cache: F:\反重力项目\GCR\.cache\launch-60s-qa\startup-wave3-final\instance\game\cache\kirino\mcttf_fonts\974a5ad6d4df5c0f603a56890884fb9552ff5b915a868664b7f53b8627af3380.bin |
| 18:13:03 | FontRuntime | self_reported_timing | latest.log:2425 | McTTF font runtime reloaded. Time taken: 58ms |
| 18:13:04 | ResourceCache | observation | latest.log:2433 | [StellarCore-ResourceExistingCache] Resource cache disabled. |
| 18:13:04 | ModelLoader | model_loader_registration | latest.log:2592 | [StellarCore-ParallelModelLoader] Registered model loader: cubex2.mods.chesttransporter.client.ModelLoaderCT, AsyncBlackListed: false |
| 18:13:05 | LanguageResources | language_observation | latest.log:2763 | Loading language resources [orelib:en_us] |
| 18:13:05 | LanguageResources | language_observation | latest.log:2779 | Loading language resources [dsurround:en_us] |
| 18:13:06 | ModelLoader | model_loader_registration | latest.log:2817 | [StellarCore-ParallelModelLoader] Registered model loader: extracells.models.blocks.FluidItemModel$ModelLoader, AsyncBlackListed: false |
| 18:13:06 | ModelLoader | model_loader_registration | latest.log:2818 | [StellarCore-ParallelModelLoader] Registered model loader: extracells.models.ECModelLoader, AsyncBlackListed: false |
| 18:13:06 | ModelLoader | model_loader_registration | latest.log:2819 | [StellarCore-ParallelModelLoader] Registered model loader: extracells.models.blocks.GasItemModel$ModelLoader, AsyncBlackListed: false |
| 18:13:06 | ModelLoader | model_loader_registration | latest.log:3030 | [StellarCore-ParallelModelLoader] Registered model loader: sonar.fluxnetworks.client.render.FluxStorageModel, AsyncBlackListed: false |
| 18:13:06 | ModelLoader | model_loader_registration | latest.log:3037 | [StellarCore-ParallelModelLoader] Registered model loader: mekanism.client.render.obj.MekanismOBJLoader, AsyncBlackListed: false |
| 18:13:07 | LanguageResources | language_observation | latest.log:3059 | Resource manager reload, new language: zh_cn |
| 18:13:07 | ModelLoader | model_loader_registration | latest.log:3061 | [StellarCore-ParallelModelLoader] Registered model loader: net.bdew.gendustry.model.ExtendedModelLoader$, AsyncBlackListed: false |
| 18:13:07 | ModelLoader | model_loader_registration | latest.log:3138 | [StellarCore-ParallelModelLoader] Registered model loader: logisticspipes.renderer.newpipe.LogisticsNewPipeModel$LogisticsNewPipeModelLoader, AsyncBlackListed: false |
| 18:13:07 | ModelLoader | model_loader_registration | latest.log:3139 | [StellarCore-ParallelModelLoader] Registered model loader: logisticspipes.renderer.newpipe.LogisticsBlockModel$Loader, AsyncBlackListed: false |
| 18:13:07 | ModelLoader | model_loader_registration | latest.log:3140 | [StellarCore-ParallelModelLoader] Registered model loader: logisticspipes.renderer.FluidContainerRenderer$FluidContainerRendererModelLoader, AsyncBlackListed: false |
| 18:13:08 | ModelLoader | model_loader_registration | latest.log:3155 | [StellarCore-ParallelModelLoader] Registered model loader: mcjty.lib.multipart.MultipartModelLoader, AsyncBlackListed: false |
| 18:13:08 | ModelLoader | model_loader_registration | latest.log:3268 | [StellarCore-ParallelModelLoader] Registered model loader: net.ilexiconn.llibrary.client.model.tabula.TabulaModelHandler, AsyncBlackListed: false |
| 18:13:08 | ModelLoader | model_loader_registration | latest.log:3330 | [StellarCore-ParallelModelLoader] Registered model loader: openmods.model.MappedModelLoader, AsyncBlackListed: false |
| 18:13:08 | ModelLoader | model_loader_registration | latest.log:3332 | [StellarCore-ParallelModelLoader] Registered model loader: openmods.model.MappedModelLoader, AsyncBlackListed: false |
| 18:13:10 | ModelLoader | model_loader_registration | latest.log:3336 | [StellarCore-ParallelModelLoader] Registered model loader: rustic.client.models.LatticeModel$LatticeModelLoader, AsyncBlackListed: false |
| 18:13:10 | ModelLoader | model_loader_registration | latest.log:3337 | [StellarCore-ParallelModelLoader] Registered model loader: rustic.client.models.FluidBottleModel$LoaderFluidBottle, AsyncBlackListed: false |
| 18:13:10 | ModelLoader | model_loader_registration | latest.log:3388 | [StellarCore-ParallelModelLoader] Registered model loader: mcjty.rftools.blocks.shield.BakedModelLoader, AsyncBlackListed: false |
| 18:13:10 | ModelLoader | model_loader_registration | latest.log:3389 | [StellarCore-ParallelModelLoader] Registered model loader: mcjty.rftoolspower.blocks.BakedModelLoader, AsyncBlackListed: false |
| 18:13:11 | ModelLoader | model_loader_registration | latest.log:3464 | [StellarCore-ParallelModelLoader] Registered model loader: thecodex6824.thaumicaugmentation.client.model.TAModelLoader, AsyncBlackListed: false |
| 18:13:11 | ModelLoader | model_loader_registration | latest.log:3518 | [StellarCore-ParallelModelLoader] Registered model loader: li.cil.vials.client.model.ModelVials$LoaderVials, AsyncBlackListed: false |
| 18:13:12 | ModelLoader | model_loader_registration | latest.log:3528 | [StellarCore-ParallelModelLoader] Registered model loader: mcjty.xnet.blocks.generic.BakedModelLoader, AsyncBlackListed: false |
| 18:13:12 | LanguageResources | language_observation | latest.log:3529 | Loading language resources [dshuds:en_us] |
| 18:13:12 | ResourceCache | observation | latest.log:3583 | [StellarCore-ResourceExistingCache] Resource cache enabled. |
| 18:13:12 | ResourceCache | observation | latest.log:3584 | [StellarCore-ResourceExistingCache] Resource cache cleared. |
| 18:13:12 | ResourceManagerReload | reload_start | latest.log:3585 | Reloading ResourceManager: packs-5 (561 display entries; full ordered list/delta in pack_sets). |
| 18:13:12 | FontRuntime | font_helper_start | latest.log:3586 | Starts reloading McTTF font runtime. |
| 18:13:12 | FontRuntime | observation | latest.log:3587 | Loaded Minecraft font from cache: F:\反重力项目\GCR\.cache\launch-60s-qa\startup-wave3-final\instance\game\cache\kirino\mcttf_fonts\974a5ad6d4df5c0f603a56890884fb9552ff5b915a868664b7f53b8627af3380.bin |
| 18:13:12 | FontRuntime | self_reported_timing | latest.log:3588 | McTTF font runtime reloaded. Time taken: 63ms |
| 18:13:14 | LanguageResources | language_observation | latest.log:3690 | Resource manager reload, new language: zh_cn |
| 18:13:14 | ResourceCache | observation | latest.log:4050 | [StellarCore-ResourceExistingCache] Resource cache disabled. |
| 18:13:17 | Audio | observation | latest.log:4950 | [vazkii.ambience.Util.Handlers.SoundHandler:registerSounds:79]: java.io.FileNotFoundException: F:\反重力项目\GCR\.cache\launch-60s-qa\startup-wave3-final\instance\game\resourcepacks\AmbienceSounds\assets\ambience... |
| 18:13:17 | ModelLoader | model_loader_registration | latest.log:4972 | [StellarCore-ParallelModelLoader] Registered model loader: vazkii.botania.client.model.SpecialFlowerModel$Loader$1, AsyncBlackListed: false |
| 18:13:18 | ModelLoader | model_loader_registration | latest.log:4973 | [StellarCore-ParallelModelLoader] Registered model loader: vazkii.botania.client.model.SpecialFlowerModel$Loader$1, AsyncBlackListed: false |
| 18:13:18 | ModelLoader | model_loader_registration | latest.log:4974 | [StellarCore-ParallelModelLoader] Registered model loader: com.mike_caron.mikesmodslib.util.MappedModelLoader, AsyncBlackListed: false |
| 18:13:18 | ModelLoader | model_loader_registration | latest.log:5019 | [StellarCore-ParallelModelLoader] Registered model loader: net.ndrei.teslacorelib.render.selfrendering.SelfRenderingBlocksRegistry$SelfRenderingModelLoader, AsyncBlackListed: false |
| 18:13:18 | ModelLoader | model_loader_registration | latest.log:5021 | [StellarCore-ParallelModelLoader] Registered model loader: xyz.phanta.ae2fc.client.model.DenseEncodedPatternModel$Loader, AsyncBlackListed: false |
| 18:13:18 | ModelLoader | model_loader_registration | latest.log:5022 | [StellarCore-ParallelModelLoader] Registered model loader: xyz.phanta.ae2fc.client.model.FluidPacketModel$Loader, AsyncBlackListed: false |
| 18:13:18 | ModelLoader | model_loader_registration | latest.log:5023 | [StellarCore-ParallelModelLoader] Registered model loader: omtteam.ompd.client.render.models.BasicCamoTrapBakedModel$ModelLoader, AsyncBlackListed: false |
| 18:13:18 | ModelLoader | model_loader_registration | latest.log:5024 | [StellarCore-ParallelModelLoader] Registered model loader: omtteam.openmodularturrets.client.render.models.TurretBaseBakedModel$ModelLoader, AsyncBlackListed: false |
| 18:13:18 | TextureReload | observation | latest.log:5025 | [OptiFine] *** Reloading textures *** |
| 18:13:18 | Audio | diagnostic | latest.log:5030, client.log:611 | File cqrepoured:sounds/entity/nether_dragon/nether_dragon_ambient_0.ogg does not exist, cannot add it to event cqrepoured:entity.nether_dragon.ambient |
| 18:13:18 | Audio | diagnostic | latest.log:5031, client.log:612 | Missing sound for event: thaumcraft:runicshieldcharge |
| 18:13:18 | Audio | diagnostic | latest.log:5032, client.log:613 | Missing sound for event: cfm:channel_news |
| 18:13:18 | Audio | diagnostic | latest.log:5033, client.log:614 | Missing sound for event: cfm:channel_cooking |
| 18:13:18 | Audio | diagnostic | latest.log:5034, client.log:615 | Missing sound for event: cfm:channel_sam_tabor |
| 18:13:18 | Audio | diagnostic | latest.log:5035, client.log:616 | Missing sound for event: cfm:channel_heman |
| 18:13:18 | Audio | diagnostic | latest.log:5036, client.log:617 | Missing sound for event: cfm:channel_switch |
| 18:13:18 | Audio | audio_start_requested | latest.log:5037 | Starting up SoundSystem... |
| 18:13:18 | FontRuntime | observation | latest.log:5038 | [OptiFine] Loading textures/font/ascii.properties |
| 18:13:18 | FontRuntime | observation | latest.log:5039 | [OptiFine] Loading textures/font/ascii_sga.properties |
| 18:13:18 | TextureStitcher | observation | latest.log:5040 | [StellarCore-StitcherCache] Created stitcher cache for `textures`. |
| 18:13:18 | TextureStitcher | observation | latest.log:5041 | [StellarCore-StitcherCache] Stitcher file cache `textures` reader task started. |
| 18:13:18 | TextureStitcher | observation | latest.log:5042 | [StellarCore-StitcherCache] Stitcher cache file is unavailable (File not found). |
| 18:13:18 | ResourceCache | observation | latest.log:5043 | [StellarCore-ResourceExistingCache] Resource cache enabled. |
| 18:13:18 | Audio | openal_start | latest.log:5044 | Initializing LWJGL OpenAL |
| 18:13:18 | Audio | observation | latest.log:5045 | (The LWJGL binding of OpenAL.  For more information, see http://www.lwjgl.org) |
| 18:13:19 | Audio | openal_ready | latest.log:5046 | OpenAL initialized. |
| 18:13:19 | Audio | audio_ready | latest.log:5047 | Sound engine started |
| 18:13:19 | ModelLoader | self_reported_timing | latest.log:5048 | [StellarCore-ParallelModelLoader] Loaded 7524 block models, took 1142ms. |
| 18:13:20 | ModelLoader | self_reported_timing | latest.log:6716 | [StellarCore-ParallelModelLoader] Loaded 14459 items models, took 903ms. |
| 18:13:27 | TextureMap | diagnostic | latest.log:7405, client.log:2451 | Using missing texture, unable to load botania:textures/items/judah_3.png, java.io.FileNotFoundException |
| 18:13:27 | TextureMap | diagnostic | latest.log:7406, client.log:2452 | Using missing texture, unable to load minecraft:textures/node.png, java.io.FileNotFoundException |
| 18:13:27 | TextureMap | diagnostic | latest.log:7407, client.log:2453 | Using missing texture, unable to load minecraft:textures/missingno.png, java.io.FileNotFoundException |
| 18:13:28 | TextureMap | diagnostic | latest.log:7408, client.log:2454 | Using missing texture, unable to load minecraft:textures/crystal.png, java.io.FileNotFoundException |
| 18:13:28 | TextureMap | diagnostic | latest.log:7409, client.log:2455 | Using missing texture, unable to load extrautils2:textures/potions/purging.png, java.io.FileNotFoundException |
| 18:13:28 | TextureMap | diagnostic | latest.log:7410, client.log:2456 | Using missing texture, unable to load minecraft:textures/blocks/oak.png, java.io.FileNotFoundException |
| 18:13:29 | TextureMap | diagnostic | latest.log:7411, client.log:2457 | Using missing texture, unable to load minecraft:textures/models/pillar_base_d.png, java.io.FileNotFoundException |
| 18:13:29 | TextureMap | diagnostic | latest.log:7412, client.log:2458 | Using missing texture, unable to load solarflux:textures/blocks/example_base.png, java.io.FileNotFoundException |
| 18:13:29 | TextureMap | diagnostic | latest.log:7413, client.log:2459 | Using missing texture, unable to load botania:textures/items/judahoath_3.png, java.io.FileNotFoundException |
| 18:13:29 | TextureMap | diagnostic | latest.log:7414, client.log:2460 | Using missing texture, unable to load fluiddrawers:textures/generated/framing/side.png, java.io.FileNotFoundException |
| 18:13:29 | TextureMap | diagnostic | latest.log:7415, client.log:2461 | Using missing texture, unable to load minecraft:textures/.png, java.io.FileNotFoundException |
| 18:13:29 | TextureMap | diagnostic | latest.log:7416, client.log:2462 | Using missing texture, unable to load minecraft:textures/blocks/furnace_front.png, java.io.FileNotFoundException |
| 18:13:29 | TextureMap | diagnostic | latest.log:7417, client.log:2463 | Using missing texture, unable to load minecraft:textures/models/pillar_mid_d.png, java.io.FileNotFoundException |
| 18:13:30 | TextureMap | diagnostic | latest.log:7418, client.log:2464 | Using missing texture, unable to load minecraft:textures/blocks/proximity_spawner.png, java.io.FileNotFoundException |
| 18:13:31 | TextureMap | diagnostic | latest.log:7419, client.log:2465 | Using missing texture, unable to load minecraft:textures/textures/atlas/blocks.png.png, java.io.FileNotFoundException |
| 18:13:31 | TextureMap | diagnostic | latest.log:7420, client.log:2466 | Using missing texture, unable to load minecraft:textures/blocks/untitled.png, java.io.FileNotFoundException |
| 18:13:31 | TextureMap | diagnostic | latest.log:7421, client.log:2467 | Using missing texture, unable to load fluiddrawers:textures/generated/framing/front.png, java.io.FileNotFoundException |
| 18:13:31 | TextureMap | diagnostic | latest.log:7422, client.log:2468 | Using missing texture, unable to load bountifulbaubles:textures/items/flare_gun/particle.png, java.io.FileNotFoundException |
| 18:13:31 | TextureMap | diagnostic | latest.log:7423, client.log:2469 | Using missing texture, unable to load fluiddrawers:textures/generated/framing/trim.png, java.io.FileNotFoundException |
| 18:13:31 | TextureMap | diagnostic | latest.log:7424, client.log:2470 | Using missing texture, unable to load extrabotany:textures/blocks/fluid/mana_flow.png, java.io.FileNotFoundException |
| 18:13:31 | TextureMap | diagnostic | latest.log:7425, client.log:2471 | Using missing texture, unable to load extrabotany:textures/blocks/fluid/mana_still.png, java.io.FileNotFoundException |
| 18:13:31 | TextureStitcher | observation | latest.log:7428 | [StellarCore-StitcherCache] Stitcher cache parsed, state: AVAILABLE. |
| 18:13:31 | TextureStitcher | self_reported_timing | latest.log:7429 | [StellarCore-MixinStitcher] Stitched 47472 texture sprites (cached + 0 extra), cache state: AVAILABLE, took 213ms. |
| 18:13:31 | TextureStitcher | observation | latest.log:7430 | [StellarCore-MixinStitcher] Storing stitcher cache... |
| 18:13:31 | TextureMap | atlas_created | latest.log:7431 | Created: 8192x8192 textures-atlas |
| 18:13:32 | TextureStitcher | observation | latest.log:7561 | [StellarCore-StitcherCache] Successfully write stitcher cache file to `F:\反重力项目\GCR\.cache\launch-60s-qa\startup-wave3-final\instance\game\config\stellarcore_stitcher_cache_vanilla.dat`. |
| 18:13:32 | TextureStitcher | self_reported_timing | latest.log:7562 | [StellarCore-MixinStitcher] Stored stitcher cache, took 211ms. |
| 18:13:33 | FontRuntime | observation | latest.log:7611 | [OptiFine] Loading textures/font/ascii.properties |
| 18:13:34 | ModelLoader | self_reported_timing | latest.log:7615 | [StellarCore-ParallelModelLoader] Baked 98543 models, took 1549ms. |
| 18:13:35 | FontRuntime | observation | latest.log:7616 | [OptiFine] Loading textures/font/ascii.properties |
| 18:13:40 | ModelLoader | observation | latest.log:7620 | Cleaning up ModelLoader... |
| 18:13:40 | ModelLoader | self_reported_timing | latest.log:7621 | [StellarCore-ParallelModelLoader] Removed 120782 (Before: 125512) model cache, took 23ms. |
| 18:13:40 | ResourceCache | observation | latest.log:7622 | [StellarCore-ResourceExistingCache] Resource cache disabled. |
| 18:13:40 | ModelLoader | diagnostic | latest.log:7640, client.log:2472 | [StellarCore-ParallelModelLoader] A mod trying to load model `touhou_little_maid:entity/petal.obj` without concurrent state, it may cause some performance issues. |
| 18:13:40 | ModelLoader | diagnostic | latest.log:7641, client.log:2473 | [StellarCore-ParallelModelLoader] A mod trying to load model `touhou_little_maid:entity/knife_top.obj` without concurrent state, it may cause some performance issues. |
| 18:13:40 | ModelLoader | diagnostic | latest.log:7642, client.log:2474 | [StellarCore-ParallelModelLoader] A mod trying to load model `touhou_little_maid:entity/knife_bottom.obj` without concurrent state, it may cause some performance issues. |
| 18:13:40 | ModelLoader | diagnostic | latest.log:7643, client.log:2475 | [StellarCore-ParallelModelLoader] A mod trying to load model `touhou_little_maid:entity/bullet_danmaku.obj` without concurrent state, it may cause some performance issues. |
| 18:13:40 | ModelLoader | diagnostic | latest.log:7644, client.log:2476 | [StellarCore-ParallelModelLoader] A mod trying to load model `touhou_little_maid:entity/ring.obj` without concurrent state, it may cause some performance issues. |
| 18:13:40 | ModelLoader | diagnostic | latest.log:7645, client.log:2477 | [StellarCore-ParallelModelLoader] A mod trying to load model `touhou_little_maid:entity/gossip.obj` without concurrent state, it may cause some performance issues. |
| 18:13:40 | ModelLoader | diagnostic | latest.log:7646, client.log:2478 | [StellarCore-ParallelModelLoader] A mod trying to load model `touhou_little_maid:entity/kunai.obj` without concurrent state, it may cause some performance issues. |
| 18:13:40 | ModelLoader | diagnostic | latest.log:7647, client.log:2479 | [StellarCore-ParallelModelLoader] A mod trying to load model `touhou_little_maid:entity/raindrop.obj` without concurrent state, it may cause some performance issues. |
| 18:13:40 | ModelLoader | diagnostic | latest.log:7648, client.log:2480 | [StellarCore-ParallelModelLoader] A mod trying to load model `touhou_little_maid:entity/arrowhead.obj` without concurrent state, it may cause some performance issues. |
| 18:13:40 | ModelLoader | diagnostic | latest.log:7649, client.log:2481 | [StellarCore-ParallelModelLoader] A mod trying to load model `touhou_little_maid:entity/butterfly.obj` without concurrent state, it may cause some performance issues. |
| 18:13:43 | SearchTree | class_inspection | latest.log:7786 | Finding method createPrefixedSearchTree in class mezz/jei/ingredients/IngredientFilter, found. |
| 18:13:43 | SearchTree | class_transform | latest.log:7787 | Transforming constructor of mezz/jei/suffixtree/GeneralizedSuffixTree to me/towdium/jecharacters/transform/transformers/TransformerJei$FakeTree in method createPrefixedSearchTree. |
| 18:13:43 | SearchTree | injection_complete | latest.log:7789 | JEI search tree manager injection complete! |
| 18:13:51 | TextureStitcher | observation | latest.log:7831 | [StellarCore-StitcherCache] Created stitcher cache for `textures`. |
| 18:13:51 | TextureStitcher | observation | latest.log:7832 | [StellarCore-StitcherCache] Stitcher file cache `textures` reader task started. |
| 18:13:51 | TextureStitcher | observation | latest.log:7833 | [StellarCore-StitcherCache] Stitcher cache file is unavailable (File not found). |
| 18:13:51 | TextureStitcher | self_reported_timing | latest.log:7834 | [StellarCore-MixinStitcher] Stitched 21 texture sprites, cache state: UNAVAILABLE, took 1ms. |
| 18:13:51 | TextureStitcher | observation | latest.log:7835 | [StellarCore-MixinStitcher] Storing stitcher cache... |
| 18:13:51 | TextureStitcher | observation | latest.log:7837 | [StellarCore-StitcherCache] Successfully write stitcher cache file to `F:\反重力项目\GCR\.cache\launch-60s-qa\startup-wave3-final\instance\game\config\stellarcore_stitcher_cache_jei.dat`. |
| 18:13:51 | TextureStitcher | self_reported_timing | latest.log:7838 | [StellarCore-MixinStitcher] Stored stitcher cache, took 1ms. |
| 18:13:52 | Audio | observation | latest.log:9835 | Successfully loaded sound engine. %s dimension(s) and %s region(s) |
| 18:13:53 | TextureMap, TextureStitcher | observation | latest.log:9927 | [StellarCore-MixinStitcher] Current TextureMap has no cache found, skipping... |
| 18:13:54 | FontRuntime | self_reported_timing | latest.log:10201 | Elapsed time parsing font: 52ms |
| 18:13:54 | FontRuntime | observation | latest.log:10202 | Preloaded font files: ter-u12n |
| 18:13:57 | FontRuntime | observation | latest.log:14443 | [OptiFine] Loading textures/font/ascii.properties |
| 18:13:58 | FontRuntime | observation | latest.log:14471 | [OptiFine] Loading textures/font/ascii.properties |
| 18:14:23 | SearchTree | injection_complete | latest.log:16658 | JEI search tree manager injection complete! |
| 18:14:24 | FontRuntime | font_helper_start | latest.log:16660 | Starts refreshing McTTF font. |
| 18:14:24 | FontRuntime | observation | latest.log:16661 | Loaded Minecraft font from cache: F:\反重力项目\GCR\.cache\launch-60s-qa\startup-wave3-final\instance\game\cache\kirino\mcttf_fonts\974a5ad6d4df5c0f603a56890884fb9552ff5b915a868664b7f53b8627af3380.bin |
| 18:14:24 | FontRuntime | self_reported_timing | latest.log:16662 | Refreshed McTTF font. Time taken: 78ms |
| 18:14:24 | FontRuntime | self_reported_timing | latest.log:16670 | Elapsed time wrapping font: 45ms |
| 18:14:24 | FontRuntime | observation | latest.log:16671 | Created font textures for: ter-u12n |
| 18:14:25 | TextureReload | observation | latest.log:16703 | [OptiFine] *** Reloading custom textures *** |
| 18:14:25 | Audio | audio_shutdown_requested | latest.log:16711 | SoundSystem shutting down... |
| 18:14:25 | Audio | diagnostic | latest.log:16712, client.log:3215 | Author: Paul Lamb, www.paulscode.com |
| 18:14:25 | FontRuntime | observation | latest.log:16714 | Destroyed FreeType Lib 0x247dcf1d570. |

Validation: strict timestamps; untimed/frame rejection; physical LF lines; self-reported timing only; quantized marker intervals; occurrence-aware source deduplication; complete timestamped component-line inventory; lossless ordered pack-delta reconstruction; input SHA-256 unchanged.
