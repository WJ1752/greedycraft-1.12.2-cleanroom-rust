"""Read-only final integrity check of all five applied Wave 3 artifacts."""
from pathlib import Path
import hashlib, json, zipfile
HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
targets = [
    ('geckolib-tree-index', 'work/before.jar', 'instance/game/mods/forge-1.12.2-geckolib-3.0.0-beta.7.jar'),
    ('foamfix-dedup-presize', '.work/before.jar', 'instance/game/mods/foamfix-0.10.14-1.12.2.jar'),
    ('mekanism-sawmill-index', 'work/wave3/Mekanism.before.jar', 'instance/game/mods/Mekanism-1.12.2-9.8.3.390.jar'),
    ('betterfoliage-transformer-fastpath', '.work/before.jar', 'instance/game/mods/BetterFoliage-MC1.12-2.3.2.jar'),
    ('asmwrapper-fastskip', '.work/cleanroom.before.jar', 'instance/libraries/com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar'),
]
result = {}
for name, before, target in targets:
    patch = ROOT/'patches'/name
    report = json.loads((patch/'verification.json').read_text(encoding='utf-8'))
    jar = ROOT/target
    actual = hashlib.sha256(jar.read_bytes()).hexdigest()
    expected = next(report[key] for key in ('jar_sha256','patched_sha256','candidate_sha256') if key in report)
    assert actual == expected, name + ': installed hash mismatch'
    with zipfile.ZipFile(patch/before) as old, zipfile.ZipFile(jar) as new:
        assert set(old.namelist()).issubset(new.namelist())
        changed = sorted(n for n in old.namelist() if old.read(n) != new.read(n))
        added = sorted(set(new.namelist())-set(old.namelist()))
        assert changed == sorted(report['changed_entries']), (name, changed)
        assert added == sorted(report.get('added_entries', [])), (name, added)
        assert all(int.from_bytes(new.read(n)[6:8],'big') == 52 for n in added if n.endswith('.class'))
        result[name] = {'sha256':actual, 'changed_entries':changed, 'added_entries':added,
                        'unchanged_entries':len(old.namelist())-len(changed), 'unrelated_mismatches':0}
signed = json.loads((HERE/'signed-before.json').read_text(encoding='utf-8'))
assert all(hashlib.sha256((ROOT/name).read_bytes()).hexdigest() == value for name,value in signed.items())
result['signed_jars_unchanged'] = len(signed)
result['minecraft_launched'] = False
result['committed'] = False
result['pushed'] = False
(HERE/'wave3-acceptance.json').write_text(json.dumps(result,indent=2)+'\n',encoding='utf-8')
print('PASS: 5 installed hashes, exact changed-entry allowlists, Java 8 helpers, all unrelated entries and 5 signed JAR hashes')
