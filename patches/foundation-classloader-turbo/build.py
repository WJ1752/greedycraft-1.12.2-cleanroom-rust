#!/usr/bin/env python3
"""Offline JDK 25 build; verify both candidates before --apply installs them."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent.parent
WORK = HERE / '.work'
JDK = Path(r'C:\Users\HP\AppData\Roaming\sunrise\launcher\minecraft\runtime\java-runtime-epsilon\windows-x64\java-runtime-epsilon')
TARGETS = [ROOT / 'instance/libraries/top/outlands/foundation/0.22.2/foundation-0.22.2.jar',
           ROOT / 'instance/game/mods/BetterFps-1.4.8.jar']
ENTRIES = ['top/outlands/foundation/boot/ActualClassLoader.class', 'guichaguri/betterfps/tweaker/Mappings.class']

def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

def run(tool, args):
    result = subprocess.run([str(JDK / 'bin' / (tool + '.exe')), *map(str, args)], cwd=ROOT,
                            stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    output = result.stdout.decode('utf-8', errors='replace')
    print(output, end='', flush=True)
    if result.returncode:
        raise RuntimeError(f'{tool} exited {result.returncode}')
    return output

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apply', action='store_true')
    args = parser.parse_args()
    WORK.mkdir(exist_ok=True)
    start = list(map(sha, TARGETS))
    baselines = [WORK / ('baseline-' + p.name) for p in TARGETS]
    candidates = [WORK / ('verified-' + p.name) for p in TARGETS]
    for target, baseline in zip(TARGETS, baselines):
        if not baseline.exists():
            shutil.copyfile(target, baseline)
    report_path = HERE / 'verification.json'
    previous = json.loads(report_path.read_text()) if report_path.exists() else {}
    for i, baseline in enumerate(baselines):
        assert start[i] in (sha(baseline), previous.get('sha256', {}).get(TARGETS[i].name)), 'Target changed since baseline'
    asm = [ROOT / f'instance/libraries/org/ow2/asm/{n}/9.10.1/{n}-9.10.1.jar'
           for n in ('asm', 'asm-tree', 'asm-analysis')]
    classes = WORK / 'classes'
    patched = [WORK / 'foundation-classes', WORK / 'betterfps-classes']
    for folder in [classes, *patched]:
        assert folder.resolve().is_relative_to(WORK.resolve())
        if folder.exists():
            shutil.rmtree(folder)
        folder.mkdir()
    cp = os.pathsep.join(map(str, [classes, *asm]))
    run('java', ['-version'])
    run('javac', ['--release', '8', '-g:none', '-encoding', 'UTF-8', '-cp', cp, '-d', classes, HERE / 'FastMapping.java'])
    run('javac', ['--release', '21', '-g:none', '-encoding', 'UTF-8', '-cp', cp, '-d', classes,
                  *[HERE / n for n in ('DirectZipClassReader.java', 'PrefixMatcher.java', 'PatchTurbo.java')]])
    for baseline, output, entry in zip(baselines, patched, ENTRIES):
        run('java', ['-Xverify:all', '-cp', cp, 'PatchTurbo', baseline, output, entry])
    for i, (baseline, candidate) in enumerate(zip(baselines, candidates)):
        additions = {p.relative_to(patched[i]).as_posix(): p.read_bytes() for p in patched[i].rglob('*.class')}
        prefix = 'top' if i == 0 else 'guichaguri'
        additions.update({p.relative_to(classes).as_posix(): p.read_bytes() for p in (classes / prefix).rglob('*.class')})
        with zipfile.ZipFile(baseline) as src, zipfile.ZipFile(candidate, 'w') as dst:
            dst.comment = src.comment
            for info in src.infolist():
                dst.writestr(info, additions.pop(info.filename, src.read(info.filename)))
            for name, data in sorted(additions.items()):
                info = zipfile.ZipInfo(name, (1980, 1, 1, 0, 0, 0))
                info.compress_type = zipfile.ZIP_DEFLATED
                dst.writestr(info, data)
        with zipfile.ZipFile(baseline) as src, zipfile.ZipFile(candidate) as dst:
            changed = {ENTRIES[i]}
            if i == 0:
                changed.add('top/outlands/foundation/boot/PrefixMatcher.class')
            for name in src.namelist():
                if name not in changed:
                    assert src.read(name) == dst.read(name), 'Unrelated entry changed: ' + name
    libs = [(ROOT / 'instance' / line.replace(chr(92), '/')).resolve()
            for line in (ROOT / 'instance/classpath.txt').read_text().splitlines() if line.strip()]
    runtime_cp = os.pathsep.join(map(str, [classes, *candidates, *asm, *[p for p in libs if p not in TARGETS]]))
    run('javac', ['--release', '21', '-g:none', '-encoding', 'UTF-8', '-cp', runtime_cp, '-d', classes, HERE / 'TurboTests.java'])
    output = run('java', ['-Xverify:all', '-Xms128m', '-Xmx1g', '-cp', runtime_cp, 'TurboTests', *baselines, *candidates,
                         ROOT / 'instance/versions/1.12.2/1.12.2.jar', WORK])
    (HERE / 'test-results.txt').write_text(output, encoding='utf-8')
    hashes = {p.name: sha(c) for p, c in zip(TARGETS, candidates)}
    report = {'baselineSha256': {p.name: sha(b) for p, b in zip(TARGETS, baselines)},
              'sha256': hashes, 'jdk': str(JDK), 'verification': 'ASM BasicVerifier + -Xverify:all',
              'unrelatedEntriesByteIdentical': True, 'installed': False,
              'benchmarks': [line for line in output.splitlines() if line.startswith('BENCH ')]}
    assert list(map(sha, TARGETS)) == start, 'Concurrent target modification'
    if args.apply:
        for target, candidate in zip(TARGETS, candidates):
            shutil.copyfile(candidate, target)
            assert sha(target) == sha(candidate)
        report['installed'] = True
    report_path.write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    print(json.dumps(report, indent=2))

if __name__ == '__main__':
    main()
