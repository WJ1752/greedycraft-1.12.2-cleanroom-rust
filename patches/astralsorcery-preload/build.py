"""Keep mandatory textures eager and reuse Astral's existing first-use optional loading."""
import argparse
import os
from pathlib import Path
import shutil
import sys
from zipfile import ZipFile

sys.dont_write_bytecode = True
HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / 'slow-mods-startup'))
from build_support import Java, ROOT, default_jdk, install, package, prepare_unsigned, report, sha, verify_methods
import fixtures


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apply', action='store_true')
    parser.add_argument('--jdk', type=Path, default=default_jdk())
    options = parser.parse_args()
    target = next((ROOT / 'instance/game/mods').glob('astralsorcery-*.jar'))
    work = HERE / 'work'
    java = Java(options.jdk, work)
    baseline = work / 'original.jar'
    if not baseline.exists(): shutil.copy2(target, baseline)
    if sha(baseline) != sha(target): raise RuntimeError('Target differs from saved baseline; refusing overwrite')
    host, output, common = [work / name for name in ['host', 'classes', 'test-common']]
    for directory in [host, output, common]: directory.mkdir(exist_ok=True)
    support = HERE.parent / 'slow-mods-startup'
    java.run('javac', ['--release', '21', '-encoding', 'UTF-8', '-proc:none', '-cp', java.asm_cp, '-d', host,
             ROOT / 'patches/JeiFoamPatchIO.java', HERE / 'PatchTexturePreload.java', support / 'UnsignedModJar.java'], 'compile-tools')
    java.run('java', ['-Xverify:all', '-cp', os.pathsep.join([str(host), java.asm_cp]),
             'PatchTexturePreload', baseline, output], 'patch')
    replacements, removed, fingerprints = prepare_unsigned(java, baseline, output, host)
    owner = 'hellfirepvp/astralsorcery/client/util/TexturePreloader.class'
    replacements[owner] = (output / owner).read_bytes()
    with ZipFile(baseline) as jar:
        verify_methods(jar.read(owner), replacements[owner], ('doPreloadRoutine',),
                       added=((b'gc112$preloadOptionalTextures', b'()V'),))
        for name in fingerprints: verify_methods(jar.read(name), replacements[name], annotation_only=True)
    assert all(int.from_bytes(data[6:8], 'big') == 52 for name, data in replacements.items() if name.endswith('.class'))
    candidate = work / target.name
    untouched = package(baseline, candidate, replacements, {}, removed)
    logging = sorted((ROOT / 'instance/libraries/org/apache/logging/log4j').glob('*/*/*.jar'))
    fixtures.write(work / 'stubs')
    java.run('javac', ['--release', '8', '-encoding', 'UTF-8', '-proc:none', '-cp',
             os.pathsep.join(map(str, logging)), '-d', common, *sorted((work / 'stubs').rglob('*.java'))], 'compile-stubs')
    runtimes = {}
    for name, source in [('before', baseline), ('after', candidate)]:
        runtime = work / ('test-' + name)
        runtimes[name] = runtime
        with ZipFile(source) as jar:
            names = [n for n in jar.namelist() if n.endswith('.class') and
                     (n.startswith('hellfirepvp/astralsorcery/client/util/resource/') or n in [owner,
                      'hellfirepvp/astralsorcery/client/util/SpriteLibrary.class',
                      'hellfirepvp/astralsorcery/common/util/data/Tuple.class'])]
            for entry in names:
                path = runtime / entry; path.parent.mkdir(parents=True, exist_ok=True); path.write_bytes(jar.read(entry))
    java.run('javac', ['--release', '8', '-encoding', 'UTF-8', '-proc:none', '-cp',
             os.pathsep.join(map(str, [common, runtimes['before'], *logging])), '-d', common,
             HERE / 'tests/TextureTest.java'], 'compile-test')
    texture_list = work / 'expected-textures.txt'
    results = []
    cases = [('before', 'baseline', False), ('after', 'lazy', False), ('after', 'eager', True),
             ('before', 'disabled', False), ('after', 'disabled', False)]
    for index, (version, mode, eager) in enumerate(cases):
        result = java.run('java', ['-Xverify:all', '-Xms64m', '-Xmx512m', '-Djava.awt.headless=true',
                 '-Dfixture.jar=' + str(baseline), '-Dgc112.astral.eagerPreload=' + str(eager).lower(),
                 '-cp', os.pathsep.join(map(str, [common, runtimes[version], *logging])),
                 'TextureTest', mode, texture_list], 'texture-test-' + str(index))
        results.append(result); print(result, end='', flush=True)
    signed = java.run('java', ['-Xverify:all', '-cp', os.pathsep.join([str(host), java.asm_cp]),
             'UnsignedModJar', '--verify', candidate], 'verify-unsigned')
    results.append(signed); print(signed, end='', flush=True)
    (HERE / 'test-results.txt').write_text(''.join(results), encoding='utf-8')
    value = dict(status='PASS', target=target.relative_to(ROOT).as_posix(), baseline_sha256=sha(baseline),
                 installed_sha256=sha(candidate), class_major=52, changed_entries=sorted(replacements),
                 removed_signatures=removed, cleared_mod_fingerprints=fingerprints,
                 untouched_entry_payloads=untouched, unrelated_entry_mismatches=0,
                 texture_tests='actual asset bytecode and real PNG decode/hash; OpenGL calls shimmed',
                 modes=['mandatory+sprites', 'lazy first use', 'repeat binding', 'resource reload', 'eager opt-out', 'config disabled'],
                 restore_eager_flag='-Dgc112.astral.eagerPreload=true', full_modpack_launch=False, applied=options.apply)
    install(target, candidate, sha(baseline), options.apply)
    report(HERE / 'verification.json', value)


if __name__ == '__main__': main()
