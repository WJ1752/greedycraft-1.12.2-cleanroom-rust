from pathlib import Path
import json
import subprocess
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
JDK = Path(r'C:/Users/HP/AppData/Roaming/sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon')
hits = []
for jar in [*sorted((ROOT / 'instance/game/mods').glob('*.jar')),
            *sorted((ROOT / 'instance/game/resourcepacks').glob('*.zip'))]:
    with zipfile.ZipFile(jar) as z:
        for name in z.namelist():
            if not name.endswith(('.json', '.obj', '.mtl')):
                continue
            if '/models/' not in name:
                continue
            data = z.read(name)
            if (any(p in data for p in (b'missingno', b'textures/atlas/blocks.png', b'untitled', b'Untitled'))
                or (name.endswith('.json') and b'textures' in data and b'""' in data)):
                hits.append({'jar': jar.name, 'entry': name, 'data': data.decode('utf-8', errors='replace')[:2000]})
(HERE / 'evidence/resource-origins.json').write_text(json.dumps(hits, indent=2), encoding='utf-8')
classes = {
 'instance/versions/1.12.2/1.12.2.jar': ['bus'],
 'instance/game/mods/extrautils2-1.12-1.9.9.jar': ['com.rwtema.extrautils2.compatibility.XUShapedRecipe',
     'com.rwtema.extrautils2.potion.PotionPurge', 'com.rwtema.extrautils2.potion.XUPotion'],
 'instance/libraries/com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar': [
     'net.minecraftforge.client.model.ModelLoaderRegistry', 'net.minecraftforge.client.model.ModelLoader$VanillaModelWrapper'],
 'instance/game/mods/foamfix-0.10.14-1.12.2.jar': ['pl.asie.foamfix.shared.FoamFixConfig',
     'pl.asie.foamfix.coremod.FoamFixTransformer'],
}
for jar, names in classes.items():
    for name in names:
        p = subprocess.run([str(JDK / 'bin/javap.exe'), '-c', '-p', '-classpath', str(ROOT / jar), name], capture_output=True)
        (HERE / 'evidence' / (name + '.txt')).write_text((p.stdout + p.stderr).decode('utf-8', errors='replace').replace('\r\n', '\n'), encoding='utf-8')
print('resource origin matches:', len(hits))
