"""One focused Java-8 build/test round; optionally apply the verified single-entry JAR."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import struct
import subprocess
import sys
import zipfile

TASK = Path(__file__).resolve().parent
ROOT = TASK.parents[2]
WORK = TASK / ".work"
TARGET = ROOT / "instance/game/mods/foamfix-0.10.14-1.12.2.jar"
CONFIG = ROOT / "instance/game/config/foamfix.cfg"
ENTRY = "pl/asie/foamfix/client/ModelLoaderCleanup.class"
JDK = Path(os.environ["APPDATA"]) / "sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin"
FORGE = ROOT / "instance/libraries/com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar"
GUAVA = ROOT / "instance/libraries/com/google/guava/guava/21.0/guava-21.0.jar"


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def run(name, arguments):
    result = subprocess.run([str(arg) for arg in arguments], cwd=ROOT,
                            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
                            encoding="utf-8", errors="replace")
    (WORK / (name + ".log")).write_text(result.stdout, encoding="utf-8")
    require(result.returncode == 0, name + " failed:\n" + result.stdout)
    print(name + ": PASS", flush=True)
    return result.stdout


def java8_io_adapter():
    # Reuse the shared reader/writer/verifier without changing the shared source.
    # These mechanical syntax/API substitutions are the complete adapter.
    source = (ROOT / "patches/JeiFoamPatchIO.java").read_text(encoding="utf-8")
    substitutions = {
        "try (var input =": "try (java.io.InputStream input =",
        ".findFirst().orElseThrow();": ".findFirst().orElseThrow(() -> new java.util.NoSuchElementException());",
        "for (var insn :": "for (AbstractInsnNode insn :",
        "if (insn instanceof MethodInsnNode call && call.owner.equals(owner) && call.name.equals(name)) {":
            "if (insn instanceof MethodInsnNode) {\n                MethodInsnNode call = (MethodInsnNode) insn;\n                if (!call.owner.equals(owner) || !call.name.equals(name)) continue;",
    }
    for original, replacement in substitutions.items():
        require(source.count(original) == 1, "Shared reader/writer changed: " + original)
        source = source.replace(original, replacement)
    adapter = WORK / "JeiFoamPatchIO.java"
    adapter.write_text(source, encoding="utf-8")
    return adapter


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apply", action="store_true")
    args = parser.parse_args()
    WORK.mkdir(exist_ok=True)
    before, after = WORK / "before.jar", WORK / "patched.jar"
    if not before.exists():
        shutil.copyfile(TARGET, before)
        shutil.copyfile(CONFIG, WORK / "before.cfg")
    current_hash = digest(TARGET)
    previous = json.loads((TASK / "verification.json").read_text(encoding="utf-8")) if (TASK / "verification.json").exists() else {}
    require(current_hash in {digest(before), previous.get("patched_sha256")},
            "Concurrent/unrecognized target change; preserve the target and inspect baseline")
    with zipfile.ZipFile(before) as baseline:
        manifest = {"jar_sha256": digest(before), "config_sha256": digest(CONFIG),
                    "entries": [{"name": item.filename,
                                 "sha256": hashlib.sha256(baseline.read(item)).hexdigest(),
                                 "size": item.file_size} for item in baseline.infolist()]}
    (TASK / "baseline-entries.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    tools, stubs, classes = (WORK / name for name in ("tools", "stubs", "classes"))
    for directory in (tools, stubs, classes):
        directory.mkdir(exist_ok=True)
    asm = sorted((ROOT / "instance/libraries/org/ow2/asm").glob("*/9.10.1/*.jar"))
    require(len(asm) >= 4, "Installed ASM 9.10.1 missing")
    cp = os.pathsep.join(map(str, asm))
    run("compile-stubs-release8", [JDK / "javac.exe", "--release", "8", "-d", stubs]
        + sorted((TASK / "test-stubs").rglob("*.java")))
    run("compile-tools-release8", [JDK / "javac.exe", "--release", "8", "-cp", cp, "-d", tools,
        java8_io_adapter(), TASK / "PatchModelLoaderCleanup.java",
        TASK / "VerifyModelLoaderCleanup.java", TASK / "SizeAgent.java"])
    tool_cp = cp + os.pathsep + str(tools)
    run("patch", [JDK / "java.exe", "-Xverify:all", "-cp", tool_cp,
        "PatchModelLoaderCleanup", before, classes])
    run("raw-zip-entry-audit", [sys.executable, TASK / "package_patch.py", before, classes / ENTRY, after, WORK / "entry-audit.json"])
    versions = {}
    for directory in (tools, stubs, classes):
        for path in sorted(directory.rglob("*.class")):
            major = struct.unpack_from(">H", path.read_bytes(), 6)[0]
            require(major == 52, "Generated class is not version 52: " + str(path))
            versions[str(path.relative_to(WORK)).replace("\\", "/")] = major
    (TASK / "class-versions.json").write_text(json.dumps(versions, indent=2) + "\n", encoding="utf-8")
    agent = WORK / "size-agent.jar"
    with zipfile.ZipFile(agent, "w", zipfile.ZIP_DEFLATED) as jar:
        jar.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\r\nPremain-Class: SizeAgent\r\n\r\n")
        jar.write(tools / "SizeAgent.class", "SizeAgent.class")
    log = run("focused-lifecycle", [JDK / "java.exe", "-Xms64m", "-Xmx256m", "-Xverify:all",
        "--add-opens=java.base/java.util=ALL-UNNAMED", "-javaagent:" + str(agent), "-cp", tool_cp,
        "VerifyModelLoaderCleanup", before, after, TASK / "results.json", stubs, FORGE, GUAVA])
    (TASK / "focused-lifecycle.log").write_text(log, encoding="utf-8")
    run("after-javap", [JDK / "javap.exe", "-c", "-p", "-classpath", after,
        "pl.asie.foamfix.client.ModelLoaderCleanup"])
    verification = json.loads((WORK / "entry-audit.json").read_text(encoding="utf-8"))
    verification.update({"tests_passed": True, "applied": False,
                         "all_generated_class_major_versions": 52,
                         "generated_class_count": len(versions),
                         "config_sha256": digest(CONFIG),
                         "config_unchanged": digest(CONFIG) == digest(WORK / "before.cfg"),
                         "game_launched": False})
    require(verification["config_unchanged"], "Config changed concurrently")
    if args.apply:
        require(digest(TARGET) == current_hash, "Concurrent target change; refusing overwrite")
        shutil.copyfile(after, TARGET)
        require(digest(TARGET) == verification["patched_sha256"], "Applied hash mismatch")
        verification["applied"] = True
    (TASK / "verification.json").write_text(json.dumps(verification, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(verification, indent=2))


if __name__ == "__main__":
    main()
