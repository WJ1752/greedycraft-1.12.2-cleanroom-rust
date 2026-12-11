# BetterFoliage transformer target cache (Wave 3, deliverable 4)

Applied to the current unsigned instance/game/mods/BetterFoliage-MC1.12-2.3.2.jar.
No Minecraft launch, commit, push, or other mod JAR modification was performed.

## Implementation and inspection

The installed Transformer.transform returns null for null bytes, otherwise creates
an ASM ClassNode/ClassReader before testing any registered method. Its class
selection is exactly transformedName == methodRef.parentClass.name (javap offsets
146–160). This version's ClassRef has one final name field, not separate
MCP/SRG/obfuscated class fields. MethodRef has MCP/SRG **method** names.
ClassRefArray and ClassRefPrimitive inherit the final class name getter.

BetterFoliageTransformer extends Transformer, inherits transform, and registers
nine method transformations through transformMethod in setupClient. Its targets
are WorldClient, Block, StateImplementation, ModelLoader, RenderChunk,
BlockModelRenderer$AmbientOcclusionFace, and OptiFine SVertexBuilder. No subclass
override of the transform dispatch needs patching. Full javap output is retained in
the ignored .work/inspection.txt and .work/refs.txt.

The minimal ASM edit adds a private final cache initialized by the existing
constructor, invalidates it in setMethodTransformers, and inserts a return guard
before the original method body. The original body and matching/rewriting logic
remain in place. The helper uses public Pair, MethodRef, and ClassRef getters;
it never accesses their private fields or invokes an ASM parser. The target set
includes the literal class name and both dotted and slash forms. Either input name
can force the original path, so inconsistent names cannot hide a registered target.

The cache rebuilds on list replacement or size changes. It also compares entry
identities to handle same-size replacements/reorders through the public mutable
list getter. Invalid/empty/null class names, invalid/short classfile headers and
class versions outside the original Java 8 environment retain the original path.
Null bytes still return null immediately. Retaining aliases only widens the slow
path; it does not change the original class-name matching rules.

## Reproduce

From the repository root, with Python and the APPDATA JDK 25 installed:

    python patches/betterfoliage-transformer-fastpath/build-test-apply.py --source patches/betterfoliage-transformer-fastpath/.work/before.jar

On an unpatched current target, use --apply to install only after all checks pass.
The builder refuses to overwrite a target that differs from its saved baseline.
The before JAR, candidate, corpus, extracted targets, class files, javac argument
files and logs stay under ignored .work/. It uses existing ASM 9.10.1,
patches/JeiFoamPatchIO.java, and the established raw ZIP copier in
patches/fml-transformer-fastpath/build.py without editing these shared files.
Injected runtime code is compiled with --release 8; the pre-existing Kotlin
Transformer retains its original classfile version. Builder/verifier code uses
--release 21 under JDK 25.

## Accepted results

- 7,368 real classes from installed Minecraft and nine production mod JARs.
- Five actual Minecraft target classes extracted directly from installed
  1.12.2.jar, resolving obfuscated entries using installed Cleanroom mappings.
- 25 target/alias/misnamed-byte checks, 10 null/name/header checks and three cache
  mutation checks; **zero mismatches**. Each isolated implementation executed
  15 matching method callbacks that inserted a NOP into real target methods.
- One accepted timed corpus pass per implementation after 300 warm-up calls:
  original **250.1194 ms**, patched **5.8892 ms**, **42.4709x** speedup.
- ASM BasicVerifier passed for both emitted classes; isolated original/patched
  runtime loading and execution passed JVM -Xverify:all, including field access.
- Exactly mods/octarinecore/metaprog/Transformer.class changed and
  mods/octarinecore/metaprog/BetterFoliageFastPath.class was added.
  All **501** unrelated entries preserve their uncompressed content and raw local
  ZIP records byte-for-byte. ZIP CRC verification passed.

Machine-readable exact measurements and hashes are in results.json and
verification.json. Initial verifier setup issues (the inner target constructor
requires an outer-instance parameter, and the original Kotlin class predates
Java 8) were corrected before acceptance and before installation.

## Scope and limitations

The differential harness instantiates the real base Transformer and real
MethodRef/ClassRef objects in isolated loaders. It uses simple observable
callbacks on actual methods in all five vanilla target classes; it does not
initialize BetterFoliage's game-dependent hook bodies, Forge ModelLoader or
OptiFine SVertexBuilder. The game was never started. Timing is an in-process
transformer microbenchmark, not a measured startup/JFR improvement.

The guard assumes otherwise well-formed classfiles supplied by LaunchWrapper.
It preserves the tested null, malformed-name, short/bad-header and unsupported
version cases, but does not duplicate ASM's validation for arbitrary corruption
inside an otherwise valid-looking classfile. Concurrent unsynchronized mutation
of the public registration list remains outside the original list's thread-safety
contract.
