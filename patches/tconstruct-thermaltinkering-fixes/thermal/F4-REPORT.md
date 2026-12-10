F4 single-session acceptance report — 2026-12-10

Executed directly in one session; zero subagents. All task writes stayed in the
authorized patch directories, the ThermalTinkering mod JAR, and the 21 listed
ResourceLoader files. Other workers changes are excluded from this task commit.

Runtime: Microsoft OpenJDK 25.0.5.1+2-LTS. New runtime classes use --release 8
(major 52). No Minecraft launch; these are offline acceptance results.

ThermalTinkering: compiled and installed. Three helpers are embedded in its
existing class. The original recipe body is retained. The real Mantle recipe
matcher validates registered ingots. The 86 provider cases are reconstructed
offline, not a live registry dump.

```text
{
  "suite": "PASS",
  "assertions": 129,
  "legacy_parity_cases": 15,
  "reference_cases": 86,
  "ingot_cases": 78,
  "non_ingot_cases": 8,
  "original_error_logs": 86,
  "patched_error_logs": 0,
  "real_mantle_recipe_matching": true,
  "test_suite_passes": 1
}
```

GeckoLib: the animation guard was already installed at session start. Disassembly
of GeckoLibCache and JsonAnimationUtils confirmed normal resource scanning and
the null/non-object animations guard. The installed JAR remains byte-identical.
The original mobends:animations/player_anim_harvest.json reproduces the original
NPE and is safely skipped. Valid animations in any namespace and malformed
genuine-animation failure behavior are preserved.

```text
{
  "suite": "PASS",
  "original_mobends_npe_reproduced": true,
  "real_valid_animation_files": 12,
  "real_animations_preserved": 50,
  "real_unrelated_files_skipped": 1,
  "synthetic_checks": 19,
  "malformed_inputs_preserved": 7,
  "animation_or_keyframe_mismatches": 0,
  "error_logs": 0,
  "test_suite_passes": 1
}


{
"real_geo_files":14,"decoded_real_models":14,"converter_rejected":0,"real_bones":3298,
"synthetic_cases":269,"differential_cases":283,"mismatches":0,"exception_cases":7,"fast_path_cases":270,"fallback_cases":13,
"real_original_ms":810.725300,"real_patched_ms":1.546800,"real_single_pass_speedup":524.131,
"benchmarks":{}
}
```

Both tree classes and their complete local ZIP records remain byte-identical to
the saved tree-patched baseline. All 1,738 unrelated entry contents and raw local
ZIP records are preserved. The 283 tree differential cases have zero mismatches.
Benchmarks were not repeated.

ResourceLoader: 14 paths repaired, 6 dynamic-only, 1 missing source artwork.
Added 21 files: 10 original PNGs, 2 animation metadata files, 9 texture-binding
model repairs. All 641 existing resource overrides remain byte-identical.

```text
TextureMap inventory: 21 paths; 14 fixed, 6 dynamic-only, 1 missing source artwork
Resource acceptance: PASS; 10 PNGs decoded; 2 animation metadata files; 9 models; 21 files
Preservation: PASS; 641 existing resources byte-identical; model geometry unchanged
Installed: True; test suite passes: 1; Minecraft launched: False
```

Remaining documented paths:

- minecraft:textures/missingno.png: TextureMap generates missingno in memory; a static PNG would mask the missing-sprite sentinel
- minecraft:textures/.png: Empty sprite name is used by FluidDrawers SentinelTextureAtlasSprite; no real resource path exists
- minecraft:textures/textures/atlas/blocks.png.png: The generated block atlas was registered as a sprite, adding textures/ and .png twice; it is not a source PNG
- fluiddrawers:textures/generated/framing/front.png: FramingTextureMapper intercepts this marker and substitutes the player-selected framing texture
- fluiddrawers:textures/generated/framing/side.png: FramingTextureMapper intercepts this marker and substitutes the player-selected framing texture
- fluiddrawers:textures/generated/framing/trim.png: FramingTextureMapper intercepts this marker and substitutes the player-selected framing texture
- extrautils2:textures/potions/purging.png: PotionPurge/XUPotion registers potions/purging; installed Extra Utilities 2 and resource packs provide no purging image. Restoring original art requires a supplied asset; no unrelated potion icon is substituted.

Compatibility fallbacks: ExtraBotany unused slot 3 aliases supplied variant 2;
Treasure2 invisible proximity inventory uses vanilla spawner artwork. BloodMagic
OBJ material names are preserved for runtime retexturing.

Runtime artifact SHA-256s:

