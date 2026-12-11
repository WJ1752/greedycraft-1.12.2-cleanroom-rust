"""Collect local vendor bytecode/resource evidence for the final error sweep (read only)."""
import hashlib
import json
from pathlib import Path
import subprocess
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
MODS = ROOT / 'instance/game/mods'
JDK = Path(r'C:\Users\HP\AppData\Roaming\sunrise\launcher\minecraft\runtime\java-runtime-epsilon\windows-x64\java-runtime-epsilon')
EVIDENCE = HERE / 'evidence'
EVIDENCE.mkdir(exist_ok=True)
PATTERNS = [b'uploadTextureMaxMips', b'pillar_base_d', b'pillar_mid_d',
            b'proximity_spawner', b'untitled', b'generated/framing',
            b'flare_gun/particle', b'potions/purging', b'textures/atlas/blocks.png',
            b'Module %s did not load', b'did not load due to issue',
            b'Invalid fingerprint detected', b'No fingerprint found', b'Certificate not correct']
hits = []
classes = {}
for jar in sorted(MODS.glob('*.jar')):
    with zipfile.ZipFile(jar) as z:
        for name in z.namelist():
            if not name.endswith(('.class', '.json')):
                continue
            content = z.read(name)
            found = [p.decode() for p in PATTERNS if p in content]
            if found:
                hits.append({'jar': jar.name, 'entry': name, 'patterns': found})
                if name.endswith('.class'):
                    classes[jar, name] = None
explicit = {
    'Ambience-1.12.2-1.7.8.jar': ['vazkii.ambience.Util.Handlers.SoundHandler', 'vazkii.ambience.Ambience'],
    'JustEnoughCharacters-1.12.0-3.5.0.jar': ['me.towdium.jecharacters.util.FeedFetcher', 'me.towdium.jecharacters.JechConfig'],
    'jetif-1.12.2-1.5.2.jar': ['lykrast.jetif.compat.CompatFluxNetworks'],
}
for jar in MODS.glob('*.jar'):
    with zipfile.ZipFile(jar) as z:
        for name in z.namelist():
            if not name.endswith('.class'):
                continue
            if any(s in name for s in ('ContributorRewardHandler', 'ModDescriptionEnhancer',
                                       'aroma1997/core/client/MiscStuff', 'FluxConfig',
                                       'com/rwtema/extrautils2/blocks/BlockShortcut',
                                       'fluiddrawers/client/', 'fluiddrawers/block/',
                                       'base/loader/')):
                classes[jar, name] = None
for jar, names in explicit.items():
    for name in names:
        classes[MODS / jar, name.replace('.', '/') + '.class'] = None
for (jar, name) in classes:
    target = EVIDENCE / (jar.stem.replace(' ', '_') + '__' + name.replace('/', '.').replace('.class', '') + '.txt')
    p = subprocess.run([str(JDK / 'bin/javap.exe'), '-c', '-p', '-s', '-classpath', str(jar),
                        name[:-6].replace('/', '.')], capture_output=True)
    target.write_text((p.stdout + p.stderr).decode('utf-8', errors='replace'), encoding='utf-8')
(EVIDENCE / 'origins.json').write_text(json.dumps(hits, indent=2), encoding='utf-8')
baseline = HERE / 'baseline.json'
if not baseline.exists():
    paths = [ROOT / p for p in ('scripts/verify-v136.py', 'scripts/launch-greedycraft-112.ps1',
        'scripts/package-greedycraft-112.py', 'instance/game/mods/jei_1.12.2-4.16.1.302.jar',
        'instance/game/mods/StellarCore-1.6.11.jar', 'instance/game/mods/foamfix-0.10.14-1.12.2.jar',
        'instance/game/mods/gc112-abyssalcraft-startup-1.0.jar')]
    paths += list((ROOT / 'benchmarks').rglob('*'))
    baseline.write_text(json.dumps({p.relative_to(ROOT).as_posix(): hashlib.sha256(p.read_bytes()).hexdigest()
                                  for p in paths if p.is_file()}, indent=2), encoding='utf-8')
report = json.loads(Path(r'C:\Users\HP\.gemini\antigravity\brain\486f31a0-3978-4a50-8756-2808cbc68991\scratch\wave3\live-menu-01.json').read_text(encoding='utf-8-sig'))
(EVIDENCE / 'live-errors.json').write_text(json.dumps([{'category': e['category'], 'logger': e['logger'],
    'message': e['message'], 'count': e['count']} for e in report['error_events']], indent=2), encoding='utf-8')
print('Collected', len(hits), 'origin matches and', len(classes), 'bytecode listings')
