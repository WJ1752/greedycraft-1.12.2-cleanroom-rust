"""Apply/check only the F2 ore and virtual-bucket fixes."""
import argparse
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[2]


def edits():
    path = ROOT / 'instance/game/config/Netherending Ores.cfg'
    data = path.read_bytes()
    start = data.index(b'        "drop item ores" {')
    end = data.index(b'\n        }', start)
    section = data[start:end]
    for name in ('End Dilithium Ore', 'End Icestone Ore', 'Nether Dilithium Ore', 'Nether Icestone Ore'):
        pattern = rb'(B:"' + name.encode('ascii') + rb'"=)(true|false)'
        assert len(re.findall(pattern, section)) == 1, name
        section = re.sub(pattern, rb'\1false', section)
    yield path, data, data[:start] + section + data[end:]

    path = ROOT / 'instance/game/scripts/misc/disabled_items.zs'
    data = path.read_bytes()
    changed = data
    newline = b'\r\n' if b'\r\n' in data else b'\n'
    for fluid in ('hot_spring_water', 'sakura.hot_spring_water'):
        line = ('    <forge:bucketfilled>.withTag({FluidName: "' + fluid + '", Amount: 1000}),').encode('ascii')
        active = re.compile(rb'(?m)^' + re.escape(line) + rb'\r?$')
        commented = b'    // ' + line.strip()
        assert len(active.findall(data)) + data.count(commented) == 1, fluid
        changed = active.sub(lambda match: b'    // Virtual bucket has no JEI item entry; keep the liquid hidden below.'
                             + newline + commented + (b'\r' if match[0].endswith(b'\r') else b''), changed)
        assert ('    <liquid:' + fluid + '>,').encode('ascii') in changed
    yield path, data, changed


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apply', action='store_true')
    args = parser.parse_args()
    for path, original, changed in edits():
        assert not changed.startswith(b'\xef\xbb\xbf'), path
        changed.decode('utf-8')
        if changed != original:
            if not args.apply:
                raise ValueError('Pending configuration edit: ' + str(path.relative_to(ROOT)))
            path.write_bytes(changed)
            print('Applied', path.relative_to(ROOT))
    print('PASS: 4 missing-oredict block drops; 2 absent virtual buckets skipped; liquid hiding retained')


if __name__ == '__main__':
    main()
