"""Idempotently split fluid ingredients and remove the absent IC2 fertilizer."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / 'instance/game/scripts/misc/disabled_items.zs'
FARM = ROOT / 'instance/game/config/forestry/farm.cfg'

def apply():
    code = SCRIPT.read_text(encoding='utf-8-sig')
    start = code.index('val disabledItems as IIngredient[] = [')
    end = code.index('] as IIngredient[];', start) + len('] as IIngredient[];')
    items = code[start:end]
    for fluid in ('hot_spring_water', 'sakura.hot_spring_water'):
        items = re.sub(r'^    <liquid:' + re.escape(fluid) + r'>,?\n', '', items, flags=re.M)
    code = code[:start] + items + code[end:]
    if 'val disabledLiquids as ILiquidStack[]' not in code:
        end = code.index('] as IIngredient[];', start) + len('] as IIngredient[];')
        code = code[:end] + '\n\nval disabledLiquids as ILiquidStack[] = [\n    <liquid:hot_spring_water>,\n    <liquid:sakura.hot_spring_water>\n];' + code[end:]
    loop_start, loop_end = code.index('for ingredient in disabledItems {'), code.index('for recipe in recipes.all {')
    loop = '''for ingredient in disabledItems {
    ItemStages.removeItemStage(ingredient);
    ItemStages.addItemStage("disabled", ingredient);
    ItemStages.setUnfamiliarName(LangUtil.translate("greedycraft.stage.disabled_item.name"), ingredient);
    for item in ingredient.items {
        RecipeUtil.remove(item);
        JEI.removeAndHide(item);
        item.addTooltip(game.localize("greedycraft.stage.disabled_item.tooltip"));
    }
}

for liquid in disabledLiquids {
    if (!isNull(liquid)) {
        JEI.hide(liquid);
    }
}

'''
    code = code[:loop_start] + loop + code[loop_end:]
    SCRIPT.write_text(code, encoding='utf-8', newline='\n')
    farm = FARM.read_text(encoding='utf-8-sig')
    FARM.write_text(re.sub(r'^\s*ic2:crop_res[^\n]*\n', '', farm, flags=re.M), encoding='utf-8', newline='\n')

def verify():
    code = SCRIPT.read_text(encoding='utf-8')
    # Strip comments so disabled virtual bucket examples cannot masquerade as live entries.
    active = re.sub(r'/\*.*?\*/|//[^\n]*', '', code, flags=re.S)
    items = active.split('val disabledItems as IIngredient[] = [', 1)[1].split('] as IIngredient[];', 1)[0]
    liquids = active.split('val disabledLiquids as ILiquidStack[] = [', 1)[1].split('];', 1)[0]
    entries = re.findall(r'<([^>]+)>', items)
    assert entries and all(not entry.startswith('liquid:') for entry in entries)
    assert re.findall(r'<([^>]+)>', liquids) == ['liquid:hot_spring_water', 'liquid:sakura.hot_spring_water']
    assert 'ingredient as ILiquidStack' not in active and 'instanceof ILiquidStack' not in active
    assert 'if (!isNull(liquid))' in active and 'JEI.hide(liquid);' in active
    assert not any('ic2:crop_res' in p.read_text(encoding='utf-8') for p in FARM.parent.rglob('*.cfg'))
    for path in (SCRIPT, FARM):
        assert not path.read_bytes().startswith(b'\xef\xbb\xbf'); path.read_bytes().decode('utf-8')
    print('PASS: all', len(entries), 'item/block entries separated from 2 native liquid entries; null guard; absent IC2 fertilizer removed; UTF-8 no BOM')
    return {'item_block_entries': len(entries), 'liquid_entries': 2, 'removed_missing_fertilizer_entries': 1}

if __name__ == '__main__':
    apply(); verify()
