"""Reconstruct all logged cases from installed provider bytecode and pack scripts.

The corpus is offline evidence, not a claim to have dumped a live ore registry.
No fixture aliases or guessed fluid names are used by the runtime patch.
"""
from collections import Counter
import hashlib
import json
from pathlib import Path
import re
import subprocess
import zipfile

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[2]
LOGS = REPO.parent / 'launch-60s-qa/startup-wave3-final'
PATTERN = re.compile(r'\[thermaltinkering\]: Fluid (\S+) should have at least one ingot "([^"]+)"')

NON_INGOTS = {
    'milk': ('foodCheese', 'materials.zs: cheese uses foodCheese'),
    'liquid_chocolate': ('foodChocolate', 'materials.zs: chocolate uses foodChocolate'),
    'sky_stone': ('blockSkyStone', 'TconEvoMaterials: STONE_BLOCK/SkyStone'),
    'livingrock': ('livingrock', 'TconEvoMaterials: RAW_BLOCK/livingrock'),
    'dark_matter': ('itemDarkMatter', 'TconEvoMaterials: GEM_ITEM_4/DarkMatter'),
    'red_matter': ('itemRedMatter', 'TconEvoMaterials: GEM_ITEM_4/RedMatter'),
    'gravitite': ('blockEnchantedGravitite', 'TinkersAether ModuleBase: blockEnchantedGravitite'),
    'emerald': ('gemEmerald', 'TConstruct: emerald is a gem, not an ingot'),
}

ALIASES = {
    'fierymetal': ('ingotFiery', 'TwilightForest TFRecipes / TConstruct integration'),
    'moltenabyssalnite': ('ingotAbyssalnite', 'ACTiConMisc.addCommonItems(Abyssalnite); AbyssalCraft MiscHandler'),
    'moltenrefinedcoralium': ('ingotLiquifiedCoralium', 'ACTiConMisc.addCommonItems(LiquifiedCoralium); AbyssalCraft MiscHandler'),
    'moltendreadium': ('ingotDreadium', 'ACTiConMisc.addCommonItems(Dreadium); AbyssalCraft MiscHandler'),
    'molten_blood_infused_iron': ('ingotBloodInfusedIron', 'BloodArsenal ore registration and TConstruct material'),
    'xu_evil_metal': ('ingotEvilMetal', 'Extra Utilities 2 ore registration'),
    'xu_enchanted_metal': ('ingotEnchantedMetal', 'Extra Utilities 2 ore registration'),
    'xu_demonic_metal': ('ingotDemonicMetal', 'Extra Utilities 2 ore registration'),
    'starmetal': ('ingotAstralStarmetal', 'PlusTiC ModuleAstralSorcery'),
    'elementium': ('ingotElvenElementium', 'TconEvoMaterials / PlusTiC ModuleBotania'),
    'base_essence': ('ingotBaseEssence', 'MysticalAgriculture ModItems: base_essence_ingot'),
}


def disassemble(javap, work, jar, name):
    result = subprocess.run([str(javap), '-c', '-p', '-s', '-classpath', str(jar), name],
                            capture_output=True, check=True)
    destination = work / (name.rsplit('.', 1)[-1] + '.javap.txt')
    destination.write_bytes(result.stdout)
    return result.stdout.decode('utf-8', errors='replace')


