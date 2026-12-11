import hashlib
import os
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1].parent
WORK = Path(__file__).resolve().parent
BUILD = WORK / "build"
JAVA_BIN = Path(
    r"C:\Users\HP\AppData\Roaming\sunrise\launcher\minecraft\runtime\java-runtime-epsilon\windows-x64\java-runtime-epsilon\bin"
)
JAVA = JAVA_BIN / "java.exe"
JAVAC = JAVA_BIN / "javac.exe"

CORE_PATH = ROOT / "instance/game/mods/1.12.2/chunkgenlimiter-1.1-core.jar"
OUTER_PATH = ROOT / "instance/game/mods/chunkgenlimiter-1.1.jar"
VANILLA_PATH = ROOT / "instance/versions/1.12.2/1.12.2.jar"
OPTIFINE_PATH = ROOT / "instance/game/mods/OptiFine_1.12.2_HD_U_G5.jar"
CONTAINED_ENTRY = "chunkgenlimiter-1.1-core.jar"
TRANSFORMER_ENTRY = (
    "io/github/barteks2x/chunkgenlimiter/coremod/ChunkGenLimitTransformer.class"
)
HELPER_ENTRY = "io/github/barteks2x/chunkgenlimiter/coremod/ChunkTurboHelper.class"
TURBO_ENTRY = "io/github/barteks2x/chunkgenlimiter/coremod/ChunkTurboTransformer.class"


def run(command, **kwargs):
    if "stdout" in kwargs:
        return subprocess.run(command, check=True, cwd=WORK, **kwargs)
    result = subprocess.run(command, cwd=WORK, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, **kwargs)
    with (BUILD / "verification.log").open("ab") as log:
        log.write(result.stdout)
    print(result.stdout.decode("utf-8", errors="replace"), end="")
    if result.returncode:
        raise subprocess.CalledProcessError(result.returncode, [str(command[0])])
    return result


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def jar_entry(path, name):
    with zipfile.ZipFile(path) as archive:
        return archive.read(name)


def write_jar(source, destination, replacements, additions=None):
    additions = additions or {}
    with zipfile.ZipFile(source, "r") as src, zipfile.ZipFile(
        destination, "w", allowZip64=True
    ) as dst:
        names = src.namelist()
        require(len(names) == len(set(names)), f"Duplicate archive entries in {source}")
        for info in src.infolist():
            dst.writestr(info, replacements.get(info.filename, src.read(info.filename)))
        for name, data in additions.items():
            require(name not in names, f"Unexpected pre-existing archive entry: {name}")
            dst.writestr(name, data, compress_type=zipfile.ZIP_DEFLATED)


def classpath(paths):
    return os.pathsep.join(str(path) for path in paths)


