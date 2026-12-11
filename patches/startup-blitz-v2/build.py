"""Build surgical overlays from the CURRENT installed JARs; verify once, then install."""
import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import random
import struct
import subprocess
from zipfile import ZipFile
from fixtures import listener_fixtures

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
BUILD = HERE / '.build'
OUT = HERE / 'out'
MODS = ROOT / 'instance/game/mods'
LIB = ROOT / 'instance/libraries'
JDK = Path(r'C:/Users/HP/AppData/Roaming/sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon')
ASM = sorted((LIB / 'org/ow2/asm').glob('*/*/*.jar'))
CLEANROOM = LIB / 'com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar'
FOUNDATION = LIB / 'top/outlands/foundation/0.22.2/foundation-0.22.2.jar'
GUAVA = LIB / 'com/google/guava/guava/21.0/guava-21.0.jar'
LOG4J = LIB / 'org/apache/logging/log4j/log4j-api/2.8.1/log4j-api-2.8.1.jar'
COMMONS = LIB / 'org/apache/commons/commons-lang3/3.5/commons-lang3-3.5.jar'
LWJGL = [LIB / 'org/lwjgl' / part / '3.4.3' / (part + '-3.4.3.jar')
         for part in ['lwjgl', 'lwjgl-opengl', 'lwjgl-sdl']]
MANTLE = MODS / 'Mantle-1.12-1.3.3.55.jar'
TRACKED = 'slimeknights/tconstruct/smeltery/OredictMeltingIndex$TrackedMeltingList.class'
LISTENER = 'io/github/phantamanta44/mekores/client/ClientEventListener.class'
PLUGIN = 'greedycraft/resourcefastpath/ResourceFastpathPlugin.class'
POLICY = 'greedycraft/resourcefastpath/ImageCachePolicy.class'
ATLAS = 'greedycraft/startupblitz/AtlasReadback.class'
JARS = {'melting': 'TConstruct-1.12.2-2.13.0.183.jar', 'atlas': 'mekores-2.0.13.jar',
        'resource': 'gc112-resource-fastpath-1.0.jar'}


def sha(data):
    return hashlib.sha256(data).hexdigest()


def cp(parts):
    return os.pathsep.join(str(p) for p in parts)


