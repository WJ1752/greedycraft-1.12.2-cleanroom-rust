"""Read-only local bytecode and timeline evidence for the W4-2 startup overlay."""
from pathlib import Path
from zipfile import ZipFile
import hashlib
import json
import re
import subprocess

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
OUT = HERE / 'evidence'
JDK = Path(r'C:/Users/HP/AppData/Roaming/sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon')
LOG = ROOT.parent / 'v136-live-qa/menu-01/instance/game/logs/latest.log'


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    lines = LOG.read_text(encoding='utf-8', errors='replace').splitlines()
    summary = []
    for i, line in enumerate(lines):
        if any(s in line for s in ['Reloading ResourceManager:', 'McTTF font runtime', 'Caching ',
                                  'Oredict melting', 'colorization', 'Loading recipes', 'Created:',
                                  'Load took', 'PreInitialization', 'Initialization']):
            summary.append(f'{i + 1}: {line[:350]}')
    (OUT / 'timeline.txt').write_text('\n'.join(summary) + '\n', encoding='utf-8')
    for name, lo, hi in [('preinit', 1500, 3350), ('texture-init', 4477, 5640),
                         ('postinit', 12100, 12600), ('loadcomplete', 0, len(lines))]:
        selected = lines[lo:hi]
        if name == 'loadcomplete':
            selected = [s for s in selected if s.startswith(('[16:45:35]', '[16:45:36]',
                                                         '[16:45:37]', '[16:45:38]', '[16:45:39]'))]
        (OUT / (name + '.log')).write_text('\n'.join(s[:1500] for s in selected) + '\n', encoding='utf-8')
    scan = {}
    jars = list((ROOT / 'instance/game/mods').glob('*.jar'))
    markers = [b'func_110436_a', b'refreshResources', b'func_110541_a', b'reloadResources',
               b'Caching ', b'Loading recipes', b'glGetTexImage']
    for jar in jars:
        with ZipFile(jar) as z:
            hits = {}
            for n in z.namelist():
                if not n.endswith('.class'): continue
                data = z.read(n)
                found = [m.decode() for m in markers if m in data]
                if found: hits[n[:-6].replace('/', '.')] = found
            if hits: scan[jar.name] = hits
    (OUT / 'callers.json').write_text(json.dumps(scan, indent=2), encoding='utf-8')
    targets = {
        'mekores-2.0.13.jar': None,
        'TConstruct-1.12.2-2.13.0.183.jar': ['slimeknights.tconstruct.smeltery.TinkerSmeltery',
                                                        'slimeknights.tconstruct.library.TinkerRegistry'],
        'astralsorcery-1.12.2-1.10.27.jar': ['hellfirepvp.astralsorcery.client.util.ItemColorizationHelper'],
        'Chisel-MC1.12.2-1.0.2.45.jar': ['team.chisel.common.init.ModRecipes',
                                          'team.chisel.common.carving.Carving',
                                          'team.chisel.common.carving.GroupList'],
    }
    for jarname, classes in targets.items():
        jar = ROOT / 'instance/game/mods' / jarname
        if classes is None:
            with ZipFile(jar) as z:
                classes = [n[:-6].replace('/', '.') for n in z.namelist()
                           if n.endswith('.class') and '/client/' in n]
        for cls in classes:
            result = subprocess.run([str(JDK / 'bin/javap.exe'), '-p', '-c', '-classpath',
                                     str(jar), cls], capture_output=True)
            (OUT / (cls + '.javap.txt')).write_bytes(result.stdout + result.stderr)
    print('Evidence:', OUT)
    print('\n'.join(summary))
    print('Reload / GL callers:', sum(len(v) for v in scan.values()))


if __name__ == '__main__':
    main()
