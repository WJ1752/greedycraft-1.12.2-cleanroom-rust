#!/usr/bin/env python3
"""Pinned, offline, deterministic Foundation patch build and verification."""
import argparse
import copy
import hashlib
import json
import os
from pathlib import Path
import shutil
import struct
import subprocess
import sys
import zipfile

HERE = Path(__file__).resolve().parent
REPO = HERE.parent.parent
WORK = HERE / ".work"
TARGET = REPO / "instance/libraries/top/outlands/foundation/0.22.2/foundation-0.22.2.jar"
BASELINE_SHA256 = "c892cffeb5acdc78a178acae1f3f8ffd12b16f6a4b6cb4ef035ee9989c031449"
LOADER = "top/outlands/foundation/boot/ActualClassLoader.class"
CACHE = "top/outlands/foundation/boot/FileClassBytes.class"


def sha(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def run(args, name):
    print("RUN", name, flush=True)
    log = WORK / (name + ".log")
    with log.open("wb") as stream:
        result = subprocess.run([str(a) for a in args], cwd=REPO, stdout=stream, stderr=subprocess.STDOUT)
    output = log.read_text(encoding="utf-8", errors="replace")
    if output:
        print(output[-14000:], end="", flush=True)
    if result.returncode:
        raise RuntimeError(f"{name} failed ({result.returncode}); see {log}")


def class_methods(data):
    """Return raw method_info records, retaining constant-pool indices/attributes."""
    position = 8
    def u2():
        nonlocal position
        value = struct.unpack_from(">H", data, position)[0]
        position += 2
        return value
    count = u2()
    utf8 = {}
    index = 1
    while index < count:
        tag = data[position]
        position += 1
        if tag == 1:
            length = u2()
            utf8[index] = data[position:position + length].decode("utf-8", errors="replace")
            position += length
        elif tag in (3, 4, 9, 10, 11, 12, 17, 18): position += 4
        elif tag in (5, 6): position += 8; index += 1
        elif tag in (7, 8, 16, 19, 20): position += 2
        elif tag == 15: position += 3
        else: raise ValueError(f"unknown CP tag {tag}")
        index += 1
    position += 6
    interfaces = u2()
    position += 2 * interfaces
    codes = {}
    def member():
        nonlocal position
        start = position
        access, name, descriptor, attributes = u2(), u2(), u2(), u2()
        for _ in range(attributes):
            attribute = u2()
            length = struct.unpack_from(">I", data, position)[0]
            position += 4
            if utf8[attribute] == "Code":
                code_length = struct.unpack_from(">I", data, position + 4)[0]
                codes[(utf8[name], utf8[descriptor])] = data[position + 8:position + 8 + code_length]
            position += length
        return (utf8[name], utf8[descriptor]), data[start:position]
    for _ in range(u2()): member()
    methods = dict(member() for _ in range(u2()))
    return methods, codes


def preservation(baseline, candidate):
    with zipfile.ZipFile(baseline) as before, zipfile.ZipFile(candidate) as after:
        original = before.read(LOADER)
        patched = after.read(LOADER)
        assert struct.unpack_from(">H", original, 6)[0] == 69
        assert struct.unpack_from(">H", patched, 6)[0] == 69
        assert before.read(CACHE) == after.read(CACHE), "FileClassBytes changed"
        changed = {LOADER}
        for name in before.namelist():
            if name not in changed: assert before.read(name) == after.read(name), f"unrelated entry changed: {name}"
        (bm, bc), (am, ac) = class_methods(original), class_methods(patched)
        allowed = {("<init>", "([Ljava/net/URL;Ljava/lang/ClassLoader;)V"), ("addURL", "(Ljava/net/URL;)V")}
        preserved = []
        for key, value in bm.items():
            if key not in allowed:
                assert am[key] == value, f"original method_info changed: {key}"
                preserved.append(key[0] + key[1])
        ctor = ("<init>", "([Ljava/net/URL;Ljava/lang/ClassLoader;)V")
        assert bc[ctor][-1] == 177 and ac[ctor].startswith(bc[ctor][:-1]), "original constructor prefix/hook changed"
        helpers = [n for n in after.namelist() if n.startswith("top/outlands/foundation/boot/JarResourceIndex") and n.endswith(".class")]
        assert helpers
        for name in helpers: assert struct.unpack_from(">H", after.read(name), 6)[0] == 65
        report = {"baselineSha256": sha(baseline), "candidateSha256": sha(candidate), "originalMajor": 69,
                  "helperMajor": 65, "fileClassBytesSha256": hashlib.sha256(before.read(CACHE)).hexdigest(),
                  "originalConstructorPrefixUnchanged": True,
                  "byteIdenticalOriginalMethods": preserved, "helperClasses": len(helpers)}
        (WORK / "preservation.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
        print(f"PRESERVATION PASS: {len(preserved)} byte-identical original methods; FileClassBytes unchanged", flush=True)
        return report


def package(baseline, candidate, helpers, loader):
    additions = {p.relative_to(helpers).as_posix(): p.read_bytes() for p in helpers.rglob("*.class")}
    with zipfile.ZipFile(baseline) as source, zipfile.ZipFile(candidate, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as out:
        out.comment = source.comment
        for entry in source.infolist():
            out.writestr(copy.copy(entry), loader.read_bytes() if entry.filename == LOADER else source.read(entry.filename))
        for name, data in sorted(additions.items()):
            info = zipfile.ZipInfo(name, (1980, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            info.create_system = 0
            info.external_attr = 0o600 << 16
            out.writestr(info, data, compresslevel=9)


def mods_snapshot():
    paths = sorted((REPO / "instance/game/mods").glob("*.jar"))
    assert len(paths) == 514
    return {p.relative_to(REPO).as_posix(): sha(p) for p in paths}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apply", action="store_true", help="replace target ONLY after every verification passes")
    parser.add_argument("--synthetic-only", action="store_true", help="build and smoke-test; cannot apply")
    parser.add_argument("--build-only", action="store_true", help="rebuild candidate only, for reproducibility checks; cannot apply")
    parser.add_argument("--baseline", type=Path, help="exact pinned original JAR, if .work baseline is absent")
    args = parser.parse_args()
    if args.apply and (args.synthetic_only or args.build_only): parser.error("--apply requires full verification")
    WORK.mkdir(parents=True, exist_ok=True)
    baseline = WORK / "foundation-baseline.jar"
    if args.baseline:
        assert sha(args.baseline) == BASELINE_SHA256
        if args.baseline.resolve() != baseline: shutil.copyfile(args.baseline, baseline)
    if not baseline.exists():
        assert sha(TARGET) == BASELINE_SHA256, "need pinned baseline via --baseline; target already differs"
        shutil.copyfile(TARGET, baseline)
    assert sha(baseline) == BASELINE_SHA256, "baseline hash mismatch"
    original_target = sha(TARGET)
    previous_report = HERE / "verification.json"
    previous_candidate = (json.loads(previous_report.read_text(encoding="utf-8"))
                          .get("preservation", {}).get("candidateSha256")) if previous_report.exists() else None
    original_mods = mods_snapshot()
    (WORK / "production-mods-at-start.json").write_text(json.dumps(original_mods, indent=2) + "\n", encoding="utf-8")
    shared = REPO / "patches/fml-transformer-fastpath/.work/production-mods-sha256.json"
    shared_differences = {}
    if shared.exists():
        expected = {k.replace(chr(92), "/"): v.lower() for k, v in json.loads(shared.read_text(encoding="utf-8-sig")).items()}
        shared_differences = {k: {"sharedBaseline": expected.get(k), "observedAtStart": original_mods.get(k)}
                              for k in sorted(expected.keys() | original_mods.keys()) if expected.get(k) != original_mods.get(k)}
        if shared_differences:
            print("EXTERNAL changes already present before this run:", ", ".join(shared_differences), flush=True)
    original_libraries = {}
    for line in (REPO / "instance/classpath.txt").read_text(encoding="utf-8").splitlines():
        if line.strip():
            path = (REPO / "instance" / line.replace(chr(92), "/")).resolve()
            original_libraries[path] = sha(path)
    jdk = Path(os.environ["APPDATA"]) / "sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon"
    javac, java = jdk / "bin/javac.exe", jdk / "bin/java.exe"
    asm = REPO / "instance/libraries/org/ow2/asm/asm/9.10.1/asm-9.10.1.jar"
    helper_classes, tool_classes, loader_classes, verifier_classes = [WORK / n for n in ("helper-classes", "tool-classes", "loader-classes", "verifier-classes")]
    for path in (helper_classes, tool_classes, loader_classes, verifier_classes):
        if args.build_only and path == verifier_classes: continue
        # Only remove checked build-output subdirectories of our ignored work dir.
        assert path.resolve().is_relative_to(WORK.resolve()) and path.resolve() != WORK.resolve()
        if path.exists(): shutil.rmtree(path)
        path.mkdir()
    javac_options = ["-J-Duser.language=en", "-J-Dstdout.encoding=UTF-8", "-J-Dstderr.encoding=UTF-8"]
    run([javac, *javac_options, "--release", "21", "-g:none", "-encoding", "UTF-8", "-d", helper_classes,
         HERE / "src/top/outlands/foundation/boot/JarResourceIndex.java"], "compile-helper")
    run([javac, *javac_options, "--release", "21", "-g:none", "-encoding", "UTF-8", "-cp", asm, "-d", tool_classes,
         HERE / "PatchJarResourceIndex.java"], "compile-builder")
    run([java, "-cp", os.pathsep.join((str(tool_classes), str(asm))), "PatchJarResourceIndex", baseline, loader_classes], "patch-bytecode")
    candidate = WORK / "foundation-indexed.jar"
    package(baseline, candidate, helper_classes, loader_classes / LOADER)
    preserved = preservation(baseline, candidate)
    if args.build_only:
        print("BUILD ONLY", sha(candidate), "NOT APPLIED")
        return
    classpath = [verifier_classes.relative_to(REPO).as_posix(), candidate.relative_to(REPO).as_posix()]
    for line in (REPO / "instance/classpath.txt").read_text(encoding="utf-8").splitlines():
        if line.strip():
            path = (REPO / "instance" / line.replace(chr(92), "/")).resolve()
            if path != TARGET: classpath.append(path.relative_to(REPO).as_posix())
    cp = os.pathsep.join(classpath)
    run([javac, *javac_options, "--release", "21", "-g:none", "-encoding", "UTF-8", "-cp", cp, "-d", verifier_classes,
         *sorted((HERE / "verify").glob("*.java"))], "compile-verifier")
    agent = WORK / "memory-agent.jar"
    with zipfile.ZipFile(agent, "w") as out:
        out.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\r\nPremain-Class: MemoryAgent\r\n\r\n")
        for path in sorted(verifier_classes.glob("MemoryAgent*.class")):
            out.write(path, path.name)
    command = [java, "-Xverify:all", "-Xms256m", "-Xmx2g", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8",
               "-Duser.language=en", f"-javaagent:{agent}",
               "--add-opens=java.base/java.lang=ALL-UNNAMED", "--add-opens=java.base/java.util=ALL-UNNAMED",
               "--add-opens=java.base/java.util.concurrent=ALL-UNNAMED", "--add-opens=java.base/java.net=ALL-UNNAMED",
               "--add-opens=java.base/java.io=ALL-UNNAMED", "-cp", cp]
    mode = "synthetic" if args.synthetic_only else "full"
    run(command + ["IndexVerifier", REPO, WORK, mode, WORK / f"verification-{mode}.json"], "verify-" + mode)
    # Fresh VMs are mandatory: JarFile caches these system properties at init.
    for name, properties in [("mr-disabled", ["-Djdk.util.jar.enableMultiRelease=false"]),
                             ("mr-version-9", ["-Djdk.util.jar.version=9"]),
                             ("mr-forced", ["-Djdk.util.jar.enableMultiRelease=force"])]:
        run(command + properties + ["IndexVerifier", REPO, WORK, "synthetic", WORK / (name + ".json")], name)
    assert original_mods == mods_snapshot(), "production mods changed during build/verification"
    assert all(sha(path) == digest for path, digest in original_libraries.items()), "classpath JAR changed during build/verification"
    if not args.synthetic_only:
        report = json.loads((WORK / "verification-full.json").read_text())
        report["preservation"] = preserved
        report["productionModHashesUnchangedDuringVerification"] = True
        report["classpathJarHashesUnchangedDuringVerification"] = True
        report["sharedProductionBaselineDifferencesAtStart"] = shared_differences
        report["propertyVariantsPassed"] = ["default", "enableMultiRelease=false", "version=9", "enableMultiRelease=force"]
        (HERE / "verification.json").write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    if args.apply:
        assert sha(TARGET) == original_target, "target changed concurrently; refusing replacement"
        assert original_target in (BASELINE_SHA256, previous_candidate, sha(candidate)), "target differs from pinned baseline and verified candidates"
        replacement = WORK / "foundation-apply.jar"
        shutil.copyfile(candidate, replacement)
        os.replace(replacement, TARGET)
        assert sha(TARGET) == sha(candidate)
        report["appliedTarget"] = TARGET.relative_to(REPO).as_posix()
        report["appliedTargetSha256"] = sha(TARGET)
        (HERE / "verification.json").write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print("APPLIED", TARGET.as_posix(), sha(TARGET))
    else:
        print("NOT APPLIED; candidate:", candidate.as_posix())


if __name__ == "__main__":
    main()
