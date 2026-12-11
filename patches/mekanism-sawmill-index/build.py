"""Java 8 runtime patch, one differential/benchmark run, then guarded JAR replacement."""
from pathlib import Path
import argparse, hashlib, json, os, shutil, subprocess, time, zipfile

ROOT = Path(__file__).resolve().parents[2]
HERE = Path(__file__).resolve().parent
WORK = HERE / 'work' / 'wave3'
JDK = Path(os.environ['APPDATA']) / 'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin'
JAR = ROOT / 'instance/game/mods/Mekanism-1.12.2-9.8.3.390.jar'
CLEANROOM = ROOT / 'instance/libraries/com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar'
ASM = [ROOT / ('instance/libraries/org/ow2/asm/' + n + '/9.10.1/' + n + '-9.10.1.jar') for n in ['asm', 'asm-tree', 'asm-analysis']]
OWNER = 'mekanism/common/integration/OreDictManager'
HELPER = 'mekanism/common/integration/SawmillRecipeIndex'

def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

def run(tool, args):
    result = subprocess.run([str(JDK / (tool + '.exe'))] + list(map(str, args)), cwd=ROOT,
                            capture_output=True, text=True, encoding='utf-8', errors='replace')
    if result.stdout and tool != 'javap': print(result.stdout, end='')
    if result.returncode: raise RuntimeError(result.stderr)
    return result.stdout

