import json
from pathlib import Path
import subprocess
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
WORK = HERE / '.work'
WORK.mkdir(exist_ok=True)
JDK = Path('C:/Users/HP/AppData/Roaming/sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin')
MODS = ROOT / 'instance/game/mods'
log = Path('F:/反重力项目/GCR/.cache/v136-live-qa/menu-01/instance/game/logs/latest.log').read_text(encoding='utf-8').splitlines()
for i, line in enumerate(log):
    if any(s in line for s in ['Reloading ResourceManager:', 'JEI search tree', 'Deduplicating models', 'colorization cache', 'Cache rebuilt!', 'Loading recipes...', 'Reloading fonts', 'McTTF Font Manager']):
        print('LINE', i + 1, line[:220])
        if 'Reloading ResourceManager:' in line:
            for text in log[max(0, i-6):i]: print(text[:220])
            for text in log[i+1:i+5]: print(text[:220])

targets = {
    'foamfix-0.10.14-1.12.2.jar': ['pl.asie.foamfix.client.ProxyClient', 'pl.asie.foamfix.coremod.patches.jei.SearchTreeJEIPatchGlue', 'pl.asie.foamfix.client.jei.SearchTreeJEIItems', 'pl.asie.foamfix.client.deduplicator.Deduplicator', 'pl.asie.foamfix.client.deduplicator.ModelDeduplicator'],
    'Chisel-MC1.12.2-1.0.2.45.jar': ['team.chisel.Features', 'team.chisel.common.carving.GroupList'],
    'astralsorcery-1.12.2-1.10.27.jar': ['hellfirepvp.astralsorcery.client.util.ItemColorizationHelper', 'hellfirepvp.astralsorcery.common.util.data.TextureQuery'],
}
for jar in MODS.glob('*.jar'):
    with ZipFile(jar) as z:
        for name in z.namelist():
            if name.endswith('.class') and any(term in z.read(name) for term in [b'func_110436_a', b'Reloading fonts', b'JEI search tree manager injection', b'func_110541_a', b'getDominantColor']):
                targets.setdefault(jar.name, []).append(name[:-6].replace('/', '.'))
for jar, names in targets.items():
    for name in sorted(set(names)):
        result = subprocess.run([str(JDK / 'javap.exe'), '-cp', str(MODS / jar), '-c', '-p', name], capture_output=True)
        (WORK / (name + '.txt')).write_text((result.stdout + result.stderr).decode('utf-8', errors='replace'), encoding='utf-8')
print(json.dumps(targets, indent=2))
