# Wave 14-X1 acceptance — TransformedClassCache v4

Completed 2026-12-11 in one session, without subagents. All task writes are inside this patch directory, except atomic replacement of the specified Foundation JAR. Other mod/Cleanroom JARs were preserved. Commit/push was blocked because this environment denies creation of .git/index.lock; no commit or push occurred.

## Inspected behavior

- Cleanroom 0.7.16-alpha ASMTransformerWrapper.getWrapperName uses the StringConcatFactory recipe <parent class name> preceded by the literal prefix '$wrapper.'. Generated classes extend TransformerWrapper and implement protected getParentClass()/getCoreMod(). No alternative wrapper prefix is generated. String normalization suffices; no reflection or object unwrapping is needed. See v4-inspect-wrapper-verbose.txt and v4-inspect-ASMTransformerWrapper*.txt.
- ActualClassLoader.findClass calls runTransformers with the untransformed resource name and transformed definition name. Its existing recording hook receives the requested name, transformed name, CodeSource, manifest, and final bytes, after successful definition. net.minecraft classes skip package-manifest setup, but still reach recording with a supported per-resource jar:file URL. No additional vanilla recording blocker was found. The explicit-transformer and Mixin exclusions are retained exactly.
- A playback edge case was found and fixed: v3 normalized per-resource CodeSource URLs to JAR roots and rebuilt resource paths from the requested name. This loses the original obfuscated resource path when the requested/transformed name differs. Each v4 entry now persists the original resource path, while retaining URL-table sharing and all v3 signer/timestamp serialization. Tests replay the same transformed vanilla class through both obfuscated and transformed aliases and compare exact CodeSource URLs.

## Changes

- VERSION=4 rejects old v1/v2/v3 headers and rebuilds cleanly.
- Retained all 15 existing pure names and added exactly the 18 requested names; only a single verified '$wrapper.' prefix is stripped. Mixin, EnderCore and unknown transformers remain excluded.
- The transformer loop runs inside TransformerDelegate.lambda$fillTransformerHolder$1, resolving IClassTransformer through its own loader. TransformedClassCache has no IClassTransformer import or transformer loop and receives only Object in checkPureTransformer. Its recording path counts every changed non-pure transformer, including those after the first rejection, using a recording-only concurrent map of AtomicInteger counters. Successful flushes log the five highest counts, with deterministic lexical tie ordering. Disabled caching and playback misses use the plain loop without transformer-name checks or counter allocation.
- ActualClassLoader is byte-identical. All 26 other TransformerDelegate methods and all 52 unrelated ZIP entries are byte-identical. W8 turbo classes, JarResourceIndex, PrefixMatcher, DirectZipClassReader and BetterFps FastMapping are preserved; BetterFps was read-only and its hash was checked across testing.

## Validation and installation

Command: python patches/foundation-classloader-turbo/build_classcache_v4.py --apply

One complete required validation round passed:

- ClassCacheTests: 262 checks, including a separate child URLClassLoader interface/delegate regression.
- TurboTests: 21,601 checks.
- Total: 21,863 checks.
- ASM BasicVerifier: 6 cache/integration classes, 135 methods; patched delegate 27 methods; turbo coverage 9 Foundation classes and 3 BetterFps classes.
- JDK 25.0.5.1, java -Xverify:all; helper --release 22, no preview/native-access flags; no dependency warnings.
- Signed-JAR certificates, optional timestamps, multiple signer sets, disableMmap, mapped/channel equivalence, concurrent reads and unmap fallback all passed.
- No real Minecraft startup or flamegraph was performed in this offline validation.

Hotfix input Foundation SHA-256: 2dca2a6f8e1021f083c1e6600f44e4d48b359ca32091603b8b0e92fcac5e5741

Installed Foundation SHA-256: 134b5d30b6b5bb11b9624dd0dc809adb459a5c1d2bca324968a23f55e0693f52

Installation used an exclusively created staging file inside this patch directory, fsync, same-filesystem validation, pre-install baseline hash checks, os.replace, and post-install SHA-256 verification. The original JAR is retained at classcache-build/v4/baseline-foundation.jar. Machine-readable results: classcache-v4-verification.json; full output: classcache-v4-test-results.txt.