def prepare(javap, work):
    hashes = {}
    corpus = []
    for filename in ('latest.log', 'smoke-client.log'):
        path = LOGS / filename
        hashes[filename] = hashlib.sha256(path.read_bytes()).hexdigest()
        rows = [(line, match.group(1), match.group(2))
                for line, text in enumerate(path.read_text(encoding='utf-8', errors='replace').splitlines(), 1)
                for match in [PATTERN.search(text)] if match]
        if len(rows) != 86:
            raise ValueError(f'Expected 86 reference errors in {filename}, found {len(rows)}')
        corpus.append(rows)
    if [r[1:] for r in corpus[0]] != [r[1:] for r in corpus[1]]:
        raise ValueError('Reference logs do not describe the same ordered corpus')
    mods = REPO / 'instance/game/mods'
    evo = disassemble(javap, work, mods / 'tconevo-1.12.2-1.0.38.jar',
                      'xyz.phanta.tconevo.init.TconEvoMaterials')
    disassemble(javap, work, mods / 'tconevo-1.12.2-1.0.38.jar',
                'xyz.phanta.tconevo.material.MaterialForm')
    disassemble(javap, work, mods / 'AbyssalCraft Integration-1.12.2-1.11.2.jar',
                'com.shinoow.acintegration.integrations.tinkers.ACTiConMisc')
    forms = {}
    for block in re.split(r'(?=new\s+#\d+\s+// class xyz/phanta/tconevo/material/MaterialBuilder\s)', evo):
        ctor = block.find('// Method xyz/phanta/tconevo/material/MaterialBuilder."<init>"')
        if ctor < 0:
            continue
        prefix = block[:ctor]
        strings = re.findall(r'// String (\S+)', prefix)
        form = re.search(r'MaterialForm\.(\w+):', prefix)
        if len(strings) >= 2 and form:
            forms[strings[0]] = (form.group(1), strings[-1])
    script = REPO / 'instance/game/scripts/contenttweaker/tconstruct/materials.zs'
    scripts = {}
    for block in re.split(r'(?=val \w+ = )', script.read_text(encoding='utf-8')):
        fluid = re.search(r'\.liquid = <liquid:([^>]+)>', block)
        ore = re.search(r'\.addItem\(<ore:(ingot[^>]+)>\)', block)
        if fluid and ore:
            scripts[fluid.group(1)] = ore.group(1)
    (work / 'provider-material-forms.json').write_text(json.dumps(forms, indent=2) + '\n', encoding='utf-8')
    alloy_ids = {
        'electrical_steel': 'ElectricalSteel', 'energetic_alloy': 'EnergeticAlloy',
        'vibrant_alloy': 'VibrantAlloy', 'redstone_alloy': 'RedstoneAlloy',
        'conductive_iron': 'ConductiveIron', 'pulsating_iron': 'PulsatingIron',
        'dark_steel': 'DarkSteel', 'end_steel': 'EndSteel', 'construction_alloy': 'ConstructionAlloy',
        'crude_steel': 'CrudeSteel', 'melodic_alloy': 'MelodicAlloy',
        'stellar_alloy': 'StellarAlloy', 'energetic_silver': 'EnergeticSilver', 'vivid_alloy': 'VividAlloy',
    }
    result = []
    for index, (line, fluid, legacy) in enumerate(corpus[0]):
        if fluid in NON_INGOTS:
            ore, evidence = NON_INGOTS[fluid]
            category = 'non_ingot'
        elif fluid in scripts:
            ore, evidence, category = scripts[fluid], 'pack materials.zs explicit liquid/addItem pair', 'script_ore'
        elif fluid in ALIASES:
            ore, evidence = ALIASES[fluid]
            category = 'provider_alias'
        elif fluid in alloy_ids:
            ore, evidence, category = 'ingot' + alloy_ids[fluid], 'EnderIO alloy ore registration', 'camel_case'
        elif fluid in forms and forms[fluid][0] == 'METAL':
            ore, evidence, category = 'ingot' + forms[fluid][1], 'TconEvoMaterials METAL/' + forms[fluid][1], 'provider_alias'
        elif fluid.endswith('_fluid'):
            metal = fluid[:-6]
            ore = 'ingot' + metal[0].upper() + metal[1:]
            evidence, category = 'TAIGA Items: ' + metal + '_ingot; registerOre(prefix + capitalize(material))', 'provider_suffix'
        else:
            raise ValueError('Unresolved corpus case: ' + fluid + '; known form ' + repr(forms.get(fluid)))
        result.append({'index': index, 'line': line, 'fluid': fluid, 'legacy_ore': legacy,
                       'actual_ore': ore, 'category': category, 'evidence': evidence})
    if len(set(r['fluid'] for r in result)) != 85:
        raise ValueError('Expected 85 unique fluids (stellar_alloy occurs twice)')
    tsv = 'index\tfluid\tlegacy_ore\tactual_ore\tcategory\tevidence\n' + ''.join(
        '\t'.join(str(r[k]) for k in ('index', 'fluid', 'legacy_ore', 'actual_ore', 'category', 'evidence')) + '\n'
        for r in result)
    (HERE / 'evidence/resolution-cases.tsv').write_text(tsv, encoding='utf-8')
    (work / 'reference-cases.tsv').write_text(tsv, encoding='utf-8')
    return {'reference_log_sha256': hashes, 'case_count': len(result), 'unique_fluids': 85,
            'categories': dict(Counter(r['category'] for r in result)), 'cases': result}
