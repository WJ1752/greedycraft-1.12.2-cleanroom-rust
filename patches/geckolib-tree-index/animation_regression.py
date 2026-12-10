"""Extend the existing tree-index tooling with one offline animation regression suite."""
import json
import os
from pathlib import Path
import shutil
import struct
import zipfile

import run as tree

HERE, ROOT, TARGET = tree.HERE, tree.ROOT, tree.TARGET
WORK = tree.WORK / "animations"
JSON = "software/bernie/geckolib3/util/json/JsonAnimationUtils.class"


def verify_archive(before, candidate):
    original_records, original_comment = tree.records(before)
    candidate_records, candidate_comment = tree.records(candidate)
    after = {name: (local, directory) for name, local, directory in candidate_records}
    with zipfile.ZipFile(before) as old, zipfile.ZipFile(candidate) as new:
        assert new.testzip() is None
        assert old.namelist() == new.namelist()
        assert len(new.namelist()) == len(set(new.namelist()))
        assert original_comment == candidate_comment
        changed = [name for name in old.namelist() if old.read(name) != new.read(name)]
        assert changed == [JSON], changed
        for name, local, directory in original_records:
            if name != JSON:
                new_local, new_directory = after[name]
                assert local == new_local, name
                # Central-directory offsets must follow moved records; all other bytes stay exact.
                assert directory[:42] + directory[46:] == new_directory[:42] + new_directory[46:], name
        tree_hashes = {name + ".class": dict(class_sha256=tree.sha(new.read(name + ".class")),
                        raw_local_sha256=tree.sha(after[name + ".class"][0]))
                       for name in (tree.TREE, tree.HELPER)}
    return dict(unchanged_entry_contents=len(original_records) - 1,
                unchanged_raw_local_zip_records=len(original_records) - 1,
                unchanged_central_directory_records_except_offsets=len(original_records) - 1,
                tree_index_hashes=tree_hashes)


def verify_tree(candidate, tools, stubs, dependencies):
    baseline = tree.WORK / "before.jar"
    saved = json.loads((HERE / "verification.json").read_text(encoding="utf-8"))
    assert tree.sha(baseline.read_bytes()) == saved["baseline_sha256"], "Changed tree baseline"
    corpus = json.loads((tree.WORK / "corpus.json").read_text(encoding="utf-8"))
    for entry in corpus:
        assert tree.sha(Path(entry["file"]).read_bytes()) == entry["sha256"], entry["file"]
        with zipfile.ZipFile(ROOT / entry["jar"]) as jar:
            assert tree.sha(jar.read(entry["entry"])) == entry["sha256"], entry["entry"]
    directory = WORK / "tree"
    directory.mkdir(exist_ok=True)
    manifest = directory / "geo-files.txt"
    manifest.write_text("".join(entry["file"] + "\n" for entry in corpus), encoding="utf-8")
    testcp = os.pathsep.join(path.as_posix() for path in (stubs, baseline, *dependencies))
    tree.run("javac", "-cp", testcp, "-d", tools, HERE / "VerifyGeckoTree.java")
    result_path = directory / "results.json"
    tree.run("java", "-Xmx1536m", "-Xss8m", "-Dfile.encoding=UTF-8",
             "-cp", str(tools) + os.pathsep + testcp, "VerifyGeckoTree", baseline, candidate,
             manifest, result_path, "--skip-benchmarks", output=directory / "test-output.txt")
    results = json.loads(result_path.read_text(encoding="utf-8"))
    assert results["mismatches"] == 0
    assert results["real_geo_files"] == len(corpus) and len(corpus) > 0
    return results


