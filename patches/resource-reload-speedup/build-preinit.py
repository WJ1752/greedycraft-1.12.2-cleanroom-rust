"""Overlay the exact installed baseline; never recompile its protected classes."""
import hashlib
import io
import json
import os
from pathlib import Path
import struct
import zipfile
import build

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
TARGET = ROOT / "instance/game/mods/gc112-resource-fastpath-1.0.jar"
EXPECTED = "908d0afe9bc9673c4588ae3d9053f4b3f16ba37f2ff1631068273abf687a6d0d"
baseline = TARGET.read_bytes()
assert hashlib.sha256(baseline).hexdigest() == EXPECTED, "Installed baseline changed"
backup = HERE / "preinit/baseline.jar"
backup.write_bytes(baseline)
classes = HERE / ".build/preinit-runtime"
tests = HERE / ".build/preinit-tests"
build.compile_java(classes, sorted((HERE / "src").rglob("Preinit*.java")),
                   [backup, *build.ASM, build.FOUNDATION, build.CLEANROOM])
build.compile_java(tests, [HERE / "tests/PreinitReloadVerifier.java",
    HERE / "tests/preinit/alexiil/mc/mod/load/render/MinecraftDisplayerRenderer.java"],
    [classes, *build.ASM, build.FOUNDATION, build.CLEANROOM])
libs = ROOT / "instance/libraries"
unsigned = HERE / ".build/preinit-minecraft.jar"
with zipfile.ZipFile(ROOT / "instance/versions/1.12.2/1.12.2.jar") as source, zipfile.ZipFile(unsigned, "w") as dest:
    for name in source.namelist():
        if not name.startswith("META-INF/"):
            dest.writestr(name, source.read(name))
runtime = [tests, classes, backup, *build.ASM, build.FOUNDATION, build.CLEANROOM,
    unsigned]
for glob in ("com/google/guava/guava/33*/*.jar", "com/google/code/gson/gson/*/*.jar",
             "org/apache/commons/commons-lang3/*/*.jar",
             "org/apache/logging/log4j/log4j-api/2.26*/*.jar",
             "org/apache/logging/log4j/log4j-core/2.26*/*.jar"):
    runtime.extend(libs.glob(glob))
config = HERE / "preinit/log4j2.xml"
config.write_text('<Configuration status="OFF"><Appenders/><Loggers><Root level="off"/></Loggers></Configuration>')
result = build.run([build.jdk_tool("java"), "-Xverify:all", "-ea",
    "-Dlog4j.configurationFile=" + str(config), "-cp",
    build.classpath(runtime), "PreinitReloadVerifier", ROOT], HERE / "preinit/test-results.txt")
with zipfile.ZipFile(io.BytesIO(baseline)) as jar:
    entries = {name: jar.read(name) for name in jar.namelist()}
protected = {name: hashlib.sha256(data).hexdigest() for name, data in entries.items()
             if name.endswith(".class")}
manifest = entries["META-INF/MANIFEST.MF"].replace(
    b"FMLCorePlugin: greedycraft.resourcefastpath.ResourceFastpathPlugin",
    b"FMLCorePlugin: greedycraft.resourcefastpath.PreinitReloadPlugin")
assert manifest != entries["META-INF/MANIFEST.MF"]
entries["META-INF/MANIFEST.MF"] = manifest
for path in classes.rglob("*.class"):
    data = path.read_bytes()
    assert struct.unpack_from(">H", data, 6)[0] == 52
    name = path.relative_to(classes).as_posix()
    assert name not in entries
    entries[name] = data
output = io.BytesIO()
with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED) as jar:
    for name, data in sorted(entries.items()):
        info = zipfile.ZipInfo(name, (2020, 1, 1, 0, 0, 0))
        info.compress_type = zipfile.ZIP_DEFLATED
        jar.writestr(info, data)
candidate = output.getvalue()
with zipfile.ZipFile(io.BytesIO(candidate)) as jar:
    assert all(hashlib.sha256(jar.read(name)).hexdigest() == sha for name, sha in protected.items())
dist = HERE / "dist/gc112-resource-fastpath-1.0.jar"
dist.write_bytes(candidate)
assert TARGET.read_bytes() == baseline, "Concurrent installation detected"
TARGET.write_bytes(candidate)
sha = hashlib.sha256(TARGET.read_bytes()).hexdigest()
(HERE / "preinit/build-results.json").write_text(json.dumps(dict(
    baseline_sha256=EXPECTED, installed_sha256=sha, preserved_classes=protected,
    injected_class_version=52, tests=result.strip(), installed=True,
    estimated_seconds_saved="Unmeasured; only duplicate CLS broadcast removed; 10-15s unsupported"), indent=2))
print("Installed SHA-256", sha)
