"""Read installed bytecode and reference logs; write evidence only in this directory."""
from pathlib import Path
import hashlib
import io
import json
import os
import re
import subprocess
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
JDK = Path(os.environ['APPDATA']) / 'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin'
CT = ROOT / 'instance/game/mods/CraftTweaker2-1.12-4.1.20.647.jar'
BASELINE = HERE.parent / 'work/CraftTweaker.before.jar'
EXPECTED = '5069db731ffe39a9c707aeac0bafb630b209f267134459327bf22b19e18cd306'
REFERENCE = ROOT.parent / 'launch-60s-qa/startup-wave3-final'
CLASSES = [
    'crafttweaker.mc1120.furnace.MCFurnaceManager',
    'crafttweaker.mc1120.actions.ActionAddFurnaceRecipe',
    'crafttweaker.mc1120.actions.ActionFurnaceRemoveRecipe',
    'crafttweaker.mc1120.actions.ActionFurnaceRemoveAllRecipes',
    'crafttweaker.mc1120.item.MCItemStack',
    'crafttweaker.api.minecraft.CraftTweakerMC',
    'crafttweaker.mc1120.CraftTweaker',
]


def javap(classpath, name):
    result = subprocess.run([str(JDK / 'javap.exe'), '-classpath', str(classpath),
                             '-c', '-p', '-s', name], capture_output=True, text=True,
                            encoding='utf-8', errors='replace', cwd=ROOT)
    if result.returncode:
        return {'class': name, 'error': result.stderr.strip()}
    target = HERE / 'evidence' / (name.rsplit('.', 1)[-1] + '.before.javap.txt')
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(result.stdout, encoding='utf-8')
    return {'class': name, 'evidence': str(target.relative_to(HERE))}


def main():
    baseline = BASELINE if BASELINE.is_file() else CT
    if hashlib.sha256(baseline.read_bytes()).hexdigest() != EXPECTED:
        raise RuntimeError('Expected the exact shared CraftTweaker baseline')
    report = {'baseline': str(baseline), 'baseline_sha256': EXPECTED,
              'target_jar_sha256_at_inspection': hashlib.sha256(CT.read_bytes()).hexdigest(),
              'classes': [javap(baseline, name) for name in CLASSES]}
    report['instance_children'] = [p.name for p in (ROOT / 'instance').iterdir()]
    report['minecraft_jars'] = [str(p.relative_to(ROOT)) for p in (ROOT / 'instance/versions').rglob('*.jar')]
    cleanroom = ROOT / 'instance/libraries/com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar'
    with zipfile.ZipFile(cleanroom) as jar:
        mappings = jar.read('deobf_data-1.12.2.tsrg').decode()
        names = ('net/minecraft/item/crafting/FurnaceRecipes', 'net/minecraft/item/ItemStack',
                 'net/minecraft/item/Item')
        report['mappings'] = {}
        for line in mappings.splitlines():
            if line and not line[0].isspace():
                parts = line.split()
                current = parts[1] if len(parts) > 1 else ''
                if current in names:
                    report['mappings'][current] = [line]
            elif current in report['mappings']:
                report['mappings'][current].append(line)
        binary = [n for n in jar.namelist() if any(s in n.lower() for s in ('binpatch', 'furnacerecipes'))]
        report['cleanroom_patch_entries'] = binary
    vanilla = ROOT / 'instance/versions/1.12.2/1.12.2.jar'
    furnace_mapping = report['mappings'][names[0]][0]
    furnace_name = furnace_mapping.split()[0]
    report['vanilla_furnace'] = javap(vanilla, furnace_name)
    work = HERE / 'work/evidence'
    work.mkdir(parents=True, exist_ok=True)
    source = work / 'vanilla' / (furnace_name + '.class')
    source.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(vanilla) as jar:
        source.write_bytes(jar.read(furnace_name + '.class'))
    with zipfile.ZipFile(cleanroom) as jar:
        with zipfile.ZipFile(io.BytesIO(jar.read('binpatches.zip'))) as patches:
            patch = work / (furnace_name + '.class.binpatch')
            patch.write_bytes(patches.read('binpatch/client/' + furnace_name + '.class.binpatch'))
    subprocess.run([str(JDK / 'javac.exe'), '--release', '8', '-d', str(work),
                    str(HERE / 'DecodeEvidence.java')], cwd=ROOT, check=True)
    decoded = work / 'cleanroom' / (furnace_name + '.class')
    subprocess.run([str(JDK / 'java.exe'), '-Xverify:all', '-cp', str(work) + os.pathsep + str(cleanroom),
                    'DecodeEvidence', str(source), str(patch), str(decoded)], cwd=ROOT, check=True)
    inspection = subprocess.run([str(JDK / 'javap.exe'), '-c', '-p', '-s', str(decoded)],
                                cwd=ROOT, capture_output=True, text=True, encoding='utf-8',
                                errors='replace', check=True).stdout
    (HERE / 'evidence/FurnaceRecipes.cleanroom.javap.txt').write_text(inspection, encoding='utf-8')
    report['cleanroom_furnace'] = {'class_sha256': hashlib.sha256(decoded.read_bytes()).hexdigest(),
                                  'evidence': 'evidence/FurnaceRecipes.cleanroom.javap.txt',
                                  'coremod_transforms_applied': False}
    report['decoder_class_major'] = int.from_bytes((work / 'DecodeEvidence.class').read_bytes()[6:8], 'big')
    assert report['decoder_class_major'] == 52
    log = REFERENCE / 'instance/game/crafttweaker.log'
    lines = log.read_text(encoding='utf-8', errors='replace').splitlines()
    furnace = [{'line': i + 1, 'text': s} for i, s in enumerate(lines)
               if 'furnace' in s.lower() or ' recipes removed for:' in s]
    report['reference_log'] = str(log)
    report['furnace_log_lines'] = furnace
    report['workload_counts'] = {
        'remove_actions': sum('Removing furnace recipes for:' in s for s in lines),
        'add_actions': sum('Adding furnace recipe for ' in s for s in lines),
        'remove_all_actions': sum('Removing all furnace recipes' in s for s in lines),
        'matched_removal_log': [s for s in lines if ' recipes removed for:' in s],
    }
    calls = []
    for path in (ROOT / 'instance/game/scripts').rglob('*.zs'):
        for i, text in enumerate(path.read_text(encoding='utf-8', errors='replace').splitlines()):
            if re.search(r'\bfurnace\s*\.', text):
                calls.append({'path': str(path.relative_to(ROOT)), 'line': i + 1, 'text': text})
    report['script_calls'] = calls
    (HERE / 'evidence/inspection.json').write_text(json.dumps(report, indent=2, ensure_ascii=False) + '\n', encoding='utf-8')
    print(json.dumps({k: v for k, v in report.items() if k not in ('furnace_log_lines', 'mappings')}, indent=2, ensure_ascii=False))
    print('Furnace log lines:', len(furnace))
    for row in furnace[:12] + furnace[-8:]:
        print(row['line'], row['text'][:350])


if __name__ == '__main__':
    main()
