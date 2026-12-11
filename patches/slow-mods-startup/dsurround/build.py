"""Build, differential-test and explicitly install the startup negative lookup."""
import argparse
import os
from pathlib import Path
import shutil
import sys
from zipfile import ZipFile

sys.dont_write_bytecode = True
HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
from build_support import Java, ROOT, default_jdk, install, package, prepare_unsigned, report, sha, verify_methods


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apply', action='store_true')
    parser.add_argument('--jdk', type=Path, default=default_jdk())
    options = parser.parse_args()
    target = next((ROOT / 'instance/game/mods').glob('DynamicSurroundings-*.jar'))
    work = HERE / 'work'
    java = Java(options.jdk, work)
    baseline = work / 'original.jar'
    if not baseline.exists():
        shutil.copy2(target, baseline)
    if sha(baseline) != sha(target):
        raise RuntimeError('Target differs from saved baseline; refusing to overwrite')
    host, output, tests = [work / name for name in ['host', 'classes', 'tests']]
    for path in [host, output, tests]:
        path.mkdir(exist_ok=True)
    java.run('javac', ['--release', '21', '-encoding', 'UTF-8', '-proc:none', '-cp', java.asm_cp,
             '-d', host, ROOT / 'patches/JeiFoamPatchIO.java', HERE / 'PatchDsurroundStartup.java',
             HERE / 'ExtractStartup.java', HERE.parent / 'UnsignedModJar.java'], 'compile-tools')
    stubs = sorted((HERE / 'tests/stubs').rglob('*.java'))
    java.run('javac', ['--release', '8', '-encoding', 'UTF-8', '-proc:none', '-d', tests,
                      *stubs], 'compile-stubs')
    java.run('javac', ['--release', '8', '-encoding', 'UTF-8', '-proc:none', '-cp',
             os.pathsep.join([str(tests), str(baseline)]), '-d', output,
             HERE / 'Gc112BlockStateStartup.java'], 'compile-helper')
    java.run('java', ['-Xverify:all', '-cp', os.pathsep.join([str(host), java.asm_cp]),
             'PatchDsurroundStartup', baseline, output], 'patch')
    replacements, removed, fingerprints = prepare_unsigned(java, baseline, output, host)
    owner = 'org/orecruncher/dsurround/registry/blockstate/BlockStateRegistry.class'
    helper = 'org/orecruncher/dsurround/registry/blockstate/Gc112BlockStateStartup.class'
    replacements[owner] = (output / owner).read_bytes()
    helpers = {helper: (output / helper).read_bytes()}
    helper_test = tests / helper
    helper_test.parent.mkdir(parents=True, exist_ok=True)
    helper_test.write_bytes(helpers[helper])
    with ZipFile(baseline) as jar:
        verify_methods(jar.read(owner), replacements[owner], ('postInit',))
        for name in fingerprints:
            verify_methods(jar.read(name), replacements[name], annotation_only=True)
    assert all(int.from_bytes(data[6:8], 'big') == 52 for name, data in
               {**replacements, **helpers}.items() if name.endswith('.class'))
    candidate = work / target.name
    preserved = package(baseline, candidate, replacements, helpers, removed)
    java.run('java', ['-Xverify:all', '-cp', os.pathsep.join([str(host), java.asm_cp]),
             'ExtractStartup', baseline, candidate, tests], 'extract-real-methods')
    java.run('javac', ['--release', '8', '-encoding', 'UTF-8', '-cp',
             os.pathsep.join([str(tests), str(output)]), '-d', tests, HERE / 'tests/StartupTest.java'], 'compile-test')
    results = java.run('java', ['-Xverify:all', '-Xms64m', '-Xmx512m', '-cp',
             tests, 'StartupTest'], 'differential-test')
    signatures = java.run('java', ['-Xverify:all', '-cp', os.pathsep.join([str(host), java.asm_cp]),
             'UnsignedModJar', '--verify', candidate], 'verify-unsigned')
    (HERE / 'test-results.txt').write_text(results + signatures, encoding='utf-8')
    print(results + signatures, end='', flush=True)
    value = dict(status='PASS', target=target.relative_to(ROOT).as_posix(), baseline_sha256=sha(baseline),
                 installed_sha256=sha(candidate), class_major=52, changed_entries=sorted(replacements),
                 added_entries=sorted(helpers), removed_signatures=removed, cleared_mod_fingerprints=fingerprints,
                 untouched_entry_payloads=preserved, unrelated_entry_mismatches=0,
                 actual_original_and_transformed_method_slices=True, full_modpack_launch=False,
                 applied=options.apply)
    install(target, candidate, sha(baseline), options.apply)
    report(HERE / 'verification.json', value)


if __name__ == '__main__':
    main()
