#!/usr/bin/env python3
"""Retire Foundation's existing startup index using its existing post-init hook."""
import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import shutil
import struct
import subprocess
import sys
import zipfile

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[2]
WORK = HERE / '.work'
TARGET = REPO / 'instance/libraries/top/outlands/foundation/0.22.2/foundation-0.22.2.jar'
ENTRY = 'top/outlands/foundation/boot/ActualClassLoader.class'

def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

def module(name, path):
    spec = importlib.util.spec_from_file_location(name, path)
    result = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(result)
    return result

def run(args, name):
    result = subprocess.run([str(arg) for arg in args], cwd=REPO, capture_output=True)
    (WORK / (name + '.log')).write_bytes(result.stdout + result.stderr)
    print(name, result.returncode, flush=True)
    if result.returncode:
        print((result.stdout + result.stderr).decode('utf-8', errors='replace')[-16000:])
        raise RuntimeError(name + ' failed')
    return result.stdout.decode('utf-8', errors='replace')

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apply', action='store_true')
    args = parser.parse_args()
    WORK.mkdir(exist_ok=True)
    baseline = WORK / 'foundation-baseline.jar'
    if not baseline.exists(): shutil.copyfile(TARGET, baseline)
    original_sha = sha(TARGET)
    with zipfile.ZipFile(TARGET) as jar:
        if b'gc112$retiredJarResourceIndex' in jar.read(ENTRY):
            raise RuntimeError('Already applied; use the recorded baseline for a deliberate rebuild')
    if sha(baseline) != original_sha: raise RuntimeError('Target differs from saved baseline')
    jdk = Path(os.environ['APPDATA']) / 'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon'
    java, javac = jdk / 'bin/java.exe', jdk / 'bin/javac.exe'
    asm = REPO / 'instance/libraries/org/ow2/asm/asm/9.10.1/asm-9.10.1.jar'
    classes = WORK / 'classes'
    classes.mkdir(exist_ok=True)
    run([javac, '--release', '8', '-g:none', '-encoding', 'UTF-8', '-cp', asm, '-d', classes,
         HERE / 'PatchPostInitIndex.java', HERE / 'VerifyPostInitIndex.java'], 'compile-release8')
    for path in classes.rglob('*.class'):
        assert struct.unpack_from('>H', path.read_bytes(), 6)[0] == 52, path
    replacement = WORK / 'ActualClassLoader.class'
    run([java, '-Xverify:all', '-cp', os.pathsep.join(map(str, (classes, asm))),
         'PatchPostInitIndex', baseline, replacement], 'patch-loader')
    # Reuse the already tested raw-record packager and method preservation reader.
    raw = module('gc112_raw_jar', REPO / 'patches/foamfix-dedup-presize/raw_jar.py')
    raw.ENTRY = ENTRY
    candidate = WORK / 'foundation-retired-index.jar'
    old_argv = sys.argv
    try:
        sys.argv = ['raw_jar.py', str(baseline), str(replacement), str(candidate), str(WORK / 'raw-preservation.json')]
        raw.main()
    finally:
        sys.argv = old_argv
    old = module('gc112_foundation_build', REPO / 'patches/foundation-jar-index/build.py')
    with zipfile.ZipFile(baseline) as before, zipfile.ZipFile(candidate) as after:
        bm, _ = old.class_methods(before.read(ENTRY))
        am, _ = old.class_methods(after.read(ENTRY))
        changed = {'findResource', 'findResources', 'addURL', 'close', 'gc112$finishFileClassBytes'}
        preserved = []
        for key, value in bm.items():
            if key[0] not in changed:
                assert am[key] == value, key
                preserved.append(''.join(key))
        assert before.read('top/outlands/foundation/boot/FileClassBytes.class') == after.read('top/outlands/foundation/boot/FileClassBytes.class')
        index_entries = [name for name in before.namelist() if '/JarResourceIndex' in name]
        assert index_entries and all(before.read(n) == after.read(n) for n in index_entries)
        assert struct.unpack_from('>H', after.read(ENTRY), 6)[0] == struct.unpack_from('>H', before.read(ENTRY), 6)[0] == 69
    libraries = [candidate, classes]
    for line in (REPO / 'instance/classpath.txt').read_text(encoding='utf-8').splitlines():
        path = REPO / 'instance' / line.replace(chr(92), '/')
        if line.strip() and path != TARGET: libraries.append(path)
    cp = os.pathsep.join(str(path.relative_to(REPO)) for path in libraries)
    output = run([java, '-Xverify:all', '-Xms128m', '-Xmx768m', '-Dstdout.encoding=UTF-8',
                  '-Dstderr.encoding=UTF-8', '--add-opens=java.base/java.lang=ALL-UNNAMED',
                  '--add-opens=java.base/java.net=ALL-UNNAMED', '-cp', cp,
                  'VerifyPostInitIndex', REPO, WORK], 'verify-lifecycle')
    print(output[-4000:])
    report = json.loads((WORK / 'raw-preservation.json').read_text())
    report.update({'compiledClassMajor': 52, 'originalLoaderMajorPreserved': 69,
                   'byteIdenticalOriginalMethods': preserved, 'unchangedIndexClasses': index_entries,
                   'verification': output.strip(), 'applied': False})
    if args.apply:
        assert sha(TARGET) == original_sha, 'Concurrent target modification; refusing apply'
        os.replace(candidate, TARGET)
        report['applied'] = True
    (HERE / 'verification.json').write_text(json.dumps(report, indent=2, ensure_ascii=False) + '\n', encoding='utf-8')
    print('APPLIED' if args.apply else 'CANDIDATE', report['patched_sha256'])

if __name__ == '__main__':
    sys.dont_write_bytecode = True
    main()
