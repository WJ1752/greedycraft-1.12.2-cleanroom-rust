#!/usr/bin/env python3
"""Offline, class-directory-only CraftTweaker logger component build."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import struct
import subprocess
import zipfile

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[2]
WORK = HERE / '.work'
BASELINE = HERE.parent / 'work/CraftTweaker.before.jar'
BASELINE_SHA256 = '5069db731ffe39a9c707aeac0bafb630b209f267134459327bf22b19e18cd306'
CHANGED = (
    'crafttweaker/api/logger/FileLogger',
    'crafttweaker/mc1120/logger/MCLogger',
    'crafttweaker/runtime/CrTTweaker',
    'crafttweaker/mc1120/CraftTweaker',
)
EVIDENCE = CHANGED + (
    'crafttweaker/api/logger/MTLogger', 'crafttweaker/runtime/ILogger',
    'crafttweaker/runtime/ScriptLoader', 'crafttweaker/CraftTweakerAPI',
    'crafttweaker/zenscript/CrTErrorLogger',
    'crafttweaker/zenscript/CrtStoringErrorLogger',
)


def java_bin():
    return (Path(os.environ['APPDATA']) /
            'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin')


def asm_classpath():
    return os.pathsep.join(str(p) for p in sorted(
        (REPO / 'instance/libraries/org/ow2/asm').glob('*/9.10.1/*.jar')))


def run(arguments, label, jdk=None):
    result = subprocess.run([str(a) for a in arguments], cwd=HERE,
                            stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    WORK.mkdir(parents=True, exist_ok=True)
    (WORK / (label + '.stdout.txt')).write_bytes(result.stdout)
    (WORK / (label + '.stderr.txt')).write_bytes(result.stderr)
    if result.returncode:
        raise RuntimeError(f'{label} failed ({result.returncode}):\n' +
                           result.stdout.decode('utf-8', errors='replace') +
                           result.stderr.decode('utf-8', errors='replace'))
    return result


def capture_evidence(baseline, jdk):
    evidence = HERE / 'evidence'
    evidence.mkdir(exist_ok=True)
    metadata = {'baseline_sha256': hashlib.sha256(baseline.read_bytes()).hexdigest(),
                'classes': {}}
    with zipfile.ZipFile(baseline) as jar:
        for name in EVIDENCE:
            data = jar.read(name + '.class')
            metadata['classes'][name] = {
                'sha256': hashlib.sha256(data).hexdigest(),
                'major': struct.unpack_from('>H', data, 6)[0],
            }
            result = subprocess.run([str(jdk / 'javap.exe'),
                '-J-Duser.language=en', '-J-Dfile.encoding=UTF-8',
                '-J-Dstdout.encoding=UTF-8', '-J-Dstderr.encoding=UTF-8',
                '-p', '-c', '-s', '-classpath', str(baseline), name.replace('/', '.')],
                stdout=subprocess.PIPE, stderr=subprocess.PIPE, check=True)
            (evidence / (name.replace('/', '.') + '.javap.txt')).write_bytes(result.stdout)
    (evidence / 'baseline.json').write_text(json.dumps(metadata, indent=2) + '\n', encoding='utf-8')


def build(baseline=BASELINE, output_dir=None, *, jdk=None, tools_dir=None, evidence=False):
    """Compile helper (--release 8) and patcher; emit four patched classes + helper.

    The caller owns composition of overlapping class outputs. Input is opened read-only.
    No JAR is created, repackaged, replaced, or applied by this module.
    """
    baseline = Path(baseline).resolve()
    output = Path(output_dir or WORK / 'classes').resolve()
    tools = Path(tools_dir or WORK / 'tools').resolve()
    jdk = Path(jdk or java_bin())
    output.mkdir(parents=True, exist_ok=True)
    tools.mkdir(parents=True, exist_ok=True)
    options = ['-J-Duser.language=en', '-J-Dstdout.encoding=UTF-8',
               '-J-Dstderr.encoding=UTF-8', '-encoding', 'UTF-8', '-g:none']
    run([jdk / 'javac.exe', *options, '--release', '8', '-Xlint:-options', '-d', output,
         HERE / 'StartupLogBuffer.java'], 'compile-helper')
    run([jdk / 'javac.exe', *options, '-cp', asm_classpath(), '-d', tools,
         REPO / 'patches/JeiFoamPatchIO.java', HERE / 'PatchCraftTweakerLogger.java'],
        'compile-patcher')
    tool_cp = os.pathsep.join((str(tools), asm_classpath()))
    run([jdk / 'java.exe', '-cp', tool_cp, 'PatchCraftTweakerLogger', baseline, output],
        'patch-classes')
    for path in output.rglob('*.class'):
        if struct.unpack_from('>H', path.read_bytes(), 6)[0] != 52:
            raise AssertionError(f'Expected class major 52: {path}')
    if evidence:
        capture_evidence(baseline, jdk)
    return {'baseline': baseline, 'output': output, 'tools': tools, 'jdk': jdk,
            'tool_classpath': tool_cp}


def verify(component):
    baseline, output, tools, jdk = (component[k] for k in ('baseline', 'output', 'tools', 'jdk'))
    before_hash = hashlib.sha256(baseline.read_bytes()).hexdigest()
    if before_hash != BASELINE_SHA256:
        raise AssertionError('Differential suite requires the pinned original baseline')
    tests = WORK / 'tests'
    tests.mkdir(parents=True, exist_ok=True)
    test_cp = os.pathsep.join((str(output), str(baseline)))
    sources = sorted((HERE / 'tests').rglob('*.java'))
    run([jdk / 'javac.exe', '-J-Dstdout.encoding=UTF-8', '-J-Dstderr.encoding=UTF-8',
         '--release', '8', '-Xlint:-options', '-encoding', 'UTF-8', '-g:none', '-cp',
         os.pathsep.join((test_cp, component['tool_classpath'])), '-d', tests, *sources],
        'compile-tests')
    proof_cp = os.pathsep.join((str(tests), component['tool_classpath']))
    run([jdk / 'java.exe', '-Xverify:all', '-cp', proof_cp, 'LoggerBytecodeProof',
         baseline, output, WORK / 'scope-fixtures'], 'bytecode-proof')
    snapshots = {}
    for variant in ('original', 'patched'):
        cp = os.pathsep.join(([str(output)] if variant == 'patched' else []) +
                             [str(tests), str(baseline), str(output), str(WORK / 'scope-fixtures')])
        for mode in ('normal', 'shutdown'):
            destination = WORK / 'results' / variant / mode
            destination.mkdir(parents=True, exist_ok=True)
            result = run([jdk / 'java.exe', '-Xverify:all',
                '--add-opens=java.base/java.io=ALL-UNNAMED',
                '--add-opens=java.base/sun.nio.cs=ALL-UNNAMED',
                '-Dfile.encoding=windows-1252', '-Dstdout.encoding=UTF-8',
                '-Dstderr.encoding=UTF-8', '-Duser.language=en', '-cp', cp,
                'LoggerDifferential', variant, mode, destination], f'{variant}-{mode}')
            if result.stderr:
                raise AssertionError(f'Unexpected stderr in {variant}-{mode}: {result.stderr!r}')
            snapshots[(variant, mode)] = {p.name: p.read_bytes() for p in destination.iterdir()
                                           if p.suffix in ('.log', '.snapshot', '.txt')}
    comparisons = []
    for mode in ('normal', 'shutdown'):
        original, patched = snapshots[('original', mode)], snapshots[('patched', mode)]
        if original.keys() != patched.keys():
            raise AssertionError(f'Different artifact lists: {mode}')
        for name, data in original.items():
            if data != patched[name]:
                raise AssertionError(f'Output bytes differ: {mode}/{name}')
            comparisons.append({'artifact': f'{mode}/{name}', 'bytes': len(data),
                                'sha256': hashlib.sha256(data).hexdigest()})
    if hashlib.sha256(baseline.read_bytes()).hexdigest() != before_hash:
        raise AssertionError('Read-only baseline changed')
    report = {'baseline_sha256': before_hash, 'baseline_unchanged': True,
              'class_major': 52, 'game_launched': False, 'jar_applied': False,
              'benchmarks_run': False, 'output_byte_comparisons': comparisons,
              'test_stdout': {n: (WORK / (n + '.stdout.txt')).read_text(encoding='utf-8')
                              for n in ('bytecode-proof', 'original-normal', 'patched-normal',
                                        'original-shutdown', 'patched-shutdown')}}
    (HERE / 'verification.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    print(f'PASS: {len(comparisons)} byte-identical artifacts; JVM/ASM checks; no game or benchmark')
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--baseline', type=Path, default=BASELINE)
    parser.add_argument('--output', type=Path)
    parser.add_argument('--verify', action='store_true')
    parser.add_argument('--evidence', action='store_true')
    args = parser.parse_args()
    component = build(args.baseline, args.output, evidence=args.evidence)
    if args.verify:
        verify(component)
    else:
        print('CLASSES ONLY:', component['output'])


if __name__ == '__main__':
    main()