def run(tool, args, log=None):
    result = subprocess.run([str(JDK / 'bin' / (tool + '.exe')), *map(str, args)], cwd=ROOT,
                            stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    text = result.stdout.decode('utf-8', errors='replace').replace('\r\n', '\n')
    if log: log.write_text(text, encoding='utf-8')
    print(text, end='', flush=True)
    result.check_returncode()
    return text


def compile_java(destination, sources, deps):
    destination.mkdir(parents=True, exist_ok=True)
    run('javac', ['--release', '8', '-encoding', 'UTF-8', '-proc:none', '-cp', cp(deps),
                  '-d', destination, *sources])
    for p in destination.rglob('*.class'):
        assert struct.unpack_from('>H', p.read_bytes(), 6)[0] == 52, p


def method_bytes(data):
    """Raw method_info records; ASM's copy-through preserves untouched methods."""
    u2 = lambda p: struct.unpack_from('>H', data, p)[0]
    u4 = lambda p: struct.unpack_from('>I', data, p)[0]
    names = {}
    at, index = 10, 1
    while index < u2(8):
        tag = data[at]; at += 1
        if tag == 1:
            length = u2(at); at += 2; names[index] = data[at:at + length].decode('utf-8'); at += length
        elif tag in (3, 4): at += 4
        elif tag in (5, 6): at += 8; index += 1
        elif tag in (7, 8, 16, 19, 20): at += 2
        elif tag in (9, 10, 11, 12, 17, 18): at += 4
        elif tag == 15: at += 3
        else: raise ValueError(('constant pool tag', tag))
        index += 1
    at += 6
    at += 2 + u2(at) * 2
    def member_end(start):
        pos = start + 8
        for _ in range(u2(start + 6)):
            pos += 6 + u4(pos + 2)
        return pos
    fields = u2(at); at += 2
    for _ in range(fields): at = member_end(at)
    methods = u2(at); at += 2
    result = {}
    for _ in range(methods):
        end = member_end(at)
        result[names[u2(at + 2)], names[u2(at + 4)]] = data[at:end]
        at = end
    return result


def overlay(source, destination, replacements, changed_method=None):
    with ZipFile(source) as old, ZipFile(destination, 'w') as new:
        new.comment = old.comment
        existing = set(old.namelist())
        for entry in old.infolist():
            new.writestr(entry, replacements.get(entry.filename, old.read(entry)))
        for n in sorted(replacements.keys() - existing): new.writestr(n, replacements[n])
    with ZipFile(source) as old, ZipFile(destination) as new:
        assert new.namelist()[:len(old.namelist())] == old.namelist()
        changed = [n for n in old.namelist() if old.read(n) != new.read(n)]
        assert set(changed) <= replacements.keys()
        for n in changed:
            before, after = method_bytes(old.read(n)), method_bytes(new.read(n))
            for key, data in before.items():
                if changed_method is None or key[0] != changed_method:
                    assert after[key] == data, ('Changed original method bytes', n, key)
        return {'source_sha256': sha(source.read_bytes()), 'sha256': sha(destination.read_bytes()),
                'changed_entries': changed, 'added_entries': sorted(replacements.keys() - existing),
                'all_other_entries_identical': True, 'all_other_methods_byte_identical': True}


def png_corpus():
    samples = []
    for jar in sorted(MODS.glob('*.jar')):
        with ZipFile(jar) as archive:
            names = [e.filename for e in archive.infolist() if e.filename.endswith('.png')
                     and 0 < e.file_size < 262144 and e.filename.startswith('assets/')]
            # Fixed, diverse, bounded sample; avoid claiming every mod image was tested.
            random.Random(jar.name).shuffle(names)
            samples.extend((str(jar), n) for n in names[:16])
    random.Random(11225).shuffle(samples)
    samples = samples[:4096]
    path = BUILD / 'png-corpus.tsv'
    path.write_text(''.join(a + '\t' + n + '\n' for a, n in samples), encoding='utf-8')
    return path


def prepare():
    BUILD.mkdir(exist_ok=True); OUT.mkdir(exist_ok=True)
    runtime = BUILD / 'runtime'; builders = BUILD / 'builders'
    compile_java(builders, [HERE / 'PatchStartupBlitz.java'], ASM)
    compile_java(runtime, [HERE / 'src/greedycraft/startupblitz/AtlasReadback.java',
                          ROOT / 'patches/resource-reload-speedup/src/greedycraft/resourcefastpath/ImageCachePolicy.java'],
                 LWJGL)
    manifest = {}
    for mode, jarname in JARS.items():
        original = MODS / jarname; snapshot = BUILD / ('before-' + jarname)
        snapshot.write_bytes(original.read_bytes())
        run('java', ['-Xverify:all', '-cp', cp([builders, *ASM]),
                     'PatchStartupBlitz', mode, snapshot, runtime])
        target = {'melting': TRACKED, 'atlas': LISTENER, 'resource': PLUGIN}[mode]
        replacements = {target: (runtime / target).read_bytes()}
        if mode == 'atlas': replacements[ATLAS] = (runtime / ATLAS).read_bytes()
        if mode == 'resource': replacements[POLICY] = (runtime / POLICY).read_bytes()
        candidate = OUT / jarname
        manifest[jarname] = overlay(snapshot, candidate, replacements,
                                     {'atlas': 'onTextureStitch', 'resource': 'injectData'}.get(mode))
    (OUT / 'artifacts.json').write_text(json.dumps(manifest, indent=2) + '\n', encoding='utf-8')
    return manifest


def verify():
    runtime = BUILD / 'runtime'; tests = BUILD / 'tests'
    melting = ROOT / 'patches/tconstruct-melting'
    # Reuse the existing actual-bytecode differential suite and game API fixtures.
    # Correct its ArrayList fixture to the actual game's LinkedList registry locally.
    fixtures = []
    for p in sorted((melting / 'tests').rglob('*.java')):
        if p.name == 'MeltingDifferentialTest.java':
            generated = BUILD / 'MeltingDifferentialTest.java'
            text = p.read_text(encoding='utf-8')
            # The existing harness resets the list itself, so use LinkedList in both spots.
            text = text.replace('new ArrayList<MeltingRecipe>()', 'new java.util.LinkedList<MeltingRecipe>()')
            generated.write_text(text, encoding='utf-8'); fixtures.append(generated)
        elif p.name == 'TinkerRegistry.java':
            generated = BUILD / 'fixtures/slimeknights/tconstruct/library/TinkerRegistry.java'
            generated.parent.mkdir(parents=True, exist_ok=True)
            generated.write_text(p.read_text(encoding='utf-8').replace(
                'new ArrayList<MeltingRecipe>()', 'new java.util.LinkedList<MeltingRecipe>()'), encoding='utf-8')
            fixtures.append(generated)
        else: fixtures.append(p)
    deps = [runtime, *ASM, MANTLE, MODS / JARS['melting'], MODS / JARS['atlas'], GUAVA, LOG4J, COMMONS, *LWJGL]
    compile_java(tests, [*fixtures, *listener_fixtures(BUILD / 'listener-fixtures'),
                         *sorted((HERE / 'tests').glob('*.java'))], deps)
    runtime_cp = cp([tests, runtime, *ASM, MANTLE, MODS / JARS['melting'], MODS / JARS['atlas'],
                     GUAVA, LOG4J, COMMONS, *LWJGL])
    baseline = ROOT / 'instance/tmp/w1-2/TConstruct-original.jar'
    if not baseline.is_file(): raise RuntimeError('Expected existing pre-index differential baseline: ' + str(baseline))
    logs = {}
    def test(name, cls, args, flags=None):
        logs[name] = run('java', ['-Xmx2g', '-Xverify:all', '-ea', *(flags or []),
                                  '-cp', runtime_cp, cls, *args], HERE / (name + '-results.txt'))
    test('asm', 'VerifyOverlay', [OUT / JARS['melting'], TRACKED, OUT / JARS['atlas'], LISTENER,
                                 OUT / JARS['atlas'], ATLAS, OUT / JARS['resource'], PLUGIN,
                                 OUT / JARS['resource'], POLICY])
    test('melting-differential', 'MeltingDifferentialTest',
         [baseline, OUT / JARS['melting'], BUILD / ('before-' + JARS['melting'])])
    test('linked-snapshot', 'TrackedSnapshotTest', [BUILD / ('before-' + JARS['melting']), OUT / JARS['melting']])
    image_cache = BUILD / 'image-cache'; image_cache.mkdir(exist_ok=True)
    test('image-policy', 'ImageCachePolicyTest', [png_corpus(), image_cache])
    resource = ROOT / 'patches/resource-reload-speedup'
    resource_tests = BUILD / 'resource-tests'
    resource_deps = [OUT / JARS['resource'], *ASM, FOUNDATION, CLEANROOM]
    compile_java(resource_tests, sorted((resource / 'tests').glob('*.java')), resource_deps)
    run('java', ['-Xverify:all', '-ea', '-cp', cp([resource_tests, *resource_deps]),
                 'ResourceFastpathVerifier', ROOT, resource], HERE / 'resource-differential-results.txt')
    test('gpu-readback', 'AtlasReadbackTest', [BUILD / ('before-' + JARS['atlas']), OUT / JARS['atlas']],
         ['-Dorg.lwjgl.librarypath=' + str(ROOT / 'instance/natives'), '--enable-native-access=ALL-UNNAMED'])
    return logs


def accept_results(manifest):
    required = {
        'asm': 'PASS ASM verified methods=',
        'melting-differential': 'PASS actual-bytecode differential: 3738 checks',
        'linked-snapshot': 'PASS tracked snapshot:',
        'image-policy': 'PASS ImageIO policy:',
        'resource-differential': 'PASS total assertions=305734',
        'gpu-readback': 'PASS GPU readback:',
    }
    tests = {}
    for name, marker in required.items():
        p = HERE / (name + '-results.txt')
        data = p.read_bytes()
        if marker not in data.decode('utf-8', errors='replace'):
            raise RuntimeError('Test has not passed: ' + name)
        tests[name] = {'log': p.name, 'sha256': sha(data)}
    result = {'java': str(JDK / 'bin/java.exe'), 'class_major': 52,
              'artifacts': {n: v['sha256'] for n, v in manifest.items()}, 'tests': tests}
    for n, digest in result['artifacts'].items():
        assert sha((OUT / n).read_bytes()) == digest
    (HERE / 'verification.json').write_text(json.dumps(result, indent=2) + '\n', encoding='utf-8')


def install(manifest):
    for jarname, result in manifest.items():
        target, candidate = MODS / jarname, OUT / jarname
        assert sha(candidate.read_bytes()) == result['sha256'], 'Candidate changed after verification'
        assert sha(target.read_bytes()) == result['source_sha256'], 'Concurrent installed JAR change: ' + jarname
        try:
            target.write_bytes(candidate.read_bytes())
        except PermissionError as error:
            result['installed'] = False; result['install_error'] = str(error)
            print('INSTALL BLOCKED; verified candidate:', candidate)
        else:
            assert sha(target.read_bytes()) == result['sha256']
            result['installed'] = True
    (OUT / 'artifacts.json').write_text(json.dumps(manifest, indent=2) + '\n', encoding='utf-8')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--verify', action='store_true')
    parser.add_argument('--install', action='store_true')
    parser.add_argument('--prepared', action='store_true', help='Verify candidates already prepared by the last build')
    parser.add_argument('--accept-results', action='store_true',
                        help='Record the existing successful component logs without repeating passed tests')
    args = parser.parse_args()
    if args.install and not (args.verify or args.accept_results): parser.error('--install requires verified results')
    manifest = json.loads((OUT / 'artifacts.json').read_text()) if args.prepared else prepare()
    if args.verify: verify()
    if args.verify or args.accept_results: accept_results(manifest)
    if args.install: install(manifest)
    print(json.dumps(manifest, indent=2))


if __name__ == '__main__':
    main()