def source(name, text):
    path = WORK / 'fixtures' / (name.replace('.', '/') + '.java')
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding='utf-8')
    return path

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--baseline', type=Path, help='saved current Wave 2 baseline for reproducible verify-only runs')
    parser.add_argument('--verify-only', action='store_true')
    args = parser.parse_args()
    started = time.perf_counter()
    WORK.mkdir(parents=True, exist_ok=True)
    baseline = args.baseline.resolve() if args.baseline else WORK / 'Mekanism.before.jar'
    current_hash = digest(JAR)
    if not args.baseline:
        # Never source the patch from git, an earlier wave, or an old backup.
        if baseline.exists() and digest(baseline) != current_hash:
            raise RuntimeError('Saved baseline differs from installed JAR; use --baseline ... --verify-only to reproduce')
        if not baseline.exists(): shutil.copy2(JAR, baseline)
    elif not args.verify_only:
        raise RuntimeError('--baseline is only accepted with --verify-only')
    before_hash = digest(baseline)
    fixtures = []
    fixture_sources = {
        'net.minecraft.util.NonNullList': 'package net.minecraft.util; public class NonNullList<T> extends java.util.ArrayList<T> {}',
        'net.minecraft.world.World': 'package net.minecraft.world; public class World { public boolean custom; }',
        'net.minecraft.item.Item': 'package net.minecraft.item; public class Item { public final int id; public Item(int id) {this.id=id;} }',
        'net.minecraft.item.ItemStack': '''package net.minecraft.item;
public class ItemStack {
    public static final ItemStack field_190927_a = new ItemStack(null, 0, 0);
    public final Item item; public final int meta, count;
    public ItemStack(Item item, int meta) {this(item, meta, 1);}
    public ItemStack(Item item, int meta, int count) {this.item=item;this.meta=meta;this.count=count;}
    public Item func_77973_b() {return item;} public boolean func_190926_b() {return item==null || count<=0;}
}''',
        'net.minecraft.inventory.InventoryCrafting': '''package net.minecraft.inventory;
import net.minecraft.item.ItemStack;
public class InventoryCrafting {
    public final ItemStack[] slots = new ItemStack[9];
    public InventoryCrafting() {java.util.Arrays.fill(slots, ItemStack.field_190927_a);}
    public ItemStack func_70301_a(int slot) {return slots[slot];}
}''',
        'net.minecraft.item.crafting.Ingredient': '''package net.minecraft.item.crafting;
import net.minecraft.item.ItemStack;
public class Ingredient {
    public static final Ingredient field_193370_a = new Ingredient();
    protected final ItemStack[] stacks;
    public Ingredient(ItemStack... stacks) {this.stacks=stacks;}
    public ItemStack[] func_193365_a() {return stacks;}
    public boolean apply(ItemStack stack) {
        if (this==field_193370_a) return stack.func_190926_b();
        if (stack.func_190926_b()) return false;
        for (ItemStack s:stacks) if(!s.func_190926_b() && s.item==stack.item && (s.meta==32767 || s.meta==stack.meta)) return true;
        return false;
    }
}''',
        'net.minecraftforge.oredict.OreIngredient': '''package net.minecraftforge.oredict;
import java.util.*; import net.minecraft.item.*; import net.minecraft.item.crafting.Ingredient;
public class OreIngredient extends Ingredient {
    private final List<ItemStack> ores;
    public OreIngredient(List<ItemStack> ores) {this.ores=ores;}
    public ItemStack[] func_193365_a() {return ores.toArray(new ItemStack[ores.size()]);}
    public boolean apply(ItemStack stack) {
        if(stack.func_190926_b())return false;
        for(ItemStack ore:ores) if(!ore.func_190926_b() && ore.item==stack.item && (ore.meta==32767 || ore.meta==stack.meta))return true;
        return false;
    }
}''',
        'net.minecraft.item.crafting.IRecipe': '''package net.minecraft.item.crafting;
import net.minecraft.util.NonNullList; import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.world.World; import net.minecraft.item.ItemStack;
public interface IRecipe {
    NonNullList<Ingredient> func_192400_c(); boolean func_77569_a(InventoryCrafting i, World w);
    ItemStack func_77571_b(); ItemStack func_77572_b(InventoryCrafting i);
}''',
        'net.minecraft.item.crafting.BaseRecipe': '''package net.minecraft.item.crafting;
import java.util.*; import net.minecraft.util.NonNullList; import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.world.World; import net.minecraft.item.*;
public class BaseRecipe implements IRecipe {
    protected final NonNullList<Ingredient> ingredients=new NonNullList<Ingredient>();
    protected final ItemStack output; private final boolean shaped;
    public BaseRecipe(List<Ingredient> a,int out,boolean shaped){ingredients.addAll(a);output=new ItemStack(new Item(out),0);this.shaped=shaped;}
    public NonNullList<Ingredient> func_192400_c(){return ingredients;}
    public ItemStack func_77571_b(){return output;}
    public ItemStack func_77572_b(InventoryCrafting i){throw new AssertionError("Mekanism uses getRecipeOutput, not getCraftingResult");}
    public boolean func_77569_a(InventoryCrafting inv,World world){
        if(shaped){
            if(ingredients.size()>9)return false;
            for(int i=0;i<ingredients.size();i++)if(!ingredients.get(i).apply(inv.slots[i]))return false;
            for(int i=ingredients.size();i<9;i++)if(!inv.slots[i].func_190926_b())return false;
            return true;
        }
        List<Ingredient> remaining=new ArrayList<Ingredient>();
        for(Ingredient ingredient:ingredients)if(ingredient!=Ingredient.field_193370_a)remaining.add(ingredient);
        for(ItemStack stack:inv.slots)if(!stack.func_190926_b()){
            boolean found=false;
            for(int i=0;i<remaining.size();i++)if(remaining.get(i).apply(stack)){remaining.remove(i);found=true;break;}
            if(!found)return false;
        }
        return remaining.isEmpty();
    }
}'''
    }
    for name, text in fixture_sources.items(): fixtures.append(source(name, text))
    for name in ['net.minecraft.item.crafting.ShapedRecipes', 'net.minecraft.item.crafting.ShapelessRecipes',
                 'net.minecraftforge.oredict.ShapedOreRecipe', 'net.minecraftforge.oredict.ShapelessOreRecipe']:
        pkg, simple = name.rsplit('.', 1)
        shaped = 'false' if 'Shapeless' in simple else 'true'
        fixtures.append(source(name, 'package %s; public class %s extends net.minecraft.item.crafting.BaseRecipe { public %s(java.util.List<net.minecraft.item.crafting.Ingredient> a,int out){super(a,out,%s);} }' % (pkg,simple,simple,shaped)))
    api, runtime, patcher = (WORK / n for n in ['api', 'runtime', 'patcher'])
    for path in [api, runtime, patcher]: path.mkdir(exist_ok=True)
    run('javac', ['--release', '8', '-d', api] + fixtures)
    run('javac', ['--release', '8', '-cp', api, '-d', runtime, HERE / 'SawmillRecipeIndex.java'])
    asm_cp = ';'.join(map(str, ASM))
    run('javac', ['-cp', asm_cp, '-d', patcher, ROOT / 'patches/JeiFoamPatchIO.java', HERE / 'PatchMekanismSawmill.java'])
    run('java', ['-cp', str(patcher) + ';' + asm_cp, 'PatchMekanismSawmill', baseline, runtime, api])
    test_cp = str(api) + ';' + str(runtime)
    run('javac', ['--release', '8', '-cp', test_cp, '-d', api, HERE / 'DifferentialTest.java'])
    for label, jar, types in [
        ('Wave3.before', baseline, ['mekanism.common.integration.OreDictManager', 'mekanism.common.integration.SawmillRecipeIndex']),
        ('Wave3.oreingredient', CLEANROOM, ['net.minecraftforge.oredict.OreIngredient']),
        ('Wave3.after', runtime, ['mekanism.common.integration.OreDictManager', 'mekanism.common.integration.SawmillRecipeIndex'])]:
        inspection = run('javap', ['-classpath', jar, '-c', '-p'] + types)
        (HERE / (label + '.javap.txt')).write_text(inspection, encoding='utf-8')
    # Confirm all newly used SRG methods against this installation's mappings.
    with zipfile.ZipFile(CLEANROOM) as jar:
        mappings = jar.read('deobf_data-1.12.2.tsrg').decode()
    for mapping in ['a ()[Laip; func_193365_a', 'c ()Lain; func_77973_b', 'a (I)Laip; func_70301_a']:
        assert mapping in mappings, mapping
    output = run('java', ['-Xverify:all', '-Xms128m', '-Xmx512m', '-cp', test_cp, 'DifferentialTest'])
    result = json.loads(output.strip().splitlines()[-1])
    assert result['mismatches'] == 0
    (HERE / 'results.json').write_text(json.dumps(result, indent=2) + '\n', encoding='utf-8')
    (HERE / 'results.txt').write_text(output, encoding='utf-8')
    updates = {name + '.class': (runtime / (name + '.class')).read_bytes() for name in [OWNER, HELPER]}
    assert all(int.from_bytes(data[6:8], 'big') == 52 for data in updates.values())
    temporary = WORK / 'Mekanism.verified.jar'
    with zipfile.ZipFile(baseline) as old, zipfile.ZipFile(temporary, 'w') as new:
        assert not any(n.upper().endswith(('.SF', '.RSA', '.DSA', '.EC')) and n.upper().startswith('META-INF/') for n in old.namelist())
        for entry in old.infolist(): new.writestr(entry, updates.get(entry.filename, old.read(entry.filename)))
    with zipfile.ZipFile(baseline) as old, zipfile.ZipFile(temporary) as new:
        assert old.namelist() == new.namelist(), 'entry set/order changed'
        changed = [name for name in old.namelist() if old.read(name) != new.read(name)]
        assert sorted(changed) == sorted(updates), changed
        preserved = len(old.namelist()) - len(changed)
        # All unrelated payloads, including PullScan's previously patched tile classes, are exact.
        hashes = {name: hashlib.sha256(old.read(name)).hexdigest() for name in old.namelist() if name not in updates}
        assert all(hashlib.sha256(new.read(name)).hexdigest() == value for name, value in hashes.items())
    assert digest(JAR) == current_hash, 'Installed JAR changed while verifying; refusing overwrite'
    report = dict(baseline_sha256=before_hash, jar_sha256=digest(temporary), changed_entries=sorted(updates),
                  preserved_entries=preserved, all_other_entry_payloads_identical=True, runtime_class_major=52,
                  basic_verifier='passed for all emitted methods', jvm_verify_all='passed for fixture-loaded helper',
                  api_fixtures_only=True, applied=not args.verify_only, minecraft_launched=False,
                  benchmark_wave2='actual installed helper bytecode renamed only for side-by-side loading',
                  runtime_srg_mapping_checked=True, elapsed_seconds=round(time.perf_counter()-started, 3))
    if not args.verify_only: os.replace(temporary, JAR)
    (HERE / 'verification.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    print(json.dumps(report, indent=2))

if __name__ == '__main__': main()
