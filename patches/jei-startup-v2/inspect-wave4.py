"""Inspect the installed v2 JEI and JEC without writing outside this patch."""
from pathlib import Path
import os
import subprocess
import hashlib
import json
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
OUT = HERE / 'build/wave4'
JDK = Path(os.environ['APPDATA']) / 'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin'
JEI = ROOT / 'instance/game/mods/jei_1.12.2-4.16.1.302.jar'
JEC = ROOT / 'instance/game/mods/JustEnoughCharacters-1.12.0-3.5.0.jar'

def main():
    OUT.mkdir(parents=True, exist_ok=True)
    for jar, names in [(JEI, ['mezz.jei.suffixtree.Node', 'mezz.jei.ingredients.ParallelSearchIndex',
            'mezz.jei.recipes.RecipeMap', 'mezz.jei.collect.MultiMap', 'mezz.jei.collect.ListMultiMap',
            'mezz.jei.collect.Table', 'mezz.jei.ingredients.Ingredients',
            'mezz.jei.plugins.vanilla.crafting.CraftingRecipeMaker',
            'mezz.jei.plugins.vanilla.crafting.CraftingRecipeChecker',
            'mezz.jei.startup.StackHelper']), (JEC, [
            'me.towdium.jecharacters.transform.transformers.TransformerJei$FakeTree',
            'me.towdium.jecharacters.match.PinyinTree',
            'me.towdium.jecharacters.match.PinyinTree$Glue'])]:
        for name in names:
            result = subprocess.run([str(JDK / 'javap.exe'), '-J-Duser.language=en',
                '-c', '-p', '-classpath', str(jar), name], capture_output=True)
            (OUT / (name + '.txt')).write_bytes(result.stdout + result.stderr)
    lines = (ROOT.parent / 'v136-live-qa/menu-01/instance/game/logs/latest.log').read_text(
        encoding='utf-8', errors='replace').splitlines()[13009:13260]
    (OUT / 'live-log-excerpt.txt').write_text('\n'.join(lines), encoding='utf-8')
    with zipfile.ZipFile(JEI) as jar:
        data = {i.filename: hashlib.sha256(jar.read(i)).hexdigest() for i in jar.infolist()}
    (OUT / 'installed-entries.json').write_text(json.dumps(data, indent=2), encoding='utf-8')
    print('Inspected installed JEI sha256=' + hashlib.sha256(JEI.read_bytes()).hexdigest())

if __name__ == '__main__':
    main()
