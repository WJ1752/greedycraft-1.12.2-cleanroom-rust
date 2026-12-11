# W6-1 zero-last-11-textures — 2026-12-10

Implemented and installed 11 exact missing PNG resources using the existing ResourceLoader pack. No Minecraft process was launched. Runtime menu/log acceptance remains for the integrating worker.

## Exact fixes

| Missing resource | Installed resource content |
| --- | --- |
| minecraft:textures/missingno.png | 16x16 missing-image checkerboard |
| minecraft:textures/models/pillar_base_d.png | Byte-identical BloodMagic pillar_base_d.png |
| fluiddrawers:textures/generated/framing/side.png | Transparent 16x16 dependency placeholder |
| minecraft:textures/.png | 16x16 missing-image checkerboard; verified working filename on NTFS |
| minecraft:textures/models/pillar_mid_d.png | Byte-identical BloodMagic pillar_mid_d.png |
| minecraft:textures/blocks/proximity_spawner.png | Byte-identical vanilla mob_spawner.png; Treasure2 ships no matching PNG |
| minecraft:textures/textures/atlas/blocks.png.png | 16x16 missing-image checkerboard for malformed dependency |
| minecraft:textures/blocks/untitled.png | Byte-identical SereneTweaks models/block/Untitled.png |
| fluiddrawers:textures/generated/framing/front.png | Transparent 16x16 dependency placeholder |
| bountifulbaubles:textures/items/flare_gun/particle.png | White radial alpha particle supporting color modulation |
| fluiddrawers:textures/generated/framing/trim.png | Transparent 16x16 dependency placeholder |

Each path is installed at instance/game/resources/<domain>/<path>. Sources, sizes, and SHA-256 values are recorded in w6-texture-resources.json. Reproduce resources with python -B patches/abyssalcraft-startup/w6-textures.py.

## Compatibility and preservation

Real NormalResourceLoader.func_110589_b and func_110590_a were executed against all 11 paths, and Java ImageIO decoded every PNG. This directly verifies the existing loading interface, including the dot-only basename. Existing model overrides are insufficient because the normal ResourceLoader supplies missing resources; the actual model JSON already exists in the vendor archive. The exact missing texture paths avoid model replacement and the SereneTweaks archive's uppercase Untitled.png mismatch.

FluidDrawers FramingTextureMapper.apply intercepts generated/framing/{front,side,trim} and returns three distinct sentinel sprite objects before delegating. These are bake-time identity markers, not dynamically generated disk textures. Tests execute the vendor mapper and confirm all three exact marker identities and ordinary sprite delegation. The transparent dependency PNGs cannot replace those marker objects or modify framing UV data. Existing W4 filtering and all vendor classes remain untouched.

No TextureMap ASM patch is introduced. The existing OptiRefine/StellarCore disassembly evidence includes an OptiRefine registerSprite wrapper. Leaving TextureMap bytecode unchanged avoids injecting another entry/return branch around these hooks. Malformed resource names receive checkerboard fallbacks instead.

Rebuilt using build.py --verify --apply. Candidate and installed JAR are byte-for-byte identical to the pre-W6 archive: all 9 entries and compressed records retained, zero changed/added entries. SHA-256:

270598676234289d4b48fa2d6330721859fa3abd8c68eaa742545e52e61e40be

Build installation now targets only the owned coremod JAR; BetterFps verification remains but installation cannot modify that unrelated mod.

## Verification

One complete existing verification round passed: startup 3703 assertions, optional lists 197, metadata/peripheral 227, config/book 273, W4 final sweep 234; existing Forge CFG and CraftTweaker grammar checks passed. The new test verifies actual resource reads and FluidDrawers behavior. A focused extension then checked every injected class without repeating the full suite.

All 8 injected classes target --release 8 (major 52), pass ASM BasicVerifier and load under JDK 25 -Xverify:all. The new verifier analyzed 72 methods across injected classes and real resource/mapper classes. Full output is in test-results.txt; raw archive preservation is in .build/jar-preservation.json.

No other mod JAR, scripts, benchmarks, or outside staging paths were written. No subagents were spawned. No commit or push was attempted: this worker's strict write isolation excludes Git metadata, and live acceptance is intentionally deferred.
