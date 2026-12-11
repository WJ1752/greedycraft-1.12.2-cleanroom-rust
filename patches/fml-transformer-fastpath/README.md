# FML transformer fast-path builder

Use Python 3.10+ and the installed JDK 25, running from the repository root.
The original input is available in Git commit
`48b1d1fd99ca66f9fc6f18fe68b8522507a32312`, at the production Cleanroom path;
its SHA-256 is `8bb9a177b01e2f9d90b8f768b9dbcb1987b799c87b37c4cf9644d5a022b99ff7`.
After installation, recover that baseline without touching the production file:

```powershell
@'
from pathlib import Path
import subprocess
p = Path('patches/fml-transformer-fastpath/.work/cleanroom-original.jar')
p.parent.mkdir(parents=True, exist_ok=True)
blob = '48b1d1fd99ca66f9fc6f18fe68b8522507a32312:instance/libraries/com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar'
p.write_bytes(subprocess.check_output(['git', 'show', blob]))
'@ | python -
```

```powershell
$jdk = Join-Path $env:APPDATA 'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon'
python patches/fml-transformer-fastpath/build.py `
  --input patches/fml-transformer-fastpath/.work/cleanroom-original.jar `
  --output patches/fml-transformer-fastpath/.work/cleanroom-candidate.jar `
  --jdk $jdk
```

`FastTransformerGuards.java` must already exist beside the builder. The builder compiles that helper and its nested classes with `--release 8` (major 52), and compiles `PatchFastTransformers.java` plus the existing `patches/JeiFoamPatchIO.java` with `--release 21`. It reuses the installed ASM libraries and the baseline plus installed runtime classpath; no downloads are needed. Each invocation keeps its classes, argument files, runtime classpath and `build-report.json` under `.work/build-*/`. The JSON printed on success includes candidate and class SHA-256 hashes.

The three input classes must match the SHA-256 pins in `PatchFastTransformers.java`, all major 69. Already patched or unknown transformer code is rejected. Rebuild from the pinned baseline each time; applying the patch twice is intentionally rejected. `--input` and `--output` must differ, and the builder refuses output anywhere inside `instance/`. It never replaces the production Cleanroom JAR.

Each class retains its original `transform(String, String, byte[])` as public `gc112$originalTransform(String, String, byte[])`. The original method attributes, including Code, exception tables and stack maps, are copied verbatim; only its method name index changes. The modified `transform` is appended after existing methods, preserving their relative order and the original constant pool. Build-time byte comparisons reject any change to the preserved method bodies, unrelated methods, fields or class attributes.

- Deobfuscation: the existing null and `shouldTransform(name)` checks run first. Immediately before the original `new ClassReader`, skip only when `!deobfuscatedEnvironment && !RECALC_FRAMES && canSkipDeobfuscation(bytes)`. `FORGE_FORCE_FRAME_RECALC=true` always retains the full original transformation.
- Event subscription: replace only the superclass loading and assignability expression with `isEventSuper(superName, this.getClass().getClassLoader())`. Keep the actual defining loader, null/name/Event-root exemptions, original `ClassNotFoundException` handling and visitor logic.
- Side stripping: replace the ISO-8859-1 String allocation and descriptor check with `sideUnchanged(bytes, SIDE)`. True returns the same byte array; false reaches the complete original ASM path.

The helper ABI is unchanged:

```java
public static boolean canSkipDeobfuscation(byte[] bytes);
public static boolean sideUnchanged(byte[] bytes, String side);
public static boolean isEventSuper(String superName, ClassLoader loader) throws ClassNotFoundException;
```

The emitter uses `ClassWriter(originalReader, COMPUTE_MAXS)`, keeps existing frames, and adds one explicit `F_SAME` at the deobfuscation fallback. No frame recomputation or Minecraft hierarchy loading is used. Every emitted transformer method passes ASM `BasicVerifier`; a separate `java -Xverify:all` invocation links all three transformer classes and the helper in an isolated runtime classloader without initializing them. This checks the JVM stack maps that `BasicVerifier` does not validate.

Unchanged ZIP entries retain their raw local records and compressed data. Existing entry order, metadata, extra fields and comments are checked; only the three target entry payloads change, followed by the helper classes with fixed 1980-01-01 timestamps. The builder publishes the candidate only after these checks succeed.

Run the standalone differential verifier against the separate candidate before installation:

```powershell
python patches/fml-transformer-fastpath/verify.py `
  --jdk $jdk `
  --jar patches/fml-transformer-fastpath/.work/cleanroom-candidate.jar `
  --baseline patches/fml-transformer-fastpath/.work/cleanroom-original.jar `
  --report patches/fml-transformer-fastpath/.work/verification-report.json
```

It creates independent baseline and patched FML worlds, initializes the real
production mappings and binary patches, scans every production mod for skip
rate, compares real classes from vanilla/OptiFine/major mods, and compares both
side values and Event ancestry behavior. No game entry point or mod initializer
is invoked. Event superclass resolution uses shells with the real superclass
edges, so assignability is tested without loading game code. Only the required
Cleanroom runtime namespaces bypass those shells; mod ancestors such as Fugue's
`com.cleanroommc.fugue.transformer.universal.RemapTransformer` are resolved from
the corpus in both worlds and have an explicit regression check.

The signature guard rejects the exact `!*` marker stripped by the pinned FML
remapper. Ordinary `*` wildcards may skip when all type and member checks prove
identity. Adversarial fixtures check ordinary and nested wildcards, a wildcard
containing a mapped class, and a signature that the original adapter actually
strips. The all-mod report also counts accepted inputs containing a UTF-8 `*`;
subtracting that count gives the former conservative guard's skip rate with
all other checks held equal, without another full corpus run.

The report records the actual denominators, timings and input hashes. The build
checks are structural; differential verification supplies correctness and
performance evidence. See [AUDIT.md](AUDIT.md) for the guard proof and
conservative fallback cases.
