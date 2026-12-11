"""Build, verify and optionally atomically install the w12 layered overlay."""
import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import shutil
import struct
import sys
import zlib
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[2]
PATCH = Path(__file__).resolve().parent
SOURCE = ROOT / 'instance/libraries/com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar'
JDK = Path('C:/Users/HP/AppData/Roaming/sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon')
EXPECTED = 'e4cc519d922c93d36a5aaca929f0868be914046b066c0a303da9987ecbbe1dce'
TARGETS = ('com/cleanroommc/discovery/CleanroomModDiscoverer.class',
           'net/minecraftforge/common/crafting/CraftingHelper.class',
           'net/minecraftforge/common/crafting/CraftingJarIndex.class')

# Reuse the existing Python subprocess/argument-file handling without running w11.
spec = importlib.util.spec_from_file_location('w11_build', ROOT / 'patches/cleanroom-turbo-w11/build.py')
w11 = importlib.util.module_from_spec(spec)
sys.dont_write_bytecode = True
spec.loader.exec_module(w11)
run, require, sha256 = w11.run, w11.require, w11.sha256


def overlay(source, replacements):
    """Copy local records and central records raw, updating only sizes/CRC/offsets."""
    raw = source.read_bytes()
    with ZipFile(source) as jar:
        entries = jar.infolist()
        require(len({e.filename for e in entries}) == len(entries), 'duplicate ZIP names')
        require(entries[0].header_offset == 0, 'unexpected ZIP prefix')
        out, offsets, sizes = bytearray(), {}, {}
        for i, e in enumerate(entries):
            offsets[e.filename] = len(out)
            end = entries[i + 1].header_offset if i + 1 < len(entries) else jar.start_dir
            record = bytearray(raw[e.header_offset:end])
            if e.filename in replacements:
                data = replacements[e.filename]
                require(e.compress_type in (0, 8) and not e.flag_bits & 1, 'unsupported ZIP compression/encryption')
                if e.compress_type == 8:
                    compressor = zlib.compressobj(9, zlib.DEFLATED, -15)
                    compressed = compressor.compress(data) + compressor.flush()
                else:
                    compressed = data
                values = (zlib.crc32(data), len(compressed), len(data))
                sizes[e.filename] = values
                n, extra = struct.unpack_from('<HH', record, 26)
                start = 30 + n + extra
                tail = record[start + e.compress_size:]
                if e.flag_bits & 8:
                    signed = tail[:4] == b'PK\x07\x08'
                    require(len(tail) >= (16 if signed else 12), 'missing data descriptor')
                    struct.pack_into('<III', tail, 4 if signed else 0, *values)
                    # Preserve zero placeholders, update populated local fields if any.
                    if any(struct.unpack_from('<III', record, 14)):
                        struct.pack_into('<III', record, 14, *values)
                else:
                    struct.pack_into('<III', record, 14, *values)
                record = record[:start] + compressed + tail
            out.extend(record)
        central_start = len(out)
        pos = jar.start_dir
        for e in entries:
            require(raw[pos:pos + 4] == b'PK\x01\x02', 'central record signature')
            n, x, c = struct.unpack_from('<HHH', raw, pos + 28)
            size = 46 + n + x + c
            record = bytearray(raw[pos:pos + size])
            struct.pack_into('<I', record, 42, offsets[e.filename])
            if e.filename in sizes:
                struct.pack_into('<III', record, 16, *sizes[e.filename])
            out.extend(record)
            pos += size
        require(raw[pos:pos + 4] == b'PK\x05\x06', 'ZIP64/digital-signature ZIP not supported')
        suffix = bytearray(raw[pos:])
        require(struct.unpack_from('<I', suffix, 12)[0] == pos - jar.start_dir, 'central size mismatch')
        struct.pack_into('<I', suffix, 16, central_start)
        out.extend(suffix)
        return out


