"""Build one OptiRefine entry, one focused offline suite, optionally install only that JAR."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import runpy
import shutil
import struct
import subprocess
import sys
from zipfile import ZipFile

sys.dont_write_bytecode = True
HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
WORK = HERE / '.work'
EVIDENCE = HERE / 'evidence'
TARGET = ROOT / 'instance/game/mods/optirefine-0.3.0-alpha.jar'
BASELINE = WORK / 'optirefine-before-memory.jar'
ENTRY = 'mods/Hileb/optirefine/mixin/defaults/minecraft/client/renderer/chunk/MixinChunkRenderDispatcher.class'
BASELINE_SHA = '265a49c249bff84a0c9a721f94e17ebcc8cd4241638dba741919e0f4e986fca2'
JDK = Path(os.environ['APPDATA']) / 'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin'


def sha(data):
    return hashlib.sha256(data).hexdigest()


def run(command, log):
    command = list(map(str, command))
    result = subprocess.run(command, cwd=WORK, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    log.write_bytes(result.stdout)
    output = result.stdout.decode('utf-8', errors='replace').replace('\r\n', '\n')
    if output:
        print(output, end='')
    if result.returncode:
        raise RuntimeError(str(log.name) + ' failed: exit ' + str(result.returncode))
    return output


def verify_raw_methods(before, after):
    io = runpy.run_path(str(ROOT / 'patches/fml-transformer-fastpath/build.py'))
    op, prefix_before, methods_before, attrs_before = io['class_parts'](before)
    np, prefix_after, methods_after, attrs_after = io['class_parts'](after)
    assert int.from_bytes(after[6:8], 'big') == 52
    assert before[10:op] == after[10:op] and np >= op, 'Original constant pool modified'
    assert prefix_before == prefix_after and attrs_before == attrs_after, 'Original fields/attributes changed'
    assert methods_after[:len(methods_before)] == methods_before, 'Original method_info bytes changed'
    assert len(methods_after) == len(methods_before) + 1
    assert methods_after[-1][0] == (b'optiRefine$limitAutomaticBuilderPool', b'(I)I')
    return {key[0].decode() + key[1].decode(): sha(raw) for key, raw in methods_before}


def entry_audit(before, after):
    raw_before, raw_after = before.read_bytes(), after.read_bytes()
    with ZipFile(before) as old, ZipFile(after) as new:
        assert old.namelist() == new.namelist() and new.testzip() is None
        old_entries, new_entries = old.infolist(), new.infolist()
        assert len(old_entries) == 419
        old_ends = [e.header_offset for e in old_entries[1:]] + [old.start_dir]
        new_ends = [e.header_offset for e in new_entries[1:]] + [new.start_dir]
        records = {}
        central_old = old.start_dir
        central_new = new.start_dir
        for left, right, old_end, new_end in zip(old_entries, new_entries, old_ends, new_ends):
            name = left.filename
            payload_before, payload_after = old.read(left), new.read(right)
            local_before = raw_before[left.header_offset:old_end]
            local_after = raw_after[right.header_offset:new_end]
            length_before = 46 + sum(struct.unpack_from('<HHH', raw_before, central_old + 28))
            length_after = 46 + sum(struct.unpack_from('<HHH', raw_after, central_new + 28))
            directory_before = raw_before[central_old:central_old + length_before]
            directory_after = raw_after[central_new:central_new + length_after]
            same_central = directory_before[:42] + directory_before[46:] == directory_after[:42] + directory_after[46:]
            unchanged = name != ENTRY
            if unchanged:
                assert payload_before == payload_after and local_before == local_after and same_central, name
            records[name] = {'before_sha256': sha(payload_before), 'after_sha256': sha(payload_after),
                             'before_raw_local_sha256': sha(local_before), 'after_raw_local_sha256': sha(local_after),
                             'unchanged': unchanged, 'central_unchanged_except_offset': same_central}
            central_old += length_before
            central_new += length_after
        assert sum(not e['unchanged'] for e in records.values()) == 1
        return records


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apply', action='store_true')
    options = parser.parse_args()
    WORK.mkdir(exist_ok=True)
    EVIDENCE.mkdir(exist_ok=True)
    assert BASELINE.exists(), 'Run inspect.py once to retain baseline first'
    assert sha(BASELINE.read_bytes()) == BASELINE_SHA, 'Saved baseline changed'
    if options.apply:
        assert sha(TARGET.read_bytes()) == BASELINE_SHA, 'Target changed; refusing to overwrite another worker'
    asm = [ROOT / ('instance/libraries/org/ow2/asm/' + name + '/9.10.1/' + name + '-9.10.1.jar')
           for name in ('asm', 'asm-tree', 'asm-analysis', 'asm-commons', 'asm-util')]
    classes = WORK / 'tools'
    classes.mkdir(exist_ok=True)
    cp = lambda paths: os.pathsep.join(map(str, paths))
    run([shutil.which('javac'), '--release', '8', '-encoding', 'UTF-8', '-proc:none',
         '-cp', cp(asm), '-d', classes, HERE / 'PatchBuilderPool.java', HERE / 'VerifyBuilderPool.java'],
        EVIDENCE / 'compile.log')
    replacement = WORK / 'patched' / ENTRY
    run([shutil.which('java'), '-Xverify:all', '-cp', cp([classes, *asm]), 'PatchBuilderPool',
         BASELINE, replacement], EVIDENCE / 'patch.log')
    with ZipFile(BASELINE) as jar:
        methods = verify_raw_methods(jar.read(ENTRY), replacement.read_bytes())
    candidate = WORK / 'optirefine-0.3.0-alpha.jar'
    zip_io = runpy.run_path(str(ROOT / 'patches/foamfix-dedup-presize/raw_jar.py'))
    main_zip = zip_io['main']
    main_zip.__globals__['ENTRY'] = ENTRY
    arguments = sys.argv
    try:
        sys.argv = ['raw_jar.py', str(BASELINE), str(replacement), str(candidate), str(EVIDENCE / 'zip-summary.json')]
        main_zip()
    finally:
        sys.argv = arguments
    entries = entry_audit(BASELINE, candidate)
    dependencies = [ROOT / 'instance/libraries/com/cleanroommc/cleanmix/0.9.0/cleanmix-0.9.0.jar',
                    ROOT / 'instance/libraries/com/google/guava/guava/21.0/guava-21.0.jar',
                    ROOT / 'instance/libraries/com/google/code/gson/gson/2.8.0/gson-2.8.0.jar']
    tests = run([JDK / 'java.exe', '-Xverify:all', '-Xmx256m', '-XX:MaxDirectMemorySize=512m',
                 '-cp', cp([classes, *asm, *dependencies]), 'VerifyBuilderPool', HERE, replacement],
                EVIDENCE / 'test-java25.log')
    tests += run(['F:/java8/bin/java.exe', '-Xverify:all', '-Xmx128m', '-cp', cp([classes, *asm]),
                  'VerifyBuilderPool', HERE, replacement, 'java8'], EVIDENCE / 'test-java8.log')
    run([shutil.which('javap'), '-J-Duser.language=en', '-p', '-c', '-v', replacement],
        EVIDENCE / 'dispatcher-after.javap.txt')
    for generated in classes.rglob('*.class'):
        assert int.from_bytes(generated.read_bytes()[6:8], 'big') == 52, generated
    report = {'baseline_sha256': BASELINE_SHA, 'patched_sha256': sha(candidate.read_bytes()),
              'changed_entries': [ENTRY], 'unchanged_entries': 418, 'unchanged_raw_local_records': 418,
              'original_method_info_bytes_preserved': methods, 'runtime_class_major': 52,
              'automatic_pool_before': 10, 'automatic_pool_after': 6,
              'main_thread_dedicated_region_builders': 1, 'worker_budget_unchanged': 10,
              'region_initial_direct_bytes_normal_and_pbr': 10 * 1048576,
              'initial_direct_bytes_before': 110 * 1048576, 'initial_direct_bytes_after': 70 * 1048576,
              'initial_direct_capacity_reduction_bytes': 40 * 1048576,
              'builder_reclamation_implemented': False, 'minecraft_launched': False,
              'working_set_savings_measured': False, 'applied': False}
    if options.apply:
        assert sha(TARGET.read_bytes()) == BASELINE_SHA, 'Target changed while verifying; refusing overwrite'
        TARGET.write_bytes(candidate.read_bytes())
        assert sha(TARGET.read_bytes()) == report['patched_sha256'], 'Installed hash mismatch'
        report['applied'] = True
    (EVIDENCE / 'entry-hashes.json').write_text(json.dumps(entries, indent=2) + '\n', encoding='utf-8')
    (HERE / 'verification.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    (HERE / 'test-results.txt').write_text(tests, encoding='utf-8')
    print(json.dumps(report, indent=2))


if __name__ == '__main__':
    main()
