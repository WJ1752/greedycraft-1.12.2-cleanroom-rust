"""Build and verify the Cleanroom turbo-w7 bytecode overlay."""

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


TARGETS = (
    'net/minecraftforge/fml/common/asm/transformers/deobf/FMLDeobfuscatingRemapper.class',
    'net/minecraftforge/registries/ForgeRegistry.class',
    'net/minecraftforge/registries/GameData$BlockCallbacks.class',
    'net/minecraftforge/client/model/animation/ModelBlockAnimation.class',
    'net/minecraftforge/client/model/ModelLoader$VanillaModelWrapper.class',
)
HELPER_PREFIXES = (
    'net/minecraftforge/fml/common/asm/transformers/deobf/RemapperFastPrefix',
    'net/minecraftforge/registries/IdentityCachedBiMap',
)
METADATA = ('date_time', 'compress_type', 'comment', 'extra', 'create_system', 'create_version',
            'extract_version', 'reserved', 'flag_bits', 'volume', 'internal_attr', 'external_attr')


def require(condition, message):
    if not condition:
        raise ValueError(message)


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def append_raw(result, info, raw):
    entry = copy.copy(info)
    entry.header_offset = result.fp.tell()
    result.fp.write(raw)
    result.filelist.append(entry)
    result.NameToInfo[entry.filename] = entry
    result.start_dir = result.fp.tell()
    result._didModify = True


def write_overlay(source, output, replacements, helpers):
    with ZipFile(source) as original, source.open('rb') as raw, ZipFile(output, 'w') as result:
        entries = original.infolist()
        require(len({e.filename for e in entries}) == len(entries), 'duplicate input ZIP entry')
        offsets = [e.header_offset for e in entries] + [original.start_dir]
        require(offsets == sorted(offsets) and offsets[0] == 0, 'unexpected ZIP layout')
        result.comment = original.comment
        for index, entry in enumerate(entries):
            if entry.filename in replacements:
                result.writestr(copy.copy(entry), replacements[entry.filename], compresslevel=9)
            else:
                raw.seek(offsets[index])
                append_raw(result, entry, raw.read(offsets[index + 1] - offsets[index]))
        for name, data in sorted(helpers.items()):
            require(name not in original.namelist(), 'helper already exists: ' + name)
            entry = ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
            entry.compress_type = ZIP_DEFLATED
            entry.create_system = 3
            entry.external_attr = 0o100644 << 16
            result.writestr(entry, data, compresslevel=9)


def verify_overlay(source, output, replacements, helpers):
    with ZipFile(source) as original, ZipFile(output) as result:
        require(result.namelist() == original.namelist() + sorted(helpers), 'ZIP entry order changed')
        require(result.comment == original.comment, 'ZIP comment changed')
        changed = []
        for entry in original.infolist():
            emitted = result.getinfo(entry.filename)
            require(all(getattr(entry, attr) == getattr(emitted, attr) for attr in METADATA),
                    'ZIP metadata changed: ' + entry.filename)
            before, after = original.read(entry), result.read(emitted)
            if before != after:
                changed.append(entry.filename)
            if entry.filename in replacements:
                require(after == replacements[entry.filename], 'missing replacement: ' + entry.filename)
            else:
                require(before == after and (entry.CRC, entry.file_size, entry.compress_size) ==
                        (emitted.CRC, emitted.file_size, emitted.compress_size),
                        'unrelated entry changed: ' + entry.filename)
        require(set(changed) == set(TARGETS), 'unexpected changed entries: ' + repr(changed))
        for name, data in helpers.items():
            require(result.read(name) == data, 'missing helper: ' + name)
            require(data[:4] == b'\xca\xfe\xba\xbe' and int.from_bytes(data[6:8], 'big') == 52,
                    'helper is not Java 8: ' + name)
        require(result.testzip() is None, 'ZIP CRC failure')
        return changed


def run(tool, args, argfile):
    def quote(value):
        value = str(value)
        require('\n' not in value and '\r' not in value, 'newline in Java argument')
        return '"' + value.replace('\\', '\\\\').replace('"', '\\"') + '"'
    argfile.write_text('\n'.join(quote(value) for value in args) + '\n', encoding='utf-8')
    command = [str(tool), '@' + str(argfile)] if tool.stem == 'javac' else [str(tool), *map(str, args)]
    proc = subprocess.run(command, capture_output=True)
    stdout = proc.stdout.decode('utf-8', errors='replace')
    stderr = proc.stderr.decode('utf-8', errors='replace')
    if proc.returncode != 0:
        raise RuntimeError(f'Command failed ({proc.returncode}): {command}\nSTDOUT:\n{stdout}\nSTDERR:\n{stderr}')
    return subprocess.CompletedProcess(command, proc.returncode, stdout, stderr)


