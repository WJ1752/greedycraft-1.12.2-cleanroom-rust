"""Build a candidate Cleanroom JAR with conservative transformer fast paths."""

import argparse
import copy
import hashlib
import json
import os
from pathlib import Path
import struct
import subprocess
import tempfile
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo


PACKAGE = 'net/minecraftforge/fml/common/asm/transformers/'
TRANSFORMERS = ('DeobfuscationTransformer', 'EventSubscriptionTransformer', 'SideTransformer')
ENTRIES = tuple(PACKAGE + name + '.class' for name in TRANSFORMERS)
HELPER = PACKAGE + 'FastTransformerGuards'
TRANSFORM_DESC = b'(Ljava/lang/String;Ljava/lang/String;[B)[B'
METADATA = ('date_time', 'compress_type', 'comment', 'extra', 'create_system', 'create_version',
            'extract_version', 'reserved', 'flag_bits', 'volume', 'internal_attr', 'external_attr')


def require(condition, message):
    if not condition:
        raise ValueError(message)


def digest(data):
    return hashlib.sha256(data).hexdigest()


def class_parts(data):
    """Read raw member attributes without interpreting or reserializing JVM Code."""
    require(data[:4] == b'\xca\xfe\xba\xbe', 'Not a classfile')
    strings = {}
    position = 10
    index = 1
    count = struct.unpack_from('>H', data, 8)[0]
    sizes = {3: 4, 4: 4, 5: 8, 6: 8, 7: 2, 8: 2, 9: 4, 10: 4, 11: 4, 12: 4,
             15: 3, 16: 2, 17: 4, 18: 4, 19: 2, 20: 2}
    while index < count:
        tag = data[position]
        position += 1
        if tag == 1:
            length = struct.unpack_from('>H', data, position)[0]
            position += 2
            strings[index] = data[position:position + length]
            position += length
        else:
            require(tag in sizes, f'Unknown constant pool tag {tag}')
            position += sizes[tag]
            if tag in (5, 6):
                index += 1
        index += 1
    pool_end = position
    position += 6  # access, this_class, super_class
    interfaces = struct.unpack_from('>H', data, position)[0]
    position += 2 + interfaces * 2

    def members(offset):
        member_count = struct.unpack_from('>H', data, offset)[0]
        offset += 2
        result = []
        for _ in range(member_count):
            start = offset
            _, name, descriptor, attributes = struct.unpack_from('>HHHH', data, offset)
            offset += 8
            for _ in range(attributes):
                length = struct.unpack_from('>I', data, offset + 2)[0]
                offset += 6 + length
            result.append(((strings[name], strings[descriptor]), data[start:offset]))
        return result, offset

    _, position = members(position)
    prefix = data[pool_end:position]  # class header, interfaces and every field
    methods, position = members(position)
    return pool_end, prefix, methods, data[position:]


def verify_original_methods(original, patched, name):
    old_pool_end, old_prefix, old_methods, old_attributes = class_parts(original)
    new_pool_end, new_prefix, new_methods, new_attributes = class_parts(patched)
    require(original[:8] == patched[:8] and int.from_bytes(patched[6:8], 'big') == 69,
            f'{name}: classfile version changed')
    require(new_pool_end >= old_pool_end and original[10:old_pool_end] == patched[10:old_pool_end],
            f'{name}: original constant pool changed')
    require(old_prefix == new_prefix and old_attributes == new_attributes,
            f'{name}: unrelated fields, header or class attributes changed')
    expected_order = [((b'gc112$originalTransform' if key[0] == b'transform' else key[0], key[1]))
                      for key, _ in old_methods] + [(b'transform', TRANSFORM_DESC)]
    require([key for key, _ in new_methods] == expected_order, f'{name}: unexpected method order')
    for (old_key, old_data), (new_key, new_data) in zip(old_methods, new_methods):
        # Constant pool indices stay stable; only the two-byte method name index may change.
        expected = old_data[:2] + old_data[4:] if old_key[0] == b'transform' else old_data
        actual = new_data[:2] + new_data[4:] if old_key[0] == b'transform' else new_data
        require(expected == actual, f'{name}: original method attributes changed for {old_key[0]!r}')


