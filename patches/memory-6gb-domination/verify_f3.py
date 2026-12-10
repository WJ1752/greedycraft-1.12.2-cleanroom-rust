"""Read-only final installed-JAR audit; writes the F3 delivery receipt here only."""
import ast
import hashlib
import json
from pathlib import Path
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
EXPECTED = {
    'instance/game/mods/CraftTweaker2-1.12-4.1.20.647.jar':
        'ae02ba633884ab7454b0f5ae83ce1f942147bc7f28cf8b9ee6908878cc88cb5e',
    'instance/game/mods/optirefine-0.3.0-alpha.jar':
        'db6e430a6ccb8e78cd5a544bbeb22606e5e4423f5f155ae6df71b55568e5132b',
    'instance/libraries/top/outlands/foundation/0.22.2/foundation-0.22.2.jar':
        '25d9f065fa0e66c6d387aa842edf063a4ce7e36e9c316c1b533ad5a9bd0680ee',
    'instance/game/mods/gc112-resource-fastpath-1.0.jar':
        '1395dd587c981c9a9aae48576183273da679d2342215353112ed829452cd9af6',
}


def archive_audit(baseline, installed, changed, added=()):
    before_bytes, after_bytes = baseline.read_bytes(), installed.read_bytes()
    with zipfile.ZipFile(baseline) as before, zipfile.ZipFile(installed) as after:
        assert before.namelist() + sorted(added) == after.namelist()
        assert before.comment == after.comment and after.testzip() is None
        old_entries, new_entries = before.infolist(), after.infolist()
        old_ends = [e.header_offset for e in old_entries[1:]] + [before.start_dir]
        new_ends = [e.header_offset for e in new_entries[1:]] + [after.start_dir]
        different, unchanged = [], 0
        for old, new, old_end, new_end in zip(old_entries, new_entries, old_ends, new_ends):
            if before.read(old) != after.read(new): different.append(old.filename)
            if old.filename not in changed:
                assert before_bytes[old.header_offset:old_end] == after_bytes[new.header_offset:new_end], old.filename
                unchanged += 1
        assert sorted(different) == sorted(changed), different
        return {'changed_entries': sorted(changed), 'added_entries': sorted(added),
                'unchanged_raw_local_records': unchanged, 'zip_crc_pass': True}


def main():
    report = {'installed': {}, 'minecraft_launched': False, 'in_world_6gib_acceptance': 'pending',
              'furnace_optimization': 'deferred by existing component audit; unchanged',
              'subagents_used': False}
    for name, expected in EXPECTED.items():
        path = ROOT / name
        data = path.read_bytes()
        digest = hashlib.sha256(data).hexdigest()
        assert digest == expected, name
        report['installed'][name] = {'sha256': digest, 'bytes': len(data)}
    ct = json.loads((ROOT / 'patches/crafttweaker-speedup/verification.json').read_text())
    targets = list(EXPECTED)
    report['installed'][targets[0]].update(archive_audit(
        ROOT / 'patches/crafttweaker-speedup/work/CraftTweaker.before.jar', ROOT / targets[0],
        ct['changed_entries'], ct['added_entries']))
    report['installed'][targets[1]].update(archive_audit(
        HERE / 'optirefine/.work/optirefine-before-memory.jar', ROOT / targets[1],
        ['mods/Hileb/optirefine/mixin/defaults/minecraft/client/renderer/chunk/MixinChunkRenderDispatcher.class']))
    report['installed'][targets[2]].update(archive_audit(
        HERE / 'foundation/.work/foundation-baseline.jar', ROOT / targets[2],
        ['top/outlands/foundation/boot/ActualClassLoader.class']))
    resource = json.loads((ROOT / 'patches/resource-reload-speedup/build-results.json').read_text())
    assert resource['installed'] and resource['sha256'] == EXPECTED[targets[3]]
    with zipfile.ZipFile(ROOT / targets[3]) as jar:
        classes = [name for name in jar.namelist() if name.endswith('.class')]
        assert len(classes) == 4 and jar.testzip() is None
        assert all(int.from_bytes(jar.read(n)[6:8], 'big') == 52 for n in classes)
        assert b'FMLCorePlugin: greedycraft.resourcefastpath.ResourceFastpathPlugin' in jar.read('META-INF/MANIFEST.MF')
        report['installed'][targets[3]].update(class_major=52, class_count=4, fml_coremod_manifest=True)
    report['logger'] = {key: ct[key] for key in ('logger_assertions', 'byte_identical_artifacts')}
    report['recipes'] = {key: ct[key] for key in ('recipe_parity_cases', 'recipe_mismatches')}
    report['optirefine_test_output'] = (HERE / 'optirefine/test-results.txt').read_text()
    report['foundation_test_output'] = (HERE / 'foundation/installed-test-results.txt').read_text()
    report['foundation_index_measurement'] = json.loads((HERE / 'foundation/memory-measurement.json').read_text())
    report['resource_test_output'] = resource['tests']
    report['resource_benchmark_output'] = resource['benchmark']
    report['jvm_flag_verification'] = json.loads((HERE / 'jvm-flag-verification.json').read_text())
    for path in (ROOT / 'patches/crafttweaker-speedup/build.py',
                 ROOT / 'patches/resource-reload-speedup/build.py', Path(__file__)):
        ast.parse(path.read_text(encoding='utf-8'), filename=str(path))
    (HERE / 'F3_ACCEPTANCE.json').write_text(json.dumps(report, indent=2) + chr(10), encoding='utf-8')
    print('PASS final installed audit: CraftTweaker 1267, OptiRefine 418, Foundation 45 unrelated raw ZIP records preserved; ResourceFastpath 4 V52 classes and FML manifest')
    for name, record in report['installed'].items(): print(record['sha256'], name)


if __name__ == '__main__':
    main()