def main(*, apply=False, rebuild=False, verify_installed=False):
    WORK.mkdir(parents=True, exist_ok=True)
    (tree.WORK / "empty-sources").mkdir(exist_ok=True)
    before = WORK / "before.jar"
    initial = TARGET.read_bytes()
    verification_path = HERE / "animation-verification.json"
    if not before.exists():
        if rebuild or verify_installed:
            raise RuntimeError("No saved animation baseline to rebuild")
        shutil.copy2(TARGET, before)
    previous = json.loads(verification_path.read_text(encoding="utf-8")) if verification_path.exists() else {}
    installed = previous.get("applied") and previous.get("candidate_sha256") == tree.sha(initial)
    if verify_installed and not installed:
        raise RuntimeError("Installed JAR does not match the saved applied animation patch")
    if not rebuild and not verify_installed and initial != before.read_bytes():
        if apply and installed:
            verify_archive(before, TARGET)
            print("Animation format guard already applied; JAR bytes unchanged.", flush=True)
            print(json.dumps(previous, indent=2), flush=True)
            return
        raise RuntimeError("Target differs from the saved animation baseline; refusing to overwrite it")
    with zipfile.ZipFile(before) as jar:
        assert jar.getinfo(tree.TREE + ".class") and jar.getinfo(tree.HELPER + ".class"), "Expected existing tree-index patch"
        assert not any(name.upper().startswith("META-INF/") and name.upper().endswith((".SF", ".RSA", ".DSA", ".EC")) for name in jar.namelist()), "Signed target"
    asm = sorted((ROOT / "instance/libraries/org/ow2/asm").glob("*/9.10.1/*.jar"))
    assert len(asm) >= 4
    asmcp = os.pathsep.join(path.as_posix() for path in asm)
    tools, runtime, stubs = [WORK / name for name in ("tools", "runtime", "test-stubs")]
    for directory in (tools, runtime, stubs):
        directory.mkdir(exist_ok=True)
    # Reuse the unchanged shared ASM framework; every new helper/fixture below targets Java 8.
    tree.run("javac", "-cp", asmcp, "-d", tools, ROOT / "patches/JeiFoamPatchIO.java")
    tree.run("javac", "--release", "8", "-cp", str(tools) + os.pathsep + asmcp, "-d", tools, HERE / "PatchGeckoAnimations.java")
    patchcp = str(tools) + os.pathsep + asmcp
    tree.run("java", "-cp", patchcp, "PatchGeckoAnimations", before, runtime)
    replacement = (runtime / JSON).read_bytes()
    assert struct.unpack_from(">H", replacement, 6)[0] == 52
    candidate = TARGET if verify_installed else WORK / "candidate.jar"
    if verify_installed:
        with zipfile.ZipFile(candidate) as jar:
            assert jar.read(JSON) == replacement, "Installed class differs from the current patcher output"
    else:
        tree.patch_zip(before, candidate, {JSON: replacement})
    archive = verify_archive(before, candidate)
    # Applying the same transformation a second time must preserve every JAR byte.
    repeated = WORK / "idempotent-runtime"
    repeated.mkdir(exist_ok=True)
    tree.run("java", "-cp", patchcp, "PatchGeckoAnimations", candidate, repeated)
    assert (repeated / JSON).read_bytes() == replacement
    repeated_jar = WORK / "idempotent.jar"
    tree.patch_zip(candidate, repeated_jar, {JSON: (repeated / JSON).read_bytes()})
    assert repeated_jar.read_bytes() == candidate.read_bytes()
    libraries = ROOT / "instance/libraries"
    dependencies = [libraries / path for path in (
        "com/google/code/gson/gson/2.14.0/gson-2.14.0.jar",
        "com/google/guava/guava/33.6.0-jre/guava-33.6.0-jre.jar",
        "commons-io/commons-io/2.22.0/commons-io-2.22.0.jar",
        "org/apache/logging/log4j/log4j-api/2.26.0/log4j-api-2.26.0.jar",
        "org/apache/logging/log4j/log4j-core/2.26.0/log4j-core-2.26.0.jar",
    )]
    assert all(path.is_file() for path in dependencies)
    dependency_cp = os.pathsep.join(path.as_posix() for path in dependencies)
    fixtures = sorted((HERE / "test-stubs").rglob("*.java"))
    tree.run("javac", "--release", "8", "-cp", dependency_cp, "-d", stubs, *fixtures)
    testcp = os.pathsep.join(path.as_posix() for path in (stubs, before, *dependencies))
    tree.run("javac", "--release", "8", "-cp", testcp, "-d", tools, HERE / "VerifyGeckoAnimations.java")
    new_classes = [tools / (name + ".class") for name in ("PatchGeckoAnimations", "VerifyGeckoAnimations")]
    new_classes += list(tools.glob("VerifyGeckoAnimations$*.class")) + list(stubs.rglob("*.class"))
    assert all(struct.unpack_from(">H", path.read_bytes(), 6)[0] == 52 for path in new_classes)
    corpus = []
    resources = WORK / "resources"
    resources.mkdir(exist_ok=True)
    jars = sorted((ROOT / "instance/game/mods").rglob("*.jar"))
    for path in jars:
        with zipfile.ZipFile(path) as jar:
            for entry in jar.infolist():
                parts = entry.filename.split("/")
                if len(parts) < 4 or parts[0] != "assets" or parts[2] != "animations" or not entry.filename.endswith(".json"):
                    continue
                data = jar.read(entry)
                decoded = json.loads(data)
                gecko_format = isinstance(decoded, dict) and isinstance(decoded.get("animations"), dict)
                file = resources / (str(len(corpus)).zfill(5) + ".json")
                file.write_bytes(data)
                corpus.append(dict(jar=path.relative_to(ROOT).as_posix(), entry=entry.filename,
                                   location=parts[1] + ":" + "/".join(parts[2:]), file=file.as_posix(),
                                   sha256=tree.sha(data), gecko_format=gecko_format))
    assert any(entry["location"] == "mobends:animations/player_anim_harvest.json" and not entry["gecko_format"] for entry in corpus)
    manifest = WORK / "corpus.json"
    manifest.write_text(json.dumps(corpus, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    results_path = (WORK / "installed-results.json") if verify_installed else (WORK / "rebuild-results.json") if rebuild else (HERE / "animation-results.json")
    tree.run("java", "-Xmx768m", "-Dfile.encoding=UTF-8", "-cp", str(tools) + os.pathsep + testcp,
             "VerifyGeckoAnimations", before, candidate, manifest, results_path, output=WORK / "test-output.txt")
    results = json.loads(results_path.read_text(encoding="utf-8"))
    assert results["suite"] == "PASS" and results["error_logs"] == 0
    assert results["real_valid_animation_files"] + results["real_unrelated_files_skipped"] == len(corpus)
    tree_results = verify_tree(candidate, tools, stubs, dependencies)
    assert TARGET.read_bytes() == initial, "Concurrent target mutation"
    candidate_sha = tree.sha(candidate.read_bytes())
    if apply:
        shutil.copyfile(candidate, TARGET)
        assert tree.sha(TARGET.read_bytes()) == candidate_sha
    verification = dict(baseline_sha256=tree.sha(before.read_bytes()), candidate_sha256=candidate_sha, applied=apply or verify_installed,
                        verified_installed=verify_installed, installed_sha256=tree.sha(TARGET.read_bytes()),
                        baseline_contains_tree_index=True, tree_index_raw_zip_records_preserved=True,
                        changed_entries=[JSON], added_entries=[], **archive, zip_crc="PASS", basic_verifier="PASS",
                        runtime_class_major=52, new_helpers_and_fixtures_release=8,
                        idempotent_class_bytes=True, idempotent_jar_bytes=True,
                        mods_jars_scanned=len(jars), animation_corpus_files=len(corpus), corpus_manifest="work/animations/corpus.json",
                        tree_differential=dict(cases=tree_results["differential_cases"], mismatches=tree_results["mismatches"],
                                               real_geo_files=tree_results["real_geo_files"], real_bones=tree_results["real_bones"],
                                               fast_path_cases=tree_results["fast_path_cases"], fallback_cases=tree_results["fallback_cases"],
                                               benchmarks_repeated=False),
                        test_suite_passes=1, minecraft_launched=False, committed=False, pushed=False)
    report = (WORK / "installed-verification.json") if verify_installed else (WORK / "rebuild-verification.json") if rebuild else verification_path
    report.write_text(json.dumps(verification, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(results, indent=2), flush=True)
    print(json.dumps(verification, indent=2), flush=True)
