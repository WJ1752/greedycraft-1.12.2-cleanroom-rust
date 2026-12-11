"""Build Java 8 helpers, patch existing entry points, run one offline suite, optionally apply."""
import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import subprocess
import sys
import zipfile

sys.dont_write_bytecode = True
HERE = Path(__file__).resolve().parent
ROOT = HERE.parent.parent
WORK = HERE / "work"
JDK = Path(os.environ.get("GC112_JAVA_HOME", str(Path(os.environ["APPDATA"]) /
    "sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon"))) / "bin"
MODS = ROOT / "instance/game/mods"
LIBS = ROOT / "instance/libraries"
TARGETS = {"reskillable": MODS / "Reskillable-1.12.2-1.13.0.jar",
           "guide": MODS / "Guide-API-1.12-2.1.8-63.jar"}
CHANGED = {"reskillable": "codersafterdark/reskillable/base/asm/LoadingPlugin.class",
           "guide": "amerifrance/guideapi/page/PageIRecipe.class"}
HELPERS = {"reskillable": ["greedycraft/reskillable/AdvancementRewardsTransformer.class",
                            "greedycraft/reskillable/RemovedRecipeRewards.class"],
           "guide": ["greedycraft/guideapi/GuideShapedRecipeFallback.class"]}


def sha(data):
    return hashlib.sha256(data).hexdigest()


