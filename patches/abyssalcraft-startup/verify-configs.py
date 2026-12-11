"""F2 data/encoding audit; all generated evidence stays under the owned patch directory."""
import hashlib
import json
from pathlib import Path
import re
import xml.etree.ElementTree as ET
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
GAME = ROOT / 'instance/game'


def utf8(path):
    data = path.read_bytes()
    assert not data.startswith(b'\xef\xbb\xbf'), path
    return data.decode('utf-8')


def verify():
    configs = [GAME / 'config/Netherending Ores.cfg', GAME / 'config/rotm.cfg',
               GAME / 'config/forestry/farm.cfg', GAME / 'config/foamfix.cfg']
    configs += sorted((GAME / 'config/VillageNames4').rglob('*.cfg'))
    jsons = [GAME / 'config/betterfps.json']
    for folder in ('config/compactmachines3', 'patchouli_books', 'oresources/touhou_little_maid'):
        jsons += sorted((GAME / folder).rglob('*.json'))
    for path in configs:
        utf8(path)
    for path in jsons:
        json.loads(utf8(path))
    script = GAME / 'scripts/misc/disabled_items.zs'
    code = utf8(script)
    assert 'val disabledLiquids as ILiquidStack[]' in code
    assert 'JEI.hide(liquid);' in code
    assert 'ingredient as ILiquidStack' not in code
    for fluid in ('hot_spring_water', 'sakura.hot_spring_water'):
        assert '<liquid:' + fluid + '>' in code
        assert not re.search(r'^\s*<forge:bucketfilled>.*FluidName: "' + re.escape(fluid) + r'"', code, re.M)
    ore = utf8(configs[0]).split('        "drop item ores" {', 1)[1].split('\n        }', 1)[0]
    for name in ('End Dilithium Ore', 'End Icestone Ore', 'Nether Dilithium Ore', 'Nether Icestone Ore'):
        assert 'B:"' + name + '"=false' in ore
    assert json.loads(utf8(jsons[0]))['algorithm'] == 'vanilla'

    maid_files = sorted((GAME / 'oresources/touhou_little_maid').rglob('*.json'))
    assert len(maid_files) == 9
    with zipfile.ZipFile(GAME / 'mods/touhoulittlemaid-1.12.2-1.2.4-release.jar') as jar:
        for path in maid_files:
            data = json.loads(utf8(path))
            original = json.loads(jar.read('assets/touhou_little_maid/' + path.relative_to(
                GAME / 'oresources/touhou_little_maid').as_posix()).decode('utf-8'))
            inline = data['pages'][1].pop('multiblock')
            assert data == original, path
            assert len(inline['pattern']) == 6 and all(len(layer) == 8 for layer in inline['pattern'])
            assert all(len(row) == 8 for layer in inline['pattern'] for row in layer)
            symbols = set(''.join(row for layer in inline['pattern'] for row in layer))
            assert symbols <= set(inline['mapping']) | set('0_'), path
    for name in ('example.energycell.json', 'wallbreakable.json', 'example.zombieegg.json'):
        assert json.loads(utf8(GAME / 'config/compactmachines3/recipes' / name))['disabled'] is True

    xmls = sorted((GAME / 'config/enderio/recipes').rglob('*.xml'))
    for path in xmls:
        ET.fromstring(utf8(path))
    assert (GAME / 'config/enderio/recipes/conduits-gas.xml').is_file()
    assert 'RotM 1.1.4 retries rejected optional IDs' in utf8(GAME / 'config/rotm.cfg')

    uuid = b'e916f0fe011041368ee43e9779504d10'
    uuid_matches = []
    scanned = 0
    for folder in ('config', 'scripts', 'patchouli_books', 'oresources'):
        for path in (GAME / folder).rglob('*'):
            if not path.is_file() or path.suffix.lower() not in ('.json', '.cfg', '.txt', '.zs', '.xml', '.properties', '.dat'):
                continue
            scanned += 1
            if uuid in path.read_bytes():
                uuid_matches.append(path.relative_to(ROOT).as_posix())
    assert not uuid_matches, uuid_matches

    (HERE / '.build/f2-configs.txt').write_text('\n'.join(path.relative_to(ROOT).as_posix() for path in configs), encoding='utf-8')
    result = {'utf8_no_bom': True, 'json_files': len(jsons), 'cfg_files': len(configs),
              'xml_files': len(xmls), 'maid_overlays': len(maid_files),
              'maid_vendor_fields_preserved': True, 'compactmachines_disabled_recipes': 3,
              'uuid_local_files_scanned': scanned, 'uuid_local_matches': uuid_matches,
              'uuid_origin': 'Wave 3 Versioner Network Thread: VersionData constructor parsing fetched metadata; offline worker guarded',
              'rotm': 'existing optional-ID fix present; Forge syntax parsed separately',
              'files': {path.relative_to(ROOT).as_posix(): hashlib.sha256(path.read_bytes()).hexdigest()
                        for path in [*configs, *jsons, *xmls, script]}}
    (HERE / 'config-verification.json').write_text(json.dumps(result, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    return ('PASS: {} JSON, {} CFG, {} XML and 1 ZS are UTF-8 without BOM; 9 maid overlays preserve vendor content\n'
            'PASS: 3 disabled recipes retained; rotm prior fix present; UUID absent from {} local data files\n').format(
                len(jsons), len(configs), len(xmls), scanned)


if __name__ == '__main__':
    print(verify(), end='')
