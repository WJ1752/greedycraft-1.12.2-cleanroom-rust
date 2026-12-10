"""Compose the existing verified logger and recipe components, then optionally install."""
import argparse
import copy
import hashlib
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
import zipfile

sys.dont_write_bytecode = True
HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
WORK = HERE / 'work'
BASELINE = WORK / 'CraftTweaker.before.jar'
SHA = '5069db731ffe39a9c707aeac0bafb630b209f267134459327bf22b19e18cd306'


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apply', action='store_true')
    parser.add_argument('--assemble-verified', action='store_true',
                        help='Reuse successful component builds and parity logs from this session')
    args = parser.parse_args()
    assert sha(BASELINE) == SHA, 'Pinned baseline changed'
    targets = list((ROOT / 'instance/game/mods').glob('CraftTweaker2-*.jar'))
    assert len(targets) == 1, targets
    target = targets[0]
    target_sha = sha(target)
    if not args.assemble_verified:
        for component in ('logger/build.py', 'recipes/build_component.py'):
            command = [sys.executable, '-B', str(HERE / component)]
            if component.startswith('logger/'): command.append('--verify')
            subprocess.run(command, cwd=ROOT, check=True)
    logger = json.loads((HERE / 'logger/verification.json').read_text())
    recipes = json.loads((HERE / 'recipes/test-results.txt').read_text())
    assert logger['baseline_sha256'] == SHA and len(logger['output_byte_comparisons']) == 32
    assert 'assertions=52' in logger['test_stdout']['patched-normal']
    assert recipes['parity_cases'] == 203 and recipes['mismatches'] == 0
    furnace = json.loads((HERE / 'furnace/integration.json').read_text())
    assert furnace['decision'] == 'defer' and not furnace['emitted_classes']
    payloads = {}
    for folder in (HERE / 'logger/.work/classes', HERE / 'recipes/work/runtime'):
        for path in sorted(folder.rglob('*.class')):
            name = path.relative_to(folder).as_posix()
            data = path.read_bytes()
            assert int.from_bytes(data[6:8], 'big') == 52, name
            assert name not in payloads, 'Overlapping component output: ' + name
            payloads[name] = data
    assert len(payloads) == 8, sorted(payloads)
    with zipfile.ZipFile(BASELINE) as before:
        names = before.namelist()
        assert not any(re.match(r'META-INF/[^/]+\.(SF|RSA|DSA|EC)$', n, re.I) for n in names)
        replacements = {n: d for n, d in payloads.items() if n in names}
        helpers = {n: d for n, d in payloads.items() if n not in names}
    assert len(replacements) == 5 and len(helpers) == 3
    # Existing shared raw-record writer preserves all unrelated compressed entries.
    packaging = runpy.run_path(str(ROOT / 'patches/fml-transformer-fastpath/build.py'))
    candidate = WORK / target.name
    # Upstream contains three duplicate metadata names, including different FML
    # caches. Preserve every occurrence and its order, including last-entry wins.
    with zipfile.ZipFile(BASELINE) as before, zipfile.ZipFile(candidate, 'w') as after:
        entries = before.infolist()
        ends = [e.header_offset for e in entries[1:]] + [before.start_dir]
        raw = BASELINE.read_bytes()
        after.comment = before.comment
        for entry, end in zip(entries, ends):
            if entry.filename in replacements:
                after.writestr(copy.copy(entry), replacements[entry.filename], compresslevel=9)
            else:
                packaging['append_raw'](after, entry, raw[entry.header_offset:end])
        for name, data in sorted(helpers.items()):
            entry = zipfile.ZipInfo(name, (1980, 1, 1, 0, 0, 0))
            entry.compress_type = zipfile.ZIP_DEFLATED
            after.writestr(entry, data, compresslevel=9)
    before_bytes, after_bytes = BASELINE.read_bytes(), candidate.read_bytes()
    unchanged = 0
    with zipfile.ZipFile(BASELINE) as before, zipfile.ZipFile(candidate) as after:
        assert after.namelist() == names + sorted(helpers) and after.testzip() is None
        old_entries, new_entries = before.infolist(), after.infolist()
        old_ends = [e.header_offset for e in old_entries[1:]] + [before.start_dir]
        new_ends = [e.header_offset for e in new_entries[1:]] + [after.start_dir]
        for old, new, old_end, new_end in zip(old_entries, new_entries, old_ends, new_ends):
            name = old.filename
            assert after.read(new) == payloads.get(name, before.read(old)), name
            if name not in replacements:
                assert before_bytes[old.header_offset:old_end] == after_bytes[new.header_offset:new_end], name
                unchanged += 1
        for name, data in helpers.items(): assert after.read(name) == data, name
    report = {'baseline_sha256': SHA, 'patched_sha256': sha(candidate),
              'changed_entries': sorted(replacements), 'added_entries': sorted(helpers),
              'unchanged_raw_local_records': unchanged, 'class_major': 52,
              'duplicate_metadata_occurrences_preserved': True,
              'logger_assertions': 52, 'byte_identical_artifacts': 32,
              'recipe_parity_cases': recipes['parity_cases'], 'recipe_mismatches': 0,
              'furnace': 'deferred per existing integration.json; all furnace classes unchanged',
              'installed': False, 'minecraft_launched': False}
    if args.apply:
        assert sha(target) == target_sha == SHA, 'Concurrent or unexpected target modification'
        os.replace(candidate, target)
        assert sha(target) == report['patched_sha256']
        report['installed'] = True
    (HERE / 'verification.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    print('PASS composed JAR: 5 replacements; 3 helpers; %d unrelated raw ZIP records unchanged; class major 52' % unchanged)
    print(('INSTALLED ' if args.apply else 'CANDIDATE ') + report['patched_sha256'])


if __name__ == '__main__':
    main()