def run(tool, *args, output=None):
    extra = ["-encoding", "UTF-8", "-proc:none", "--release", "8"] if tool == "javac" else []
    result = subprocess.run([str(JDK / (tool + ".exe")), *extra, *map(str, args)],
        cwd=WORK, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, encoding="utf-8", errors="replace")
    if output:
        output.write_text(result.stdout, encoding="utf-8")
    if result.returncode:
        raise RuntimeError(f"{tool} failed ({result.returncode}):\n{result.stdout}")
    return result.stdout


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apply", action="store_true")
    parser.add_argument("--minecraft-classes", type=Path, default=ROOT.parent / "qa-v134-functional/build/compile-client-srg.jar",
                        help="Existing offline SRG-mapped, Forge-patched Minecraft 1.12.2 compile JAR (read only)")
    args = parser.parse_args()
    args.minecraft_classes = args.minecraft_classes.resolve()
    if not args.minecraft_classes.is_file():
        raise FileNotFoundError("Pass --minecraft-classes with an existing offline SRG Minecraft 1.12.2 JAR")
    WORK.mkdir(exist_ok=True)
    runtime, tools, fixtures = (WORK / name for name in ("runtime", "tools", "fixtures"))
    for directory in (runtime, tools, fixtures):
        directory.mkdir(exist_ok=True)
    snapshots = {name: path.read_bytes() for name, path in TARGETS.items()}
    for name, data in snapshots.items():
        baseline = WORK / ("original-" + name + ".jar")
        if not baseline.exists(): baseline.write_bytes(data)
    asm = sorted((LIBS / "org/ow2/asm").glob("*/9.10.1/*.jar"))
    foundation = LIBS / "top/outlands/foundation/0.22.2/foundation-0.22.2.jar"
    cleanroom = LIBS / "com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar"
    gson = LIBS / "com/google/code/gson/gson/2.14.0/gson-2.14.0.jar"
    cp = os.pathsep.join(map(str, [args.minecraft_classes, cleanroom, foundation, gson, TARGETS["guide"], *asm]))
    run("javac", "-cp", cp, "-d", runtime, HERE / "RemovedRecipeRewards.java",
        HERE / "AdvancementRewardsTransformer.java", HERE / "GuideShapedRecipeFallback.java")
    run("javac", "-cp", cp, "-d", tools, HERE / "PatchWorker7.java")
    # Reuse the established GeckoLib patch ZIP implementation; direct all its scratch writes here.
    spec = importlib.util.spec_from_file_location("gc112_zip_preserver", ROOT / "patches/geckolib-tree-index/run.py")
    zip_tools = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(zip_tools)
    zip_tools.WORK = WORK
    candidates = {}
    verification = {}
    for name, target in TARGETS.items():
        run("java", "-cp", os.pathsep.join(map(str, [tools, *asm])), "PatchWorker7", name, target, runtime)
        replacements = {entry: (runtime / entry).read_bytes() for entry in [CHANGED[name], *HELPERS[name]]}
        with zipfile.ZipFile(target) as installed:
            replacements = {entry: data for entry, data in replacements.items()
                if entry not in installed.namelist() or installed.read(entry) != data}
        candidate = WORK / ("candidate-" + name + ".jar")
        zip_tools.patch_zip(target, candidate, replacements)
        old_records, _ = zip_tools.records(target)
        new_records, _ = zip_tools.records(candidate)
        new_locals = {entry: local for entry, local, _ in new_records}
        with zipfile.ZipFile(target) as old, zipfile.ZipFile(candidate) as new:
            assert new.testzip() is None
            assert len(new.namelist()) == len(set(new.namelist()))
            assert set(new.namelist()) == set(old.namelist()) | set(HELPERS[name])
            preserved = 0
            for entry, local, _ in old_records:
                if entry not in replacements:
                    assert old.read(entry) == new.read(entry), entry
                    assert local == new_locals[entry], entry
                    preserved += 1
            for entry in [CHANGED[name], *HELPERS[name]]:
                assert int.from_bytes(new.read(entry)[6:8], "big") == 52, entry
                assert new.read(entry) == (runtime / entry).read_bytes(), entry
        candidates[name] = candidate
        verification[name] = dict(before_sha256=sha(snapshots[name]), after_sha256=sha(candidate.read_bytes()),
            changed_entries=sorted(set(replacements) & set(old.namelist())),
            added_helpers=sorted(set(replacements) - set(old.namelist())), unchanged_entries_and_raw_zip_records=preserved,
            runtime_class_major=52)
    fixture_cp = os.pathsep.join(map(str, [runtime, *candidates.values(), MODS / "CraftTweaker2-1.12-4.1.20.647.jar",
        args.minecraft_classes, cleanroom, foundation, gson, *asm]))
    sources = sorted((HERE / "test-stubs").rglob("*.java"))
    run("javac", "-cp", fixture_cp, "-d", fixtures, *sources, HERE / "VerifyWorker7.java")
    # Verify the packaged classes in the live library order; fixtures avoid game bootstrap.
    dependencies = [ROOT / "instance" / line for line in (ROOT / "instance/classpath.txt").read_text().splitlines() if line.strip()]
    test_cp = os.pathsep.join(map(str, [fixtures, *candidates.values(),
        MODS / "CraftTweaker2-1.12-4.1.20.647.jar", args.minecraft_classes, *asm, *dependencies]))
    output = run("java", "-Xverify:all", "-Dfile.encoding=UTF-8", "-cp", test_cp, "VerifyWorker7",
        args.minecraft_classes, ROOT / "instance/versions/1.12.2/1.12.2.jar", WORK, output=HERE / "test-results.txt")
    print(output, end="")
    for name, target in TARGETS.items():
        assert target.read_bytes() == snapshots[name], "Concurrent target mutation: " + str(target)
    if args.apply:
        for name, target in TARGETS.items():
            candidate = candidates[name].read_bytes()
            if candidate != snapshots[name]: target.write_bytes(candidate)
            assert target.read_bytes() == candidate, "Installed JAR differs from verified candidate: " + str(target)
    report = dict(applied=args.apply, tests_passes=1, minecraft_launched=False,
        mapped_minecraft_jar=str(args.minecraft_classes), mapped_minecraft_sha256=sha(args.minecraft_classes.read_bytes()),
        recipe_registry_writes=0, files=verification)
    (HERE / "verification.json").write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(report, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
