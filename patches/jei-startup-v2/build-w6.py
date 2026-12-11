"""Additive v2 build: preserve installed entries, verify Java 8/25, optionally install."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import struct
import subprocess
import zipfile
import build as v2

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
WORK = HERE / 'build/w6'
OUT = HERE / 'out'
JAR = v2.JAR
JDK = v2.JDK
CHANGED = {'mezz/jei/recipes/RecipeMap.class'}
LOG = []

def run(tool, *args):
    cmd = [str(JDK / (tool + '.exe')), *map(str, args)]
    if tool == 'javac': cmd.insert(1, '-J-Duser.language=en')
    result = subprocess.run(cmd, cwd=ROOT, capture_output=True)
    output = (result.stdout + result.stderr).decode('utf-8', 'replace').replace('\r\n', '\n')
    print(output, end='', flush=True)
    LOG.append(output)
    (HERE / 'w6-test-results.txt').write_text(''.join(LOG), encoding='utf-8')
    if result.returncode: raise RuntimeError(f'{tool} exited {result.returncode}')
    return output

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apply', action='store_true')
    args = parser.parse_args()
    WORK.mkdir(parents=True, exist_ok=True)
    OUT.mkdir(exist_ok=True)
    baseline = WORK / 'baseline.jar'
    if not baseline.exists():
        assert v2.digest(JAR) == '2942aa8060725ab642b90db24ea5144d7445b43098e3d3465b82cdc388169701', 'Unexpected installed baseline'
        shutil.copy2(JAR, baseline)
    current, before = v2.entries(JAR), v2.entries(baseline)
    previous_path = HERE / 'w6-verification.json'
    previous = json.loads(previous_path.read_text()) if previous_path.exists() else {}
    for name in CHANGED:
        assert current[name] == before[name] or hashlib.sha256(current[name]).hexdigest() == previous.get('replacement_hashes', {}).get(name), 'Owned class changed: ' + name
    libs = [ROOT / p for p in [
        'instance/libraries/com/google/guava/guava/21.0/guava-21.0.jar',
        'instance/libraries/it/unimi/dsi/fastutil/8.5.18/fastutil-8.5.18.jar',
        'instance/game/mods/JustEnoughCharacters-1.12.0-3.5.0.jar',
        'instance/libraries/org/apache/logging/log4j/log4j-api/2.8.1/log4j-api-2.8.1.jar']]
    asm = sorted((ROOT / 'instance/libraries/org/ow2/asm').rglob('*9.10.1.jar'))
    fixture_src, fixtures, classes, tests, patched = [WORK / p for p in ['fixture-src', 'fixtures', 'classes', 'tests', 'patched']]
    for directory in [fixture_src, fixtures, classes, tests, patched]: directory.mkdir(exist_ok=True)
    for name, text in v2.FIXTURES.items():
        path = fixture_src / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding='utf-8')
    cp = v2.cp
    run('javac', '--release', '8', '-encoding', 'UTF-8', '-cp', cp([baseline] + libs), '-d', fixtures, *sorted(fixture_src.rglob('*.java')))
    run('javac', '--release', '8', '-encoding', 'UTF-8', '-cp', cp([fixtures, baseline] + libs), '-d', classes,
        *[HERE / p for p in ['CompactSearchTree.java', 'ParallelSearchIndex.java', 'RegistrationHelpers.java', 'SmallTreeEdges.java']])
    run('javac', '-encoding', 'UTF-8', '-cp', cp([baseline] + libs + asm), '-d', tests,
        ROOT / 'patches/JeiFoamPatchIO.java', HERE / 'PatchJeiW6.java', HERE / 'tests/VerifyWave4.java')
    run('java', '-Xverify:all', '-ea', '-cp', cp([tests, baseline] + libs + asm), 'PatchJeiW6', baseline, patched)
    replacements = {p.relative_to(patched).as_posix(): p.read_bytes() for p in patched.rglob('*.class')}
    assert replacements.keys() == CHANGED
    replacements.update({p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('*.class')})
    assert all(struct.unpack('>H', data[6:8])[0] == 52 for data in replacements.values())
    candidate = OUT / 'jei_1.12.2-4.16.1.302-w6.jar'
    with zipfile.ZipFile(JAR) as source, zipfile.ZipFile(candidate, 'w') as target:
        for info in source.infolist(): target.writestr(info, replacements.get(info.filename, current[info.filename]))
        for name in sorted(replacements.keys() - current.keys()): target.writestr(name, replacements[name], compress_type=zipfile.ZIP_DEFLATED)
    after = v2.entries(candidate)
    assert all(after[n] == data for n, data in current.items() if n not in replacements)
    run('java', '-Xverify:all', '-ea', '-cp', cp([tests, baseline] + libs + asm), 'VerifyWave4', candidate, tests, *sorted(replacements), baseline)
    run('javac', '--release', '8', '-encoding', 'UTF-8', '-cp', cp([fixtures, classes, baseline] + libs), '-d', tests,
        HERE / 'tests/JeiStartupTest.java', HERE / 'tests/CompactSearchTest.java', HERE / 'tests/AllocationTest.java', HERE / 'tests/GraphSize.java', HERE / 'tests/NativeTreeSizeTest.java', HERE / 'tests/BatchReuseTest.java',
        ROOT / 'patches/jei-parallel-search/ParallelSearchTest.java', ROOT / 'patches/jei-parallel-search/tests/IFMLLoadingPlugin.java')
    base = run('java', '-Xverify:all', '-Xmx1G', '-ea', '-cp', cp([tests, fixtures, baseline] + libs), 'JeiStartupTest', 'true')
    new = run('java', '-Xverify:all', '-Xmx1G', '-ea', '-cp', cp([tests, fixtures, candidate] + libs), 'JeiStartupTest', 'true')
    run('java', '-Xverify:all', '-Xmx1G', '-ea', '-cp', cp([tests, fixtures, candidate] + libs), 'mezz.jei.ingredients.BatchReuseTest')
    snapshot = r'PARITY recipeSnapshot=([0-9a-f]{64})'
    assert re.search(snapshot, base).group(1) == re.search(snapshot, new).group(1)
    for archive, flag in [(baseline, 'true'), (candidate, 'true')]:
        run('java', '-Xverify:all', '-Xmx1G', '--add-opens=java.base/java.util=ALL-UNNAMED', '-ea', '-cp', cp([tests, fixtures, archive] + libs), 'AllocationTest', flag)
    agent = WORK / 'graph-size-agent.jar'
    with zipfile.ZipFile(agent, 'w') as jar:
        jar.writestr('META-INF/MANIFEST.MF', 'Manifest-Version: 1.0\nPremain-Class: mezz.jei.ingredients.GraphSize\n\n')
        jar.write(tests / 'mezz/jei/ingredients/GraphSize.class', 'mezz/jei/ingredients/GraphSize.class')
    for archive, label in [(baseline, 'installed-v2'), (candidate, 'wave4')]:
        run('java', '-Xverify:all', '-Xmx2G', '--add-opens=java.base/java.lang=ALL-UNNAMED',
            '--add-opens=java.base/java.util=ALL-UNNAMED', '-javaagent:' + str(agent), '-ea', '-cp',
            cp([tests, archive] + libs), 'mezz.jei.ingredients.NativeTreeSizeTest', label)
    search = run('java', '-Xverify:all', '-Xmx2G', '--add-opens=java.base/java.lang=ALL-UNNAMED',
        '--add-opens=java.base/java.util=ALL-UNNAMED', '-javaagent:' + str(agent), '-ea', '-cp', cp([tests, candidate] + libs), 'mezz.jei.ingredients.CompactSearchTest')
    run('java', '-Xverify:all', '-Xmx2G', '-ea', '-cp', cp([tests, candidate] + libs), 'mezz.jei.ingredients.ParallelSearchTest')
    run('javac', '-encoding', 'UTF-8', '-cp', cp([tests, candidate] + libs + asm), '-d', tests, ROOT / 'patches/jei-parallel-search/JeiCompatibilityTest.java')
    filter_file = WORK / 'IngredientFilter.class'
    filter_file.write_bytes(after['mezz/jei/ingredients/IngredientFilter.class'])
    run('java', '-Xverify:all', '-ea', '-cp', cp([tests, candidate] + libs + asm), 'JeiCompatibilityTest', ROOT / 'patches/jei-parallel-search/build/original.jar', filter_file)
    report = dict(baseline_sha256=v2.digest(baseline), candidate_sha256=v2.digest(candidate),
        replacement_hashes={n: hashlib.sha256(d).hexdigest() for n, d in replacements.items()},
        preserved_current_entries=len(current.keys() - replacements.keys()), class_major=52,
        tests_passed=True, recipe_snapshot=re.search(snapshot, new).group(1),
        measured_live_startup=False, measured_live_gameplay_memory=False,
        candidate=str(candidate.relative_to(ROOT)))
    previous_path.write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    if args.apply:
        assert v2.entries(JAR) == current, 'Live JEI changed during verification'
        try:
            staged = WORK / 'install.jar'
            shutil.copy2(candidate, staged)
            os.replace(staged, JAR)
            report['installed_sha256'] = v2.digest(JAR)
            previous_path.write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
            print('PASS installed SHA256=' + report['installed_sha256'])
        except PermissionError:
            print('Install blocked; verified candidate retained: ' + str(candidate))
    print('PASS preserved current entries=' + str(report['preserved_current_entries']))

if __name__ == '__main__': main()
