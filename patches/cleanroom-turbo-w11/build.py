import argparse, copy, hashlib, json, os, shutil, struct, subprocess, tempfile
from pathlib import Path
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

ROOT = Path(__file__).resolve().parents[2]
PATCH = Path(__file__).resolve().parent
SOURCE = ROOT / 'instance/libraries/com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar'
JDK = Path('C:/Users/HP/AppData/Roaming/sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon')
EXPECTED = 'b71eef69b99719bc718712b6fa66ddd962286a489dcd261c4ceb782fa7109e07'
D = 'net/minecraftforge/fml/common/discovery/'
TARGETS = (D + 'ASMDataTable.class', D + 'ModDiscoverer.class',
           'net/minecraftforge/common/crafting/CraftingJarIndex.class')
HELPER = D + 'ParallelModDiscoverer.class'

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
    args = [str(value).replace(str(ROOT) + os.sep, '').replace(str(ROOT) + '/', '') for value in args]
    def quote(value):
        value = str(value)
        require('\n' not in value and '\r' not in value, 'newline in Java argument')
        return '"' + value.replace('\\', '\\\\').replace('"', '\\"') + '"'
    argfile.write_text('\n'.join(quote(value) for value in args) + '\n', encoding='utf-8')
    command = [str(tool), '@' + str(argfile)] if tool.stem == 'javac' else [str(tool), *args]
    proc = subprocess.run(command, capture_output=True, cwd=ROOT)
    stdout = proc.stdout.decode('utf-8', errors='replace')
    stderr = proc.stderr.decode('utf-8', errors='replace')
    if proc.returncode != 0:
        raise RuntimeError(f'Command failed ({proc.returncode}): {command}\nSTDOUT:\n{stdout}\nSTDERR:\n{stderr}')
    return subprocess.CompletedProcess(command, proc.returncode, stdout, stderr)


def main():
    global SOURCE
    parser = argparse.ArgumentParser()
    parser.add_argument('--input', type=Path, default=SOURCE)
    parser.add_argument('--install', action='store_true')
    parser.add_argument('--inspect', action='store_true')
    args = parser.parse_args()
    install_target = SOURCE
    SOURCE = args.input.resolve()
    require(sha256(SOURCE.read_bytes()) == EXPECTED, 'unexpected input SHA-256')
    work = PATCH / '.work'
    work.mkdir(exist_ok=True)
    classes = work / 'tools'
    classes.mkdir(exist_ok=True)
    patched = work / 'patched'
    helpers = work / 'helpers'
    libraries = sorted((ROOT / 'instance/libraries').rglob('*.jar'))
    asm = sorted((ROOT / 'instance/libraries/org/ow2/asm').rglob('*9.10.1.jar'))
    cp = os.pathsep.join(map(str, [SOURCE, *asm, *libraries]))
    java, javac = JDK / 'bin/java.exe', JDK / 'bin/javac.exe'

    def compile_to(destination, sources, classpath):
        destination.mkdir(exist_ok=True)
        run(javac, ['--release', '8', '-encoding', 'UTF-8', '-proc:none',
                    '-cp', classpath, '-d', destination, *sources], work / 'compile.args')

    compile_to(classes, [PATCH / 'PatchCleanroomW11.java', PATCH / 'InspectDiscovery.java'], cp)
    if args.inspect:
        result = run(java, ['-cp', os.pathsep.join(map(str, [classes, *asm])),
                    'InspectDiscovery', SOURCE, 'net/minecraftforge/fml/common/ModContainerFactory',
                    D + 'JarDiscoverer', 'net/minecraftforge/fml/common/FMLModContainer',
                    D + 'asm/ASMModParser'], work / 'inspect.args')
        (PATCH / 'discovery-inspection.txt').write_text(result.stdout, encoding='utf-8')
        return
    run(java, ['-Xverify:all', '-cp', os.pathsep.join(map(str, [classes, *asm, *libraries])),
               'PatchCleanroomW11', SOURCE, patched], work / 'patch.args')
    compile_to(helpers, [PATCH / 'ParallelModDiscoverer.java'], os.pathsep.join([str(patched), cp]))
    replacements = {name: (patched / name).read_bytes() for name in TARGETS}
    additions = {HELPER: (helpers / HELPER).read_bytes()}
    require(len(list(helpers.rglob('*.class'))) == 1, 'helper generated inner classes')
    for name, data in {**replacements, **additions}.items():
        require(data[:4] == b'\xca\xfe\xba\xbe' and int.from_bytes(data[6:8], 'big') == 52,
                'not Java 8: ' + name)
    candidate = work / 'candidate.jar'
    write_overlay(SOURCE, candidate, replacements, additions)
    changed = verify_overlay(SOURCE, candidate, replacements, additions)
    # Compare complete local ZIP records, including compressed bytes and data descriptors.
    with ZipFile(SOURCE) as before, ZipFile(candidate) as after:
        raw_before, raw_after = SOURCE.read_bytes(), candidate.read_bytes()
        old_entries, new_entries = before.infolist(), after.infolist()
        for i, entry in enumerate(old_entries):
            if entry.filename in replacements:
                continue
            end_before = old_entries[i + 1].header_offset if i + 1 < len(old_entries) else before.start_dir
            end_after = new_entries[i + 1].header_offset
            require(raw_before[entry.header_offset:end_before] ==
                    raw_after[new_entries[i].header_offset:end_after], 'raw ZIP record changed: ' + entry.filename)
    tests = work / 'tests'
    runtime = os.pathsep.join(map(str, [candidate, *asm, *libraries]))
    compile_to(tests, [PATCH / 'W11Tests.java'], runtime)
    result = run(java, ['-Xverify:all', '-Xmx3g', '-Dlog4j.configurationFile=' + str(PATCH / 'log4j2.xml'),
                       '-cp', os.pathsep.join([str(tests), runtime]), 'W11Tests', candidate, SOURCE,
                       ROOT / 'instance/game/mods', work], work / 'test.args')
    (PATCH / 'test-results.txt').write_text(result.stdout + result.stderr, encoding='utf-8')
    print(result.stdout, end='')
    report = json.loads((work / 'tests.json').read_text())
    report.update(input_sha256=EXPECTED, output_sha256=sha256(candidate.read_bytes()),
                  changed_entries=changed, added_entries=[HELPER], java_major=52,
                  zip_crc='passed', raw_zip_preservation='passed', installed=args.install,
                  benchmark_environment='Real Forge JarDiscoverer/ASMModParser; OfflineMod containers, no game lifecycle',
                  benchmark_uncaught_exceptions=0)
    output = PATCH / 'cleanroom-w11.jar'
    os.replace(candidate, output)
    if args.install:
        require(sha256(SOURCE.read_bytes()) == EXPECTED, 'input changed during tests')
        current_hash = sha256(install_target.read_bytes())
        require(current_hash in (EXPECTED, report['output_sha256']), 'installed target changed')
        backup = PATCH / 'input-cleanroom.jar'
        if not backup.exists():
            shutil.copyfile(SOURCE, backup)
        temporary = install_target.with_suffix('.w11.tmp')
        try:
            shutil.copyfile(output, temporary)
            require(sha256(temporary.read_bytes()) == report['output_sha256'], 'install copy mismatch')
            os.replace(temporary, install_target)
        finally:
            temporary.unlink(missing_ok=True)
    (PATCH / 'verification.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    shutil.rmtree(work)
    for path in (ROOT / 'patches/cleanroom-turbo-w7').glob('*.w11.javap.txt'):
        path.unlink()
    print(json.dumps(report, indent=2))


if __name__ == '__main__':
    main()


