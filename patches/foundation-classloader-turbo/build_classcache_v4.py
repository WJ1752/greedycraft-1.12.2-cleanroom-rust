#!/usr/bin/env python3
"""Build the v4 Java 22 cache helper, verify once on JDK 25, optionally install atomically."""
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
EXPECTED = '727d2483ecfd35dee062c7f4897907860d936861f76f335a933de55935a80729'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apply', action='store_true')
    args = parser.parse_args()
    b.WORK = HERE / 'classcache-build/v4'
    work = b.WORK
    work.mkdir(parents=True, exist_ok=True)
    start = b.sha(b.TARGET)
    print('OLD SHA256 ' + start, flush=True)
    assert start == EXPECTED, 'Foundation input mismatch'
    version = b.run('java', ['-version'])
    assert re.search(r'version "25[."]', version), 'JDK 25 required'
    baseline = work / 'baseline-foundation.jar'
    candidate = work / 'candidate-foundation.jar'
    shutil.copyfile(b.TARGET, baseline)
    classes, tests, data = [work / name for name in ('classes', 'tests', 'test-data')]
    for path in (classes, tests, data):
        if path.exists():
            shutil.rmtree(path)
        path.mkdir()
    asm = sorted((b.ROOT / 'instance/libraries/org/ow2/asm').glob('*/9.10.1/*.jar'))
    assert len(asm) >= 3
    libs = [(b.ROOT / 'instance' / line).resolve()
            for line in (b.ROOT / 'instance/classpath.txt').read_text().splitlines() if line.strip()]
    libs = [path for path in libs if path != b.TARGET]
    cp = os.pathsep.join(map(str, [baseline, *asm, *libs]))
    b.run('javac', ['--release', '22', '-g:none', '-encoding', 'UTF-8', '-cp', cp, '-d', classes,
                    HERE / 'TransformedClassCache.java', HERE / 'DirectZipClassReader.java', HERE / 'PatchClassCache.java'])
    additions = {path.relative_to(classes).as_posix(): path.read_bytes()
                 for path in (classes / b.BOOT).glob('TransformedClassCache*.class')}
    assert additions and not set(b.CHANGED).intersection(additions)
    assert all(struct.unpack_from('>H', content, 6)[0] == 66 for content in additions.values())
    delegate = 'top/outlands/foundation/TransformerDelegate.class'
    preserved = b.raw_overlay(baseline, candidate, additions)
    with zipfile.ZipFile(baseline) as old, zipfile.ZipFile(candidate) as new:
        assert set(old.namelist()) == set(new.namelist())
        changed_entries = [name for name in old.namelist() if old.read(name) != new.read(name)]
        assert changed_entries == [b.BOOT + 'TransformedClassCache.class'], changed_entries
        assert all(b'IClassTransformer' not in new.read(name) for name in additions)
        assert old.read(b.BOOT + 'ActualClassLoader.class') == new.read(b.BOOT + 'ActualClassLoader.class')
        before, after = b.methods(old.read(delegate)), b.methods(new.read(delegate))
        selected = b.CHANGED[delegate]
        unchanged_methods = 0
        for signature, content in before.items():
            if signature[0] != selected:
                assert after[signature] == content, 'Existing delegate method changed: ' + str(signature)
                unchanged_methods += 1
        for family in ('JarResourceIndex', 'PrefixMatcher', 'DirectZipClassReader'):
            assert any(family in name for name in old.namelist()), 'Missing baseline turbo class: ' + family
    better_sha = b.sha(b.BETTER)
    with zipfile.ZipFile(b.BETTER) as better:
        assert 'guichaguri/betterfps/tweaker/FastMapping.class' in better.namelist()
    print(f'PASS raw ZIP preservation entries={preserved}; unchanged delegate methods={unchanged_methods}', flush=True)
    runtime = os.pathsep.join(map(str, [tests, candidate, b.BETTER, *asm, *libs]))
    b.run('javac', ['--release', '22', '-g:none', '-encoding', 'UTF-8', '-cp', runtime, '-d', tests,
                    *[HERE / name for name in ('ClassCacheTests.java', 'PatchClassCache.java', 'TurboTests.java', 'PatchTurbo.java')]])
    # The existing logging dependency probes restricted JLine FFM APIs by default.
    # Disable native terminal providers in this noninteractive test process.
    vm = ['-Xverify:all', '-Xms128m', '-Xmx1g', '-Dorg.jline.terminal.ffm=false',
          '-Dorg.jline.terminal.jni=false', '-Dorg.jline.terminal.exec=false',
          '-Dorg.jline.terminal.dumb=true']
    cache = b.run('java', [*vm, '-cp', runtime, 'ClassCacheTests', candidate, data,
                           b.ROOT / 'instance/versions/1.12.2/1.12.2.jar'])
    turbo = b.run('java', [*vm, '-cp', runtime, 'TurboTests', baseline, b.BETTER,
                           candidate, b.BETTER, b.ROOT / 'instance/versions/1.12.2/1.12.2.jar', data])
    assert b.sha(b.BETTER) == better_sha, 'BetterFps must remain unchanged'
    finalize(start, candidate, preserved, version, cache, turbo, args.apply, vm)