def members(data):
    """Read raw member_info records for byte-for-byte preservation checks."""
    count = struct.unpack_from('>H', data, 8)[0]
    pos, index, utf = 10, 1, {}
    while index < count:
        tag = data[pos]
        pos += 1
        if tag == 1:
            size = struct.unpack_from('>H', data, pos)[0]
            utf[index] = data[pos + 2:pos + 2 + size].decode('utf-8', errors='replace')
            pos += 2 + size
        else:
            sizes = {3: 4, 4: 4, 5: 8, 6: 8, 7: 2, 8: 2, 9: 4, 10: 4, 11: 4,
                     12: 4, 15: 3, 16: 2, 17: 4, 18: 4, 19: 2, 20: 2}
            pos += sizes[tag]
            if tag in (5, 6):
                index += 1
        index += 1
    pool_end = pos
    pos += 6
    interfaces = struct.unpack_from('>H', data, pos)[0]
    pos += 2 + interfaces * 2
    result = []
    for _ in range(2):
        total = struct.unpack_from('>H', data, pos)[0]
        pos += 2
        found = {}
        for _ in range(total):
            start = pos
            access, name, desc, attrs = struct.unpack_from('>HHHH', data, pos)
            pos += 8
            attributes = {}
            for _ in range(attrs):
                attr, length = struct.unpack_from('>HI', data, pos)
                attributes[utf[attr]] = data[pos:pos + 6 + length]
                pos += 6 + length
            found[(utf[name], utf[desc])] = (data[start:pos], access, attributes)
        result.append(found)
    return result[0], result[1], data[pos:], data[10:pool_end]


