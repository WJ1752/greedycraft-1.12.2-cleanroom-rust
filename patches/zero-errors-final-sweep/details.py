"""Additional targeted archive inspection, without changing the game."""
from pathlib import Path
import json
import subprocess
import zipfile
HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
EVIDENCE = HERE / 'evidence'
MODS = ROOT / 'instance/game/mods'
JDK = Path(r'C:\Users\HP\AppData\Roaming\sunrise\launcher\minecraft\runtime\java-runtime-epsilon\windows-x64\java-runtime-epsilon')

def disassemble(jar, name):
    p = subprocess.run([str(JDK / 'bin/javap.exe'), '-c', '-p', '-s', '-classpath', str(jar), name], capture_output=True)
    (EVIDENCE / (name + '.txt')).write_text((p.stdout + p.stderr).decode('utf-8', errors='replace').replace('\r\n', '\n'), encoding='utf-8')

resources = []
for pattern in ('extrautils2*', 'fluiddrawers*', 'base-*', 'RebornCore*', 'Snad*', 'BloodMagic*', 'Bountiful Baubles*', 'Treasure2*', 'FluxNetworks*'):
    jar = next(MODS.glob(pattern + '.jar'))
    with zipfile.ZipFile(jar) as z:
        names = z.namelist()
        for name in names:
            if name.endswith('.class'):
                data = z.read(name)
                if ((pattern == 'extrautils2*' and any(p in data for p in (b'shortcut_hopper', b'purging')))
                    or (pattern == 'fluiddrawers*' and 'client/model/' in name)
                    or (pattern == 'base-*' and ('dependencies/' in name or name.endswith('/ILogger.class')))
                    or name.endswith('/LogHelper.class')):
                    disassemble(jar, name[:-6].replace('/', '.'))
            if name.endswith('.png') and any(p in name.lower() for p in ('purging', 'pillar', 'proximity', 'flare', 'untitled')):
                resources.append({'jar': jar.name, 'entry': name})
            if name.endswith('.json') and any(p in name for p in ('pillar_', 'proximity_spawner', 'flaregun', 'tank_custom_base')):
                target = EVIDENCE / (jar.stem + '__' + name.replace('/', '.'))
                target.write_bytes(z.read(name))
        if pattern == 'FluxNetworks*':
            disassemble(jar, 'sonar.fluxnetworks.FluxConfig')
(EVIDENCE / 'available-textures.json').write_text(json.dumps(resources, indent=2), encoding='utf-8')
print('Additional targeted disassembly complete')