def sha256(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def compile_sources(cp):
    classes = BUILD / "classes"
    classes.mkdir(parents=True, exist_ok=True)
    sources = [
        WORK / "ChunkTurboHelper.java",
        WORK / "ChunkTurboTransformer.java",
        WORK / "ChunkHolePatches.java",
        WORK / "BuildPatcher.java",
    ]
    run(
        [
            str(JAVAC),
            "--release",
            "8",
            "-Xlint:-options",
            "-encoding",
            "UTF-8",
            "-cp",
            cp,
            "-d",
            str(classes),
            *map(str, sources),
        ]
    )
    return classes


def create_opti_fine_fixture():
    patched = BUILD / "optifine-patched.jar"
    log = BUILD / "optifine-patcher.log"
    with log.open("wb") as output:
        run(
            [
                str(JAVA),
                "-cp",
                str(OPTIFINE_PATH),
                "optifine.Patcher",
                str(VANILLA_PATH),
                str(OPTIFINE_PATH),
                str(patched),
            ],
            stdout=output,
            stderr=subprocess.STDOUT,
        )
    require(patched.is_file(), "OptiFine Patcher did not create its patched fixture")
    return patched


def build_core(classes, asm_cp):
    source_transformer = BUILD / "original" / TRANSFORMER_ENTRY
    patched_transformer = BUILD / "patched" / TRANSFORMER_ENTRY
    source_transformer.parent.mkdir(parents=True, exist_ok=True)
    patched_transformer.parent.mkdir(parents=True, exist_ok=True)
    source_transformer.write_bytes(jar_entry(CORE_PATH, TRANSFORMER_ENTRY))
    run(
        [
            str(JAVA),
            "-cp",
            classpath([classes, *asm_cp]),
            "BuildPatcher",
            str(source_transformer),
            str(patched_transformer),
        ]
    )
    new_classes = {
        HELPER_ENTRY: (classes / HELPER_ENTRY).read_bytes(),
        TURBO_ENTRY: (classes / TURBO_ENTRY).read_bytes(),
    }
    for compiled in (classes / Path(TURBO_ENTRY).parent).glob("*.class"):
        new_classes[compiled.relative_to(classes).as_posix()] = compiled.read_bytes()
    with zipfile.ZipFile(CORE_PATH) as current:
        old_names = set(current.namelist())
    additions = {name: data for name, data in new_classes.items() if name not in old_names}
    replacements = {TRANSFORMER_ENTRY: patched_transformer.read_bytes()}
    replacements.update({name: data for name, data in new_classes.items() if name in old_names})
    candidate = BUILD / "chunkgenlimiter-1.1-core.jar"
    write_jar(CORE_PATH, candidate, replacements, additions)
    with zipfile.ZipFile(CORE_PATH) as old, zipfile.ZipFile(candidate) as new:
        old_entries = set(old.namelist())
        require(old_entries.issubset(set(new.namelist())), "An existing core JAR entry was dropped")
        for name in old_entries - ({TRANSFORMER_ENTRY} | set(new_classes)):
            require(old.read(name) == new.read(name), f"Existing class/resource changed: {name}")
        require(
            new.read("io/github/barteks2x/chunkgenlimiter/coremod/CompletedChunkLoads.class")
            == old.read("io/github/barteks2x/chunkgenlimiter/coremod/CompletedChunkLoads.class"),
            "CompletedChunkLoads.class must remain byte-identical",
        )
    return candidate


def make_fixtures(opti_jar):
    fixtures = BUILD / "fixtures"
    fixtures.mkdir(parents=True, exist_ok=True)
    for source, entry, destination in (
        (VANILLA_PATH, "ou.class", fixtures / "vanilla-ou.class"),
        (VANILLA_PATH, "bxm.class", fixtures / "vanilla-bxm.class"),
        (opti_jar, "bxm.class", fixtures / "optifine-bxm.class"),
    ):
        destination.write_bytes(jar_entry(source, entry))
    return fixtures


def make_core_fixtures(core_candidate, fixtures):
    for entry, filename in (
        (TRANSFORMER_ENTRY, "core-transformer.class"),
        (HELPER_ENTRY, "core-helper.class"),
        (TURBO_ENTRY, "core-turbo-transformer.class"),
        (TURBO_ENTRY.replace(".class", "$ConstructorPlan.class"), "core-constructor-plan.class"),
    ):
        (fixtures / filename).write_bytes(jar_entry(core_candidate, entry))


def install(candidate_core, candidate_outer):
    old_core = CORE_PATH.read_bytes()
    old_outer = OUTER_PATH.read_bytes()
    # Each replacement is atomic on this volume. The pair is a rollback-backed
    # transaction; Windows does not provide a portable two-path atomic rename.
    (BUILD / "original-core.jar").write_bytes(old_core)
    (BUILD / "original-outer.jar").write_bytes(old_outer)
    staged_core = BUILD / "install-core.jar"
    staged_outer = BUILD / "install-outer.jar"
    shutil.copyfile(candidate_core, staged_core)
    shutil.copyfile(candidate_outer, staged_outer)
    try:
        os.replace(staged_core, CORE_PATH)
        os.replace(staged_outer, OUTER_PATH)
        require(CORE_PATH.read_bytes() == candidate_core.read_bytes(), "Installed core differs from verified candidate")
        require(OUTER_PATH.read_bytes() == candidate_outer.read_bytes(), "Installed wrapper differs from verified candidate")
        with zipfile.ZipFile(OUTER_PATH) as outer:
            require(outer.read(CONTAINED_ENTRY) == CORE_PATH.read_bytes(), "Installed embedded core differs")
    except Exception:
        rollback_core = BUILD / "rollback-core.jar"
        rollback_outer = BUILD / "rollback-outer.jar"
        rollback_core.write_bytes(old_core)
        rollback_outer.write_bytes(old_outer)
        os.replace(rollback_core, CORE_PATH)
        os.replace(rollback_outer, OUTER_PATH)
        raise


def main():
    BUILD.mkdir(parents=True, exist_ok=True)
    (BUILD / "verification.log").write_bytes(b"")
    for required in (CORE_PATH, OUTER_PATH, VANILLA_PATH, OPTIFINE_PATH, JAVAC, JAVA):
        require(required.exists(), f"Required input missing: {required}")

    with zipfile.ZipFile(OUTER_PATH) as outer:
        matches = [name for name in outer.namelist() if name == CONTAINED_ENTRY]
        require(len(matches) == 1, f"Expected one {CONTAINED_ENTRY} entry, found {len(matches)}")
        require(outer.read(CONTAINED_ENTRY) == CORE_PATH.read_bytes(), "Contained core JAR is already out of sync")

    asm_root = ROOT / "instance/libraries/org/ow2/asm"
    asm_cp = [
        next((asm_root / artifact).glob("*/*.jar"))
        for artifact in ("asm", "asm-tree", "asm-analysis", "asm-util")
    ]
    cleanroom = ROOT / "instance/libraries/net/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar"
    if not cleanroom.exists():
        candidates = list((ROOT / "instance/libraries").rglob("cleanroom-*-universal.jar"))
        require(candidates, "Cleanroom universal library was not found")
        cleanroom = candidates[0]
    launchwrapper_api = next(
        (ROOT / "instance/libraries").rglob("foundation-*.jar")
    )
    original_core = CORE_PATH
    all_libraries = sorted((ROOT / "instance/libraries").rglob("*.jar"))
    compile_cp = classpath([*asm_cp, cleanroom, launchwrapper_api, original_core, *all_libraries])
    classes = compile_sources(compile_cp)
    opti_jar = create_opti_fine_fixture()
    core_candidate = build_core(classes, asm_cp)
    fixtures = make_fixtures(opti_jar)
    make_core_fixtures(core_candidate, fixtures)
    import inspect_inputs
    inspect_inputs.prepare(JAVA_BIN, BUILD, ROOT, cleanroom, opti_jar)

    verifier_source = WORK / "ChunkTurboVerifier.java"
    run(
        [
            str(JAVAC),
            "--release",
            "8",
            "-Xlint:-options",
            "-encoding",
            "UTF-8",
            "-cp",
            classpath([classes, core_candidate, cleanroom, launchwrapper_api, *asm_cp, *all_libraries]),
            "-d",
            str(classes),
            str(verifier_source),
            str(WORK / "HoleVerifier.java"),
        ]
    )

    verifier_classes = BUILD / "verifier-classes"
    verifier_classes.mkdir(exist_ok=True)
    for compiled in list(classes.glob("ChunkTurboVerifier*.class")) + list(classes.glob("HoleVerifier*.class")):
        shutil.copyfile(compiled, verifier_classes / compiled.name)
    all_libraries = sorted((ROOT / "instance/libraries").rglob("*.jar"))
    runtime_cp = classpath(
        [verifier_classes, core_candidate, VANILLA_PATH, opti_jar, cleanroom, *asm_cp, *all_libraries]
    )
    transformed = BUILD / "transformed"
    transformed.mkdir(parents=True, exist_ok=True)
    run(
        [
            str(JAVA),
            "-Xverify:all",
            "-XX:ActiveProcessorCount=20",
            "-DchunkTurbo.build=" + str(BUILD),
            "-DchunkTurbo.core=" + str(core_candidate),
            "-DchunkTurbo.root=" + str(ROOT),
            "-Xmx8192M",
            "-cp",
            runtime_cp,
            "ChunkTurboVerifier",
            str(fixtures / "vanilla-ou.class"),
            str(fixtures / "vanilla-bxm.class"),
            str(fixtures / "optifine-bxm.class"),
            str(transformed),
            str(transformed / "ou.class"),
            str(transformed / "bxm-vanilla.class"),
            str(transformed / "bxm-optifine.class"),
            str(fixtures / "core-transformer.class"),
            str(fixtures / "core-helper.class"),
            str(fixtures / "core-turbo-transformer.class"),
            str(transformed / "legacy-ou.class"),
            str(fixtures / "core-constructor-plan.class"),
        ]
    )
    run(
        [
            str(JAVA),
            "-Xverify:all",
            "-Dgc112.chunkSendCap=77",
            "-cp",
            runtime_cp,
            "ChunkTurboVerifier",
            "--helper-config",
        ]
    )

    candidate_outer = BUILD / "chunkgenlimiter-1.1.jar"
    write_jar(
        OUTER_PATH,
        candidate_outer,
        {CONTAINED_ENTRY: core_candidate.read_bytes()},
    )
    with zipfile.ZipFile(candidate_outer) as outer:
        require(outer.read(CONTAINED_ENTRY) == core_candidate.read_bytes(), "Contained core JAR differs from built core")

    require(len(list((ROOT / "instance/game/mods").glob("*.jar"))) == 515, "production_mod_count must remain 515")
    install(core_candidate, candidate_outer)
    with zipfile.ZipFile(OUTER_PATH) as outer:
        require(outer.read(CONTAINED_ENTRY) == CORE_PATH.read_bytes(), "Installed core JAR copies are not identical")
    print(f"Installed core SHA-256: {sha256(CORE_PATH)}")
    print(f"Installed outer SHA-256: {sha256(OUTER_PATH)}")
    print("Verified constructors: vanilla ()V; OptiFine ()V -> (I)V")
    print("Verified tuning at 20 processors / -Xmx8192M: workers=4, builders=8")
    work_directory = WORK.resolve()
    build_directory = BUILD.resolve()
    require(build_directory.parent == work_directory, "Refusing to clean a build directory outside patches/chunk-turbo")
    require(len(list((ROOT / "instance/game/mods").glob("*.jar"))) == 515, "production_mod_count changed")


if __name__ == "__main__":
    try:
        main()
    except subprocess.CalledProcessError as failure:
        print("Build/verification failed (exit %d); installed JARs were not replaced." % failure.returncode)
        sys.exit(failure.returncode)
