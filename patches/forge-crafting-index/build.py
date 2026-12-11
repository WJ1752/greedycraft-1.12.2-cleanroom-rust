"""Build on the current Cleanroom JAR, preserve unrelated ZIP records, test, then apply."""
import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
WORK = HERE / '.work'
JAR = ROOT / 'instance/libraries/com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar'
OWNER = 'net/minecraftforge/common/crafting/CraftingHelper.class'
HELPER = 'net/minecraftforge/common/crafting/CraftingJarIndex'
MOD = b'Lnet/minecraftforge/fml/common/ModContainer;'
FIND = b'(' + MOD + b'Ljava/lang/String;Ljava/util/function/Function;Ljava/util/function/BiFunction;ZZ)Z'
FACTORIES = b'(' + MOD + b'Ljava/lang/String;[Lnet/minecraftforge/common/crafting/CraftingHelper$FactoryLoader;)V'

# Reuse the existing raw-ZIP copier and classfile parser without writing beside their sources.
sys.dont_write_bytecode = True
spec = importlib.util.spec_from_file_location(
    'existing_fml_patch_builder', ROOT / 'patches/fml-transformer-fastpath/build.py')
existing = importlib.util.module_from_spec(spec)
spec.loader.exec_module(existing)


def require(condition, message):
    if not condition:
        raise ValueError(message)


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def run(jdk, tool, arguments, name):
    arguments = list(map(str, arguments))
    executable = jdk / 'bin' / (tool + ('.exe' if os.name == 'nt' else ''))
    if tool == 'javac':
        argfile = WORK / (name + '.args')
        argfile.write_text('\n'.join('"' + item.replace('\\', '\\\\').replace('"', '\\"') + '"'
                                     for item in arguments) + '\n', encoding='utf-8')
        arguments = ['@' + str(argfile)]
    process = subprocess.run([str(executable), *arguments], cwd=WORK, capture_output=True,
                             text=True, encoding='utf-8', errors='replace')
    (WORK / (name + '.log')).write_text(process.stdout + process.stderr, encoding='utf-8')
    print(process.stdout[-6000:], end='', flush=True)
    if process.returncode:
        print(process.stderr, flush=True)
        raise RuntimeError(name + ' failed (see .work/' + name + '.log)')
    return process.stdout


def verify_methods(before, after):
    old_pool, old_fields, old_methods, old_attributes = existing.class_parts(before)
    new_pool, new_fields, new_methods, new_attributes = existing.class_parts(after)
    require(before[:8] == after[:8], 'CraftingHelper class version changed')
    require(new_pool >= old_pool and before[10:old_pool] == after[10:old_pool],
            'Original constant pool changed')
    require(old_fields == new_fields and old_attributes == new_attributes,
            'CraftingHelper fields or class attributes changed')
    expected = [(b'gc112$loadRecipes' if name == b'loadRecipes' and desc == b'(Z)V' else name, desc)
                for (name, desc), _ in old_methods] + [(b'loadRecipes', b'(Z)V')]
    require([key for key, _ in new_methods] == expected, 'Unexpected method order')
    modified = {(b'findFiles', FIND), (b'loadFactories', FACTORIES)}
    preserved = 0
    for (key, previous), (_, emitted) in zip(old_methods, new_methods):
        if key in modified:
            require(previous != emitted, 'Missing guard for ' + repr(key))
        elif key == (b'loadRecipes', b'(Z)V'):
            require(previous[:2] + previous[4:] == emitted[:2] + emitted[4:],
                    'Original loadRecipes method attributes changed')
            preserved += 1
        else:
            require(previous == emitted, 'Unrelated method changed: ' + repr(key))
            preserved += 1
    return preserved


