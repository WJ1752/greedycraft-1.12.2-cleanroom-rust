"""Build and test ProjectE's fixed-format item keys; apply only with --apply."""
import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
from zipfile import ZipFile

sys.dont_write_bytecode = True
HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
WORK = HERE / 'work'
TARGET = ROOT / 'instance/game/mods/ProjectE-1.12.2-PE1.4.1.jar'
OWNER = 'moze_intel/projecte/emc/json/NSSItem.class'
HELPER = 'moze_intel/projecte/emc/json/ItemKeyText.class'


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def run(jdk, tool, arguments, name):
    executable = jdk / 'bin' / (tool + ('.exe' if os.name == 'nt' else ''))
    command = [str(executable)] + list(map(str, arguments))
    process = subprocess.run(command, cwd=WORK, capture_output=True, text=True,
                             encoding='utf-8', errors='replace')
    output = process.stdout + process.stderr
    (WORK / (name + '.log')).write_text(output, encoding='utf-8')
    if process.returncode:
        raise RuntimeError(name + ' failed: ' + output[-6000:])
    return output


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--apply', action='store_true')
    parser.add_argument('--baseline', type=Path)
    parser.add_argument('--jdk', type=Path, default=Path(os.environ.get('APPDATA', '')) /
                        'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon')
    options = parser.parse_args()
    WORK.mkdir(parents=True, exist_ok=True)
    baseline = options.baseline.resolve() if options.baseline else WORK / 'ProjectE.before.jar'
    if not options.baseline:
        if baseline.exists() and sha(baseline) != sha(TARGET):
            raise RuntimeError('Saved baseline differs; use --baseline explicitly to reproduce')
        if not baseline.exists():
            shutil.copyfile(TARGET, baseline)
    original_sha = sha(baseline)
    with ZipFile(baseline) as jar:
        signatures = [n for n in jar.namelist() if n.upper().startswith('META-INF/') and
                      (n.upper().endswith(('.SF', '.RSA', '.DSA', '.EC')) or
                       n.upper().rsplit('/', 1)[-1].startswith('SIG-'))]
        if signatures:
            raise RuntimeError('Signed input requires explicit signature handling: ' + repr(signatures))
        if HELPER in jar.namelist():
            raise RuntimeError('Input already contains the new helper')
    asm = sorted((ROOT / 'instance/libraries/org/ow2/asm').glob('*/9.10.1/*.jar'))
    classpath = os.pathsep.join(map(str, asm))
    host = WORK / 'host'
    output = WORK / 'classes'
    tests = WORK / 'tests'
    for directory in (host, output, tests):
        directory.mkdir(exist_ok=True)
    run(options.jdk, 'javac', ['-encoding', 'UTF-8', '-cp', classpath, '-d', host,
        ROOT / 'patches/JeiFoamPatchIO.java', HERE / 'PatchItemKeyText.java'], 'compile-patcher')
    run(options.jdk, 'javac', ['--release', '8', '-encoding', 'UTF-8', '-d', output,
        HERE / 'ItemKeyText.java'], 'compile-helper')
    run(options.jdk, 'java', ['-cp', os.pathsep.join([str(host), classpath]),
        'PatchItemKeyText', baseline, output], 'patch-bytecode')
    run(options.jdk, 'javac', ['--release', '8', '-encoding', 'UTF-8', '-d', tests,
        HERE / 'ItemKeyTextTest.java'], 'compile-tests')
    test_output = run(options.jdk, 'java', ['-Xverify:all', '-Xms64m', '-Xmx512m', '-cp', tests,
        'ItemKeyTextTest', output], 'differential-benchmark')
    (HERE / 'test-results.txt').write_text(test_output, encoding='utf-8')
    print(test_output, end='', flush=True)
    spec = importlib.util.spec_from_file_location('existing_zip_copier',
        ROOT / 'patches/fml-transformer-fastpath/build.py')
    copier = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(copier)
    replacement = (output / OWNER).read_bytes()
    helper = (output / HELPER).read_bytes()
    assert int.from_bytes(replacement[6:8], 'big') == 52
    assert int.from_bytes(helper[6:8], 'big') == 52
    candidate = WORK / TARGET.name
    copier.write_candidate(baseline, candidate, {OWNER: replacement}, {HELPER: helper})
    with ZipFile(baseline) as before, ZipFile(candidate) as after:
        assert after.namelist() == before.namelist() + [HELPER]
        assert before.comment == after.comment
        preserved = 0
        for info in before.infolist():
            emitted = after.getinfo(info.filename)
            assert all(getattr(info, attr) == getattr(emitted, attr) for attr in copier.METADATA)
            if info.filename == OWNER:
                assert after.read(info.filename) == replacement
            else:
                assert before.read(info) == after.read(emitted), info.filename
                preserved += 1
        assert after.testzip() is None
    for which, source in [('before', baseline), ('after', candidate)]:
        text = run(options.jdk, 'javap', ['-c', '-p', '-classpath', source,
            'moze_intel.projecte.emc.json.NSSItem'], 'javap-' + which)
        (HERE / ('NSSItem.' + which + '.javap.txt')).write_text(text, encoding='utf-8')
    report = {
        'target': str(TARGET.relative_to(ROOT)).replace(os.sep, '/'),
        'baseline_sha256': original_sha, 'candidate_sha256': sha(candidate),
        'candidate': str(candidate.relative_to(ROOT)).replace(os.sep, '/'),
        'changed_entries': [OWNER], 'added_entries': [HELPER],
        'untouched_entry_payloads': preserved, 'unrelated_entry_mismatches': 0,
        'class_major': 52, 'asm_basic_verifier': 'all methods passed',
        'jar_signatures': signatures, 'extra_retained_data_structures': 0,
        'actual_original_and_transformed_method_slices': True,
        'full_modpack_launch': False, 'applied': False,
    }
    if options.apply:
        if sha(TARGET) != original_sha:
            raise RuntimeError('Target changed during build; refusing overwrite')
        os.replace(candidate, TARGET)
        assert sha(TARGET) == report['candidate_sha256']
        report['applied'] = True
    (HERE / 'verification.json').write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n',
                                           encoding='utf-8')
    print(json.dumps(report, ensure_ascii=False, indent=2))


if __name__ == '__main__':
    main()
