"""Build a deterministic Java 8 coremod; optionally verify before installing it."""
import argparse
import hashlib
import io
import importlib.util
import json
import os
from pathlib import Path
import runpy
import subprocess
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
BUILD = HERE / ".build"
MODS = ROOT / "instance/game/mods"
JDK = Path(os.environ.get("GC112_JDK", str(Path(os.environ.get("APPDATA", "")) /
    "sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon")))
DEST = MODS / "gc112-abyssalcraft-startup-1.0.jar"
LIB = ROOT / "instance/libraries"
DEPS = [LIB / "org/ow2/asm" / component / "9.10.1" / (component + "-9.10.1.jar")
        for component in ("asm", "asm-tree", "asm-commons", "asm-analysis", "asm-util")]
DEPS += [LIB / path for path in (
    "top/outlands/foundation/0.22.2/foundation-0.22.2.jar",
    "com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar",
    "com/google/guava/guava/21.0/guava-21.0.jar",
    "com/google/code/gson/gson/2.8.0/gson-2.8.0.jar",
    "org/apache/commons/commons-lang3/3.5/commons-lang3-3.5.jar",
    "org/apache/logging/log4j/log4j-api/2.8.1/log4j-api-2.8.1.jar",
)]
DEPS += sorted(MODS.glob('*CraftTweaker*.jar'))
DEPS += [LIB / 'commons-io/commons-io/2.5/commons-io-2.5.jar']
SIGNED = {
    "HammerLib-1.12.2-2.0.6.26.jar": "924f53c938f83236592821c103910dafe54f308139be4382085ce5554dcd82be",
    "AbyssalCraft-1.12.2-1.10.3.jar": "e75802e2a8fad18671c7f94b02ca3ef1d76118ba594885d81aeaf789f822ee1c",
    "AbyssalCraft Integration-1.12.2-1.11.2.jar": "b5e527a2dfa259f85671c303bf5a607d0f3244bcdb0fa1db1307dd4715fe484b",
}


def run(command):
    result = subprocess.run([str(x) for x in command], cwd=ROOT, capture_output=True)
    output = (result.stdout + result.stderr).decode("utf-8", errors="replace").replace("\r\n", "\n")
    if output:
        print(output, end="" if output.endswith("\n") else "\n")
    if result.returncode:
        raise RuntimeError("Command failed ({}): {}".format(result.returncode, command[0]))
    return output


def classpath(*paths):
    return os.pathsep.join(str(p) for p in paths)


def compile_java(destination, sources, *extra):
    destination.mkdir(parents=True, exist_ok=True)
    run([JDK / "bin/javac.exe", "-J-Dstdout.encoding=UTF-8", "-J-Dstderr.encoding=UTF-8",
         "--release", "8", "-Xlint:-options", "-encoding", "UTF-8", "-proc:none", "-cp",
         classpath(*extra, *DEPS), "-d", destination, *sources])


def jar_bytes(classes):
    output = io.BytesIO()
    entries = {"META-INF/MANIFEST.MF": (HERE / "MANIFEST.MF").read_bytes()}
    for path in sorted(classes.rglob("*.class")):
        name = path.relative_to(classes).as_posix()
        assert name.startswith("greedycraft/abyssalcraft/"), name
        data = path.read_bytes()
        assert int.from_bytes(data[6:8], "big") == 52, name
        entries[name] = data
    expected = {source.stem + '.class' for source in HERE.glob('*.java')}
    assert {name.rsplit('/', 1)[-1] for name in entries if name.endswith('.class')} == expected, sorted(entries)
    owned = {'greedycraft/abyssalcraft/' + name + '.class' for name in
             ('SupporterListPlugin', 'FinalSweepPatches', 'FinalSweepResources')}
    with zipfile.ZipFile(DEST) as current:
        for name, data in entries.items():
            if name in current.namelist() and name not in owned:
                assert data == current.read(name), 'Prior fix must remain byte-identical: ' + name
    # Overlay the current archive. Preserve prior fixes, metadata and compressed records.
    spec = importlib.util.spec_from_file_location('gc112_overlay', ROOT / 'patches/zero-errors-final-sweep/jar_overlay.py')
    overlay = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(overlay)
    candidate = BUILD / 'current-overlay.jar'
    overlay.overlay(DEST, candidate, entries, BUILD / 'jar-preservation.json')
    return candidate.read_bytes()


def integrity():
    for name, expected in SIGNED.items():
        assert hashlib.sha256((MODS / name).read_bytes()).hexdigest() == expected, name
    assert DEST.is_file(), DEST
    return "PASS: 3 signed vendor SHA-256 baselines unchanged; {} installed mod JARs\n".format(len(list(MODS.glob('*.jar'))))


def proof(candidate):
    sources = [*HERE.glob('*.java'), *HERE.glob('*.py'), *HERE.glob('tests/*.java'), HERE / 'MANIFEST.MF']
    return {'coremod': hashlib.sha256(candidate.read_bytes()).hexdigest(),
            'betterfps': hashlib.sha256((BUILD / 'BetterFps-1.4.8.jar').read_bytes()).hexdigest(),
            'sources': {path.relative_to(HERE).as_posix(): hashlib.sha256(path.read_bytes()).hexdigest()
                        for path in sorted(sources)}}


