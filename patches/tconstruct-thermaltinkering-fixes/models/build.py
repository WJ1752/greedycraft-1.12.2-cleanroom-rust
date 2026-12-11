"""Normalize TConstruct/ConArm custom item model locations; verify offline."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo


PATCH = Path(__file__).resolve().parent
REPO = PATCH.parents[2]
BASE = 'slimeknights/tconstruct/library/client/model/'
TCON = REPO / 'instance/game/mods/TConstruct-1.12.2-2.13.0.183.jar'
CONARM = REPO / 'instance/game/mods/conarm-1.12.2-1.2.5.10.jar'
TARGETS = {TCON: [BASE + 'MaterialModelLoader.class', BASE + 'ToolModelLoader.class'],
           CONARM: ['c4/conarm/client/utils/ArmorModelLoader.class', 'c4/conarm/ConstructsArmory.class']}
HELPER = BASE + 'ItemModelLocation.class'
MANIFEST = 'META-INF/MANIFEST.MF'
ANNOTATIONS = 'META-INF/fml_cache_annotation.json'
ARMOR_OVERLAY = PATCH.parent / 'conarm/artifacts/conarm-entries.jar'


def run(jdk, tool, *args):
    result = subprocess.run([str(jdk / 'bin' / (tool + '.exe')), *map(str, args)],
                            stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    output = result.stdout.decode('utf-8', errors='replace').replace('\r\n', '\n')
    print(output, end='')
    if result.returncode:
        raise RuntimeError(tool + ' failed: ' + output)
    return output


def model_fixtures(logs, work):
    observed = []
    counts = {}
    for log in logs:
        text = log.read_text(encoding='utf-8', errors='replace')
        rows = []
        errors = re.findall(r'/ERROR\] \[(tconstruct-API|tconstruct-modifier|conarm|thermaltinkering)\]: (.*)', text)
        for logger, message in errors:
            counts.setdefault(log.name, {}).setdefault(logger, 0)
            counts[log.name][logger] += 1
            match = re.fullmatch(r'Could not load (material model|multimodel) (.+)#inventory', message)
            if match:
                loader = ('MaterialModelLoader' if match[1] == 'material model' else
                          'ArmorModelLoader' if logger == 'conarm' else 'ToolModelLoader')
                rows.append((loader, match[2]))
        if observed and set(observed) != set(rows):
            raise ValueError('Reference logs contain different model failures')
        observed = rows
    if len(observed) != 71 or len(set(observed)) != 71:
        raise ValueError('Expected all 71 distinct real model failures')
    (work / 'locations.tsv').write_text(''.join(a + '\t' + b + '\n' for a, b in observed), encoding='utf-8')
    wanted = {'assets/' + loc.replace(':', '/models/item/', 1) + '.json' for _, loc in observed}
    content, sources, assets = {}, {}, set()
    jars = sorted((REPO / 'instance/game/mods').glob('*.jar'))
    for jar in jars:
        with ZipFile(jar) as z:
            names = set(z.namelist())
            assets.update(n for n in names if n.startswith('assets/'))
            for name in wanted & names:
                content[name] = z.read(name)
                sources[name] = jar.name
    # ResourceLoader's existing domain root overrides, without changing any resources.
    resource_root = REPO / 'instance/game/resources'
    for file in resource_root.rglob('*'):
        if file.is_file():
            name = 'assets/' + file.relative_to(resource_root).as_posix()
            assets.add(name)
            if name in wanted:
                content[name] = file.read_bytes()
                sources[name] = str(file.relative_to(REPO))
    if wanted - content.keys():
        raise ValueError('Actual model resources are missing: ' + repr(sorted(wanted - content.keys())))
    missing_textures = set()
    texture_count = 0
    for name, data in content.items():
        doc = json.loads(data)
        if not isinstance(doc.get('textures'), dict) or not doc['textures']:
            raise ValueError('A real tool/part/armor model has no textures: ' + name)
        values = list(doc['textures'].values())
        for override in doc.get('overrides', []):
            if isinstance(override, dict):
                values.extend(override.get('textures', {}).values())
        domain = name.split('/')[1]
        for texture in values:
            if not isinstance(texture, str) or texture.startswith('#'):
                continue
            texture_count += 1
            texture = texture if ':' in texture else domain + ':' + texture
            asset = 'assets/' + texture.replace(':', '/textures/', 1) + '.png'
            if asset not in assets:
                missing_textures.add(asset)
        output = work / 'resources' / name
        output.parent.mkdir(parents=True, exist_ok=True)
        output.write_bytes(data)
    report = {'reference_error_counts': counts, 'models': len(content), 'texture_references': texture_count,
              'missing_texture_files': sorted(missing_textures), 'model_resource_sources': sources}
    (PATCH / 'resource-audit.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    print('Resource audit: ' + str(len(content)) + ' real model JSONs, ' + str(texture_count)
          + ' texture references, ' + str(len(missing_textures)) + ' missing base texture files')
    if missing_textures:
        raise ValueError('Base tool/armor texture files missing; investigate before installing')
    return report


def signature(name):
    return re.fullmatch(r'META-INF/[^/]+\.(?:SF|RSA|DSA|EC)', name, re.IGNORECASE) is not None


def unsigned_manifest(data):
    sections = re.split(br'\r?\n\r?\n', data)
    cleaned = []
    for index, section in enumerate(sections):
        attributes = []
        for line in section.splitlines():
            if line.startswith(b' ') and attributes:
                attributes[-1].append(line)
            elif line:
                attributes.append([line])
        retained = []
        for attribute in attributes:
            name = attribute[0].split(b':', 1)[0].lower()
            if b'-digest' not in name and not name.startswith(b'digest-'):
                retained.append(attribute)
        # Signed payload sections often contain only Name after digest removal.
        if index and not any(row[0].split(b':', 1)[0].lower() != b'name' for row in retained):
            continue
        if retained:
            cleaned.append(b'\r\n'.join(line for attribute in retained for line in attribute))
    return b'\r\n\r\n'.join(cleaned) + b'\r\n\r\n'


def candidate(source, target, replacements, unsigned=False):
    replacements = dict(replacements)
    with ZipFile(source) as original, ZipFile(target, 'w') as output:
        output.comment = original.comment
        names = set(original.namelist())
        if len(names) != len(original.namelist()):
            raise ValueError('Duplicate original JAR entries')
        if unsigned and MANIFEST in names:
            replacements[MANIFEST] = unsigned_manifest(original.read(MANIFEST))
        if unsigned and ANNOTATIONS in names:
            # Cleanroom discovers @Mod from this bundled cache rather than rereading the class.
            data = original.read(ANNOTATIONS)
            cached = json.loads(data)
            annotations = cached['c4/conarm/ConstructsArmory']['annotations']
            annotation = next(row for row in annotations
                              if row['name'] == 'Lnet/minecraftforge/fml/common/Mod;')
            annotation['values']['certificateFingerprint']['value'] = ''
            fixed, count = re.subn(br'("certificateFingerprint"\s*:\s*\{\s*"value"\s*:\s*)"[^"]*"',
                                   br'\1""', data)
            if count != 1 or json.loads(fixed) != cached:
                raise ValueError('Unexpected cached ConArm fingerprint annotation')
            replacements[ANNOTATIONS] = fixed
        for entry in original.infolist():
            if unsigned and signature(entry.filename):
                continue
            output.writestr(entry, replacements.get(entry.filename, original.read(entry)))
        for name in sorted(replacements.keys() - names):
            info = ZipInfo(name, (2020, 1, 1, 0, 0, 0))
            info.compress_type = ZIP_DEFLATED
            info.external_attr = 0x20
            output.writestr(info, replacements[name])
    with ZipFile(source) as original, ZipFile(target) as output:
        removed = [n for n in original.namelist() if n not in output.namelist()]
        if any(not unsigned or not signature(n) for n in removed):
            raise ValueError('Unrelated entries removed: ' + repr(removed))
        changed = [n for n in original.namelist() if n not in removed and original.read(n) != output.read(n)]
        if any(n not in replacements for n in changed):
            raise ValueError('Unrelated JAR entry modified: ' + repr(changed))
        retained = [n for n in original.namelist() if n not in removed]
        if output.namelist()[:len(retained)] != retained:
            raise ValueError('Original ZIP entry order changed')
        if output.testzip() is not None or output.comment != original.comment:
            raise ValueError('Bad archive CRC or comment')
        if unsigned and any(signature(n) for n in output.namelist()):
            raise ValueError('Invalid vendor signature remains')
        if unsigned and ANNOTATIONS in names:
            if re.search(br'"certificateFingerprint"\s*:\s*\{\s*"value"\s*:\s*"[^"]+"',
                         output.read(ANNOTATIONS)):
                raise ValueError('Cached vendor fingerprint expectation remains')
        for name in replacements:
            if name.endswith('.class') and int.from_bytes(output.read(name)[6:8], 'big') != 52:
                raise ValueError('Not Java 8: ' + name)
    return {'changed': changed, 'removed_signatures': removed,
            'added': sorted(replacements.keys() - names)}


def build(jdk, log_root, install, armor_overlay):
    work = PATCH / '.work'
    work.mkdir(exist_ok=True)
    classes = work / 'classes'
    classes.mkdir(exist_ok=True)
    if not armor_overlay.is_file():
        raise FileNotFoundError('Build the optional armor model overlay first: ' + str(armor_overlay))
    with ZipFile(armor_overlay) as overlay:
        armor_entries = {name: overlay.read(name) for name in overlay.namelist()}
    if (not armor_entries or any(not name.startswith('c4/conarm/') or not name.endswith('.class')
                                  for name in armor_entries)
            or 'c4/conarm/client/utils/OptionalArmorModifierModels.class' not in armor_entries):
        raise ValueError('Unexpected optional armor overlay entries')
    originals = {}
    inputs = {jar: jar.read_bytes() for jar in TARGETS}
    for jar in TARGETS:
        snapshot = work / (jar.stem + '-before-models.jar')
        if not snapshot.exists():
            snapshot.write_bytes(jar.read_bytes())
        originals[jar] = snapshot
    audit = model_fixtures([log_root / 'latest.log', log_root / 'smoke-client.log'], work)
    asm = sorted((REPO / 'instance/libraries/org/ow2/asm').glob('*/*/*.jar'))
    guava = REPO / 'instance/libraries/com/google/guava/guava/21.0/guava-21.0.jar'
    cp = os.pathsep.join(map(str, [*asm, guava]))
    sources = [PATCH / 'PatchItemModelLocations.java', PATCH / 'ItemModelLocation.java',
               *sorted((PATCH / 'tests').rglob('*.java'))]
    run(jdk, 'javac', '--release', '8', '-encoding', 'UTF-8', '-proc:none', '-cp', cp,
        '-d', classes, *sources)
    run(jdk, 'java', '-Xverify:all', '-cp', os.pathsep.join([str(classes), cp]),
        'PatchItemModelLocations', TCON, CONARM, classes)
    candidates = {}
    changes = {}
    for jar, entries in TARGETS.items():
        replacements = {n: (classes / n).read_bytes() for n in entries}
        if jar == TCON:
            replacements[HELPER] = (classes / HELPER).read_bytes()
            replacements[BASE + 'ModelHelper.class'] = (classes / (BASE + 'ModelHelper.class')).read_bytes()
        else:
            if replacements.keys() & armor_entries.keys():
                raise ValueError('Overlapping ConArm patches')
            replacements.update(armor_entries)
        target = work / jar.name
        changes[jar.name] = candidate(jar, target, replacements, unsigned=(jar == CONARM))
        candidates[jar] = target
    results = run(jdk, 'java', '-Xverify:all', '-cp', os.pathsep.join([str(classes), cp]),
                  'ModelLocationTest', originals[TCON], candidates[TCON], originals[CONARM],
                  candidates[CONARM], work / 'resources', work / 'locations.tsv')
    (PATCH / 'test-results.txt').write_text(results + 'Resource audit: ' + str(audit['models'])
            + ' JSONs; ' + str(audit['texture_references']) + ' texture references; 0 missing.\n', encoding='utf-8')
    digests = {jar.name: hashlib.sha256(path.read_bytes()).hexdigest() for jar, path in candidates.items()}
    if install:
        for jar, path in candidates.items():
            if jar.read_bytes() != inputs[jar]:
                raise ValueError('Target JAR changed concurrently: ' + jar.name)
            jar.write_bytes(path.read_bytes())
            if hashlib.sha256(jar.read_bytes()).hexdigest() != digests[jar.name]:
                raise ValueError('Installed JAR differs from tested candidate')
    report = {'installed': install, 'sha256': digests, 'changed_entries': changes,
              'new_helper': HELPER, 'runtime_class_major': 52,
              'armor_overlay_sha256': hashlib.sha256(armor_overlay.read_bytes()).hexdigest(),
              'fingerprint_errors': 0}
    (PATCH / 'build-results.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    print(json.dumps(report, indent=2))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jdk', type=Path, default=Path(os.environ['APPDATA']) /
                        'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon')
    parser.add_argument('--logs', type=Path, default=REPO.parent / 'launch-60s-qa/startup-wave3-final')
    parser.add_argument('--install', action='store_true')
    parser.add_argument('--armor-overlay', type=Path, default=ARMOR_OVERLAY)
    args = parser.parse_args()
    build(args.jdk, args.logs, args.install, args.armor_overlay)
