"""Build, one differential suite, preserve every unrelated ZIP record, optionally apply."""
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import shutil
import struct
import subprocess
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent.parent
WORK = HERE / "work"
TARGET = ROOT / "instance/game/mods/forge-1.12.2-geckolib-3.0.0-beta.7.jar"
JDK = Path(os.environ["APPDATA"]) / "sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin"
TREE = "software/bernie/geckolib3/geo/raw/tree/RawGeometryTree"
HELPER = "software/bernie/geckolib3/geo/raw/tree/HierarchyIndex"

def sha(data):
    return hashlib.sha256(data).hexdigest()

def run(tool, *args, output=None):
    if tool == "javac":
        args = ("-encoding", "UTF-8", "-sourcepath", WORK / "empty-sources", "-Xlint:-options", *args)
    if tool in ("javac", "javap"):
        args = ("-J-Duser.language=en", "-J-Dfile.encoding=UTF-8", *args)
    command = [str(JDK / (tool + ".exe")), *map(str, args)]
    result = subprocess.run(command, cwd=ROOT, text=True, encoding="utf-8", errors="replace",
                            stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    if output:
        output.write_text(result.stdout, encoding="utf-8")
    else:
        print(result.stdout, end="", flush=True)
    if result.returncode:
        raise RuntimeError(f"{tool} failed ({result.returncode}): {result.stdout}")

def records(path):
    data = path.read_bytes()
    with zipfile.ZipFile(path) as jar:
        infos = jar.infolist()
        cursor = jar.start_dir
        result = []
        for index, info in enumerate(infos):
            assert data[cursor:cursor + 4] == b"PK\x01\x02"
            name, extra, comment = struct.unpack_from("<HHH", data, cursor + 28)
            end = cursor + 46 + name + extra + comment
            local_end = infos[index + 1].header_offset if index + 1 < len(infos) else jar.start_dir
            result.append((info.filename, data[info.header_offset:local_end], data[cursor:end]))
            cursor = end
        return result, jar.comment

def patch_zip(before, candidate, replacements):
    # Copy complete original local records (including compressed data/descriptors/extra fields).
    original, comment = records(before)
    output = io.BytesIO()
    central = []
    with zipfile.ZipFile(before) as jar:
        pending = {name: data for name, data in replacements.items()
                   if name not in jar.namelist() or jar.read(name) != data}
    for name, local, directory in original:
        offset = output.tell()
        if name in pending:
            scratch = io.BytesIO()
            with zipfile.ZipFile(scratch, "w", compression=zipfile.ZIP_DEFLATED) as jar:
                jar.writestr(name, pending.pop(name))
            temp = WORK / "replacement.zip"
            temp.write_bytes(scratch.getvalue())
            replacement, _ = records(temp)
            _, local, directory = replacement[0]
        output.write(local)
        directory = bytearray(directory)
        struct.pack_into("<I", directory, 42, offset)
        central.append(directory)
    for name, data in pending.items():
        scratch = io.BytesIO()
        with zipfile.ZipFile(scratch, "w", compression=zipfile.ZIP_DEFLATED) as jar:
            jar.writestr(name, data)
        temp = WORK / "replacement.zip"
        temp.write_bytes(scratch.getvalue())
        replacement, _ = records(temp)
        _, local, directory = replacement[0]
        offset = output.tell()
        output.write(local)
        directory = bytearray(directory)
        struct.pack_into("<I", directory, 42, offset)
        central.append(directory)
    start = output.tell()
    for entry in central:
        output.write(entry)
    size = output.tell() - start
    output.write(struct.pack("<4s4H2IH", b"PK\x05\x06", 0, 0, len(central), len(central), size, start, len(comment)))
    output.write(comment)
    candidate.write_bytes(output.getvalue())

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--apply", action="store_true")
    parser.add_argument("--rebuild", action="store_true", help="Retest saved baseline; write only work/; do not apply")
    parser.add_argument("--animations-only", action="store_true", help="Build/test the animation format guard, retaining the tree patch")
    parser.add_argument("--verify-installed", action="store_true", help="Retest the installed animation guard; write only work/")
    args = parser.parse_args()
    if args.rebuild and args.apply:
        parser.error("--rebuild cannot be combined with --apply")
    if args.verify_installed and (not args.animations_only or args.apply or args.rebuild):
        parser.error("--verify-installed requires --animations-only and cannot be combined with --apply or --rebuild")
    if args.animations_only:
        from animation_regression import main as animations_main
        animations_main(apply=args.apply, rebuild=args.rebuild, verify_installed=args.verify_installed)
        return
    WORK.mkdir(exist_ok=True)
    (WORK / "empty-sources").mkdir(exist_ok=True)
    before = WORK / "before.jar"
    if not before.exists():
        shutil.copy2(TARGET, before)
    initial_target = TARGET.read_bytes()
    if not args.rebuild and initial_target != before.read_bytes():
        raise RuntimeError("Target differs from the saved current-JAR baseline; refusing to overwrite it")
    with zipfile.ZipFile(before) as jar:
        assert not any(name.upper().endswith((".SF", ".RSA", ".DSA", ".EC")) and name.upper().startswith("META-INF/") for name in jar.namelist()), "Signed target"
    inspection_path = (WORK / "original-javap.txt") if args.rebuild else (HERE / "original-javap.txt")
    run("javap", "-classpath", before, "-c", "-p", TREE.replace("/", "."),
        "software.bernie.geckolib3.geo.raw.tree.RawBoneGroup", "software.bernie.geckolib3.file.GeoModelLoader", output=inspection_path)
    asm = sorted((ROOT / "instance/libraries/org/ow2/asm").glob("*/9.10.1/*.jar"))
    assert len(asm) >= 4
    asmcp = os.pathsep.join(map(str, asm))
    runtime = WORK / "runtime"
    tools = WORK / "tools"
    stubs = WORK / "test-stubs"
    for directory in (runtime, tools, stubs):
        directory.mkdir(exist_ok=True)
    run("javac", "--release", "8", "-d", stubs, HERE / "test-stubs/net/minecraft/util/ResourceLocation.java")
    run("javac", "--release", "8", "-cp", str(before) + os.pathsep + str(stubs), "-d", runtime, HERE / "HierarchyIndex.java")
    run("javac", "-cp", asmcp, "-d", tools, ROOT / "patches/JeiFoamPatchIO.java", HERE / "PatchGeckoTree.java")
    run("java", "-cp", str(tools) + os.pathsep + asmcp, "PatchGeckoTree", before, runtime)
    replacements = {name + ".class": (runtime / (name + ".class")).read_bytes() for name in (TREE, HELPER)}
    candidate = WORK / "candidate.jar"
    patch_zip(before, candidate, replacements)
    before_records, _ = records(before)
    after_records, _ = records(candidate)
    after_locals = {name: local for name, local, _ in after_records}
    preserved = 0
    with zipfile.ZipFile(before) as old, zipfile.ZipFile(candidate) as new:
        assert new.testzip() is None
        assert len(new.namelist()) == len(set(new.namelist()))
        assert set(new.namelist()) == set(old.namelist()) | {HELPER + ".class"}
        for name, local, _ in before_records:
            if name != TREE + ".class":
                assert old.read(name) == new.read(name), name
                assert local == after_locals[name], name
                preserved += 1
    corpus = []
    jars = sorted((ROOT / "instance/game/mods").rglob("*.jar"))
    corpus_root = WORK / "geo"
    corpus_root.mkdir(exist_ok=True)
    for jar_path in jars:
        with zipfile.ZipFile(jar_path) as jar:
            for entry in jar.infolist():
                if entry.filename.lower().endswith(".geo.json"):
                    content = jar.read(entry)
                    file = corpus_root / (str(len(corpus)).zfill(5) + ".geo.json")
                    file.write_bytes(content)
                    corpus.append(dict(jar=str(jar_path.relative_to(ROOT)), entry=entry.filename, file=str(file), sha256=sha(content)))
    (WORK / "corpus.json").write_text(json.dumps(corpus, ensure_ascii=False, indent=2), encoding="utf-8")
    manifest = WORK / "geo-files.txt"
    manifest.write_text("".join(entry["file"] + "\n" for entry in corpus), encoding="utf-8")
    print(f"Scanned {len(jars)} mod jars; extracted every {len(corpus)} .geo.json entry", flush=True)
    log_root = ROOT / "instance/libraries/org/apache/logging/log4j"
    logs = [log_root / name / "2.26.0" / (name + "-2.26.0.jar") for name in ("log4j-api", "log4j-core")]
    testcp = os.pathsep.join(map(str, [stubs, before, *logs]))
    run("javac", "-cp", testcp, "-d", tools, HERE / "VerifyGeckoTree.java")
    result_path = (WORK / "rebuild-results.json") if args.rebuild else (HERE / "results.json")
    run("java", "-Xmx1536m", "-Xss8m", "-Dfile.encoding=UTF-8", "-cp", str(tools) + os.pathsep + testcp,
        "VerifyGeckoTree", before, runtime, manifest, result_path, output=WORK / "test-output.txt")
    results = json.loads(result_path.read_text(encoding="utf-8"))
    assert results["mismatches"] == 0
    assert results["real_geo_files"] == len(corpus) and len(corpus) > 0
    before_sha = sha(before.read_bytes())
    candidate_sha = sha(candidate.read_bytes())
    assert TARGET.read_bytes() == initial_target, "Concurrent target mutation"
    if args.apply:
        shutil.copyfile(candidate, TARGET)
        assert sha(TARGET.read_bytes()) == candidate_sha
    verification = dict(baseline_sha256=before_sha, candidate_sha256=candidate_sha, applied=args.apply,
                        mods_jars_scanned=len(jars), geo_jars=len(set(entry["jar"] for entry in corpus)),
                        corpus_manifest="work/corpus.json", basic_verifier="PASS", runtime_class_major=52,
                        unchanged_entry_contents=preserved, unchanged_raw_local_zip_records=preserved,
                        changed_entries=[TREE + ".class"], added_entries=[HELPER + ".class"],
                        differential="PASS", tests_passes=1, minecraft_launched=False, committed=False, pushed=False)
    verification_path = (WORK / "rebuild-verification.json") if args.rebuild else (HERE / "verification.json")
    verification_path.write_text(json.dumps(verification, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(results, indent=2), flush=True)
    print(json.dumps(verification, indent=2), flush=True)

if __name__ == "__main__":
    main()