Path | Action | SHA-256
--- | --- | ---
instance/game/mods/ThermalTinkering-1.12.2-2.0.1.jar | installed | daadaa8bb4a19f5f7855e5330e483b1d27570523b2986942d8f25f60c57a5a9c
instance/game/mods/forge-1.12.2-geckolib-3.0.0-beta.7.jar | verified, unchanged this session | e1ea5fd161a0c0470f291a2b8c6df4bc51e33d2b5c9666d0384c2a538cf7c8aa
instance/game/resources/botania/textures/items/judah_3.png | added | ca53fa692b6b73ae05f06a72f55eb342c97ff3b819aee144a1caff0ac98e47ae
instance/game/resources/botania/textures/items/judahoath_3.png | added | fd3f34da484ce2b0fd16eedf53cb1a47d6347b4c29bab7ece7462263bde939fa
instance/game/resources/minecraft/textures/node.png | added | b572bde8e988bc5d4183ad12b33e16f93e80f9ca1c22580e22b0aea199fc4572
instance/game/resources/minecraft/textures/crystal.png | added | 3e5d9e12598f8939d8a2ca9283b9d8d79489b07f93d52d2017b779cddfbfaf01
instance/game/resources/minecraft/textures/blocks/oak.png | added | 9dd3c835cdf48f5d73ca77f1545d587967441f0de3cff557cbb83f09e43b1686
instance/game/resources/minecraft/textures/blocks/furnace_front.png | added | 6dfa0bc4ecbd8b985c0bc0d234af674e4606225fc7e9d9bd64f2cd10f024bd60
instance/game/resources/bloodmagic/models/block/pillar_bottom.json | added | 1edad7af1cd0d288121c73e5462d2d44829f9afcfa2c374bb7475f39d4181c6d
instance/game/resources/bloodmagic/models/block/pillar_top.json | added | 0b46b540e2d4cbece673f112d785b5d9059b6a3ce695e9004cb8df06f81b8c8f
instance/game/resources/bloodmagic/models/block/pillar_mid.json | added | 2b5a6d7a769a530f0f7d1063fca43a709ee79bac2e5078a74c59dcfbcb9fc7e8
instance/game/resources/solarflux/textures/blocks/example_base.png | added | 0eeec0b19fd4593c6fd4653fed28007e0f2e214b76941e738c3de773b89349d5
instance/game/resources/extrabotany/textures/blocks/fluid/mana_flow.png | added | 9e4932953f26ca3c44008046e21d4677befde495b5a22ac59278c1c0efdaff72
instance/game/resources/extrabotany/textures/blocks/fluid/mana_flow.png.mcmeta | added | ca12bdb5b731a77a31f1ede28d6d8fa1ab95c35df761bab00d241a0368f3d562
instance/game/resources/extrabotany/textures/blocks/fluid/mana_still.png | added | f01f47623ddd1287fc271fb700683209376979d1e72e7fa5fee704bfb5c45b3e
instance/game/resources/extrabotany/textures/blocks/fluid/mana_still.png.mcmeta | added | 522e46cb0f4d3e4a1bb48b2d8a80e3b9cb46cc0c6772a9bd73d7aeb5c75cf0ec
instance/game/resources/bountifulbaubles/models/item/flaregun.json | added | df8913a259199b278a835ff212b4579702a03fd848afd625100f25702ad07e28
instance/game/resources/treasure2/models/block/proximity_spawner.json | added | 5e2fb8bee369b2254fb5f3bc6de2c2d000b699035da5ad165865f4678f6952d0
instance/game/resources/serenetweaks/textures/blocks/branches.png | added | e04b50752b169f7bc43217d73311c4be7bae73c48334aed1371e45542e99ba4b
instance/game/resources/serenetweaks/models/block/branchescenter.json | added | 0ff4e0b6f1a9ef61b54193d7c4e7139414cf6de9032695142125da30639e7a20
instance/game/resources/serenetweaks/models/block/brancheslong.json | added | a794569ef28093d617def46e7f20bd0516e3fb0646003ec92cdbc42a9e1f2ecb
instance/game/resources/serenetweaks/models/block/branchesmedium.json | added | 69eefc66f63190ed4628983d751f9ef52304136a36d542f318f33bd6b3f4fc99
instance/game/resources/serenetweaks/models/block/branchesshort.json | added | 6c364531f68b84e2e6b764ca1fb2f0a18bead95428299618c90664ac099bc8e3

Source/test/report files added during F4:

- patches/tconstruct-thermaltinkering-fixes/thermal/.gitignore
- patches/tconstruct-thermaltinkering-fixes/thermal/build.py
- patches/tconstruct-thermaltinkering-fixes/thermal/VerifyThermalTinkering.java
- patches/tconstruct-thermaltinkering-fixes/thermal/README.md
- patches/tconstruct-thermaltinkering-fixes/thermal/test-results.txt
- patches/tconstruct-thermaltinkering-fixes/thermal/verification.json
- patches/tconstruct-thermaltinkering-fixes/thermal/F4-REPORT.md
- patches/tconstruct-thermaltinkering-fixes/thermal/f4-runtime-sha256.txt
- patches/tconstruct-thermaltinkering-fixes/thermal/f4-modified-files.json
- patches/tconstruct-thermaltinkering-fixes/textures/.gitignore
- patches/tconstruct-thermaltinkering-fixes/textures/install.py
- patches/tconstruct-thermaltinkering-fixes/textures/README.md
- patches/tconstruct-thermaltinkering-fixes/textures/test-results.txt
- patches/tconstruct-thermaltinkering-fixes/textures/verification.json
- patches/geckolib-tree-index/f4-test-results.txt
- patches/geckolib-tree-index/f4-verification.json

Existing thermal IngotLookup.java, PatchThermalTinkering.java, fixtures.py,
cases.py, inspect.py, provider_evidence.py, preserved original JAR and provider
evidence were reused. resolution-cases.tsv was regenerated from the same corpus.
Existing GeckoLib patch sources and metadata were preserved. Generated builds,
fixtures, disassembly and test inputs stay in ignored patch work directories.
No prohibited mod, configuration, crate or shared script was edited.

The task commit includes preexisting untracked F4 patch sources/evidence needed
to reproduce the runtime artifacts. Only authorized paths are staged.