def build(source, output, jdk):
    root = Path(__file__).resolve().parents[2]
    patch = Path(__file__).resolve().parent
    require(source.is_file(), 'input JAR missing: ' + str(source))
    require(output != source and not output.is_relative_to(root / 'instance'),
            'candidate must be outside instance/')
    javac = jdk / 'bin' / ('javac.exe' if os.name == 'nt' else 'javac')
    java = jdk / 'bin' / ('java.exe' if os.name == 'nt' else 'java')
    require(javac.is_file() and java.is_file(), 'full JDK 25 is required')
    asm = sorted((root / 'instance/libraries/org/ow2/asm').glob('*/*/*.jar'))
    require(asm, 'ASM libraries missing')
    libraries = sorted((root / 'instance/libraries').rglob('*.jar'))
    work = patch / '.work'
    work.mkdir(exist_ok=True)
    build_root = Path(tempfile.mkdtemp(prefix='build-', dir=work))
    classes = build_root / 'classes'
    tests = build_root / 'tests'
    classes.mkdir()
    tests.mkdir()
    asm_cp = os.pathsep.join(map(str, asm))
    mc_jar = root / 'instance/versions/1.12.2/1.12.2.jar'
    unsigned_mc = build_root / 'unsigned-1.12.2.jar'
    with ZipFile(mc_jar) as src_mc, ZipFile(unsigned_mc, 'w', ZIP_DEFLATED) as dst_mc:
        for name in src_mc.namelist():
            if not name.startswith('META-INF/'):
                dst_mc.writestr(name, src_mc.read(name))
    source_cp = os.pathsep.join(map(str, [source, unsigned_mc, *libraries, *asm]))
    run(javac, ['--release', '8', '-encoding', 'UTF-8', '-proc:none', '-cp', source_cp,
                '-d', classes, patch / 'PatchCleanroomTurbo.java', patch / 'RemapperFastPrefix.java',
                patch / 'IdentityCachedBiMap.java', patch / 'CleanroomTurboVerifier.java'],
        build_root / 'compile.args')
    run(java, ['-Xverify:all', '-cp', os.pathsep.join(map(str, [classes, *asm])),
               'PatchCleanroomTurbo', '--patch', source, build_root / 'patched-classes'],
        build_root / 'patch.args')
    class_root = build_root / 'patched-classes'
    replacements = {name: (class_root / name).read_bytes() for name in TARGETS}
    helpers = {}
    for path in classes.rglob('*.class'):
        name = path.relative_to(classes).as_posix()
        if any(name.startswith(prefix) for prefix in HELPER_PREFIXES):
            helpers[name] = path.read_bytes()
    require(any(name.endswith('RemapperFastPrefix.class') for name in helpers), 'missing remapper helper')
    require(any(name.endswith('IdentityCachedBiMap.class') for name in helpers), 'missing bimap helper')
    candidate = build_root / 'candidate.jar'
    write_overlay(source, candidate, replacements, helpers)
    changed = verify_overlay(source, candidate, replacements, helpers)
    verify_libs = [p for p in libraries if p.resolve() != source.resolve()]
    verify_cp = os.pathsep.join(map(str, [classes, candidate, unsigned_mc, *verify_libs, *asm]))
    verification = run(java, ['-Xverify:all', '-cp', verify_cp,
                              'CleanroomTurboVerifier', candidate], build_root / 'verify.args')
    print(verification.stdout, end='')
    report = {
        'input_sha256': sha256(source.read_bytes()),
        'output_sha256': sha256(candidate.read_bytes()),
        'changed_entries': changed,
        'added_entries': sorted(helpers),
        'asm_basic_verifier': 'passed',
        'jvm_verify_all': 'passed',
        'differential_tests': 'passed',
        'benchmarks': 'see verifier output',
        'build_directory': str(build_root),
    }
    output.parent.mkdir(parents=True, exist_ok=True)
    os.replace(candidate, output)
    (build_root / 'build-report.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    print(json.dumps(report, indent=2))


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--input', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--jdk', type=Path, required=True)
    args = parser.parse_args()
    build(args.input.resolve(), args.output.resolve(), args.jdk.resolve())