def verify_archive(source, candidate, replacement, helpers):
    preserved_hashes = {}
    protected = {}
    with ZipFile(source) as before, ZipFile(candidate) as after:
        require(after.namelist() == before.namelist() + sorted(helpers), 'ZIP entry order changed')
        require(before.comment == after.comment, 'ZIP comment changed')
        for item in before.infolist():
            emitted = after.getinfo(item.filename)
            require(all(getattr(item, attr) == getattr(emitted, attr) for attr in existing.METADATA),
                    'Entry metadata changed: ' + item.filename)
            original_data = before.read(item)
            candidate_data = after.read(emitted)
            if item.filename == OWNER:
                require(candidate_data == replacement, 'CraftingHelper replacement mismatch')
                method_count = verify_methods(original_data, candidate_data)
            else:
                require(original_data == candidate_data, 'Unrelated entry changed: ' + item.filename)
                require((item.CRC, item.file_size, item.compress_size) ==
                        (emitted.CRC, emitted.file_size, emitted.compress_size),
                        'Unrelated compressed entry changed: ' + item.filename)
                value = hashlib.sha256(original_data).hexdigest()
                preserved_hashes[item.filename] = value
                if any(part in item.filename for part in (
                        'FastTransformerGuards', 'DeobfuscationTransformer.class',
                        'EventSubscriptionTransformer.class', 'SideTransformer.class',
                        'ASMTransformerWrapper$TransformerWrapper', 'WrapperFastSkip',
                        'CleanroomWindowBridge.class', 'FMLClientHandler.class')):
                    protected[item.filename] = value
        for name, data in helpers.items():
            require(after.read(name) == data and int.from_bytes(data[6:8], 'big') == 52,
                    'Invalid helper or helper class version: ' + name)
        require(after.testzip() is None, 'Candidate CRC check failed')
        # Compare untouched local headers + compressed data + descriptors byte for byte.
        old_items = before.infolist()
        new_items = after.infolist()
        with source.open('rb') as original, candidate.open('rb') as result:
            for index, item in enumerate(old_items):
                if item.filename == OWNER:
                    continue
                end = old_items[index + 1].header_offset if index + 1 < len(old_items) else before.start_dir
                new_end = new_items[index + 1].header_offset
                original.seek(item.header_offset)
                result.seek(new_items[index].header_offset)
                require(original.read(end - item.header_offset) ==
                        result.read(new_end - new_items[index].header_offset),
                        'Unrelated raw ZIP record changed: ' + item.filename)
    return {'preserved_entries': len(preserved_hashes), 'preserved_method_attributes': method_count,
            'unrelated_entry_mismatches': 0, 'raw_zip_records_preserved': True,
            'protected_existing_class_sha256': protected}


def runtime_manifest(candidate):
    paths = [candidate]
    for line in (ROOT / 'instance/classpath.txt').read_text(encoding='utf-8-sig').splitlines():
        path = ROOT / 'instance' / line.strip()
        if line.strip() and path.is_file() and path.resolve() != JAR.resolve():
            paths.append(path)
    paths.extend(sorted((ROOT / 'instance/libraries/org/ow2/asm').glob('*/9.10.1/*.jar')))
    manifest = 'Manifest-Version: 1.0\r\nClass-Path: ' + ' '.join(p.resolve().as_uri() for p in paths) + '\r\n\r\n'
    lines = []
    for line in manifest.split('\r\n'):
        while len(line.encode('ascii')) > 70:
            lines.append(line[:70])
            line = ' ' + line[70:]
        lines.append(line)
    path = WORK / 'runtime.jar'
    with ZipFile(path, 'w') as jar:
        jar.writestr('META-INF/MANIFEST.MF', '\r\n'.join(lines).encode('ascii'))
    return path


