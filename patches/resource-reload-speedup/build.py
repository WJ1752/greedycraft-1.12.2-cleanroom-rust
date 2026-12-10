"""Offline Java 8 micro-coremod build; verified installation is opt-in."""
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import re
import shutil
import struct
import subprocess
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
BUILD = HERE / ".build"
DIST = HERE / "dist"
LIB = ROOT / "instance/libraries"
ASM = [LIB / "org/ow2/asm" / part / "9.10.1" / (part + "-9.10.1.jar")
       for part in ("asm", "asm-tree", "asm-commons", "asm-util", "asm-analysis")]
CLEANROOM = LIB / "com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar"
FOUNDATION = LIB / "top/outlands/foundation/0.22.2/foundation-0.22.2.jar"
JAVA25 = (Path(os.environ.get("APPDATA", "")) /
          "sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon")


def jdk_tool(name):
    candidates = []
    if os.environ.get("GC112_JDK"):
        candidates.append(Path(os.environ["GC112_JDK"]) / "bin" / (name + ".exe"))
    candidates += [JAVA25 / "bin" / (name + ".exe")]
    located = shutil.which(name)
    if located:
        candidates.append(Path(located))
    return next(path for path in candidates if path.is_file())


def classpath(paths):
    return os.pathsep.join(str(path) for path in paths)


def run(command, log=None):
    result = subprocess.run([str(value) for value in command], cwd=ROOT, capture_output=True)
    output = (result.stdout + result.stderr).decode("utf-8", errors="replace").replace("\r\n", "\n")
    if log:
        log.write_text(output, encoding="utf-8", newline="\n")
    if output:
        print(output, end="" if output.endswith("\n") else "\n", flush=True)
    if result.returncode:
        raise RuntimeError("Command failed: {} (exit {})".format(command[0], result.returncode))
    return output


def compile_java(destination, sources, dependencies):
    destination.mkdir(parents=True, exist_ok=True)
    run([jdk_tool("javac"), "--release", "8", "-encoding", "UTF-8", "-cp",
         classpath(dependencies), "-d", destination, *sources])


def archive(classes):
    entries = {str(path.relative_to(classes)).replace("\\", "/"): path.read_bytes()
               for path in classes.rglob("*.class")}
    for name, data in entries.items():
        if struct.unpack_from(">H", data, 6)[0] != 52:
            raise ValueError("Runtime class is not Java 8: " + name)
    entries["META-INF/MANIFEST.MF"] = (
        "Manifest-Version: 1.0\r\n"
        "FMLCorePlugin: greedycraft.resourcefastpath.ResourceFastpathPlugin\r\n"
        "FMLCorePluginContainsFMLMod: false\r\n"
        "Implementation-Title: GreedyCraft Resource Fastpath\r\n"
        "Implementation-Version: 1.0\r\n\r\n").encode("ascii")
    result = io.BytesIO()
    with zipfile.ZipFile(result, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as jar:
        for name, data in sorted(entries.items()):
            info = zipfile.ZipInfo(name, (2020, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            info.create_system = 0
            info.external_attr = 0x20
            jar.writestr(info, data)
    return result.getvalue()


def verify(classes, candidate):
    # Imports and generated corpus files are also local to this owned directory.
    import corpus
    corpus.main()
    tests = sorted((HERE / "tests").glob("*.java"))
    if not tests:
        raise RuntimeError("Offline tests have not been generated")
    test_classes = BUILD / "tests"
    compile_java(test_classes, tests, [classes, *ASM, FOUNDATION, CLEANROOM])
    runtime = [test_classes, classes, *ASM, FOUNDATION, CLEANROOM]
    output = run([jdk_tool("java"), "-Xverify:all", "-ea", "-cp", classpath(runtime),
                  "ResourceFastpathVerifier", ROOT, HERE], HERE / "test-results.txt")
    benchmark = run([jdk_tool("java"), "-Xverify:all", "-ea", "-cp", classpath(runtime),
                     "CorpusBenchmark", ROOT, HERE], HERE / "benchmark-results.txt")
    return {"tests": output.strip(), "benchmark": benchmark.strip()}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--verify", action="store_true")
    parser.add_argument("--apply", action="store_true")
    args = parser.parse_args()
    if args.apply and not args.verify:
        parser.error("--apply requires --verify")
    target = ROOT / "instance/game/mods/gc112-resource-fastpath-1.0.jar"
    target_before = target.read_bytes() if target.exists() else None
    BUILD.mkdir(exist_ok=True)
    DIST.mkdir(exist_ok=True)
    classes = BUILD / "runtime"
    compile_java(classes, sorted((HERE / "src").rglob("*.java")), [*ASM, FOUNDATION, CLEANROOM])
    data = archive(classes)
    assert archive(classes) == data, "Non-deterministic serialization"
    candidate = DIST / "gc112-resource-fastpath-1.0.jar"
    candidate.write_bytes(data)
    result = {"artifact": str(candidate.relative_to(ROOT)).replace("\\", "/"),
              "sha256": hashlib.sha256(data).hexdigest(), "bytes": len(data),
              "class_version": 52, "installed": False,
              "java": str(jdk_tool("java")),
              "source_sha256": {str(path.relative_to(HERE)).replace("\\", "/"):
                                hashlib.sha256(path.read_bytes()).hexdigest()
                                for path in sorted((HERE / "src").rglob("*.java"))}}
    if args.verify:
        result.update(verify(classes, candidate))
    if args.apply:
        speedups = [float(value) for value in re.findall(r"speedup=([0-9.]+)x", result["benchmark"])]
        assert len(speedups) == 3 and min(speedups) >= 1, "Benchmark gate failed; keep candidate for later integration"
        assert (target.read_bytes() if target.exists() else None) == target_before, "Concurrent target modification"
        target.write_bytes(data)
        assert target.read_bytes() == data
        result.update(installed=True, installed_path=str(target.relative_to(ROOT)).replace(chr(92), "/"))
    (HERE / "build-results.json").write_text(json.dumps(result, indent=2, ensure_ascii=False) + "\n",
                                              encoding="utf-8", newline="\n")
    print("Built", candidate, "SHA-256", result["sha256"])


if __name__ == "__main__":
    main()
