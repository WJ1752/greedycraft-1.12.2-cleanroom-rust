"""Build and verify this component once; write no installed files."""
import json
import os
from pathlib import Path
import subprocess
from fixtures import SOURCES

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
WORK = HERE / 'work'
JDK = Path(os.environ['APPDATA']) / 'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin'
ASM = sorted((ROOT / 'instance/libraries/org/ow2/asm').glob('*/9.10.1/*.jar'))
COMMONS = ROOT / 'instance/libraries/org/apache/commons/commons-lang3/3.5/commons-lang3-3.5.jar'

def run(tool, *args):
    result = subprocess.run([str(JDK / (tool + '.exe')), *map(str, args)], cwd=ROOT,
                            capture_output=True, text=True, encoding='utf-8', errors='replace')
    if result.returncode:
        raise RuntimeError(result.stdout + result.stderr)
    return result.stdout

def build(baseline=None, output=None, test=True):
    baseline = Path(baseline or HERE.parent / 'work/CraftTweaker.before.jar')
    output = Path(output or WORK / 'runtime')
    api = WORK / 'api'
    builders = WORK / 'builders'
    for folder in [output, api, builders]:
        folder.mkdir(parents=True, exist_ok=True)
    sources = []
    for name, content in SOURCES.items():
        path = WORK / 'src' / (name.replace('.', '/') + '.java')
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content, encoding='utf-8')
        sources.append(path)
    run('javac', '--release', '8', '-encoding', 'UTF-8', '-proc:none', '-d', api, *sources)
    run('javac', '--release', '8', '-encoding', 'UTF-8', '-proc:none', '-cp',
        os.pathsep.join(map(str, [api, COMMONS])), '-d', output, HERE / 'RemovalOutputIndex.java')
    asm_cp = os.pathsep.join(map(str, ASM))
    run('javac', '-encoding', 'UTF-8', '-proc:none', '-cp', asm_cp, '-d', builders,
        ROOT / 'patches/JeiFoamPatchIO.java', HERE / 'PatchRecipeRemoval.java', HERE / 'ExtractRecipeFixtures.java')
    patch_cp = os.pathsep.join(map(str, [builders, *ASM]))
    print(run('java', '-cp', patch_cp, 'PatchRecipeRemoval', baseline, output), end='')
    print(run('java', '-cp', patch_cp, 'ExtractRecipeFixtures', baseline, output, api), end='')
    cp = os.pathsep.join(map(str, [api, output, COMMONS]))
    run('javac', '--release', '8', '-encoding', 'UTF-8', '-proc:none', '-cp', cp, '-d', api, HERE / 'RecipeDifferentialTest.java')
    if test:
        result = run('java', '-Xverify:all', '-Xms128m', '-Xmx512m', '-cp', cp, 'RecipeDifferentialTest')
        (HERE / 'test-results.txt').write_text(result, encoding='utf-8')
        print(result, end='')
    (WORK / 'test-classpath.txt').write_text(cp, encoding='utf-8')
    for path in output.rglob('*.class'):
        assert int.from_bytes(path.read_bytes()[6:8], 'big') == 52, path
    return output

if __name__ == '__main__':
    build()
