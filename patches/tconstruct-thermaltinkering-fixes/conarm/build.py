"""Build two ConArm class entries and run one offline regression; never install a JAR."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo


sys.dont_write_bytecode = True
PATCH = Path(__file__).resolve().parent
REPO = PATCH.parents[2]
CLIENT = 'c4/conarm/proxy/ClientProxy.class'
HELPER = 'c4/conarm/client/utils/OptionalArmorModifierModels.class'
TCON = REPO / 'instance/game/mods/TConstruct-1.12.2-2.13.0.183.jar'
CONARM = REPO / 'instance/game/mods/conarm-1.12.2-1.2.5.10.jar'
STELLAR = REPO / 'instance/game/mods/StellarCore-1.6.11.jar'


def sha256(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def run(jdk, tool, *args):
    result = subprocess.run([str(jdk / 'bin' / (tool + '.exe')), *map(str, args)],
                            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, cwd=str(REPO))
    output = result.stdout.decode('utf-8', errors='replace').replace('\r\n', '\n')
    print(output, end='', flush=True)
    if result.returncode:
        raise RuntimeError(tool + ' failed with exit code ' + str(result.returncode))
    return output


def fixtures(log_root, work):
    observed, logs = None, {}
    pattern = re.compile(r'java\.io\.FileNotFoundException: (conarm:models/item/modifiers/[^\s]+_armor)\.json')
    for name in ('latest.log', 'smoke-client.log'):
        path = log_root / name
        content = path.read_text(encoding='utf-8', errors='replace')
        locations = pattern.findall(content)
        if len(locations) != 57 or len(set(locations)) != 57:
            raise ValueError('Expected 57 distinct real optional failures in ' + str(path))
        if observed is not None and observed != set(locations):
            raise ValueError('Reference logs disagree about missing optional definitions')
        observed = set(locations)
        logs[name] = {'path': str(path), 'sha256': sha256(path), 'occurrences': len(locations)}
    wanted = {'assets/' + key.replace(':', '/', 1) + '.json' for key in observed}
    valid, found_missing = {}, []
    for jar in sorted((REPO / 'instance/game/mods').glob('*.jar')):
        with ZipFile(jar) as archive:
            for name in archive.namelist():
                if name in wanted:
                    found_missing.append(str(jar.relative_to(REPO)) + ':' + name)
                if not (name.startswith('assets/') and '/models/item/modifiers/' in name and name.endswith('.json')):
                    continue
                data = archive.read(name)
                try:
                    document = json.loads(data)
                except (ValueError, UnicodeError):
                    continue
                textures = document.get('textures') if isinstance(document, dict) else None
                if not isinstance(textures, dict) or not all(isinstance(value, str) for value in textures.values()):
                    continue
                key = name[7:-5].replace('/', ':', 1)
                valid[key] = {'data': data, 'source': str(jar.relative_to(REPO)), 'entry': name}
    for pack in sorted((REPO / 'instance/game/resourcepacks').rglob('*.zip')):
        with ZipFile(pack) as archive:
            for name in wanted.intersection(archive.namelist()):
                found_missing.append(str(pack.relative_to(REPO)) + ':' + name)
    for base in ('resources', 'oresources'):
        root = REPO / 'instance/game' / base
        for name in wanted:
            path = root / name[7:]
            if path.is_file():
                found_missing.append(str(path.relative_to(REPO)))
    if found_missing:
        raise ValueError('The reference missing definitions now exist: ' + repr(found_missing))
    (work / 'missing.txt').write_text(''.join(key + '\n' for key in sorted(observed)), encoding='utf-8')
    rows, sources = [], {}
    for index, (key, row) in enumerate(sorted(valid.items())):
        relative = str(index) + '.json'
        path = work / 'resources' / relative
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(row['data'])
        rows.append(key + '\t' + relative + '\n')
        sources[key] = {'source': row['source'], 'entry': row['entry'],
                        'sha256': hashlib.sha256(row['data']).hexdigest()}
    if len([key for key in valid if key.startswith('conarm:')]) != 30:
        raise ValueError('Expected exactly the 30 existing ConArm armor modifier models')
    (work / 'valid.tsv').write_text(''.join(rows), encoding='utf-8')
    report = {'reference_logs': logs, 'missing_locations': sorted(observed),
              'valid_models': sources, 'missing_count': len(observed), 'valid_count': len(valid)}
    (PATCH / 'evidence/regression-fixtures.json').write_text(
            json.dumps(report, indent=2, ensure_ascii=False) + '\n', encoding='utf-8')
    print('Fixtures: 57 actual absent definitions; ' + str(len(valid)) + ' actual valid modifier models', flush=True)
    return report


def build(jdk, log_root):
    version = run(jdk, 'java', '-version')
    if not re.search(r'version "25[.\"]', version):
        raise ValueError('Use the installed Java 25 JDK with javac --release 8')
    work = PATCH / '.work'
    builders = work / 'builders'
    runtime = work / 'runtime'
    for folder in (builders, runtime, PATCH / 'artifacts', PATCH / 'evidence'):
        folder.mkdir(parents=True, exist_ok=True)
    shared_io = REPO / 'patches/JeiFoamPatchIO.java'
    lowerer = REPO / 'patches/tconstruct-melting/build.py'
    shared_fixtures = REPO / 'patches/tconstruct-thermaltinkering-fixes/models/tests'
    shared_sources = [shared_io, lowerer,
            shared_fixtures / 'net/minecraft/util/ResourceLocation.java',
            shared_fixtures / 'net/minecraft/client/resources/IResourceManager.java',
            shared_fixtures / 'net/minecraft/client/resources/IResource.java']
    protected = {path: sha256(path) for path in [TCON, CONARM, STELLAR, *shared_sources]}
    fixture_report = fixtures(log_root, work)
    # Existing shared ASM read/write/verifier; reuse the melting builder's Java 8 adapter.
    runpy.run_path(str(lowerer))['java8_patch_io'](shared_io, work / 'JeiFoamPatchIO.java')
    asm = sorted((REPO / 'instance/libraries/org/ow2/asm').glob('*/*/*.jar'))
    if not asm:
        raise ValueError('Installed ASM libraries are missing')
    asm_cp = os.pathsep.join(map(str, asm))
    options = ['--release', '8', '-encoding', 'UTF-8', '-proc:none', '-Xlint:-options']
    run(jdk, 'javac', *options, '-cp', asm_cp, '-d', builders,
            work / 'JeiFoamPatchIO.java', PATCH / 'PatchConarmModels.java')
    run(jdk, 'java', '-Xverify:all', '-cp', os.pathsep.join(map(str, [builders, *asm])),
            'PatchConarmModels', CONARM, runtime)
    dependencies = [
        REPO / 'instance/libraries/com/google/guava/guava/33.6.0-jre/guava-33.6.0-jre.jar',
        REPO / 'instance/libraries/com/google/guava/failureaccess/1.0.3/failureaccess-1.0.3.jar',
        REPO / 'instance/libraries/com/google/code/gson/gson/2.14.0/gson-2.14.0.jar',
        REPO / 'instance/libraries/commons-io/commons-io/2.22.0/commons-io-2.22.0.jar',
        REPO / 'instance/libraries/org/apache/logging/log4j/log4j-api/2.26.0/log4j-api-2.26.0.jar',
        REPO / 'instance/libraries/net/sf/trove4j/core/3.1.0/core-3.1.0.jar',
    ]
    mantle = REPO / 'instance/game/mods/Mantle-1.12-1.3.3.55.jar'
    cleanroom = REPO / 'instance/libraries/com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar'
    for path in [*dependencies, mantle, cleanroom]:
        if not path.is_file():
            raise ValueError('Installed dependency is missing: ' + str(path))
    compile_cp = os.pathsep.join(map(str, [builders, *asm, *dependencies, TCON, mantle, cleanroom]))
    own_tests = sorted((PATCH / 'tests').rglob('*.java'))
    run(jdk, 'javac', *options, '-cp', compile_cp, '-d', runtime,
            PATCH / 'OptionalArmorModifierModels.java', *own_tests, *shared_sources[2:])
    for path in [*builders.rglob('*.class'), *runtime.rglob('*.class')]:
        if int.from_bytes(path.read_bytes()[6:8], 'big') != 52:
            raise ValueError('Expected Java 8 bytecode: ' + str(path))
    helper_entries = sorted(path.relative_to(runtime).as_posix() for path in
                            (runtime / 'c4/conarm/client/utils').glob('OptionalArmorModifierModels*.class'))
    if helper_entries != [HELPER]:
        raise ValueError('Unexpected helper inner classes: ' + repr(helper_entries))
    test_cp = os.pathsep.join(map(str, [runtime, builders, *asm, *dependencies, STELLAR]))
    results = run(jdk, 'java', '-Xmx768m', '-Xverify:all', '-cp', test_cp,
            'OptionalArmorModelsTest', TCON, CONARM, STELLAR, work)
    (PATCH / 'test-results.txt').write_text(results, encoding='utf-8')
    if any(sha256(path) != digest for path, digest in protected.items()):
        raise ValueError('An installed input or shared framework source changed during the build')
    entries = {name: (runtime / name).read_bytes() for name in [CLIENT, HELPER]}
    artifact = PATCH / 'artifacts/conarm-entries.jar'
    with ZipFile(artifact, 'w', compression=ZIP_DEFLATED) as archive:
        for name, data in entries.items():
            info = ZipInfo(name, date_time=(2026, 12, 10, 0, 0, 0))
            info.compress_type = ZIP_DEFLATED
            archive.writestr(info, data)
    with ZipFile(artifact) as archive:
        if archive.namelist() != list(entries):
            raise ValueError('Unexpected integration artifact entries')
        for name, data in entries.items():
            if archive.read(name) != data:
                raise ValueError('Artifact differs from verified classes: ' + name)
    manifest = {
        'output': str(artifact.relative_to(REPO)), 'sha256': sha256(artifact), 'verified': True,
        'entries': list(entries),
        'entry_sha256': {name: hashlib.sha256(data).hexdigest() for name, data in entries.items()},
        'changed_entries': [CLIENT], 'added_entries': [HELPER], 'inner_classes': [],
        'runtime_class_major': 52, 'empty_definition_json': '{"textures":{}}',
        'reader_descriptor': '(Lnet/minecraft/util/ResourceLocation;)Ljava/io/Reader;',
        'required_main_wiring': {
            'class': 'slimeknights/tconstruct/library/client/model/ModelHelper.class',
            'method': 'loadTexturesFromJson',
            'descriptor': '(Lnet/minecraft/util/ResourceLocation;)Ljava/util/Map;',
            'replace_single_reader_call_with':
                'c4/conarm/client/utils/OptionalArmorModifierModels.getReaderForTextureDefinition',
            'getReaderForResource_unchanged': True,
        },
        'jdk': str(jdk), 'jdk_version': version.strip(),
        'build_command': 'python -B patches/tconstruct-thermaltinkering-fixes/conarm/build.py',
        'javac_options': options, 'regression_suite': 'OptionalArmorModelsTest',
        'regression': {'missing_optional': 57, 'valid_models': fixture_report['valid_count'],
                       'valid_conarm_models': 30, 'test_output': 'conarm/test-results.txt'},
        'preserved_inputs': {str(path.relative_to(REPO)): digest for path, digest in protected.items()},
        'installed': False,
    }
    (PATCH / 'artifacts/conarm-entries.json').write_text(
            json.dumps(manifest, indent=2, ensure_ascii=False) + '\n', encoding='utf-8')
    print(json.dumps({key: manifest[key] for key in ['output', 'sha256', 'entries', 'verified']}, indent=2), flush=True)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jdk', type=Path, default=Path(os.environ.get('APPDATA', '')) /
            'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon')
    parser.add_argument('--logs', type=Path, default=REPO.parent / 'launch-60s-qa/startup-wave3-final')
    args = parser.parse_args()
    build(args.jdk.resolve(), args.logs.resolve())