def build(jdk):
    WORK.mkdir(exist_ok=True)
    source = WORK / 'build-input.jar'
    shutil.copy2(JAR, source)
    baseline = WORK / 'cleanroom.before.jar'
    require(baseline.is_file(), 'Run inspect.py first to capture the working-tree baseline')
    with ZipFile(baseline) as original, ZipFile(source) as current:
        require(original.read(OWNER) == current.read(OWNER),
                'CraftingHelper changed or was already patched; refusing to overwrite it')
        require(not any(name.startswith(HELPER) for name in current.namelist()), 'Helper already installed')
    classes = WORK / 'classes'
    tools = WORK / 'tools'
    classes.mkdir(exist_ok=True)
    tools.mkdir(exist_ok=True)
    asm = sorted((ROOT / 'instance/libraries/org/ow2/asm').glob('*/9.10.1/*.jar'))
    require(asm, 'Installed ASM 9.10.1 not found')
    run(jdk, 'javac', ['--release', '8', '-encoding', 'UTF-8', '-proc:none',
                      '-d', classes, HERE / 'CraftingJarIndex.java'], 'compile-helper')
    run(jdk, 'javac', ['--release', '8', '-encoding', 'UTF-8', '-proc:none',
                      '-cp', os.pathsep.join(map(str, asm)), '-d', tools,
                      HERE / 'PatchCraftingJarIndex.java', HERE / 'VerifyCraftingLoad.java'], 'compile-patcher')
    run(jdk, 'java', ['-Xverify:all', '-cp', os.pathsep.join(map(str, [tools, *asm])),
                     'PatchCraftingJarIndex', source, classes], 'patch')
    replacement = (classes / OWNER).read_bytes()
    helpers = {p.relative_to(classes).as_posix(): p.read_bytes()
               for p in (classes / 'net/minecraftforge/common/crafting').glob('CraftingJarIndex*.class')}
    candidate = WORK / 'cleanroom.candidate.jar'
    existing.write_candidate(source, candidate, {OWNER: replacement}, helpers)
    preservation = verify_archive(source, candidate, replacement, helpers)
    runtime = runtime_manifest(candidate)
    run(jdk, 'java', ['-Xverify:all', '-cp', tools, 'VerifyCraftingLoad', runtime], 'verify-load')
    report = {'input_sha256': digest(source), 'candidate_sha256': digest(candidate),
              'changed_entries': [OWNER], 'added_entries': sorted(helpers),
              'helper_major': 52, 'patcher_major': 52,
              'crafting_helper_major': int.from_bytes(replacement[6:8], 'big'),
              'asm_basic_verifier': 'passed', 'jvm_verify_all_actual_class': 'passed', **preservation}
    (WORK / 'build-report.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    print(json.dumps(report, indent=2))
    return source, candidate, replacement, helpers


def apply(source, candidate, replacement, helpers):
    # Always package from the current working tree, including unrelated concurrently added patches.
    current = WORK / 'install-before.jar'
    shutil.copy2(JAR, current)
    with ZipFile(source) as tested, ZipFile(current) as installed:
        require(tested.read(OWNER) == installed.read(OWNER),
                'CraftingHelper changed during acceptance; refusing to overwrite it')
        require(not any(name.startswith(HELPER) for name in installed.namelist()), 'Helper already installed')
    merge = WORK / 'cleanroom.install.jar'
    existing.write_candidate(current, merge, {OWNER: replacement}, helpers)
    preservation = verify_archive(current, merge, replacement, helpers)
    expected = digest(current)
    expected_installed = digest(merge)
    require(digest(JAR) == expected, 'Working JAR changed during final merge; rerun apply')
    os.replace(merge, JAR)
    require(digest(JAR) == expected_installed, 'Installed hash mismatch')
    report = {'installed_sha256': expected_installed, 'install_input_sha256': expected,
              'concurrent_unrelated_changes_merged': digest(source) != expected, **preservation}
    (HERE / 'preservation.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    print(json.dumps(report, indent=2))


def accept(jdk, source, candidate, helpers):
    tests = WORK / 'test-classes'
    lifecycle = WORK / 'lifecycle-classes'
    tests.mkdir(exist_ok=True)
    lifecycle.mkdir(exist_ok=True)
    asm = sorted((ROOT / 'instance/libraries/org/ow2/asm').glob('*/9.10.1/*.jar'))
    logging = sorted((ROOT / 'instance/libraries/org/apache/logging/log4j').glob('*/*/*.jar'))
    utility = [ROOT / 'instance' / line.strip()
               for line in (ROOT / 'instance/classpath.txt').read_text(encoding='utf-8-sig').splitlines()
               if 'commons-io/' in line.replace('\\', '/') or '/guava/' in line.replace('\\', '/')]
    dependencies = os.pathsep.join(map(str, [*asm, *logging, *utility]))
    sources = sorted((HERE / 'tests/stubs').rglob('*.java'))
    sources.extend(sorted((HERE / 'tests/java').rglob('*.java')))
    run(jdk, 'javac', ['--release', '8', '-encoding', 'UTF-8', '-proc:none',
                      '-cp', dependencies, '-d', tests, *sources], 'compile-acceptance')
    # Keep the real CraftingHelper off the parent loader so the lifecycle probe
    # executes the extracted wrapper, while using exactly the installed helpers.
    for name, data in helpers.items():
        target = tests / name
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(data)
    command = ['-Xverify:all', '-Xms64m', '-Xmx768m',
               '-Dlog4j.configurationFile=' + (HERE / 'tests/log4j2.xml').as_uri(),
               '-cp', os.pathsep.join([str(tests), dependencies])]
    logs = []
    logs.append(run(jdk, 'java', [*command, 'offline.ExtractCraftingMethods',
                    source, candidate, tests, lifecycle, HERE / 'extraction.json'], 'extract-methods'))
    logs.append(run(jdk, 'java', [*command, 'offline.AcceptanceTests', WORK / 'fixtures',
                    lifecycle, HERE / 'acceptance.json'], 'acceptance'))
    logs.append(run(jdk, 'java', [*command, 'offline.RealModsBenchmark',
                    ROOT / 'instance/game/mods', HERE / 'real-mods.json'], 'real-mods'))
    report = json.loads((HERE / 'real-mods.json').read_text(encoding='utf-8'))
    require(report['status'] == 'PASS' and report['parity']['archives'] >= 531,
            'Acceptance must cover all real mod JARs (at least the expected 531)')
    require(json.loads((HERE / 'acceptance.json').read_text(encoding='utf-8'))['status'] == 'PASS',
            'Fixture/lifecycle acceptance did not pass')
    (HERE / 'test-results.txt').write_text(''.join(logs), encoding='utf-8')


if __name__ == '__main__':
    default_jdk = Path(os.environ.get('APPDATA', '')) / 'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon'
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jdk', type=Path, default=default_jdk)
    parser.add_argument('--apply', action='store_true', help='Install only after the offline acceptance suite passes')
    args = parser.parse_args()
    source, candidate, replacement, helpers = build(args.jdk.resolve())
    accept(args.jdk.resolve(), source, candidate, helpers)
    if args.apply:
        apply(source, candidate, replacement, helpers)