def install(candidate):
    recorded = json.loads((BUILD / 'verified-build.json').read_text(encoding='utf-8'))
    assert proof(candidate) == recorded, 'Sources/candidates changed since verification; run --verify again'
    integrity()
    pending = []
    # Never truncate a locked archive. Copies are staged within the explicitly owned patch directory.
    for source, destination in ((candidate, DEST),):
        if source.read_bytes() == destination.read_bytes():
            print('Already installed', destination)
            continue
        staged = BUILD / ('install-' + destination.name)
        staged.write_bytes(source.read_bytes())
        try:
            os.replace(staged, destination)
        except PermissionError:
            pending.append(str(destination))
            print('LOCKED; verified candidate retained:', source)
            continue
        assert destination.read_bytes() == source.read_bytes()
        print('Installed', destination)
    if pending:
        raise RuntimeError('Exit the process holding the JAR, then use --install-verified: ' + ', '.join(pending))


def verify(candidate):
    import fixtures
    fixture_sources = fixtures.write(BUILD / "fixture-src")
    fixture_classes = BUILD / "fixtures"
    compile_java(fixture_classes, fixture_sources)
    tests = BUILD / "tests"
    compile_java(tests, sorted((HERE / "tests").glob("*.java")), candidate, fixture_classes)
    run([JDK / "bin/java.exe", "-cp", classpath(tests, fixture_classes, candidate, *DEPS),
         "ConfigErrorVerifier", "--prepare-better", ROOT, BUILD])
    better = BUILD / "BetterFps-1.4.8.jar"
    with zipfile.ZipFile(MODS / better.name) as source, zipfile.ZipFile(better, 'w') as target:
        for info in source.infolist():
            data = source.read(info.filename)
            if info.filename == 'guichaguri/betterfps/transformers/MathTransformer.class':
                data = (BUILD / 'MathTransformer.class').read_bytes()
            target.writestr(info, data)
    # Reconstruct OptiFine's replacement with its own patcher, without modifying either JAR.
    with zipfile.ZipFile(ROOT / "instance/versions/1.12.2/1.12.2.jar") as jar:
        (BUILD / "vanilla.class").write_bytes(jar.read("ced.class"))
    optifine = MODS / "OptiFine_1.12.2_HD_U_G5.jar"
    with zipfile.ZipFile(optifine) as jar:
        (BUILD / "ced.xdelta").write_bytes(jar.read("patch/ced.class.xdelta"))
        expected = jar.read("patch/ced.class.md5").decode().strip()
    run([JDK / "bin/java.exe", "-cp", optifine, "optifine.xdelta.GDiffPatcher",
         BUILD / "vanilla.class", BUILD / "ced.xdelta", BUILD / "optifine.class"])
    assert hashlib.md5((BUILD / "optifine.class").read_bytes()).hexdigest() == expected
    output = ''
    for verifier in ('StartupPatchVerifier', 'OptionalListPatchVerifier',
                     'MetadataPatchVerifier', 'ConfigErrorVerifier', 'FinalSweepVerifier', 'TextureResourcesVerifier'):
        output += run([JDK / "bin/java.exe", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8",
                       "-Xverify:all", "-ea", "-cp", classpath(tests, fixture_classes, candidate, *DEPS),
                       verifier, ROOT, BUILD])
    output += runpy.run_path(str(HERE / 'verify-configs.py'))['verify']()
    output += run([JDK / "bin/java.exe", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8",
                   "-Xverify:all", "-ea", "-cp", classpath(tests, candidate, *DEPS),
                   "SyntaxVerifier", ROOT, BUILD])
    output += integrity()
    (HERE / "test-results.txt").write_text(output, encoding="utf-8", newline="\n")
    (BUILD / 'verified-build.json').write_text(json.dumps(proof(candidate), indent=2), encoding='utf-8')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--verify", action="store_true")
    parser.add_argument("--apply", action="store_true")
    parser.add_argument('--install-verified', action='store_true', help='install unchanged verified candidates without rerunning tests')
    options = parser.parse_args()
    if options.install_verified:
        install(BUILD / DEST.name)
        return
    if options.apply and not options.verify:
        parser.error("--apply requires --verify")
    integrity()
    BUILD.mkdir(exist_ok=True)
    classes = BUILD / "runtime"
    sources = sorted(HERE.glob('*.java'))
    expected = {source.stem + '.class' for source in sources}
    for path in classes.rglob('*.class') if classes.exists() else []:
        if path.name not in expected:
            path.unlink()
    compile_java(classes, sources)
    data = jar_bytes(classes)
    assert data == jar_bytes(classes), "Non-deterministic archive serialization"
    candidate = BUILD / DEST.name
    candidate.write_bytes(data)
    if options.verify:
        verify(candidate)
    if options.apply:
        install(candidate)
    print("SHA-256", hashlib.sha256(data).hexdigest())
    print("Installed" if options.apply else "Built", DEST if options.apply else candidate)


if __name__ == "__main__":
    main()
