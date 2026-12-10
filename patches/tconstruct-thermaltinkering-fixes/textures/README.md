TextureMap repairs (F4, 2026-12-10)

The 21 logged paths were checked against inventory.json, installed mod resources,
resource packs, model bindings and bytecode evidence. Fourteen paths are repaired
with 21 ResourceLoader files. Six paths are dynamic-only and one requires missing
original artwork. No game launch or zero-client-warning claim is made.

Install/reproduce:

    python -B patches/tconstruct-thermaltinkering-fixes/textures/install.py --apply

The installer refuses to overwrite a different existing resource. PNGs and
animation metadata are copied byte-for-byte. JSON edits change texture bindings
only; geometry, parents, transforms and display properties are preserved. All
641 preexisting resource files remain identical, including twilightforest,
chisel, thaumcraft, dungeons2 and ambience.

BloodMagic OBJ node/crystal names are retained: blockstates use #node/#crystal
for runtime retexturing. ExtraBotany slot 3 deliberately uses supplied slot 2
artwork: four sprites are registered but only three variants exist. Invisible
Treasure2 proximity blocks use vanilla spawner artwork for the inventory model.
These are explicit compatibility fallbacks, not recovered original artwork.

Missing path | Disposition | Repair or evidence
--- | --- | ---
botania:textures/items/judah_3.png | fixed | Fourth registered slot has no distinct artwork; reuse variant 2 without changing variants 0-2
minecraft:textures/node.png | fixed | Supply OBJ default node texture; retain material names and blockstate retexturing
minecraft:textures/missingno.png | dynamic_only | TextureMap generates missingno in memory; a static PNG would mask the missing-sprite sentinel
minecraft:textures/crystal.png | fixed | Supply OBJ default crystal texture; retain material names and per-type retexturing
extrautils2:textures/potions/purging.png | missing_source_artwork | PotionPurge/XUPotion registers potions/purging; installed Extra Utilities 2 and resource packs provide no purging image. Restoring original art requires a supplied asset; no unrelated potion icon is substituted.
minecraft:textures/blocks/oak.png | fixed | Legacy VanillaTweaks boat particle path aliases vanilla oak planks
minecraft:textures/models/pillar_base_d.png | fixed | Qualify the existing BloodMagic texture namespace
solarflux:textures/blocks/example_base.png | fixed | Registered example_base path aliases the supplied solar_panel_example_base texture
botania:textures/items/judahoath_3.png | fixed | Fourth registered slot has no distinct artwork; reuse variant 2 without changing variants 0-2
fluiddrawers:textures/generated/framing/side.png | dynamic_only | FramingTextureMapper intercepts this marker and substitutes the player-selected framing texture
minecraft:textures/.png | dynamic_only | Empty sprite name is used by FluidDrawers SentinelTextureAtlasSprite; no real resource path exists
minecraft:textures/blocks/furnace_front.png | fixed | Legacy furnace minecart particle/front path aliases the unlit furnace face
minecraft:textures/models/pillar_mid_d.png | fixed | Qualify the existing BloodMagic texture namespace
minecraft:textures/blocks/proximity_spawner.png | fixed | Invisible proximity trigger has no supplied art; inventory uses the vanilla spawner texture
minecraft:textures/textures/atlas/blocks.png.png | dynamic_only | The generated block atlas was registered as a sprite, adding textures/ and .png twice; it is not a source PNG
minecraft:textures/blocks/untitled.png | fixed | Point branch models at their supplied artwork
fluiddrawers:textures/generated/framing/front.png | dynamic_only | FramingTextureMapper intercepts this marker and substitutes the player-selected framing texture
bountifulbaubles:textures/items/flare_gun/particle.png | fixed | Use the model barrel texture for particles; every face already uses #barrel
fluiddrawers:textures/generated/framing/trim.png | dynamic_only | FramingTextureMapper intercepts this marker and substitutes the player-selected framing texture
extrabotany:textures/blocks/fluid/mana_flow.png | fixed | Fluid path aliases the supplied fluidedmana texture and animation metadata
extrabotany:textures/blocks/fluid/mana_still.png | fixed | Fluid path aliases the supplied fluidedmana texture and animation metadata