def verify(source, candidate, replacements):
    raw_before, raw_after = source.read_bytes(), candidate.read_bytes()
    with ZipFile(source) as before, ZipFile(candidate) as after:
        require(before.namelist() == after.namelist(), 'entry names/order changed')
        require(before.comment == after.comment, 'ZIP comment changed')
        old, new = before.infolist(), after.infolist()
        changed, versions = [], {}
        for i, (a, b) in enumerate(zip(old, new)):
            require(all(getattr(a, k) == getattr(b, k) for k in w11.METADATA), 'metadata: ' + a.filename)
            left, right = before.read(a), after.read(b)
            if left != right:
                changed.append(a.filename)
            if a.filename in replacements:
                require(right == replacements[a.filename], 'replacement mismatch')
                require(left[:8] == right[:8], 'class version changed')
                versions[a.filename] = struct.unpack_from('>H', right, 6)[0]
                fa, ma, ca, pool = members(left)
                fb, mb, cb, newpool = members(right)
                require(newpool.startswith(pool), 'original constant pool modified')
                require(fa == fb and ca == cb, 'fields/class attributes modified')
                allowed = ({'exploreModCandidates'} if 'CleanroomModDiscoverer' in a.filename else
                           {'loadFactories', 'findFiles', 'loadContext'} if 'CraftingHelper' in a.filename else set())
                for key, (record, access, attrs) in ma.items():
                    require(key in mb, 'method removed')
                    other, other_access, other_attrs = mb[key]
                    if key[0] not in allowed:
                        require(record == other, 'untouched method changed: ' + str(key))
                    else:
                        require(access == other_access and {k: v for k, v in attrs.items() if k != 'Code'} ==
                                {k: v for k, v in other_attrs.items() if k != 'Code'}, 'method signature/attributes changed')
                additions = set(mb) - set(ma)
                expected = {('openReadOnlyZipFs', '(Ljava/nio/file/Path;)Ljava/nio/file/FileSystem;')} if 'CraftingJarIndex' in a.filename else set()
                require(additions == expected, 'unexpected added methods')
            else:
                end_a = old[i + 1].header_offset if i + 1 < len(old) else before.start_dir
                end_b = new[i + 1].header_offset if i + 1 < len(new) else after.start_dir
                require(raw_before[a.header_offset:end_a] == raw_after[b.header_offset:end_b],
                        'raw local ZIP record changed: ' + a.filename)
        # Central directory bytes differ only in relocated offsets and target CRC/sizes.
        pa, pb = before.start_dir, after.start_dir
        for a in old:
            n, x, c = struct.unpack_from('<HHH', raw_before, pa + 28)
            size = 46 + n + x + c
            left, right = bytearray(raw_before[pa:pa + size]), bytearray(raw_after[pb:pb + size])
            left[42:46] = right[42:46]
            if a.filename in replacements:
                left[16:28] = right[16:28]
            require(left == right, 'raw central metadata changed: ' + a.filename)
            pa += size
            pb += size
        require(set(changed) == set(TARGETS), 'unexpected changed entries: ' + repr(changed))
        require(after.testzip() is None, 'ZIP CRC failure')
        return changed, versions


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--input', type=Path, default=SOURCE)
    parser.add_argument('--install', action='store_true')
    args = parser.parse_args()
    source = args.input.resolve()
    require(sha256(source.read_bytes()) == EXPECTED, 'unexpected input SHA-256')
    work = PATCH / '.work'
    require(not work.exists(), 'stale .work directory; inspect before removing')
    work.mkdir()
    temporary = SOURCE.with_suffix('.w12.tmp')
    try:
        classes, patched = work / 'classes', work / 'patched'
        classes.mkdir()
        asm = sorted((ROOT / 'instance/libraries/org/ow2/asm').rglob('*9.10.1.jar'))
        libs = sorted(p for p in (ROOT / 'instance/libraries').rglob('*.jar') if p.resolve() != SOURCE.resolve())
        java, javac = JDK / 'bin/java.exe', JDK / 'bin/javac.exe'
        cp = os.pathsep.join(map(str, [source, *asm, *libs]))
        run(javac, ['--release', '8', '-encoding', 'UTF-8', '-proc:none', '-cp', cp, '-d', classes,
                    PATCH / 'PatchCleanroomW12.java', PATCH / 'W12Tests.java',
                    ROOT / 'patches/cleanroom-turbo-w11/W11Tests.java'], work / 'compile.args')
        result = run(java, ['-Xverify:all', '-cp', os.pathsep.join(map(str, [classes, *asm])),
                           'PatchCleanroomW12', source, patched], work / 'patch.args')
        print(result.stdout, end='', flush=True)
        replacements = {n: (patched / n).read_bytes() for n in TARGETS}
        candidate = work / 'candidate.jar'
        candidate.write_bytes(overlay(source, replacements))
        changed, versions = verify(source, candidate, replacements)
        # Same offline verifier dependency preparation used by w7: Minecraft's
        # obfuscated classes are needed, without signed default-package conflicts.
        unsigned_mc = work / 'unsigned-minecraft.jar'
        with ZipFile(ROOT / 'instance/versions/1.12.2/1.12.2.jar') as mc, ZipFile(unsigned_mc, 'w') as dest:
            for entry in mc.infolist():
                if not entry.filename.startswith('META-INF/'):
                    dest.writestr(entry, mc.read(entry))
        runtime = os.pathsep.join(map(str, [classes, candidate, unsigned_mc, *asm, *libs]))
        result = run(java, ['-Xverify:all', '-Xmx2g',
                           '-Dlog4j.configurationFile=' + str(ROOT / 'patches/cleanroom-turbo-w11/log4j2.xml'),
                           '-cp', runtime, 'W12Tests', candidate, source, ROOT / 'instance/game/mods', work],
                     work / 'test.args')
        (PATCH / 'test-results.txt').write_text(result.stdout + result.stderr, encoding='utf-8')
        print(result.stdout, end='', flush=True)
        report = json.loads((work / 'tests.json').read_text(encoding='utf-8'))
        report.update(input_sha256=EXPECTED, output_sha256=sha256(candidate.read_bytes()),
                      changed_entries=changed, class_versions=versions, added_entries=[],
                      raw_zip_preservation='passed', raw_unselected_members='passed', zip_crc='passed', installed=False)
        if args.install:
            require(sha256(source.read_bytes()) == EXPECTED, 'source changed during verification')
            require(sha256(SOURCE.read_bytes()) == EXPECTED, 'installation target changed')
            shutil.copyfile(candidate, temporary)
            require(sha256(temporary.read_bytes()) == report['output_sha256'], 'install copy mismatch')
            os.replace(temporary, SOURCE)
            report['installed'] = True
            require(sha256(SOURCE.read_bytes()) == report['output_sha256'], 'installed SHA mismatch')
        (PATCH / 'verification.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
        print(json.dumps(report, indent=2), flush=True)
    finally:
        temporary.unlink(missing_ok=True)
        require(work.resolve().parent == PATCH.resolve() and work.name == '.work', 'unsafe cleanup path')
        shutil.rmtree(work)


if __name__ == '__main__':
    main()
