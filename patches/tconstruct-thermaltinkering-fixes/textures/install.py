"""Install evidenced TextureMap repairs, preserving all existing resource overrides."""
import argparse
from collections import Counter
from copy import deepcopy
import hashlib
import io
import json
from pathlib import Path
import zipfile
from PIL import Image

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[2]
RESOURCES = REPO / 'instance/game/resources'
MODS = 'instance/game/mods/'
EXTRA = MODS + 'ExtraBotany-r1.1-60-beta-hotfix.jar'
BLOOD = MODS + 'BloodMagic-1.12.2-2.4.3-105.jar'
VANILLA = 'instance/versions/1.12.2/1.12.2.jar'
NL = chr(10)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def snapshot():
    return {p.relative_to(RESOURCES).as_posix(): sha(p.read_bytes())
            for p in sorted(RESOURCES.rglob('*')) if p.is_file()}


def main(apply=False):
    inventory = json.loads((HERE / 'inventory.json').read_text(encoding='utf-8'))
    baseline = json.loads((HERE / 'resources-before.json').read_text(encoding='utf-8'))
    assert len(inventory['missing']) == 21
    initial = snapshot()
    assert all(initial.get(name) == digest for name, digest in baseline.items()), 'Existing resource changed'
    planned, provenance, resolutions, original_json = {}, {}, {}, {}

    def read(jar, entry):
        with zipfile.ZipFile(REPO / jar) as archive:
            return archive.read(entry)

    def add(path, data, jar, entry, missing, reason, operation='byte_copy'):
        assert path not in planned and missing in inventory['missing']
        assert path.split('/')[0] not in ('twilightforest', 'chisel', 'thaumcraft', 'dungeons2', 'ambience')
        destination = RESOURCES / path
        assert not destination.exists() or destination.read_bytes() == data, 'Existing override: ' + path
        planned[path] = data
        provenance[path] = dict(source_jar=jar, source_entry=entry, source_sha256=sha(read(jar, entry)),
                                sha256=sha(data), bytes=len(data), operation=operation,
                                missing_texture=missing, reason=reason)

    def copy_png(missing, jar, entry, reason):
        destination = missing.replace(':', '/', 1)
        add(destination, read(jar, entry), jar, entry, missing, reason)
        with zipfile.ZipFile(REPO / jar) as archive:
            metadata = entry + '.mcmeta'
            if metadata in archive.namelist():
                add(destination + '.mcmeta', archive.read(metadata), jar, metadata, missing,
                    'Preserve source animation metadata byte-for-byte')
        resolutions[missing] = dict(status='fixed', method='authentic_asset_alias', files=[destination], reason=reason)

    def model(missing, jar, entry, changes, reason):
        original = json.loads(read(jar, entry))
        changed = deepcopy(original)
        for key, value in changes.items():
            assert key in changed['textures']
            changed['textures'][key] = value
        destination = entry.removeprefix('assets/').lower()
        data = (json.dumps(changed, ensure_ascii=False, indent=2) + NL).encode('utf-8')
        add(destination, data, jar, entry, missing, reason, operation='texture_bindings_only')
        original_json[destination] = (original, set(changes))
        resolution = resolutions.setdefault(missing, dict(status='fixed', method='model_texture_binding',
                                                         files=[], reason=reason))
        resolution['files'].append(destination)

    # Four registered slots but three supplied variants: preserve 0-2 and alias unused slot 3.
    for name in ('judah', 'judahoath'):
        copy_png('botania:textures/items/' + name + '_3.png', EXTRA,
                 'assets/botania/textures/items/' + name + '_2.png',
                 'Fourth registered slot has no distinct artwork; reuse variant 2 without changing variants 0-2')
    # Retain OBJ material names: BloodMagic uses #node/#crystal for runtime retexturing.
    copy_png('minecraft:textures/node.png', BLOOD, 'assets/bloodmagic/textures/models/modelroutingnode.png',
             'Supply OBJ default node texture; retain material names and blockstate retexturing')
    copy_png('minecraft:textures/crystal.png', BLOOD, 'assets/bloodmagic/textures/models/defaultcrystal.png',
             'Supply OBJ default crystal texture; retain material names and per-type retexturing')
    copy_png('minecraft:textures/blocks/oak.png', VANILLA, 'assets/minecraft/textures/blocks/planks_oak.png',
             'Legacy VanillaTweaks boat particle path aliases vanilla oak planks')
    copy_png('minecraft:textures/blocks/furnace_front.png', VANILLA,
             'assets/minecraft/textures/blocks/furnace_front_off.png',
             'Legacy furnace minecart particle/front path aliases the unlit furnace face')
    for model_name in ('pillar_bottom', 'pillar_top', 'pillar_mid'):
        texture = 'pillar_mid_d' if model_name == 'pillar_mid' else 'pillar_base_d'
        model('minecraft:textures/models/' + texture + '.png', BLOOD,
              'assets/bloodmagic/models/block/' + model_name + '.json',
              {'texture': 'bloodmagic:models/' + texture}, 'Qualify the existing BloodMagic texture namespace')
    copy_png('solarflux:textures/blocks/example_base.png',
             MODS + 'SolarFluxReborn-1.12.2-12.4.11.jar',
             'assets/solarflux/textures/blocks/solar_panel_example_base.png',
             'Registered example_base path aliases the supplied solar_panel_example_base texture')
    for kind in ('flow', 'still'):
        copy_png('extrabotany:textures/blocks/fluid/mana_' + kind + '.png', EXTRA,
                 'assets/extrabotany/textures/blocks/fluid/fluidedmana_' + kind + '.png',
                 'Fluid path aliases the supplied fluidedmana texture and animation metadata')
    model('bountifulbaubles:textures/items/flare_gun/particle.png',
          MODS + 'Bountiful Baubles-1.12.2-0.1.6.jar',
          'assets/bountifulbaubles/models/item/flaregun.json', {'particle': '#barrel'},
          'Use the model barrel texture for particles; every face already uses #barrel')
    # This trigger is invisible in world and supplies no artwork. Keep inventory geometry.
    missing = 'minecraft:textures/blocks/proximity_spawner.png'
    model(missing, MODS + 'Treasure2-mc1.12.2-f14.23.5.2854-v1.16.1.jar',
          'assets/treasure2/models/block/proximity_spawner.json', {'all': 'minecraft:blocks/mob_spawner'},
          'Invisible proximity trigger has no supplied art; inventory uses the vanilla spawner texture')
    resolutions[missing]['method'] = 'documented_existing_art_fallback'
    serene = MODS + 'SereneTweaks-1.0.jar'
    branches = 'serenetweaks/textures/blocks/branches.png'
    missing = 'minecraft:textures/blocks/untitled.png'
    add(branches, read(serene, 'assets/serenetweaks/models/block/Untitled.png'), serene,
        'assets/serenetweaks/models/block/Untitled.png', missing,
        'Move supplied branch artwork from models/ to a namespaced lowercase texture path')
    for name in ('branchescenter', 'brancheslong', 'BranchesMedium', 'BranchesShort'):
        model(missing, serene, 'assets/serenetweaks/models/block/' + name + '.json',
              {'Untitled': 'serenetweaks:blocks/branches'}, 'Point branch models at their supplied artwork')
    resolutions[missing]['files'].append(branches)

    dynamic = {
        'minecraft:textures/missingno.png': 'TextureMap generates missingno in memory; a static PNG would mask the missing-sprite sentinel',
        'minecraft:textures/.png': 'Empty sprite name is used by FluidDrawers SentinelTextureAtlasSprite; no real resource path exists',
        'minecraft:textures/textures/atlas/blocks.png.png': 'The generated block atlas was registered as a sprite, adding textures/ and .png twice; it is not a source PNG',
    }
    for part in ('front', 'side', 'trim'):
        dynamic['fluiddrawers:textures/generated/framing/' + part + '.png'] = (
            'FramingTextureMapper intercepts this marker and substitutes the player-selected framing texture')
    for missing, reason in dynamic.items():
        resolutions[missing] = dict(status='dynamic_only', files=[], reason=reason)
    missing = 'extrautils2:textures/potions/purging.png'
    resolutions[missing] = dict(status='missing_source_artwork', files=[], reason=(
        'PotionPurge/XUPotion registers potions/purging; installed Extra Utilities 2 and resource packs provide no purging image. '
        'Restoring original art requires a supplied asset; no unrelated potion icon is substituted.'))
    assert set(resolutions) == set(inventory['missing'])

    # One focused pass: PNG decode, animation frames, model deltas, variable resolution,
    # provider hashes, and preservation of existing overrides. No client launch.
    png_count = model_count = animation_count = 0
    for path, data in planned.items():
        source = provenance[path]
        if path.endswith('.png'):
            with Image.open(io.BytesIO(data)) as image:
                image.load()
                assert image.width > 0 and image.height > 0
                source['dimensions'] = [image.width, image.height]
            assert sha(data) == source['source_sha256']
            png_count += 1
        elif path.endswith('.mcmeta'):
            animation = json.loads(data)['animation']
            assert isinstance(animation, dict)
            with Image.open(io.BytesIO(planned[path.removesuffix('.mcmeta')])) as image:
                width, height = image.size
            frame_width = animation.get('width', width)
            frame_height = animation.get('height', frame_width)
            assert width % frame_width == height % frame_height == 0
            count = (width // frame_width) * (height // frame_height)
            for frame in animation.get('frames', range(count)):
                assert 0 <= (frame if isinstance(frame, int) else frame['index']) < count
            assert animation.get('frametime', 1) > 0 and sha(data) == source['source_sha256']
            animation_count += 1
        elif path.endswith('.json'):
            current = json.loads(data)
            original, changed_keys = original_json[path]
            expected = deepcopy(current)
            expected['textures'] = original['textures']
            assert expected == original, 'Geometry/parent/display changed: ' + path
            assert {key for key in current['textures'] if current['textures'][key] != original['textures'][key]} == changed_keys
            for value in current['textures'].values():
                visited = set()
                while value.startswith('#'):
                    key = value[1:]
                    assert key not in visited and key in current['textures'], 'Broken texture variable'
                    visited.add(key)
                    value = current['textures'][key]
                domain, texture = value.split(':', 1) if ':' in value else ('minecraft', value)
                resolved = domain + '/textures/' + texture + '.png'
                if resolved in planned or (RESOURCES / resolved).is_file():
                    continue
                provider = VANILLA if domain == 'minecraft' else source['source_jar']
                read(provider, 'assets/' + resolved)
            model_count += 1
    assert snapshot() == initial, 'Concurrent resource mutation'
    if apply:
        for path, data in planned.items():
            destination = RESOURCES / path
            destination.parent.mkdir(parents=True, exist_ok=True)
            if not destination.exists():
                destination.write_bytes(data)
            assert destination.read_bytes() == data
    after = snapshot()
    assert all(after.get(name) == digest for name, digest in initial.items()), 'Existing override modified'
    if apply:
        assert all(after.get(path) == sha(data) for path, data in planned.items())
    counts = Counter(value['status'] for value in resolutions.values())
    manifest = dict(suite='PASS', installed=apply, missing_texture_paths=21,
                    resolution_counts=dict(counts), resource_files=len(planned),
                    png_files=png_count, animation_metadata_files=animation_count, model_files=model_count,
                    original_resources_preserved=len(initial), baseline_resources_preserved=len(baseline),
                    model_geometry_parent_display_preserved=True, source_png_bytes_preserved=True,
                    protected_resource_domains_preserved=True, test_suite_passes=1, minecraft_launched=False,
                    installed_files=list(planned) if apply else [], files=provenance, resolutions=resolutions)
    (HERE / 'verification.json').write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + NL, encoding='utf-8')
    output = NL.join((
        f'TextureMap inventory: 21 paths; {counts["fixed"]} fixed, {counts["dynamic_only"]} dynamic-only, {counts["missing_source_artwork"]} missing source artwork',
        f'Resource acceptance: PASS; {png_count} PNGs decoded; {animation_count} animation metadata files; {model_count} models; {len(planned)} files',
        f'Preservation: PASS; {len(initial)} existing resources byte-identical; model geometry unchanged',
        f'Installed: {apply}; test suite passes: 1; Minecraft launched: False', ''))
    (HERE / 'test-results.txt').write_text(output, encoding='utf-8')
    print(output, end='')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apply', action='store_true')
    main(parser.parse_args().apply)
