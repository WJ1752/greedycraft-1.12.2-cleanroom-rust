#!/usr/bin/env python3
"""Build/verify a raw ZIP overlay; --apply installs after baseline SHA validation."""
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import re
import shutil
import struct
import subprocess
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent.parent
WORK = HERE / 'classcache-build'
JDK = Path('C:/Users/HP/AppData/Roaming/sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon')
TARGET = ROOT / 'instance/libraries/top/outlands/foundation/0.22.2/foundation-0.22.2.jar'
BETTER = ROOT / 'instance/game/mods/BetterFps-1.4.8.jar'
EXPECTED = '441a4ad587f988f4a098eac4967d08886af05f2514fef77c93fecfe3cdc7a4d7'
BOOT = 'top/outlands/foundation/boot/'
CHANGED = {BOOT + 'ActualClassLoader.class': 'findClass',
           'top/outlands/foundation/TransformerDelegate.class': 'lambda$fillTransformerHolder$1'}

def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

def run(tool, args):
    result = subprocess.run([str(JDK / 'bin' / (tool + '.exe')), *map(str, args)], cwd=WORK,
                            stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    output = result.stdout.decode('utf-8', errors='replace')
    print(output, end='', flush=True)
    if result.returncode:
        raise RuntimeError(f'{tool} exited {result.returncode}')
    return output

def central_records(data):
    end = data.rfind(b'PK' + bytes([5, 6]))
    assert end >= 0
    _, disk, cddisk, countdisk, count, size, offset, comment = struct.unpack_from('<4s4H2IH', data, end)
    assert disk == cddisk == 0 and countdisk == count and count < 65535
    assert end + 22 + comment == len(data) and offset + size == end
    records = {}
    pos = offset
    for _ in range(count):
        assert data[pos:pos + 4] == b'PK' + bytes([1, 2])
        namelen, extralen, commentlen = struct.unpack_from('<3H', data, pos + 28)
        length = 46 + namelen + extralen + commentlen
        flags = struct.unpack_from('<H', data, pos + 8)[0]
        name = data[pos + 46:pos + 46 + namelen].decode('utf-8' if flags & 2048 else 'cp437')
        assert name not in records
        records[name] = data[pos:pos + length]
        pos += length
    assert pos == end
    return records, offset, data[end + 22:]

def local_record(data, central):
    offset = struct.unpack_from('<I', central, 42)[0]
    assert data[offset:offset + 4] == b'PK' + bytes([3, 4])
    flags = struct.unpack_from('<H', central, 8)[0]
    compressed = struct.unpack_from('<I', central, 20)[0]
    namelen, extralen = struct.unpack_from('<2H', data, offset + 26)
    end = offset + 30 + namelen + extralen + compressed
    if flags & 8:
        end += 16 if data[end:end + 4] == b'PK' + bytes([7, 8]) else 12
    return data[offset:end]

def raw_overlay(baseline, candidate, additions):
    data = baseline.read_bytes()
    old, offset, comment = central_records(data)
    output = bytearray(data[:offset])
    records = dict(old)
    for name, content in sorted(additions.items()):
        buffer = io.BytesIO()
        with zipfile.ZipFile(buffer, 'w', compression=zipfile.ZIP_DEFLATED) as jar:
            info = zipfile.ZipInfo(name, (1980, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            jar.writestr(info, content)
        fresh = buffer.getvalue()
        headers, start, _ = central_records(fresh)
        record = bytearray(headers[name])
        struct.pack_into('<I', record, 42, len(output))
        output.extend(fresh[:start])
        records[name] = bytes(record)
    start = len(output)
    for record in records.values():
        output.extend(record)
    size = len(output) - start
    output.extend(struct.pack('<4s4H2IH', b'PK' + bytes([5, 6]), 0, 0, len(records), len(records), size, start, len(comment)))
    output.extend(comment)
    candidate.write_bytes(output)
    new, _, new_comment = central_records(output)
    assert new_comment == comment
    preserved = 0
    with zipfile.ZipFile(baseline) as a, zipfile.ZipFile(candidate) as b:
        assert set(b.namelist()) == set(a.namelist()) | set(additions)
        assert b.testzip() is None
        for name in a.namelist():
            if name not in additions:
                assert old[name] == new[name], 'Central metadata changed: ' + name
                assert local_record(data, old[name]) == local_record(output, new[name]), 'Raw ZIP record changed: ' + name
                assert a.read(name) == b.read(name), 'Unrelated content changed: ' + name
                preserved += 1
        for name, content in additions.items():
            assert b.read(name) == content
    return preserved

def methods(data):
    """Extract exact method_info bytes to check preservation of pre-existing patches."""
    utf = {}
    pos = 10
    count = struct.unpack_from('>H', data, 8)[0]
    i = 1
    while i < count:
        tag = data[pos]; pos += 1
        if tag == 1:
            length = struct.unpack_from('>H', data, pos)[0]; pos += 2
            utf[i] = data[pos:pos + length].decode('utf-8', errors='replace'); pos += length
        elif tag in (3, 4, 9, 10, 11, 12, 17, 18): pos += 4
        elif tag in (5, 6): pos += 8; i += 1
        elif tag in (7, 8, 16, 19, 20): pos += 2
        elif tag == 15: pos += 3
        else: raise AssertionError(f'Unknown constant tag {tag}')
        i += 1
    pos += 6
    interfaces = struct.unpack_from('>H', data, pos)[0]; pos += 2 + 2 * interfaces
    result = {}
    for kind in ('fields', 'methods'):
        count = struct.unpack_from('>H', data, pos)[0]; pos += 2
        for _ in range(count):
            start = pos
            _, name, desc, attrs = struct.unpack_from('>4H', data, pos); pos += 8
            for _ in range(attrs):
                length = struct.unpack_from('>I', data, pos + 2)[0]; pos += 6 + length
            if kind == 'methods': result[(utf[name], utf[desc])] = data[start:pos]
    return result

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apply', action='store_true')
    parser.add_argument('--expected-sha', default=EXPECTED, help='Explicitly confirmed baseline SHA only')
    args = parser.parse_args()
    WORK.mkdir(exist_ok=True)
    start = sha(TARGET)
    print('OLD SHA256 ' + start, flush=True)
    if args.apply and start != args.expected_sha:
        raise RuntimeError('Baseline SHA mismatch; candidate installation refused')
    baseline = WORK / 'baseline-foundation.jar'
    candidate = WORK / 'candidate-foundation.jar'
    shutil.copyfile(TARGET, baseline)
    asm = sorted((ROOT / 'instance/libraries/org/ow2/asm').glob('*/9.10.1/*.jar'))
    assert len(asm) >= 3
    libs = [(ROOT / 'instance' / line).resolve() for line in (ROOT / 'instance/classpath.txt').read_text().splitlines() if line.strip()]
    libs = [p for p in libs if p != TARGET]
    classes = WORK / 'classes'
    tests = WORK / 'test-classes'
    patched = WORK / 'patched'
    for folder in (classes, tests, patched):
        if folder.exists(): shutil.rmtree(folder)
        folder.mkdir()
    cp = os.pathsep.join(map(str, [baseline, *asm, *libs]))
    run('javac', ['--release', '21', '-g:none', '-encoding', 'UTF-8', '-cp', cp, '-d', classes,
                  HERE / 'TransformedClassCache.java', HERE / 'PatchClassCache.java'])
    patch_cp = os.pathsep.join(map(str, [classes, *asm]))
    patch_output = run('java', ['-Xverify:all', '-cp', patch_cp, 'PatchClassCache', baseline, patched])
    additions = {p.relative_to(patched).as_posix(): p.read_bytes() for p in patched.rglob('*.class')}
    additions.update({p.relative_to(classes).as_posix(): p.read_bytes()
                      for p in (classes / BOOT).glob('TransformedClassCache*.class')})
    assert set(CHANGED).issubset(additions) and len(additions) >= 3
    for name, data in additions.items():
        if name not in CHANGED: assert struct.unpack_from('>H', data, 6)[0] == 65, 'Cache helper must target Java 21'
    preserved = raw_overlay(baseline, candidate, additions)
    method_count = 0
    with zipfile.ZipFile(baseline) as a, zipfile.ZipFile(candidate) as b:
        for name, selected in CHANGED.items():
            old, new = methods(a.read(name)), methods(b.read(name))
            assert old.keys() == new.keys()
            for key in old:
                if key[0] != selected:
                    assert old[key] == new[key], 'Unrelated method bytes changed: ' + str(key)
                    method_count += 1
    print(f'PASS raw ZIP preservation entries={preserved}; untouched method_info bytes={method_count}', flush=True)
    runtime_cp = os.pathsep.join(map(str, [tests, candidate, BETTER, *asm, *libs]))
    run('javac', ['--release', '21', '-g:none', '-encoding', 'UTF-8', '-cp', runtime_cp, '-d', tests,
                  HERE / 'ClassCacheTests.java', HERE / 'PatchClassCache.java', HERE / 'TurboTests.java', HERE / 'PatchTurbo.java'])
    originals = []
    for target in (TARGET, BETTER):
        original = WORK / ('original-' + target.name)
        shutil.copyfile(target, original)
        assert zipfile.is_zipfile(original), 'Current baseline must be a real JAR'
        originals.append(original)
    test_work = WORK / 'test-data'
    if test_work.exists(): shutil.rmtree(test_work)
    test_work.mkdir()
    cache_output = run('java', ['-Xverify:all', '-Xms128m', '-Xmx1g', '-cp', runtime_cp, 'ClassCacheTests', candidate, test_work])
    turbo_output = run('java', ['-Xverify:all', '-Xms128m', '-Xmx1g', '-cp', runtime_cp, 'TurboTests', *originals, candidate, BETTER,
                               ROOT / 'instance/versions/1.12.2/1.12.2.jar', test_work])
    assert 'PASS ALL ClassCacheTests' in cache_output and 'PASS ALL checks=' in turbo_output
    output = patch_output + cache_output + turbo_output
    (HERE / 'classcache-test-results.txt').write_text(output, encoding='utf-8')
    report = {'oldSha256': start, 'newSha256': sha(candidate), 'expectedBaselineSha256': args.expected_sha,
              'baselineMatchesExpected': start == args.expected_sha, 'installed': False,
              'rawZipEntriesByteIdentical': preserved, 'unmodifiedMethodsByteIdentical': method_count,
              'classCacheChecks': int(re.search(r'ClassCacheTests checks=([0-9]+)', cache_output)[1]),
              'turboChecks': int(re.search(r'PASS ALL checks=([0-9]+)', turbo_output)[1]),
              'verification': 'ASM BasicVerifier + JVM -Xverify:all; helpers --release 21',
              'benchmarks': [line for line in output.splitlines() if line.startswith('BENCH ')]}
    assert sha(TARGET) == start, 'Concurrent target modification; installation refused'
    if args.apply:
        assert start == args.expected_sha
        shutil.copyfile(candidate, TARGET)
        assert sha(TARGET) == report['newSha256']
        report['installed'] = True
    (HERE / '.javap.txt').unlink(missing_ok=True)
    (HERE / 'classcache-verification.json').write_text(json.dumps(report, indent=2) + chr(10), encoding='utf-8')
    print('NEW SHA256 ' + report['newSha256'])
    print(json.dumps(report, indent=2))

if __name__ == '__main__':
    main()
