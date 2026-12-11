"""Install exact missing resource paths through the existing ResourceLoader pack."""
import hashlib
import io
import json
from pathlib import Path
import zipfile
from PIL import Image

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
MODS = ROOT / 'instance/game/mods'
RES = ROOT / 'instance/game/resources'

def vendor(pattern, entry):
    jar = next(MODS.glob(pattern))
    with zipfile.ZipFile(jar) as z:
        data = z.read(entry)
    return data, jar.name + ':' + entry

def main():
    rows = []
    def put(name, data, source):
        image = Image.open(io.BytesIO(data))
        image.load()
        assert image.format == 'PNG'
        path = RES / name
        path.parent.mkdir(parents=True, exist_ok=True)
        if path.exists():
            assert path.read_bytes() == data, 'Do not overwrite another resource fix: ' + name
        else:
            path.write_bytes(data)
        rows.append(dict(resource=name.split('/')[0] + ':' + name.split('/', 1)[1],
                         source=source, size=list(image.size), sha256=hashlib.sha256(data).hexdigest()))
    def png(image):
        buf = io.BytesIO()
        image.save(buf, format='PNG')
        return buf.getvalue()
    missing = Image.new('RGBA', (16, 16))
    for y in range(16):
        for x in range(16):
            missing.putpixel((x, y), (248, 0, 248, 255) if (x < 8) != (y < 8) else (0, 0, 0, 255))
    fallback = png(missing)
    put('minecraft/textures/missingno.png', fallback, 'Vanilla missing-image checkerboard; disk dependency only')
    for part in ('base', 'mid'):
        data, source = vendor('BloodMagic-*.jar', 'assets/bloodmagic/textures/models/pillar_' + part + '_d.png')
        put('minecraft/textures/models/pillar_' + part + '_d.png', data, source)
    data, source = vendor('SereneTweaks-*.jar', 'assets/serenetweaks/models/block/Untitled.png')
    put('minecraft/textures/blocks/untitled.png', data, source)
    with zipfile.ZipFile(ROOT / 'instance/versions/1.12.2/1.12.2.jar') as z:
        put('minecraft/textures/blocks/proximity_spawner.png', z.read('assets/minecraft/textures/blocks/mob_spawner.png'),
            'Vanilla mob_spawner.png; Treasure2 ships no proximity texture')
    flare = Image.new('RGBA', (16, 16))
    for y in range(16):
        for x in range(16):
            alpha = max(0, 255 - int(((x - 7.5)**2 + (y - 7.5)**2)**0.5 * 34))
            flare.putpixel((x, y), (255, 255, 255, alpha))
    put('bountifulbaubles/textures/items/flare_gun/particle.png', png(flare),
        'Neutral white radial flare particle; preserves particle color modulation')
    for part in ('front', 'side', 'trim'):
        put('fluiddrawers/textures/generated/framing/' + part + '.png', png(Image.new('RGBA', (16, 16))),
            'Transparent dependency placeholder; real FramingTextureMapper returns distinct in-memory markers')
    for name in ('minecraft/textures/.png', 'minecraft/textures/textures/atlas/blocks.png.png'):
        put(name, fallback, 'Malformed dependency fallback; leaves TextureMap and all mixins unchanged')
    assert len(rows) == 11
    (HERE / 'w6-texture-resources.json').write_text(json.dumps(rows, indent=2) + '\n', encoding='utf-8')
    print('Installed 11 exact PNG resources; all original coremod classes unchanged')

if __name__ == '__main__':
    main()