def finalize(start, candidate, preserved, version, cache, turbo, apply, vm):
    assert 'PASS ALL ClassCacheTests' in cache
    assert int(re.search(r'PASS ALL checks=([0-9]+);', turbo)[1]) >= 21601
    assert 'ASM BasicVerifier' in cache
    outputs = cache + turbo
    (HERE / 'classcache-v4-test-results.txt').write_text(outputs, encoding='utf-8')
    # Existing terminal dependencies can warn; the cache must use no restricted API.
    warnings = [line for line in outputs.splitlines() if line.startswith('WARNING:')]
    assert not any('has been called by top.outlands.foundation.boot.TransformedClassCache' in line for line in warnings)
    report = {
        'oldSha256': start, 'newSha256': b.sha(candidate), 'installed': False,
        'rawZipEntriesByteIdentical': preserved,
        'actualClassLoaderByteIdentical': True,
        'modifiedComponents': ['TransformedClassCache'],
        'directZipAndDelegateByteIdentical': True,
        'cacheVersion': 4, 'helperClassMajor': 66, 'runtime': version.strip(),
        'classCacheChecks': int(re.search(r'ClassCacheTests checks=([0-9]+)', cache)[1]),
        'turboChecks': int(re.search(r'PASS ALL checks=([0-9]+)', turbo)[1]),
        'verification': 'ASM BasicVerifier + JDK 25 java -Xverify:all; --release 22; no preview/native-access flags',
        'testJvmArguments': vm,
        'dependencyWarnings': warnings,
        'benchmarks': [line[line.index('BENCH '):] for line in outputs.splitlines() if 'BENCH ' in line],
    }
    assert b.sha(b.TARGET) == start, 'Concurrent target modification'
    if apply:
        stage = candidate.with_name('foundation.gc112-v4-stage.jar')
        # Stage inside the authorized patch directory, on the target filesystem.
        assert os.stat(stage.parent).st_dev == os.stat(b.TARGET.parent).st_dev
        # Exclusive creation avoids overwriting an unrelated pending install.
        with stage.open('xb') as destination, candidate.open('rb') as source:
            try:
                shutil.copyfileobj(source, destination)
                destination.flush()
                os.fsync(destination.fileno())
            except BaseException:
                destination.close()
                stage.unlink(missing_ok=True)
                raise
        try:
            assert b.sha(stage) == report['newSha256']
            assert b.sha(b.TARGET) == start, 'Concurrent target modification'
            os.replace(stage, b.TARGET)
            assert b.sha(b.TARGET) == report['newSha256']
            report['installed'] = True
        finally:
            stage.unlink(missing_ok=True)
    (HERE / 'classcache-v4-verification.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    print('NEW SHA256 ' + report['newSha256'], flush=True)
    print(json.dumps(report, indent=2), flush=True)


if __name__ == '__main__':
    main()
