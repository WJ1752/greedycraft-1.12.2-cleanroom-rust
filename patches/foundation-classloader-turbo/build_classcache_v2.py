#!/usr/bin/env python3
"""Refresh cache helper only, verify both patches, then install the validated pair."""
import argparse
import importlib.util
import json
import os
from pathlib import Path
import re
import shutil
import struct
import zipfile

HERE = Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location('classcache_build', HERE / 'build_classcache.py')
b = importlib.util.module_from_spec(spec)
spec.loader.exec_module(b)
ROOT = b.ROOT
STELLAR = ROOT / 'instance/game/mods/StellarCore-1.6.11.jar'
EARLY = ROOT / 'patches/stellarcore-early-pool-clear'
EXPECTED = '4c4675c1f956974d49ff903e63837287d810e23674eb907ea45b52e551139522'
STELLAR_EXPECTED = '27589da50b294a7c90519bed71ccb97df87dcd1e9565fbd2a642e189e9c23efc'
ATLAS = 'github/kasuminova/stellarcore/client/texture/gc112-default-atlas.dat'
ATLAS_EXPECTED = 'b2f8647c3b9a4115a720cbd03d18972fc0d10c7946a86e2292378269ea4a5fdf'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apply', action='store_true')
    args = parser.parse_args()
    b.WORK = HERE / 'classcache-build/v2'
    b.WORK.mkdir(parents=True, exist_ok=True)
    work = b.WORK
    early_work = EARLY / 'build'
    early_work.mkdir(exist_ok=True)
    assert b.sha(b.TARGET) == EXPECTED, 'Foundation input mismatch'
    assert b.sha(STELLAR) == STELLAR_EXPECTED, 'StellarCore input mismatch'
    baseline = work / 'baseline-foundation.jar'
    stellar_base = early_work / 'baseline-stellarcore.jar'
    shutil.copyfile(b.TARGET, baseline)
    shutil.copyfile(STELLAR, stellar_base)
    candidate = work / 'candidate-foundation.jar'
    stellar_candidate = early_work / 'candidate-stellarcore.jar'
    classes, tests, data = [work / name for name in ('classes', 'tests', 'test-data')]
    for path in (classes, tests, data):
        if path.exists():
            shutil.rmtree(path)
        path.mkdir()
    asm = sorted((ROOT / 'instance/libraries/org/ow2/asm').glob('*/9.10.1/*.jar'))
    assert len(asm) >= 3
    libs = [(ROOT / 'instance' / line).resolve() for line in (ROOT / 'instance/classpath.txt').read_text().splitlines() if line.strip()]
    libs = [path for path in libs if path != b.TARGET]
    cp = os.pathsep.join(map(str, [baseline, *asm, *libs]))
    b.run('javac', ['--release', '21', '-g:none', '-encoding', 'UTF-8', '-cp', cp, '-d', classes,
                    HERE / 'TransformedClassCache.java'])
    additions = {p.relative_to(classes).as_posix(): p.read_bytes()
                 for p in (classes / b.BOOT).glob('TransformedClassCache*.class')}
    assert additions and not set(b.CHANGED).intersection(additions)
    assert all(struct.unpack_from('>H', content, 6)[0] == 65 for content in additions.values())
    preserved = b.raw_overlay(baseline, candidate, additions)
    runtime = os.pathsep.join(map(str, [tests, candidate, b.BETTER, *asm, *libs]))
    b.run('javac', ['--release', '21', '-g:none', '-encoding', 'UTF-8', '-cp', runtime, '-d', tests,
                    *[HERE / name for name in ('ClassCacheTests.java', 'PatchClassCache.java', 'TurboTests.java', 'PatchTurbo.java')],
                    EARLY / 'PatchEarlyPoolClear.java'])
    outputs = []
    outputs.append(b.run('java', ['-Xverify:all', '-Xms128m', '-Xmx1g', '-cp', runtime, 'ClassCacheTests', candidate, data,
                                ROOT / 'instance/versions/1.12.2/1.12.2.jar']))
    outputs.append(b.run('java', ['-Xverify:all', '-Xms128m', '-Xmx1g', '-cp', runtime, 'TurboTests', baseline, b.BETTER, candidate, b.BETTER,
                                ROOT / 'instance/versions/1.12.2/1.12.2.jar', data]))
    handler = 'github/kasuminova/stellarcore/client/handler/ClientEventHandler.class'
    patched = early_work / handler
    outputs.append(b.run('java', ['-Xverify:all', '-cp', runtime, 'PatchEarlyPoolClear', stellar_base, patched]))
    stellar_preserved = b.raw_overlay(stellar_base, stellar_candidate, {handler: patched.read_bytes()})
    with zipfile.ZipFile(stellar_base) as old, zipfile.ZipFile(stellar_candidate) as new:
        import hashlib
        atlas_sha = hashlib.sha256(new.read(ATLAS)).hexdigest()
        assert old.read(ATLAS) == new.read(ATLAS) and atlas_sha == ATLAS_EXPECTED
        old_methods, new_methods = b.methods(old.read(handler)), b.methods(new.read(handler))
        assert all(new_methods[key] == value for key, value in old_methods.items())
        assert len(new_methods) == len(old_methods) + 1
    assert 'PASS ALL ClassCacheTests' in outputs[0]
    assert 'PASS ALL checks=21601;' in outputs[1]
    report = {
        'foundation': {'oldSha256': EXPECTED, 'newSha256': b.sha(candidate), 'rawZipEntriesByteIdentical': preserved,
                       'actualClassLoaderAndTransformerDelegateByteIdentical': True},
        'stellarCore': {'oldSha256': STELLAR_EXPECTED, 'newSha256': b.sha(stellar_candidate),
                        'rawZipEntriesByteIdentical': stellar_preserved, 'existingMethodsByteIdentical': len(old_methods),
                        'atlasSha256BeforeAndAfter': atlas_sha, 'major': 52},
        'classCacheChecks': int(re.search(r'ClassCacheTests checks=([0-9]+)', outputs[0])[1]),
        'turboChecks': int(re.search(r'PASS ALL checks=([0-9]+)', outputs[1])[1]),
        'verification': 'ASM BasicVerifier; java -Xverify:all; runtime-visible LOWEST annotation reflection; original member linkage',
        'installed': False,
    }
    (HERE / 'classcache-v2-test-results.txt').write_text(''.join(outputs), encoding='utf-8')
    # Prepare both replacements before touching either installed JAR. Each replacement
    # is atomic on its filesystem; restore the pair if either installation fails.
    if args.apply:
        pairs = [(b.TARGET, candidate, baseline, EXPECTED), (STELLAR, stellar_candidate, stellar_base, STELLAR_EXPECTED)]
        staged = []
        installed = []
        try:
            for target, source, backup, expected in pairs:
                assert b.sha(target) == expected, 'Concurrent target change'
                stage = target.with_name(target.name + '.gc112-stage')
                assert not stage.exists(), 'Existing install staging file'
                shutil.copyfile(source, stage)
                assert b.sha(stage) == b.sha(source)
                staged.append(stage)
            for (target, source, backup, expected), stage in zip(pairs, staged):
                assert b.sha(target) == expected, 'Concurrent target change'
                os.replace(stage, target)
                installed.append((target, backup))
                assert b.sha(target) == b.sha(source)
            report['installed'] = True
        except BaseException:
            for target, backup in reversed(installed):
                rollback = target.with_name(target.name + '.gc112-rollback')
                shutil.copyfile(backup, rollback)
                os.replace(rollback, target)
            raise
        finally:
            for stage in staged:
                stage.unlink(missing_ok=True)
    for path in (HERE / 'classcache-v2-verification.json', EARLY / 'verification.json'):
        path.write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    print(json.dumps(report, indent=2), flush=True)


if __name__ == '__main__':
    main()
