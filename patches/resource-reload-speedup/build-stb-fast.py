"""Build, verify and overlay the STB/resource-index additions onto the installed coremod."""
import hashlib
import io
import json
import struct
import zipfile
import os
from pathlib import Path
import build
import sys
assert "--apply" in sys.argv, "Use --apply for verified atomic installation"

HERE = Path(__file__).resolve().parent
BUILD = HERE / ".build"
ROOT = HERE.parents[1]
TARGET = ROOT / "instance/game/mods/gc112-resource-fastpath-1.0.jar"
EXPECTED = "dff15af147dace4ac79c7d98ae0690d517616a000e7311968c0085a653e6d7c2"
LWJGL = ROOT / "instance/libraries/org/lwjgl/lwjgl/3.4.3/lwjgl-3.4.3.jar"
STB = ROOT / "instance/libraries/org/lwjgl/lwjgl-stb/3.4.3/lwjgl-stb-3.4.3.jar"

baseline = TARGET.read_bytes()
target_before = hashlib.sha256(baseline).hexdigest()
untouched_jars = {path: hashlib.sha256(path.read_bytes()).hexdigest()
                  for path in [build.FOUNDATION, build.CLEANROOM, *sorted(TARGET.parent.glob("*.jar"))]
                  if path != TARGET}
baseline_zip = zipfile.ZipFile(io.BytesIO(baseline))
entries = {name: baseline_zip.read(name) for name in baseline_zip.namelist()}
result_path = HERE / "stb-fast/build-results.json"
previous = json.loads(result_path.read_text(encoding="utf-8"))
assert target_before in (EXPECTED, previous["installed_sha256"]), "Installed baseline changed"
protected = previous["preserved_classes"]
for name, digest in protected.items(): assert hashlib.sha256(entries[name]).hexdigest() == digest
entries = {name: data for name, data in entries.items() if not name.endswith(".class") or name in protected}
baseline_sha = EXPECTED
assert len(protected) == 8, "Expected exactly eight protected baseline classes"
BUILD.mkdir(parents=True, exist_ok=True)
(BUILD / ("wave14-input-" + target_before + ".jar")).write_bytes(baseline)
manifest = entries["META-INF/MANIFEST.MF"]
old = b"FMLCorePlugin: greedycraft.resourcefastpath.PreinitReloadPlugin"
new = b"FMLCorePlugin: greedycraft.resourcefastpath.ResourceFastpathBridgePlugin"
if old in manifest:
    entries["META-INF/MANIFEST.MF"] = manifest.replace(old, new)
else:
    assert new in manifest
classes = HERE / ".build/stb-fast-runtime"
for stale in classes.rglob("*.class"): stale.unlink()
build.compile_java(classes, sorted((HERE / "src").rglob("*.java")),
                   [*build.ASM, build.FOUNDATION, build.CLEANROOM, LWJGL, STB])
for path in classes.rglob("*.class"):
    name = path.relative_to(classes).as_posix()
    if name in entries:
        assert hashlib.sha256(entries[name]).hexdigest() == protected[name], "Protected class collision: " + name
        continue
    data = path.read_bytes()
    assert struct.unpack_from(">H", data, 6)[0] == 52, "Not Java 8 bytecode: " + name
    entries[name] = data
