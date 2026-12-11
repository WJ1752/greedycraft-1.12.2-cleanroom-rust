"""Rebuild, differentially test and apply the minimal JEI patch. No game launch."""
import os
import hashlib
import json
from pathlib import Path
import shutil
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parents[2]
HERE = Path(__file__).resolve().parent
BUILD = HERE / 'build'
JDK = Path(os.environ['APPDATA']) / 'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin'
JAR = ROOT / 'instance/game/mods/jei_1.12.2-4.16.1.302.jar'

def run(tool, *args):
    result = subprocess.run([str(JDK / (tool + '.exe')), '-J-Duser.language=en'] + list(map(str, args)) if tool in ('javac','javap') else [str(JDK / (tool + '.exe'))] + list(map(str, args)), cwd=ROOT, capture_output=True)
    output = (result.stdout + result.stderr).decode('utf-8', 'replace')
    print(output, end='')
    if result.returncode: raise RuntimeError(tool + ' failed')
    return output

def main():
    BUILD.mkdir(exist_ok=True)
    original = BUILD / 'original.jar'
    if not original.exists(): shutil.copy2(JAR, original)
    asm = sorted((ROOT / 'instance/libraries/org/ow2/asm').rglob('*9.10.1.jar'))
    dependencies = [original, ROOT / 'instance/libraries/it/unimi/dsi/fastutil/8.5.18/fastutil-8.5.18.jar', ROOT / 'instance/game/mods/JustEnoughCharacters-1.12.0-3.5.0.jar', ROOT / 'instance/libraries/com/google/guava/guava/21.0/guava-21.0.jar'] + asm
    dependencies += [ROOT / 'instance/libraries/org/apache/logging/log4j/log4j-api/2.8.1/log4j-api-2.8.1.jar', ROOT / 'instance/libraries/org/apache/logging/log4j/log4j-core/2.8.1/log4j-core-2.8.1.jar']
    cp = os.pathsep.join(map(str, dependencies))
    run('javac','--release','8','-encoding','UTF-8','-Xlint:-options','-cp',cp,'-d',BUILD,HERE/'ParallelSearchIndex.java',HERE/'ParallelSearchTest.java',HERE/'tests/IFMLLoadingPlugin.java')
    run('javac','-cp',str(BUILD)+os.pathsep+cp,'-d',BUILD,ROOT/'patches/JeiFoamPatchIO.java',HERE/'PatchJeiParallel.java',HERE/'JeiCompatibilityTest.java')
    runtime = str(BUILD) + os.pathsep + cp
    output = run('java','-Xmx2G','-ea','-cp',runtime,'mezz.jei.ingredients.ParallelSearchTest')
    (HERE/'test-results.txt').write_text(output, encoding='utf-8')
    run('java','-cp',runtime,'PatchJeiParallel',original,BUILD/'patched')
    output += run('java','-ea','-cp',runtime,'JeiCompatibilityTest',original,BUILD/'patched/mezz/jei/ingredients/IngredientFilter.class')
    (HERE/'test-results.txt').write_text(output, encoding='utf-8')
    for name in ('me.towdium.jecharacters.transform.transformers.TransformerJei',):
        (HERE/'TransformerJei.javap.txt').write_text(run('javap','-classpath',dependencies[2],'-c','-p',name), encoding='utf-8')
    replacements = {'mezz/jei/ingredients/IngredientFilter.class': (BUILD/'patched/mezz/jei/ingredients/IngredientFilter.class').read_bytes()}
    for path in (BUILD/'mezz/jei/ingredients').glob('ParallelSearchIndex*.class'):
        data = path.read_bytes()
        assert int.from_bytes(data[6:8], 'big') == 52
        replacements[path.relative_to(BUILD).as_posix()] = data
    temp = BUILD/'patched.jar'
    # Use the current target, preserving independently installed earlier patches.
    with zipfile.ZipFile(JAR) as source, zipfile.ZipFile(original) as base, zipfile.ZipFile(temp,'w',zipfile.ZIP_DEFLATED) as target:
        assert source.read('mezz/jei/ingredients/IngredientFilter.class') in (base.read('mezz/jei/ingredients/IngredientFilter.class'), replacements['mezz/jei/ingredients/IngredientFilter.class'])
        before = {info.filename: source.read(info) for info in source.infolist()}
        for info in source.infolist(): target.writestr(info, replacements.pop(info.filename, before[info.filename]))
        for name, data in replacements.items(): target.writestr(name, data)
    with zipfile.ZipFile(temp) as after:
        changed = [name for name,data in before.items() if after.read(name) != data]
        assert set(changed) <= {'mezz/jei/ingredients/IngredientFilter.class'}
        with zipfile.ZipFile(original) as base:
            base_names = base.namelist()
            modified = [name for name in base_names if base.read(name) != after.read(name)]
            assert modified == ['mezz/jei/ingredients/IngredientFilter.class']
            added = [name for name in after.namelist() if name not in base_names]
            assert all(name.startswith('mezz/jei/ingredients/ParallelSearchIndex') for name in added)
            verification = {'preserved_entries':len(base_names)-len(modified),'changed_entries':modified,'added_entries':added,'original_sha256':hashlib.sha256(original.read_bytes()).hexdigest(),'jar_sha256':hashlib.sha256(temp.read_bytes()).hexdigest(),'runtime_class_major':52}
    (HERE/'verification.json').write_text(json.dumps(verification,indent=2)+chr(10),encoding='utf-8')
    os.replace(temp,JAR)
    print('Applied: previous Node search-index and ProxyCommonClient selective-reload entries preserved byte-for-byte.')

if __name__ == '__main__': main()
