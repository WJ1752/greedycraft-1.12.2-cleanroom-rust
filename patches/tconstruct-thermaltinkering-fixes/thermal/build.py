"""Build Java 8 bytecode, run one offline differential suite, then optionally install."""
import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import runpy
import struct
import subprocess
import sys
import zipfile

sys.dont_write_bytecode = True
import cases
import fixtures

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[2]
WORK = HERE / '.work'
TARGET = REPO / 'instance/game/mods/ThermalTinkering-1.12.2-2.0.1.jar'
ORIGINAL = HERE / 'ThermalTinkering-1.12.2-2.0.1.original.jar'
ENTRY = 'me/samboycoding/thermaltinkering/ThermalTinkering.class'
JDK = Path(os.environ['APPDATA']) / (
    'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin')


def sha(data):
    return hashlib.sha256(data).hexdigest()


def run(tool, *args):
    result = subprocess.run([str(JDK / (tool + '.exe')), *map(str, args)], cwd=WORK,
                            capture_output=True, text=True, encoding='utf-8', errors='replace')
    output = result.stdout + result.stderr
    if output:
        print(output, end='', flush=True)
    if result.returncode:
        raise RuntimeError(f'{tool} failed ({result.returncode}): {output}')
    return output


def main(install=False):
    WORK.mkdir(exist_ok=True)
    initial, original = TARGET.read_bytes(), ORIGINAL.read_bytes()
    previous_path = HERE / 'verification.json'
    previous = json.loads(previous_path.read_text(encoding='utf-8')) if previous_path.exists() else {}
    if initial != original:
        if install and previous.get('installed_sha256') == sha(initial):
            print('ThermalTinkering fix already installed; JAR bytes unchanged.')
            return
        raise RuntimeError('Installed JAR differs from preserved original; refusing to overwrite')
    corpus = cases.prepare(JDK / 'javap.exe', WORK)
    asm = sorted((REPO / 'instance/libraries/org/ow2/asm').glob('*/9.10.1/*.jar'))
    assert len(asm) >= 4
    libraries = REPO / 'instance/libraries'
    dependencies = [REPO / 'instance/game/mods/Mantle-1.12-1.3.3.55.jar'] + [
        libraries / name for name in (
            'com/google/guava/guava/21.0/guava-21.0.jar',
            'org/apache/commons/commons-lang3/3.5/commons-lang3-3.5.jar',
            'org/apache/logging/log4j/log4j-api/2.26.0/log4j-api-2.26.0.jar',
            'org/apache/logging/log4j/log4j-core/2.26.0/log4j-core-2.26.0.jar')]
    assert all(p.is_file() for p in dependencies)
    tools, stubs, runtime = [WORK / name for name in ('tools', 'stubs', 'runtime')]
    for directory in (tools, stubs, runtime):
        directory.mkdir(exist_ok=True)
    shared_io = WORK / 'JeiFoamPatchIO.java'
    # Reuse the shared ASM framework and its established Java 8 syntax lowering.
    lowering = runpy.run_path(str(REPO / 'patches/tconstruct-melting/build.py'))['java8_patch_io']
    lowering(REPO / 'patches/JeiFoamPatchIO.java', shared_io)
    options = ('--release', '8', '-encoding', 'UTF-8', '-proc:none', '-Xlint:-options')
    asmcp = os.pathsep.join(map(str, asm))
    run('javac', *options, '-cp', asmcp, '-d', tools, shared_io, HERE / 'PatchThermalTinkering.java')
    source_files = fixtures.prepare(REPO, WORK)
    dependency_cp = os.pathsep.join(map(str, dependencies))
    run('javac', *options, '-cp', dependency_cp, '-d', stubs, *source_files)
    testcp = os.pathsep.join(map(str, [stubs, *dependencies]))
    run('javac', *options, '-cp', testcp, '-d', tools, HERE / 'IngotLookup.java',
        HERE / 'VerifyThermalTinkering.java')
    patchcp = os.pathsep.join(map(str, [tools, *asm]))
    run('java', '-cp', patchcp, 'PatchThermalTinkering', ORIGINAL, tools / 'IngotLookup.class', runtime)
    replacement = (runtime / ENTRY).read_bytes()
    assert struct.unpack_from('>H', replacement, 6)[0] == 52
    assert all(struct.unpack_from('>H', p.read_bytes(), 6)[0] == 52
               for directory in (tools, stubs, runtime) for p in directory.rglob('*.class'))
    # Preserve unrelated compressed ZIP records using the existing overlay framework.
    spec = importlib.util.spec_from_file_location('thermal_zip_io', REPO / 'patches/geckolib-tree-index/run.py')
    archive = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(archive)
    archive.WORK = WORK
    candidate = WORK / 'ThermalTinkering-candidate.jar'
    archive.patch_zip(ORIGINAL, candidate, {ENTRY: replacement})
    old_records, old_comment = archive.records(ORIGINAL)
    new_records, new_comment = archive.records(candidate)
    new_by_name = {name: (local, central) for name, local, central in new_records}
    with zipfile.ZipFile(ORIGINAL) as old, zipfile.ZipFile(candidate) as new:
        assert new.testzip() is None and old.namelist() == new.namelist()
        changed = [name for name in old.namelist() if old.read(name) != new.read(name)]
        assert changed == [ENTRY] and old_comment == new_comment
    for name, local, central in old_records:
        if name != ENTRY:
            new_local, new_central = new_by_name[name]
            assert local == new_local
            assert central[:42] + central[46:] == new_central[:42] + new_central[46:]
    output = run('java', '-Xverify:all', '-Dfile.encoding=UTF-8', '-cp',
                 str(tools) + os.pathsep + testcp, 'VerifyThermalTinkering',
                 ORIGINAL, candidate, WORK / 'reference-cases.tsv', WORK)
    (HERE / 'test-results.txt').write_text(output.replace('\r\n', '\n'), encoding='utf-8')
    results = json.loads((WORK / 'results.json').read_text(encoding='utf-8'))
    assert results['suite'] == 'PASS' and results['patched_error_logs'] == 0
    assert TARGET.read_bytes() == initial, 'Concurrent target mutation'
    digest = sha(candidate.read_bytes())
    if install:
        TARGET.write_bytes(candidate.read_bytes())
        assert sha(TARGET.read_bytes()) == digest
    verification = dict(suite='PASS', baseline_sha256=sha(original), candidate_sha256=digest,
                        installed_sha256=sha(TARGET.read_bytes()), installed=install,
                        changed_entries=changed, added_entries=[], runtime_class_major=52,
                        all_new_classes_release=8, basic_verifier='PASS', jvm_verify_all='PASS',
                        zip_crc='PASS', unchanged_raw_zip_records=len(old_records) - 1,
                        corpus=corpus, results=results, test_suite_passes=1, minecraft_launched=False)
    previous_path.write_text(json.dumps(verification, indent=2) + '\n', encoding='utf-8')
    print('SHA-256:', digest, flush=True)
    print('Installed:', install, flush=True)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--install', action='store_true')
    main(parser.parse_args().install)