candidate_bytes = io.BytesIO()
with zipfile.ZipFile(candidate_bytes, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as jar:
    for name, data in sorted(entries.items()):
        info = zipfile.ZipInfo(name, (2020, 1, 1, 0, 0, 0)); info.compress_type = zipfile.ZIP_DEFLATED
        info.create_system = 0; info.external_attr = 0x20; jar.writestr(info, data)
candidate = candidate_bytes.getvalue()
with zipfile.ZipFile(io.BytesIO(candidate)) as jar:
    for name, digest in protected.items(): assert hashlib.sha256(jar.read(name)).hexdigest() == digest
dist = HERE / "dist/gc112-resource-fastpath-1.0.jar"; dist.parent.mkdir(parents=True, exist_ok=True); dist.write_bytes(candidate)
test_classes = HERE / ".build/stb-fast-tests"
log_dir = HERE / "stb-fast"; log_dir.mkdir(parents=True, exist_ok=True)
build.compile_java(test_classes, [HERE / "tests/ResourceFastpathVerifier.java"],
                   [classes, *build.ASM, build.FOUNDATION, build.CLEANROOM, LWJGL, STB])
runtime = [test_classes, dist, *build.ASM, build.FOUNDATION, build.CLEANROOM, LWJGL, STB,
           ROOT / "instance/versions/1.12.2/1.12.2.jar"]
for path in (ROOT / "instance/game/mods/base-1.12.2-3.13.0.jar",
             ROOT / "instance/game/mods/ResourceLoader-MC1.12.1-1.5.3.jar"):
    runtime.append(path)
for pattern in ("[Qq]uark*.jar", "llibrary*.jar"):
    matches = sorted((ROOT / "instance/game/mods").glob(pattern))
    assert len(matches) == 1, "Expected one mod for " + pattern
    runtime.extend(matches)
for pattern in ("com/google/guava/guava/33*/*.jar", "com/google/code/gson/gson/*/*.jar",
                "commons-io/commons-io/*/*.jar", "org/apache/commons/commons-lang3/*/*.jar"):
    runtime.extend((ROOT / "instance/libraries").glob(pattern))
test_output = build.run([build.jdk_tool("java"), "-Xverify:all", "-ea", "--enable-native-access=ALL-UNNAMED",
    "-Djava.library.path=instance/natives", "-cp", build.classpath(runtime),
    "ResourceFastpathVerifier", ROOT], log_dir / "test-results.txt")
existing_tests = BUILD / "stb-fast-existing-tests"
build.compile_java(existing_tests, [HERE / "tests/PreinitReloadVerifier.java",
    HERE / "tests/preinit/alexiil/mc/mod/load/render/MinecraftDisplayerRenderer.java"],
    [classes, *build.ASM, build.FOUNDATION, build.CLEANROOM])
source_mc = ROOT / "instance/versions/1.12.2/1.12.2.jar"
unsigned_mc = BUILD / "stb-fast-unsigned-minecraft.jar"
with zipfile.ZipFile(source_mc) as source, zipfile.ZipFile(unsigned_mc, "w", zipfile.ZIP_DEFLATED) as dest:
    for name in source.namelist():
        if not name.startswith("META-INF/"): dest.writestr(name, source.read(name))
test_root = BUILD / "stb-fast-verifier-root"
test_mc = test_root / "instance/versions/1.12.2/1.12.2.jar"
test_mc.parent.mkdir(parents=True, exist_ok=True); test_mc.write_bytes(unsigned_mc.read_bytes())
existing_runtime = [existing_tests, dist, *build.ASM, build.FOUNDATION, build.CLEANROOM, unsigned_mc]
for pattern in ("com/google/guava/guava/33*/*.jar", "com/google/code/gson/gson/*/*.jar",
                "org/apache/commons/commons-lang3/*/*.jar", "org/apache/logging/log4j/log4j-api/2.26*/*.jar",
                "org/apache/logging/log4j/log4j-core/2.26*/*.jar"):
    existing_runtime.extend((ROOT / "instance/libraries").glob(pattern))
log4j = BUILD / "stb-fast-log4j2.xml"
log4j.write_text('<Configuration status="OFF"><Appenders/><Loggers><Root level="off"/></Loggers></Configuration>')
existing_output = build.run([build.jdk_tool("java"), "-Xverify:all", "-ea",
    "-Dlog4j.configurationFile=" + str(log4j), "-cp", build.classpath(existing_runtime),
    "PreinitReloadVerifier", test_root], log_dir / "existing-verifier-results.txt")
startup_tests = BUILD / "startup-snapshot-tests"
build.compile_java(startup_tests, sorted((HERE / "tests/startup").rglob("*.java")),
                   [dist, build.CLEANROOM])
startup_output = build.run([build.jdk_tool("java"), "-Xverify:all", "-ea", "-cp",
    build.classpath([startup_tests, dist, build.CLEANROOM]), "StartupSnapshotVerifier", ROOT],
    log_dir / "startup-verifier-results.txt")
optimization_output = build.run([build.jdk_tool("java"), "-Xverify:all", "-ea", "-cp",
    build.classpath([startup_tests, dist, build.CLEANROOM]), "StartupOptimizationVerifier"],
    log_dir / "optimization-verifier-results.txt")
wave14_tests = BUILD / "wave14-tests"
build.compile_java(wave14_tests, sorted((HERE / "tests/wave14").rglob("*.java")),
                   [dist, *build.ASM, build.FOUNDATION, build.CLEANROOM])
wave14_runtime = [wave14_tests, dist, *build.ASM, build.FOUNDATION, build.CLEANROOM, unsigned_mc]
for pattern in ("com/google/guava/guava/33*/*.jar", "it/unimi/dsi/fastutil/*/*.jar",
                "org/apache/logging/log4j/log4j-api/2.26*/*.jar", "org/apache/logging/log4j/log4j-core/2.26*/*.jar",
                "org/apache/commons/commons-lang3/*/*.jar", "commons-io/commons-io/*/*.jar",
                "com/google/code/gson/gson/*/*.jar"):
    wave14_runtime.extend((ROOT / "instance/libraries").glob(pattern))
wave14_runtime.extend((ROOT / "instance/game/mods").glob("*OptiFine*.jar"))
wave14_output = build.run([build.jdk_tool("java"), "-Xverify:all", "-ea",
    "-Dlog4j.configurationFile=" + str(log4j), "-cp", build.classpath(wave14_runtime),
    "Wave14Verifier", ROOT, HERE], log_dir / "wave14-verifier-results.txt")
wave15_tests = BUILD / "wave15-tests"
build.compile_java(wave15_tests, sorted((HERE / "tests/wave15").rglob("*.java")),
                   [wave14_tests, startup_tests, dist, *build.ASM, build.FOUNDATION, build.CLEANROOM])
wave15_output = build.run([build.jdk_tool("java"), "-Xverify:all", "-ea",
    "-Dlog4j.configurationFile=" + str(log4j), "-cp",
    build.classpath([wave15_tests, startup_tests, *wave14_runtime]),
    "StartupCompleteVerifier", ROOT, HERE], log_dir / "wave15-verifier-results.txt")
wave16_tests = BUILD / "wave16-tests"
build.compile_java(wave16_tests, [HERE / "tests/wave16/Wave16Verifier.java"],
                   [dist, *build.ASM, build.FOUNDATION, build.CLEANROOM])
wave16_output = build.run([build.jdk_tool("java"), "-Xverify:all", "-ea", "-cp",
    build.classpath([wave16_tests, *wave14_runtime]), "Wave16Verifier", ROOT], log_dir / "wave16-verifier-results.txt")
wave17_tests = BUILD / "wave17-tests"
build.compile_java(wave17_tests, [HERE / "tests/wave17/Wave17Verifier.java"],
                   [dist, *build.ASM, build.FOUNDATION, build.CLEANROOM, LWJGL, STB])
wave17_output = build.run([build.jdk_tool("java"), "-Xverify:all", "-ea", "--enable-native-access=ALL-UNNAMED",
    "-Djava.library.path=" + str(ROOT / "instance/natives"), "-cp",
    build.classpath([wave17_tests, LWJGL, STB, *wave14_runtime]), "Wave17Verifier", ROOT, HERE], log_dir / "wave17-verifier-results.txt")
wave20_tests = BUILD / "wave20-tests"
stellarcore = ROOT / "instance/game/mods/StellarCore-1.6.11.jar"
build.compile_java(wave20_tests, [HERE / "stb-fast/Wave20Verifier.java"],
                   [dist, *build.ASM, build.FOUNDATION, build.CLEANROOM])
wave20_output = build.run([build.jdk_tool("java"), "-Xverify:all", "-ea", "-cp",
    build.classpath([wave20_tests, stellarcore, *wave14_runtime]), "Wave20Verifier", ROOT],
    log_dir / "wave20-verifier-results.txt")
assert TARGET.read_bytes() == baseline, "Concurrent target modification"
with zipfile.ZipFile(dist) as jar:
    for name, digest in protected.items():
        assert jar.read(name) == baseline_zip.read(name), "Protected class changed: " + name
    for name in jar.namelist():
        if name.endswith(".class"):
            assert struct.unpack_from(">H", jar.read(name), 6)[0] == 52, name
for path, digest in untouched_jars.items():
    assert hashlib.sha256(path.read_bytes()).hexdigest() == digest, "Out-of-scope JAR changed: " + str(path)
(log_dir / "wave14-jar-integrity.json").write_text(json.dumps(
    {str(path.relative_to(ROOT)): digest for path, digest in untouched_jars.items()}, indent=2) + "\n", encoding="utf-8")
assert TARGET.read_bytes() == baseline, "Concurrent target modification"
temporary = HERE / "dist/gc112-resource-fastpath-1.0.jar.verified.tmp"
try:
    with temporary.open("wb") as output:
        output.write(candidate); output.flush(); os.fsync(output.fileno())
    assert temporary.read_bytes() == candidate
    os.replace(temporary, TARGET)
finally:
    if temporary.exists(): temporary.unlink()
installed_sha = hashlib.sha256(TARGET.read_bytes()).hexdigest()
assert TARGET.read_bytes() == candidate
result = {"baseline_sha256": baseline_sha, "input_sha256": target_before, "installed_sha256": installed_sha,
          "preserved_classes": protected, "injected_class_version": 52,
          "untouched_jar_count": len(untouched_jars),
          "verification": (test_output.strip() + "\n" + existing_output.strip() + "\n" + startup_output.strip()
                           + "\n" + optimization_output.strip() + "\n" + wave14_output.strip()
                           + "\n" + wave15_output.strip() + "\n" + wave16_output.strip() + "\n" + wave17_output.strip() + "\n" + wave20_output.strip()), "installed": True}
(HERE / "stb-fast/build-results.json").parent.mkdir(parents=True, exist_ok=True)
(HERE / "stb-fast/build-results.json").write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
print("Installed SHA-256", installed_sha)
