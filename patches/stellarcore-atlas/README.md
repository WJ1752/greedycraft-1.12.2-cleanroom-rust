# Portable startup layouts and model snapshots

The atlas helper validates every active sprite name, dimensions, rotation and scale before using the embedded layout. It also checks the active texture size limits and mipmap level. A mismatch falls through to the normal StellarCore stitcher. The embedded layout contains positions. Texture pixels still come from the active resource packs.

The portable model fingerprint patch reuses StellarCore's tracked models, blockstates and armatures and its existing snapshot reader and writer. Directory resources use their relative path, byte length and CRC32 content checksum. Archive resources keep their existing entry names, lengths and CRC32 checksums. File modification times and absolute paths no longer affect directory fingerprints. A version marker invalidates snapshots made by the old timestamp algorithm.

Packs containing no tracked model resources contribute no name or ordinal. This lets the QA JAR use the same model snapshots as the 514 production mods, including when the probe is recompiled. The sequence of contributing pack names and content still captures model override order.

## Rebuild the fingerprint patch

Start with the existing atlas-patched StellarCore JAR. Use the installed ASM libraries and the compile-client SRG reference produced by `benchmarks/mixed-factory/run.py --build-only`. Run the following from the repository root, substituting the full local paths.

```powershell
python patches/stellarcore-atlas/build-portable-models.py --input instance/game/mods/StellarCore-1.6.11.jar --output StellarCore-portable.jar --reference <build>/compile-client-srg.jar --jdk <jdk-25>
```

The builder runs the existing `JeiFoamPatchIO` ASM verifier and compiles the runtime helper for Java 8 bytecode. It preserves all atlas classes and resources. Applying the same patch twice fails.

## Regenerate release snapshots

Install the patched JAR in an isolated copy of the complete pack and complete one normal client startup. StellarCore writes the model and blockstate snapshots under `instance/game/config`, with the new content fingerprint in their filenames. Copy both newly generated snapshot files back into the release template after verifying the startup log loaded all 7,524 block models and 14,459 item models and reached the menu. Remove the superseded model and blockstate snapshots from the template. Keep the snapshot file bytes unchanged. Subsequent launches and fresh extractions must report loading those snapshots.

The release packager exports committed files, checks the embedded atlas layout and portable fingerprint helper, enforces 514 top-level production mod JARs, and removes local stitcher caches. Commit the validated new snapshot pair before packaging. The benchmark probe belongs only in the isolated test copy.