def append_raw(result, info, raw):
    """Pass untouched local ZIP records through; let zipfile write the central directory."""
    # zipfile has no public raw-copy API. Registering an existing ZipInfo avoids recompression
    # and preserves flags, local extra fields, data descriptors and compressed bytes.
    entry = copy.copy(info)
    entry.header_offset = result.fp.tell()
    result.fp.write(raw)
    result.filelist.append(entry)
    result.NameToInfo[entry.filename] = entry
    result.start_dir = result.fp.tell()
    result._didModify = True


def write_candidate(source, candidate, replacements, helpers):
    with ZipFile(source) as original, source.open('rb') as raw, ZipFile(candidate, 'w') as result:
        entries = original.infolist()
        require(len({entry.filename for entry in entries}) == len(entries), 'Duplicate input ZIP entries')
        offsets = [entry.header_offset for entry in entries] + [original.start_dir]
        require(offsets == sorted(offsets), 'Input ZIP physical order differs from registration order')
        require(offsets[0] == 0, 'Expected a plain JAR without a prepended executable')
        result.comment = original.comment
        for index, entry in enumerate(entries):
            if entry.filename in replacements:
                result.writestr(copy.copy(entry), replacements[entry.filename], compresslevel=9)
            else:
                raw.seek(offsets[index])
                append_raw(result, entry, raw.read(offsets[index + 1] - offsets[index]))
        for name, data in sorted(helpers.items()):
            require(name not in original.namelist(), f'Helper already exists: {name}')
            entry = ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
            entry.compress_type = ZIP_DEFLATED
            entry.create_system = 3
            entry.external_attr = 0o100644 << 16
            result.writestr(entry, data, compresslevel=9)


def verify_candidate(source, candidate, replacements, helpers):
    with ZipFile(source) as original, ZipFile(candidate) as result:
        require(result.namelist() == original.namelist() + sorted(helpers), 'ZIP entry order changed')
        require(result.comment == original.comment, 'Archive comment changed')
        changed = []
        for entry in original.infolist():
            emitted = result.getinfo(entry.filename)
            require(all(getattr(entry, attr) == getattr(emitted, attr) for attr in METADATA),
                    f'ZIP metadata changed for {entry.filename}')
            before = original.read(entry)
            after = result.read(emitted)
            if before != after:
                changed.append(entry.filename)
            if entry.filename in replacements:
                require(after == replacements[entry.filename], f'Missing patch: {entry.filename}')
                verify_original_methods(before, after, entry.filename)
            else:
                require(before == after and (entry.CRC, entry.file_size, entry.compress_size)
                        == (emitted.CRC, emitted.file_size, emitted.compress_size),
                        f'Unrelated ZIP entry changed: {entry.filename}')
        require(set(changed) == set(ENTRIES), f'Unexpected changed entries: {changed}')
        for name, data in helpers.items():
            require(result.read(name) == data and int.from_bytes(data[6:8], 'big') == 52,
                    f'Helper is not the expected Java 8 class: {name}')
        require(result.testzip() is None, 'Candidate has a ZIP CRC failure')
        return changed, len(original.infolist())


def run(tool, arguments, argfile):
    # Argument files keep the full installed-library classpath below Windows' command-line limit.
    def quote(value):
        value = str(value)
        require('\n' not in value and '\r' not in value, 'Newline in Java argument')
        return '"' + value.replace('\\', '\\\\').replace('"', '\\"') + '"'

    argfile.write_text('\n'.join(quote(value) for value in arguments) + '\n', encoding='utf-8')
    # javac reads UTF-8 argument files. The Windows java launcher reads those files
    # in its native code page, so pass its short command directly as Unicode argv.
    command = ([str(tool), *map(str, arguments)] if tool.stem == 'java'
               else [str(tool), '@' + str(argfile)])
    subprocess.run(command, check=True)


