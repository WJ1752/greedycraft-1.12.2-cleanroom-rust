"""Build, verify, benchmark, and optionally atomically install the w13 overlay."""
import argparse
import importlib.util
import json
import os
from pathlib import Path
import shutil
import struct
import sys
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[2]
PATCH = Path(__file__).resolve().parent
SOURCE = ROOT / 'instance/libraries/com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar'
JDK = Path('C:/Users/HP/AppData/Roaming/sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon')
EXPECTED = 'd0eb3c030d0d853ccddc9077655b90235d690be64581b1dd6efbbe832cc59ab6'
TARGET = 'net/minecraftforge/event/AttachCapabilitiesEvent.class'

# Reuse the existing raw ZIP implementation and subprocess handling read-only.
# Disable bytecode caches so importing helpers never writes outside this patch.
sys.dont_write_bytecode = True
spec = importlib.util.spec_from_file_location('w12_build', ROOT / 'patches/cleanroom-turbo-w12/build.py')
w12 = importlib.util.module_from_spec(spec)
spec.loader.exec_module(w12)
run, require, sha256 = w12.run, w12.require, w12.sha256


def verify(source, candidate, replacement):
    raw_before, raw_after = source.read_bytes(), candidate.read_bytes()
    with ZipFile(source) as before, ZipFile(candidate) as after:
        require(before.namelist() == after.namelist(), 'entry names/order changed')
        require(before.comment == after.comment, 'ZIP comment changed')
        old, new = before.infolist(), after.infolist()
        require([e.header_offset for e in old] == sorted(e.header_offset for e in old), 'unexpected local record order')
        changed = []
        for i, (a, b) in enumerate(zip(old, new)):
            require(all(getattr(a, key) == getattr(b, key) for key in w12.w11.METADATA), 'ZIP metadata: ' + a.filename)
            left, right = before.read(a), after.read(b)
            if left != right:
                changed.append(a.filename)
            if a.filename == TARGET:
                require(right == replacement, 'replacement mismatch')
                require(left[:8] == right[:8], 'classfile version changed')
                fa, ma, ca, pool = w12.members(left)
                fb, mb, cb, newpool = w12.members(right)
                require(newpool.startswith(pool), 'original constant pool modified')
                require(ca == cb and set(fa) == set(fb) and set(ma) == set(mb), 'class structure changed')
                for key, (record, access, attrs) in fa.items():
                    other, other_access, other_attrs = fb[key]
                    expected = bytearray(record)
                    if key[0] in ('caps', 'view'):
                        require(access & 0x10, 'input map field not final')
                        struct.pack_into('>H', expected, 0, access & ~0x10)
                    require(bytes(expected) == other, 'unexpected field edit: ' + str(key))
                for key, (record, access, attrs) in ma.items():
                    other, other_access, other_attrs = mb[key]
                    if key[0] == 'getObject':
                        require(record == other, 'getObject changed')
                    else:
                        require(key[0] in ('<init>', 'addCapability', 'getCapabilities'), 'unexpected method')
                        require(access == other_access and {k: v for k, v in attrs.items() if k != 'Code'} ==
                                {k: v for k, v in other_attrs.items() if k != 'Code'}, 'method signature/annotations changed')
                # Target local ZIP metadata stays byte-identical except CRC/sizes.
                n, x = struct.unpack_from('<HH', raw_before, a.header_offset + 26)
                size = 30 + n + x
                header_a = bytearray(raw_before[a.header_offset:a.header_offset + size])
                header_b = bytearray(raw_after[b.header_offset:b.header_offset + size])
                header_a[14:26] = header_b[14:26]
                require(header_a == header_b, 'target local metadata changed')
            else:
                end_a = old[i + 1].header_offset if i + 1 < len(old) else before.start_dir
                end_b = new[i + 1].header_offset if i + 1 < len(new) else after.start_dir
                require(raw_before[a.header_offset:end_a] == raw_after[b.header_offset:end_b],
                        'untouched raw local record changed: ' + a.filename)
                require((a.CRC, a.file_size, a.compress_size) == (b.CRC, b.file_size, b.compress_size), 'untouched entry sizes/CRC')
        pa, pb = before.start_dir, after.start_dir
        for a in old:
            n, x, c = struct.unpack_from('<HHH', raw_before, pa + 28)
            size = 46 + n + x + c
            left = bytearray(raw_before[pa:pa + size])
            right = bytearray(raw_after[pb:pb + size])
            left[42:46] = right[42:46]
            if a.filename == TARGET:
                left[16:28] = right[16:28]
            require(left == right, 'raw central metadata changed: ' + a.filename)
            pa += size
            pb += size
        suffix_a, suffix_b = bytearray(raw_before[pa:]), bytearray(raw_after[pb:])
        suffix_a[16:20] = suffix_b[16:20]
        require(suffix_a == suffix_b, 'EOCD/comment/trailing bytes changed')
        require(changed == [TARGET], 'unexpected changed entries: ' + repr(changed))
        require(after.testzip() is None, 'ZIP CRC failure')
        return struct.unpack_from('>H', replacement, 6)[0], len(old)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--install', action='store_true')
    parser.add_argument('--reuse-tests', action='store_true',
                        help='reuse a successful test run only with identical Java sources, input and log')
    args = parser.parse_args()
    require(sha256(SOURCE.read_bytes()) == EXPECTED, 'unexpected input SHA-256; refusing to patch')
    work = PATCH / '.work'
    require(not work.exists(), 'stale .work; inspect before cleanup')
    work.mkdir()
    try:
        classes, patched = work / 'classes', work / 'patched'
        classes.mkdir()
        asm = sorted((ROOT / 'instance/libraries/org/ow2/asm').rglob('*9.10.1.jar'))
        libs = sorted(p for p in (ROOT / 'instance/libraries').rglob('*.jar') if p.resolve() != SOURCE.resolve())
        java, javac = JDK / 'bin/java.exe', JDK / 'bin/javac.exe'
        cp = os.pathsep.join(map(str, [SOURCE, *asm, *libs]))
        run(javac, ['-encoding', 'UTF-8', '-proc:none', '-cp', cp, '-d', classes,
                    PATCH / 'PatchW13.java', PATCH / 'EmptyBenchmark.java', PATCH / 'W13Tests.java'], work / 'compile.args')
        result = run(java, ['-Xverify:all', '-cp', os.pathsep.join(map(str, [classes, *asm])),
                           'PatchW13', SOURCE, patched], work / 'patch.args')
        print(result.stdout, end='', flush=True)
        replacement = (patched / TARGET).read_bytes()
        candidate = work / 'candidate.jar'
        candidate.write_bytes(w12.overlay(SOURCE, {TARGET: replacement}))
        major, entries = verify(SOURCE, candidate, replacement)
        sources = {p.name: sha256(p.read_bytes()) for p in sorted(PATCH.glob('*.java'))}
        if args.reuse_tests:
            cache = json.loads((PATCH / 'test-cache.json').read_text(encoding='utf-8'))
            require(cache['input_sha256'] == EXPECTED and cache['source_sha256'] == sources, 'test cache inputs changed')
            require(cache['test_results_sha256'] == sha256((PATCH / 'test-results.txt').read_bytes()), 'test log changed')
            if 'patched_class_sha256' in cache:
                require(cache['patched_class_sha256'] == sha256(replacement), 'cached patched class changed')
            report = cache['report']
            require(report['tests'] == 30 and report['jvm_verification'] == '-Xverify:all', 'incomplete test cache')
            print('Reused 30 successful checks and benchmark; Java sources/input/log unchanged.', flush=True)
        else:
            # Offline Minecraft dependencies without signer conflicts in its obfuscated package.
            # This test-only copy is removed with .work and is never installed.
            unsigned_mc = work / 'unsigned-minecraft.jar'
            with ZipFile(ROOT / 'instance/versions/1.12.2/1.12.2.jar') as mc, ZipFile(unsigned_mc, 'w') as dest:
                for entry in mc.infolist():
                    if not entry.filename.startswith('META-INF/'):
                        dest.writestr(entry, mc.read(entry))
            runtime = os.pathsep.join(map(str, [classes, candidate, unsigned_mc, *asm, *libs]))
            result = run(java, ['-Xverify:all', '-Xms512m', '-Xmx512m', '-XX:+UseSerialGC',
                               '-cp', runtime, 'W13Tests', candidate, SOURCE, classes, work / 'tests.json'],
                         work / 'test.args')
            (PATCH / 'test-results.txt').write_text(result.stdout + result.stderr, encoding='utf-8')
            print(result.stdout, end='', flush=True)
            report = json.loads((work / 'tests.json').read_text(encoding='utf-8'))
        cache = dict(report=report.copy(), source_sha256=sources, input_sha256=EXPECTED,
                     patched_class_sha256=sha256(replacement),
                     test_results_sha256=sha256((PATCH / 'test-results.txt').read_bytes()))
        (PATCH / 'test-cache.json').write_text(json.dumps(cache, indent=2) + '\n', encoding='utf-8')
        report.update(input_sha256=EXPECTED, output_sha256=sha256(candidate.read_bytes()),
                      changed_entries=[TARGET], class_major=major, zip_entries=entries,
                      asm_basic_verifier='4 methods passed', zip_crc='passed',
                      raw_zip_preservation='passed', unselected_class_members='passed',
                      benchmark_jvm='JDK 25, -Xverify:all, SerialGC, 512 MiB fixed heap',
                      benchmark_scope='empty events, forced event escape, original bytecode in isolated loader; startup savings not measured',
                      cached_empty_view='pre-add singleton stays empty; post-add view is live',
                      installed=False)
        # Persist successful verification even if an external process blocks installation.
        (PATCH / 'verification.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
        if args.install:
            require(sha256(SOURCE.read_bytes()) == EXPECTED, 'target changed during verification')
            with candidate.open('r+b') as handle:
                handle.flush()
                os.fsync(handle.fileno())
            # Both paths are on the same volume; replacement is atomic.
            require(candidate.drive == SOURCE.drive, 'atomic install requires same volume')
            os.replace(candidate, SOURCE)
            require(sha256(SOURCE.read_bytes()) == report['output_sha256'], 'installed SHA mismatch')
            report['installed'] = True
        (PATCH / 'verification.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
        print(json.dumps(report, indent=2), flush=True)
    finally:
        require(work.resolve().parent == PATCH.resolve() and work.name == '.work', 'unsafe cleanup path')
        shutil.rmtree(work)


if __name__ == '__main__':
    main()
