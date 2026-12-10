"""Read installed provider bytecode and scripts without starting Minecraft."""
from pathlib import Path
import re
import struct
import subprocess
import zipfile

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[2]
OUT = HERE / 'evidence'
OUT.mkdir(exist_ok=True)

def strings(data):
    count = struct.unpack_from('>H', data, 8)[0]
    offset, index, result = 10, 1, []
    sizes = {3:4, 4:4, 5:8, 6:8, 7:2, 8:2, 9:4, 10:4, 11:4,
             12:4, 15:3, 16:2, 17:4, 18:4, 19:2, 20:2}
    while index < count:
        tag = data[offset]
        offset += 1
        if tag == 1:
            length = struct.unpack_from('>H', data, offset)[0]
            offset += 2
            result.append(data[offset:offset+length].decode('utf-8', errors='replace'))
            offset += length
        else:
            offset += sizes[tag]
            if tag in (5, 6):
                index += 1
        index += 1
    return result

for pattern in ('*tconevo*', '*plustic*', '*taiga*', '*TinkersAether*', '*AbyssalCraft Integration*', '*EnderIO*', '*twilightforest*'):
    for file in sorted((REPO / 'instance/game/mods').glob(pattern + '.jar')):
        selected = []
        with zipfile.ZipFile(file) as jar:
            for name in jar.namelist():
                if not name.endswith('.class'):
                    continue
                constants = strings(jar.read(name))
                ingots = sorted(s for s in constants if re.fullmatch(r'ingot[A-Za-z0-9_]+', s))
                if ingots or ('tconevo' in file.name and any(s in constants for s in ('dark_matter', 'base_essence', 'sky_stone', 'elementium'))):
                    selected.append(name[:-6].replace('/', '.'))
                    print(file.name, name, ', '.join(ingots))
        full = []
        for name in selected:
            p = subprocess.run(['javap', '-c', '-p', '-s', '-classpath', str(file), name],
                               check=True, capture_output=True)
            full.append(p.stdout.decode('utf-8', errors='replace'))
        (OUT / (file.stem + '.providers.javap.txt')).write_text('\n'.join(full), encoding='utf-8')

script = REPO / 'instance/game/scripts/contenttweaker/tconstruct/materials.zs'
text = script.read_text(encoding='utf-8')
for block in re.split(r'(?=val \w+ = )', text):
    if '.liquid = ' in block:
        lines = [line for line in block.splitlines() if any(t in line for t in ('.liquid =', '.addItem(', '.representativeItem =', 'Builder.create('))]
        print('script:', ' | '.join(lines))
