# W1-1 remapper safety audit

The audit uses the installed Cleanroom 0.7.16-alpha class files, including the
complete `FMLRemappingAdapter` and `StaticFixingMethodVisitor` disassemblies.
Original transformer classes remain major 69; the helper targets major 52.
No Minecraft entry point or game initialization is needed by these tests.

## Every transformation performed by the adapter

| Original behavior | Conservative guard |
| --- | --- |
| `visit` calls `mergeSuperMaps`, then ASM `ClassRemapper.visit` | Inspect every `CONSTANT_Class`, including the class header, superclasses, interfaces and each `$` prefix. |
| `map` maps an exact class name or recursively maps the enclosing `$` prefix | Exact byte comparison against all obfuscated classes; check enclosing prefixes separately. |
| ASM remaps descriptors, signatures, annotations, exceptions, frames, local variables, handles, method types, constant dynamics, nestmates, records and module class references | Inspect every UTF-8 descriptor/signature type plus class and name-and-type constants; unknown constant-pool tags return to FML. |
| `visitField` uses `mapMemberFieldName`, `mapDesc`, `mapSignature`, `mapValue` | Inspect declared fields even if no constant-pool field reference exists. All raw field names are conservative blockers. |
| Method declarations, instructions and handles use `mapMethodName` | Check raw method name + descriptor and name + mapped descriptor, including unreferenced declarations. A descriptor beginning with `(` selects the method table; field-name collisions cannot defeat this refinement. |
| FML lambda visitor uses the bootstrap SAM descriptor, rather than the invokedynamic call-site descriptor | Any invokedynamic name in the raw method-name union blocks skipping, regardless of its call-site descriptor. |
| `mapSignature` drops any signature containing `!*` | Any UTF-8 containing adjacent `!*` blocks skipping. Ordinary wildcard `*` is allowed when all other guards pass. Generic inner-class dot forms also block skipping. |
| `GETSTATIC` repairs a mapped Minecraft field whose object descriptor starts with `Lnet/minecraft/` | Any field reference with an already named Minecraft owner and Minecraft object descriptor blocks skipping. Obfuscated owner/type names are already covered by class mapping checks. |
| Optional frame recomputation | The patch disables the guard whenever the original `RECALC_FRAMES` flag is true. |

ASM's default annotation element, enum value, record component, package and
module names are identities. Referenced types still pass through descriptor
or class mapping. Hashes in the helper only select buckets; membership always
compares all bytes, so collisions cannot create false negatives.

## Exact wildcard signature guard

Narrowing the wildcard blocker from every `*` to adjacent `!*` is safe for the
pinned baseline `.work/cleanroom-original.jar`, SHA-256
`8bb9a177b01e2f9d90b8f768b9dbcb1987b799c87b37c4cf9644d5a022b99ff7`.
The supplied JDK's `javap -p -c` output for that JAR confirms the existing
`.work/FMLDeobfuscatingRemapper.javap.txt`: `mapSignature` checks for null at
offsets 0-1, loads the literal `!*` at offset 5, calls `String.contains` at
offset 8, and returns null at offsets 14-15 only when that exact substring is
present. Otherwise offsets 16-22 delegate to ASM's `Remapper.mapSignature`
with the original signature and `typeSignature` flag. There is no separate
rule for a lone `*`.

The existing `.work/Remapper.javap.txt` shows the delegated path uses
`SignatureReader`, `SignatureRemapper`, and `SignatureWriter`. In
`.work/SignatureRemapper.javap.txt`, the no-argument `visitTypeArgument()`
for an unbounded wildcard forwards directly to the signature writer; the
wildcard has no class name to remap. Thus valid signatures such as
`Ljava/util/List<*>;` and `Ljava/util/List<Ljava/util/List<*>;>;` remain
unchanged when their types are unmapped. Ordinary String constants also pass
through ASM's inherited `mapValue` unchanged, so a `*` in a literal alone
does not require transformation.

The UTF-8 scan still visits every byte after a wildcard. A mapped container
or nested/bounded argument still hits the existing `L...` class lookup,
including enclosing `$` prefixes. For example,
`Ljava/util/Map<*Ljava/util/List<Lobfuscated;>;>;` still blocks skipping when
`obfuscated` is a mapping key. Generic inner-class dot forms retain their
existing independent fallback. Member, invokedynamic, and static-field
guards also run independently; allowing `*` bypasses none of them.

The replacement condition checks the immediately preceding byte only when
`i > start`. In valid class-file modified UTF-8, `!` and `*` are single ASCII
bytes, so this matches FML's substring trigger within each constant without
reading across UTF-8 entries. It deliberately still rejects `!*` in any
UTF-8 constant, even if that constant is not a signature. The change adds no
allocation, parser, dependency, or API and preserves Java 8 compatibility.

Verifier coverage for this refinement should require fallback for exact
`!*` signature stripping and for a wildcard signature containing a mapped
class, accept ordinary and nested unmapped wildcard signatures, and compare
their semantics with the original transformer. An explicit assertion that
the original strips the `!*` signature pins the special behavior. Literal
`*` and nonadjacent `!`/`*` constants are useful boundary cases. Build and
differential verification are performed separately by the verifier owner;
this audit change records disassembly inspection, not a new verification run.

## Lazy hierarchy and declaration side effects

`findAndMergeSuperMaps` obtains missing parent bytes through
`com.cleanroommc.util.patch.ClassPatchManager.getPatchedResource`, reads their
superclass/interfaces and recursively calls `mergeSuperMaps`. It does not
require the parent to have gone through `transform` first.

`mapMemberFieldName` also records identity declaration mappings in raw field
maps. A skipped class has no declared or referenced field name in the entire
raw field-name union. Omitting those identity records cannot create a
nonidentity field mapping. Classes with any potentially remapped field name
continue through the complete original adapter. Existing public FML accessors
provide the initial mapping snapshots; an empty class table never enables
skipping. Immutable tables publish through a volatile reference, and scratch
buffers are confined to each thread, with a reentrancy fallback.

## Event and side guards

Event ancestry is cached per defining loader. Successful results are immutable
for a loader; failed loads are not cached, so subsequent URL additions can
resolve them. The original `ClassNotFoundException` behavior remains intact.
The seeded JDK ancestors cannot extend FML Event.

The side guard searches the raw bytes for the exact annotation descriptor and
opposite side token. If either is absent, no opposite-side annotation can be
decoded from a valid class file. When both are present, the original removal
and lambda cleanup code runs unchanged. Unknown sides also use the original.

Differential comparison uses semantic class events for skipped inputs because
the original ASM reader/writer reorders the constant pool and expands frames.
For inputs that take the original path, the resulting bytes must match exactly.
