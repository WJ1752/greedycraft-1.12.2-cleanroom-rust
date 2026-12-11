"""Read-only JEI/log inspection; all generated evidence stays in this directory."""
import collections
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
BUILD = HERE / 'build'
JAR = ROOT / 'instance/game/mods/jei_1.12.2-4.16.1.302.jar'
LOG = ROOT.parent / 'launch-60s-qa/startup-wave3-final/latest.log'
JDK = Path(os.environ['APPDATA']) / 'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin'
CLASSES = (
    'startup.JeiStarter', 'startup.ModRegistry', 'startup.StackHelper',
    'startup.ProxyCommonClient', 'runtime.SubtypeRegistry',
    'ingredients.IngredientFilter', 'ingredients.ParallelSearchIndex',
    'ingredients.IngredientListElementFactory', 'ingredients.IngredientListElement',
    'ingredients.IngredientInformation', 'ingredients.IngredientBlacklistInternal',
    'ingredients.IngredientRegistry', 'ingredients.PrefixedSearchTree',
    'recipes.RecipeRegistry', 'recipes.RecipeMap',
    'plugins.vanilla.VanillaPlugin', 'plugins.vanilla.ingredients.item.ItemStackListFactory',
    'plugins.vanilla.ingredients.item.ItemStackHelper',
    'plugins.vanilla.ingredients.item.ItemStackRenderer', 'startup.ForgeModIdHelper',
    'startup.AbstractModIdHelper',
    'config.Config', 'util.Translator', 'suffixtree.GeneralizedSuffixTree', 'suffixtree.Node',
)

def main():
    BUILD.mkdir(exist_ok=True)
    baseline = BUILD / 'baseline.jar'
    if not baseline.exists():
        shutil.copy2(JAR, baseline)
    with zipfile.ZipFile(baseline) as source:
        entries = {i.filename: hashlib.sha256(source.read(i)).hexdigest() for i in source.infolist()}
    (BUILD / 'baseline-entries.json').write_text(json.dumps(entries, indent=2) + '\n', encoding='utf-8')
    disassembly = BUILD / 'disassembly'
    disassembly.mkdir(exist_ok=True)
    for short in CLASSES:
        name = 'mezz.jei.' + short
        result = subprocess.run([str(JDK / 'javap.exe'), '-J-Duser.language=en', '-c', '-p', '-classpath', str(baseline), name], capture_output=True)
        if result.returncode:
            raise RuntimeError(result.stderr.decode('utf-8', 'replace'))
        (disassembly / (name + '.txt')).write_text(result.stdout.decode('utf-8', 'replace').replace('\r\n', '\n'), encoding='utf-8')
    lines = LOG.read_text(encoding='utf-8', errors='replace').splitlines()
    jei = [line for line in lines if '[jei]' in line]
    errors = [line for line in jei if '/ERROR]' in line]
    groups = collections.Counter(line.split('[jei]: ', 1)[-1].split('@', 1)[0] for line in errors)
    report = {'reference_log': str(LOG), 'baseline_sha256': hashlib.sha256(baseline.read_bytes()).hexdigest(),
              'entry_count': len(entries), 'timings': [line for line in jei if ' took ' in line],
              'errors': errors, 'error_count': len(errors), 'error_groups': dict(groups)}
    (HERE / 'wave3-log-analysis.json').write_text(json.dumps(report, indent=2, ensure_ascii=False) + '\n', encoding='utf-8')
    print(json.dumps({k: v for k, v in report.items() if k not in ('errors',)}, indent=2, ensure_ascii=False))

if __name__ == '__main__':
    main()
