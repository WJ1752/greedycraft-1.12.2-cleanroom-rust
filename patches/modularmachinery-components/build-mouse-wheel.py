"""Build a Java 8 mouse-wheel bridge, run one targeted offline suite, optionally install."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import zipfile


HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
WORK = HERE / '.mouse-wheel-build'
TARGET = 'hellfirepvp/modularmachinery/client/ClientMouseJEIGuiEventHandler.class'
HELPER = 'greedycraft/modularmachinery/MouseWheelCompat.class'
MANIFEST = 'META-INF/MANIFEST.MF'
DEST = ROOT / 'instance/game/mods/modularmachinery-1.12.2-1.11.1.jar'
LIB = ROOT / 'instance/libraries'
LWJGLY = LIB / 'com/cleanroommc/lwjgly/2.8.0/lwjgly-2.8.0.jar'
LEGACY = LIB / 'org/lwjgl/lwjgl/lwjgl/2.9.4-nightly-20150209/lwjgl-2.9.4-nightly-20150209.jar'
CLEANROOM = LIB / 'com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar'
ASM = [LIB / 'org/ow2/asm' / component / '9.10.1' / (component + '-9.10.1.jar')
       for component in ('asm', 'asm-tree', 'asm-analysis')]


def require(condition, message):
    if not condition:
        raise ValueError(message)


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def classpath(*paths):
    return os.pathsep.join(str(p) for p in paths)


def run(jdk, tool, *arguments):
    executable = jdk / 'bin' / (tool + ('.exe' if os.name == 'nt' else ''))
    result = subprocess.run([str(executable), *map(str, arguments)], cwd=ROOT, capture_output=True)
    text = (result.stdout + result.stderr).decode('utf-8', errors='replace').replace('\r\n', '\n')
    if result.returncode:
        print(text, end='')
        raise RuntimeError('{} failed ({})'.format(tool, result.returncode))
    return text


def compile_java(jdk, destination, sources, dependencies):
    destination.mkdir(parents=True, exist_ok=True)
    output = run(jdk, 'javac', '--release', '8', '-Xlint:-options', '-encoding', 'UTF-8', '-proc:none',
                 '-cp', classpath(*dependencies), '-d', destination, *sources)
    if output:
        print(output, end='')
    classes = sorted(destination.rglob('*.class'))
    require(classes, 'No classes compiled')
    for path in classes:
        require(int.from_bytes(path.read_bytes()[6:8], 'big') == 52,
                'Every new Java helper/test must target Java 8: ' + path.as_posix())
    return len(classes)


def protected_hashes():
    recorded = json.loads((HERE / 'mouse-wheel-baseline.json').read_text(encoding='utf-8'))
    expected = {name: digest for name, digest in recorded.items() if name != DEST.relative_to(ROOT).as_posix()}
    actual = {name: sha256((ROOT / name).read_bytes()) for name in expected}
    require(actual == expected, 'Existing components optimization/helper changed')
    return actual


def signed_entry(name):
    return re.fullmatch(r'META-INF/[^/]+\.(?:SF|RSA|DSA|EC)', name, re.IGNORECASE) is not None


def make_candidate(baseline, runtime, output):
    replacements = {name: (runtime / name).read_bytes() for name in (TARGET, HELPER, MANIFEST)}
    with zipfile.ZipFile(baseline) as source, zipfile.ZipFile(output, 'w') as candidate:
        require(len(source.namelist()) == len(set(source.namelist())), 'Duplicate baseline archive entry')
        candidate.comment = source.comment
        names = set(source.namelist())
        for entry in source.infolist():
            if not signed_entry(entry.filename):
                candidate.writestr(entry, replacements.get(entry.filename, source.read(entry)))
        for name in sorted(set(replacements) - names):
            entry = zipfile.ZipInfo(name, (2020, 1, 1, 0, 0, 0))
            entry.compress_type = zipfile.ZIP_DEFLATED
            entry.create_system = 0
            entry.external_attr = 0x20
            candidate.writestr(entry, replacements[name])
    with zipfile.ZipFile(baseline) as source, zipfile.ZipFile(output) as candidate:
        old = set(source.namelist())
        new = set(candidate.namelist())
        removed = sorted(old - new)
        added = sorted(new - old)
        changed = sorted(name for name in old & new if source.read(name) != candidate.read(name))
        require(all(signed_entry(n) for n in removed), 'Unrelated archive entry removed: ' + repr(removed))
        require(set(added) <= {HELPER}, 'Unexpected helper/fixture packaged: ' + repr(added))
        require(set(changed) <= {TARGET, HELPER, MANIFEST}, 'Unrelated archive payload changed: ' + repr(changed))
        require(not any(signed_entry(n) for n in new), 'Invalid vendor signature blocks remain')
        require(source.comment == candidate.comment, 'Archive comment changed')
        require(candidate.testzip() is None, 'Candidate archive has a bad CRC')
        require(all(int.from_bytes(candidate.read(n)[6:8], 'big') == 52 for n in (TARGET, HELPER)),
                'Patched runtime classes must remain Java 8')
        expected_order = [n for n in source.namelist() if not signed_entry(n)] + added
        require(candidate.namelist() == expected_order, 'Existing archive entry order changed')
        return {'changed_entries': changed, 'added_entries': added, 'removed_signature_entries': removed,
                'unchanged_payload_entries': len(old & new) - len(changed)}


def inspect_bytecode(jdk, baseline):
    text = 'Installed backend: LWJGLY 2.8.0; no lwjgl3ify JAR is installed in this instance.\n\n'
    text += run(jdk, 'javap', '-classpath', baseline, '-p', '-c',
                'hellfirepvp.modularmachinery.client.ClientMouseJEIGuiEventHandler')
    for backend in (LWJGLY, LEGACY):
        text += '\n' + backend.relative_to(ROOT).as_posix() + '\n'
        output = run(jdk, 'javap', '-classpath', backend, '-p', '-c', 'org.lwjgl.input.Mouse')
        for block in re.split(r'(?=^  (?:public|private|protected|static))', output, flags=re.MULTILINE):
            if any(token in block for token in (' current;', 'eventWheelCarry;', ' event_dwheel;',
                                               'getEventDWheel()', 'next()')):
                text += block
    text += run(jdk, 'javap', '-classpath', LWJGLY, '-p', 'com.cleanroommc.lwjgly.spi.WindowBridge$MouseEvent')
    (HERE / 'mouse-wheel-inspection.txt').write_text(text, encoding='utf-8', newline='\n')


def build(options):
    jdk = options.jdk.resolve()
    require(all(p.is_file() for p in [LWJGLY, LEGACY, CLEANROOM, *ASM]), 'Required installed offline dependency missing')
    protected = protected_hashes()
    installed = sha256(DEST.read_bytes())
    WORK.mkdir(exist_ok=True)
    baseline = WORK / 'baseline.jar'
    if options.input:
        baseline.write_bytes(options.input.resolve().read_bytes())
    elif not baseline.exists():
        baseline.write_bytes(DEST.read_bytes())
    initial = sha256(baseline.read_bytes())
    with zipfile.ZipFile(baseline) as jar:
        require(TARGET in jar.namelist(), 'Wrong ModularMachinery input JAR')
    inspect_bytecode(jdk, baseline)
    builders = WORK / 'builders'
    runtime = WORK / 'runtime'
    fixtures = WORK / 'tests'
    # Only fresh compilation outputs are packaged; unrelated components sources are not rebuilt.
    for folder in (builders, runtime, fixtures):
        if folder.exists():
            resolved = folder.resolve()
            require(WORK.resolve() in resolved.parents, 'Build output escaped patch directory')
            shutil.rmtree(resolved)
    compiled = compile_java(jdk, builders, [HERE / 'PatchMouseWheel.java'], ASM)
    runtime.mkdir()
    run(jdk, 'java', '-Xverify:all', '-cp', classpath(builders, *ASM),
        'PatchMouseWheel', baseline, runtime)
    compiled += compile_java(jdk, runtime, [HERE / 'MouseWheelCompat.java'], [LEGACY])
    candidate = WORK / DEST.name
    archive = make_candidate(baseline, runtime, candidate)
    sources = sorted((HERE / 'tests').rglob('*.java'))
    compiled += compile_java(jdk, fixtures, sources, [builders, candidate, LEGACY, CLEANROOM, *ASM])

    # One targeted suite, with one isolated JVM per real backend (no network/game/native window).
    outputs = []
    for backend, name in ((LWJGLY, 'LWJGLY-2.8.0'), (LEGACY, 'LWJGL2-2.9.4')):
        output = run(jdk, 'java', '-Xverify:all', '-ea', '-cp',
                     classpath(fixtures, builders, candidate, backend, *ASM),
                     'MouseWheelBehaviorTest', baseline, candidate, name)
        require('PASS ' + name in output, 'Targeted behavior verifier did not finish')
        require('NoSuchFieldException' not in output and 'ERROR' not in output, 'Mouse initialization emitted an error')
        outputs.append(output)
        print(output, end='')
    require(protected_hashes() == protected, 'Existing components optimization changed during verification')
    require(sha256(DEST.read_bytes()) == installed, 'Target JAR changed concurrently; refusing to overwrite it')
    digest = sha256(candidate.read_bytes())
    if options.apply:
        # Windows scanners can deny rename sharing; replace only this explicitly owned file's content.
        DEST.write_bytes(candidate.read_bytes())
        require(sha256(DEST.read_bytes()) == digest, 'Installed JAR differs from the verified candidate')
    metrics = {
        'input_sha256': initial,
        'jar': DEST.relative_to(ROOT).as_posix(),
        'jar_sha256': digest,
        'applied': options.apply,
        'java_release': 8,
        'all_compiled_classes_major': 52,
        'compiled_class_count': compiled,
        'offline_behavior_tests': [o.strip() for o in outputs],
        'protected_files_sha256': protected,
        **archive,
    }
    (HERE / 'mouse-wheel-test-results.txt').write_text(''.join(outputs), encoding='utf-8', newline='\n')
    (HERE / 'mouse-wheel-verification.json').write_text(json.dumps(metrics, indent=2) + '\n',
                                                       encoding='utf-8', newline='\n')
    print(json.dumps(metrics, indent=2))


if __name__ == '__main__':
    default_java = shutil.which('javac')
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jdk', type=Path, default=Path(default_java).parent.parent if default_java else Path('F:/java21'))
    parser.add_argument('--input', type=Path, help='Optional original or already patched ModularMachinery JAR')
    parser.add_argument('--apply', action='store_true', help='Install only after the targeted offline suite passes')
    build(parser.parse_args())
