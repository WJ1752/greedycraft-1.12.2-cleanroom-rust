"""Capture the installed CraftTweaker baseline and Java 25 disassembly."""
from pathlib import Path
import hashlib
import os
import shutil
import subprocess
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
JAR = ROOT / 'instance/game/mods/CraftTweaker2-1.12-4.1.20.647.jar'
JDK = Path(os.environ['APPDATA']) / 'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin'
BASELINE = HERE / 'work/CraftTweaker.before.jar'
BASELINE.parent.mkdir(parents=True, exist_ok=True)
if not BASELINE.exists():
    shutil.copy2(JAR, BASELINE)
print('BASELINE SHA256', hashlib.sha256(BASELINE.read_bytes()).hexdigest())
with zipfile.ZipFile(BASELINE) as archive:
    names = [n[:-6].replace('/', '.') for n in archive.namelist()
             if n.endswith('.class') and ('MCRecipeManager' in n or n in [
                 'crafttweaker/CraftTweakerAPI.class',
                 'crafttweaker/mc1120/CraftTweaker.class',
                 'crafttweaker/api/recipes/IRecipeManager.class',
                 'crafttweaker/api/item/IIngredient.class',
                 'crafttweaker/api/minecraft/CraftTweakerMC.class',
                 'crafttweaker/mc1120/item/MCItemStack.class'])]
for name in names:
    result = subprocess.run([str(JDK / 'javap.exe'), '-c', '-p', '-s', '-classpath',
                             str(BASELINE), name], capture_output=True, text=True,
                            encoding='utf-8', errors='replace', check=True)
    (HERE / 'recipes' / (name + '.javap.txt')).write_text(result.stdout, encoding='utf-8')
print('DISASSEMBLED', len(names))