def build(source, output, jdk):
    patch = Path(__file__).resolve().parent
    repo = patch.parents[1]
    require(source.is_file(), f'Missing input JAR: {source}')
    require(output != source and not output.is_relative_to(repo / 'instance'),
            'Write a separate candidate outside instance/; the parent integration step installs it after acceptance')
    require((patch / 'FastTransformerGuards.java').is_file(), 'Missing separately supplied FastTransformerGuards.java')
    javac = jdk / 'bin' / ('javac.exe' if os.name == 'nt' else 'javac')
    java = jdk / 'bin' / ('java.exe' if os.name == 'nt' else 'java')
    require(javac.is_file() and java.is_file(), f'Expected a full JDK 25 at {jdk}')
    asm = sorted((repo / 'instance/libraries/org/ow2/asm').glob('*/*/*.jar'))
    require(asm, 'Missing installed ASM libraries')
    libraries = set((repo / 'instance/libraries').rglob('*.jar'))
    for line in (repo / 'instance/classpath.txt').read_text(encoding='utf-8-sig').splitlines():
        if line.strip():
            item = repo / 'instance' / line.strip()
            if item.is_file():
                libraries.add(item)
    cleanroom = repo / 'instance/libraries/com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar'
    libraries = sorted(item.resolve() for item in libraries if item.resolve() not in (source, cleanroom))
    work = patch / '.work'
    work.mkdir(exist_ok=True)
    build_root = Path(tempfile.mkdtemp(prefix='build-', dir=work))
    tools = build_root / 'tools'
    classes = build_root / 'classes'
    tools.mkdir()
    classes.mkdir()
    asm_classpath = os.pathsep.join(map(str, asm))
    run(javac, ['--release', '21', '-encoding', 'UTF-8', '-proc:none', '-cp', asm_classpath,
                '-d', tools, repo / 'patches/JeiFoamPatchIO.java', patch / 'PatchFastTransformers.java'],
        build_root / 'compile-builder.args')
    run(java, ['-Xverify:all', '-cp', os.pathsep.join(map(str, [tools, *asm])),
               'PatchFastTransformers', source, classes], build_root / 'patch.args')
    run(javac, ['--release', '8', '-encoding', 'UTF-8', '-proc:none', '-implicit:none',
                '-cp', os.pathsep.join(map(str, [source, *libraries])), '-d', classes,
                patch / 'FastTransformerGuards.java'], build_root / 'compile-helper.args')
    replacements = {name: (classes / name).read_bytes() for name in ENTRIES}
    helpers = {path.relative_to(classes).as_posix(): path.read_bytes()
               for path in (classes / PACKAGE).glob('FastTransformerGuards*.class')}
    require(HELPER + '.class' in helpers, 'Helper compiler produced no FastTransformerGuards.class')
    candidate = build_root / 'candidate.jar'
    write_candidate(source, candidate, replacements, helpers)
    changed, metadata_count = verify_candidate(source, candidate, replacements, helpers)
    runtime = build_root / 'runtime-classpath.txt'
    runtime.write_text('\n'.join(map(str, libraries)) + '\n', encoding='utf-8')
    run(java, ['-Xverify:all', '-cp', os.pathsep.join(map(str, [tools, *asm])),
               'PatchFastTransformers', '--verify', candidate, runtime], build_root / 'verify-load.args')
    report = {
        'input': str(source), 'input_sha256': digest(source.read_bytes()),
        'output': str(output), 'sha256': digest(candidate.read_bytes()),
        'changed_entries': changed, 'added_entries': sorted(helpers),
        'transformer_major': 69, 'helper_major': 52, 'builder_release': 21,
        'preserved_original_methods': 3, 'verified_original_entry_metadata': metadata_count,
        'unrelated_entry_mismatches': 0, 'asm_basic_verifier': 'passed', 'jvm_verify_all': 'passed',
        'class_sha256': {name: digest(data) for name, data in sorted({**replacements, **helpers}.items())},
        'build_directory': str(build_root),
    }
    output.parent.mkdir(parents=True, exist_ok=True)
    os.replace(candidate, output)
    (build_root / 'build-report.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    print(json.dumps(report, indent=2))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--input', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--jdk', type=Path, required=True)
    args = parser.parse_args()
    build(args.input.resolve(), args.output.resolve(), args.jdk.resolve())
