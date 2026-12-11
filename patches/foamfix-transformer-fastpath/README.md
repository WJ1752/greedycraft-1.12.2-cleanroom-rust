# FoamFix global transformer fast skip

Run from the repository root with the configured JDK 25:

```powershell
./patches/foamfix-transformer-fastpath/build-test-apply.ps1 -Apply
```

Omit `-Apply` to build and test without replacing the mod. The first run saves the
current mod in ignored `build/original.jar`; reruns reject an independently changed
target, preventing replacement of newer patches with a stale baseline. No game
is launched. No Git operation is performed.

The patch tool uses the existing `patches/JeiFoamPatchIO.java` reader/writer and
ASM `BasicVerifier`. Only the injected runtime helper uses `--release 8`; the
development tools and test harness use JDK 25. The injected class major is 52.

## Complete global registration audit

Inspected the entire `FoamFixTransformer.init`, `Patchy.transform`, registration
methods, `TransformerHandler.add`, and all methods of `BlockPosPatch`,
`BlockPosPatch$BlockPosClassVisitor`, and `BlockPosPatch$BlockPosMethodVisitor`
with `javap -c -p` against the preexisting patched FoamFix 0.10.14 JAR.

| Handler type | Empty-target registrations | Transformer |
| --- | --- | --- |
| `byte[]` | 0 | None |
| `ClassNode` | 0 | None |
| `ClassVisitor` | 1 | `BlockPosPatch.patchOtherClass` (`blockPosPatch_v1`) |

The global registration is at original `init` offsets 412–422.
`BlockPosPatch.patchVec3i` has the single local target
`net.minecraft.util.math.Vec3i`. Despite the initial task hypothesis,
`fasterClassInheritanceMultiMap_v1` is local to `net.minecraft.world.chunk.Chunk`,
at offsets 443–477. The other constructor replacements are also local:
three model condition replacements target `Selector$Deserializer`, the hopper
replacement targets `BlockHopper`, and the atlas sprite replacement targets
`TextureAtlasSprite`. Every remaining `ClassNode` registration has an explicit
target; custom ghostbuster rules construct a one-element target array.

The global visitor matches only the deobfuscated internal class names
`net/minecraft/util/math/BlockPos$MutableBlockPos` and
`net/minecraft/util/math/Vec3i`. It changes Vec3i field visibility, removes mutable
fields/getters, and redirects field accesses on recognized mutable owners. It
recognizes both MCP field names `x/y/z` and SRG field names
`field_177997_b/field_177998_c/field_177996_d`, and MCP/SRG getters, but **no obfuscated
class-name equivalents**. There is no method-invocation rewrite in its method
visitor. Therefore `BlockPos` and `Vec3i` are sufficient initial ASCII markers.

Crucially, the visitor also adds arbitrary subclasses to its mutable-owner set.
The patch hooks that existing addition and records additional marker bytes when
a name contains neither initial marker. It encodes modified UTF-8 exactly as a
class-file constant pool does, including non-ASCII names. This covers subclass
field references and further descendants without requiring `BlockPos` in their
names. Each scan takes one volatile snapshot and allocates nothing.

The audited registration is replaced with a singleton reference to the same
original visitor factory. `Patchy` checks the live global map and the factory's
identity, as well as the exact original visitor handler class. Any unknown
global registration (byte array, node, or visitor), duplicate registration, or
replacement handler conservatively executes the original pipeline. Local rows
always execute that pipeline.

## Differential validation

The harness loads the real original/patched `FoamFixTransformer.init` in isolated
class loaders. A small configuration adapter reads the pack's actual
`instance/game/config/foamfix.cfg` and assigns every setting consumed by `init`
to the real `FoamFixConfig` instance. It also assigns packet compression, empty
custom rules, coremod status, and preserves the original hardcoded
`clCheapMinimumLighter=false`. This avoids running Forge/Minecraft initialization
or allowing config reload to write user configuration. Libraries are only read.

The corpus is all 3,310 vanilla 1.12.2 classes followed by production mod classes
in deterministic JAR order, stopping at 8,500 Java 8-or-older classes. Every
skipped class is compared with the original transform output after deterministic
ASM normalization (members, attributes, and instructions preserved). Non-skips
are compared the same way. Synthetic fixtures additionally cover arbitrary and
non-ASCII mutable subclass names and their subsequent field users. Three
unknown global transformer kinds are registered dynamically and verified to
execute. Existing JAR entries outside the three deliberately changed classes
are compared byte for byte, including Deduplicator and CreativeSearchReuse.

Measured once after a 256-class warmup. Times are the summed transform-only
wall-clock durations of one original and one patched call per corpus entry;
I/O and semantic normalization are excluded. This is a local harness benchmark,
not a Minecraft startup measurement. See `RESULTS.txt`.