Dynamic markers cannot be replaced by static art without misrepresenting runtime
semantics. The duplicated atlas path names a generated atlas, not a source PNG.
PotionPurge/XUPotion registers Purging but supplies no original icon. No matching
purging.png exists in any of the 16 installed resource packs. The missing artwork
is documented instead of substituting another potion icon.

Exact acceptance output:

```text
TextureMap inventory: 21 paths; 14 fixed, 6 dynamic-only, 1 missing source artwork
Resource acceptance: PASS; 10 PNGs decoded; 2 animation metadata files; 9 models; 21 files
Preservation: PASS; 641 existing resources byte-identical; model geometry unchanged
Installed: True; test suite passes: 1; Minecraft launched: False
```

Installed files and SHA-256:

Path | SHA-256
--- | ---
botania/textures/items/judah_3.png | ca53fa692b6b73ae05f06a72f55eb342c97ff3b819aee144a1caff0ac98e47ae
botania/textures/items/judahoath_3.png | fd3f34da484ce2b0fd16eedf53cb1a47d6347b4c29bab7ece7462263bde939fa
minecraft/textures/node.png | b572bde8e988bc5d4183ad12b33e16f93e80f9ca1c22580e22b0aea199fc4572
minecraft/textures/crystal.png | 3e5d9e12598f8939d8a2ca9283b9d8d79489b07f93d52d2017b779cddfbfaf01
minecraft/textures/blocks/oak.png | 9dd3c835cdf48f5d73ca77f1545d587967441f0de3cff557cbb83f09e43b1686
minecraft/textures/blocks/furnace_front.png | 6dfa0bc4ecbd8b985c0bc0d234af674e4606225fc7e9d9bd64f2cd10f024bd60
bloodmagic/models/block/pillar_bottom.json | 1edad7af1cd0d288121c73e5462d2d44829f9afcfa2c374bb7475f39d4181c6d
bloodmagic/models/block/pillar_top.json | 0b46b540e2d4cbece673f112d785b5d9059b6a3ce695e9004cb8df06f81b8c8f
bloodmagic/models/block/pillar_mid.json | 2b5a6d7a769a530f0f7d1063fca43a709ee79bac2e5078a74c59dcfbcb9fc7e8
solarflux/textures/blocks/example_base.png | 0eeec0b19fd4593c6fd4653fed28007e0f2e214b76941e738c3de773b89349d5
extrabotany/textures/blocks/fluid/mana_flow.png | 9e4932953f26ca3c44008046e21d4677befde495b5a22ac59278c1c0efdaff72
extrabotany/textures/blocks/fluid/mana_flow.png.mcmeta | ca12bdb5b731a77a31f1ede28d6d8fa1ab95c35df761bab00d241a0368f3d562
extrabotany/textures/blocks/fluid/mana_still.png | f01f47623ddd1287fc271fb700683209376979d1e72e7fa5fee704bfb5c45b3e
extrabotany/textures/blocks/fluid/mana_still.png.mcmeta | 522e46cb0f4d3e4a1bb48b2d8a80e3b9cb46cc0c6772a9bd73d7aeb5c75cf0ec
bountifulbaubles/models/item/flaregun.json | df8913a259199b278a835ff212b4579702a03fd848afd625100f25702ad07e28
treasure2/models/block/proximity_spawner.json | 5e2fb8bee369b2254fb5f3bc6de2c2d000b699035da5ad165865f4678f6952d0
serenetweaks/textures/blocks/branches.png | e04b50752b169f7bc43217d73311c4be7bae73c48334aed1371e45542e99ba4b
serenetweaks/models/block/branchescenter.json | 0ff4e0b6f1a9ef61b54193d7c4e7139414cf6de9032695142125da30639e7a20
serenetweaks/models/block/brancheslong.json | a794569ef28093d617def46e7f20bd0516e3fb0646003ec92cdbc42a9e1f2ecb
serenetweaks/models/block/branchesmedium.json | 69eefc66f63190ed4628983d751f9ef52304136a36d542f318f33bd6b3f4fc99
serenetweaks/models/block/branchesshort.json | 6c364531f68b84e2e6b764ca1fb2f0a18bead95428299618c90664ac099bc8e3

verification.json records source JAR entries and hashes for every file.
inventory.json and resources-before.json retain the original evidence.
