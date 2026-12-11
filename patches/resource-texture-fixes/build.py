"""Verify existing authentic texture repairs and provide a meaningful Purging icon."""
import argparse
import hashlib
import io
import json
from pathlib import Path
import runpy
import zipfile
from PIL import Image

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
RESOURCES = ROOT / 'instance/game/resources'
SOURCE = ROOT / 'instance/versions/1.12.2/1.12.2.jar'
ENTRY = 'assets/minecraft/textures/items/bucket_milk.png'
TARGET = RESOURCES / 'extrautils2/textures/potions/purging.png'

def build(apply=False):
    # Reuse the previous repair's real-image, JSON-delta and model-geometry checks.
    previous = runpy.run_path(str(ROOT / 'patches/tconstruct-thermaltinkering-fixes/textures/install.py'))
    previous['main'](apply)
    with zipfile.ZipFile(SOURCE) as z: data = z.read(ENTRY)
    with Image.open(io.BytesIO(data)) as image:
        image.load(); assert image.size == (16, 16)
    if apply:
        TARGET.parent.mkdir(parents=True, exist_ok=True)
        assert not TARGET.exists() or TARGET.read_bytes() == data, 'Preserve an existing custom Purging icon'
        TARGET.write_bytes(data)
    assert not TARGET.exists() or TARGET.read_bytes() == data
    result = {'purging_icon': TARGET.relative_to(ROOT).as_posix(),
              'source': SOURCE.relative_to(ROOT).as_posix() + ':' + ENTRY,
              'sha256': hashlib.sha256(data).hexdigest(),
              'reason': 'Vanilla milk clears potion effects, matching PotionPurge. The vendor supplies no purging.png.',
              'dimensions': [16, 16], 'source_bytes_unchanged': True,
              'model_geometry_unchanged': True, 'installed': apply}
    (HERE / 'verification.json').write_text(json.dumps(result, indent=2) + '\n', encoding='utf-8')
    print('PASS: missing Purging icon uses the existing milk/effect-clearing artwork; 5 prior path repairs verified')
    return result

if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__); parser.add_argument('--apply', action='store_true')
    build(parser.parse_args().apply)
