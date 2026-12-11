"""Build, offline-verify and optionally install JEI startup v2 on the current patched JAR."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
BUILD = HERE / 'build'
JAR = ROOT / 'instance/game/mods/jei_1.12.2-4.16.1.302.jar'
JDK = Path(os.environ['APPDATA']) / 'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin'
OUTPUT = []
CHANGED = {
    'mezz/jei/runtime/SubtypeRegistry.class',
    'mezz/jei/plugins/vanilla/ingredients/item/ItemStackListFactory.class',
    'mezz/jei/plugins/vanilla/crafting/CraftingRecipeChecker$CraftingRecipeValidator.class',
    'mezz/jei/ingredients/IngredientRegistry.class',
    'mezz/jei/ingredients/IngredientInformation.class',
    'mezz/jei/ingredients/IngredientListElement.class',
    'mezz/jei/recipes/RecipeMap.class',
}
ADDED = {'mezz/jei/recipes/RecipeIndexHelpers.class', 'mezz/jei/ingredients/StartupTextHelpers.class'}

FIXTURES = {
    'net/minecraft/util/text/TextFormatting.java': '''package net.minecraft.util.text;
public final class TextFormatting {
 private static final java.util.regex.Pattern PATTERN = java.util.regex.Pattern.compile("(?i)\u00a7[0-9A-FK-OR]");
 public static String func_110646_a(String value) { return value == null ? null : PATTERN.matcher(value).replaceAll(""); }
}''',
    'net/minecraft/item/Item.java': '''package net.minecraft.item;
public class Item {
 public static Item func_150898_a(net.minecraft.block.Block block) { return block.item; }
 public net.minecraft.creativetab.CreativeTabs[] getCreativeTabs() { return new net.minecraft.creativetab.CreativeTabs[] {new net.minecraft.creativetab.CreativeTabs()}; }
}''',
    'net/minecraft/item/ItemStack.java': '''package net.minecraft.item;
public class ItemStack {
 private final Item item; private final boolean empty;
 public ItemStack(Item item) { this(item, false); }
 public ItemStack(Item item, boolean empty) { this.item = item; this.empty = empty; }
 public boolean func_190926_b() { return empty; }
 public Item func_77973_b() { return item; }
 public int func_77960_j() { return 0; }
}''',
    'net/minecraft/util/NonNullList.java': '''package net.minecraft.util;
public class NonNullList<E> extends java.util.ArrayList<E> {
 public static <E> NonNullList<E> func_191196_a() { return new NonNullList<E>(); }
}''',
    'net/minecraft/creativetab/CreativeTabs.java': '''package net.minecraft.creativetab;
public class CreativeTabs {
 public static final CreativeTabs[] field_78032_a = new CreativeTabs[0];
 public static final CreativeTabs field_192395_m = new CreativeTabs();
 public void func_78018_a(net.minecraft.util.NonNullList<net.minecraft.item.ItemStack> values) { }
}''',
    'net/minecraft/block/Block.java': '''package net.minecraft.block;
public class Block {
 public final net.minecraft.item.Item item = new net.minecraft.item.Item();
 public void func_149666_a(net.minecraft.creativetab.CreativeTabs tab, net.minecraft.util.NonNullList<net.minecraft.item.ItemStack> values) {
  for (int i = 0; i < 16; i++) values.add(new net.minecraft.item.ItemStack(item, true));
  values.add(new net.minecraft.item.ItemStack(item));
 }
 public String toString() { return "Block{cfm:curtains_open}"; }
}''',
    'net/minecraft/init/Items.java': '''package net.minecraft.init;
public class Items { public static final net.minecraft.item.Item field_190931_a = new net.minecraft.item.Item(); }''',
    'net/minecraft/client/Minecraft.java': 'package net.minecraft.client; public class Minecraft { }',
    'net/minecraft/client/util/ITooltipFlag.java': '''package net.minecraft.client.util;
public interface ITooltipFlag { enum TooltipFlags implements ITooltipFlag { NORMAL, ADVANCED } }''',
    'net/minecraftforge/registries/IForgeRegistry.java': 'package net.minecraftforge.registries; public interface IForgeRegistry<T> extends Iterable<T> { }',
    'net/minecraftforge/fml/common/registry/ForgeRegistries.java': '''package net.minecraftforge.fml.common.registry;
public final class ForgeRegistries {
 public static final net.minecraftforge.registries.IForgeRegistry<net.minecraft.block.Block> BLOCKS = () -> java.util.Collections.<net.minecraft.block.Block>emptyList().iterator();
 public static final net.minecraftforge.registries.IForgeRegistry<net.minecraft.item.Item> ITEMS = () -> java.util.Collections.<net.minecraft.item.Item>emptyList().iterator();
}''',
    'mezz/jei/util/ErrorUtil.java': '''package mezz.jei.util;
public final class ErrorUtil {
 public static <T> T checkNotNull(T value, String name) { if (value == null) throw new NullPointerException(name); return value; }
 public static void checkNotEmpty(net.minecraft.item.ItemStack stack) { if (stack == null || stack.func_190926_b()) throw new IllegalArgumentException(); }
 public static String getItemStackInfo(net.minecraft.item.ItemStack stack) { return String.valueOf(stack); }
}''',
    'mezz/jei/util/Log.java': '''package mezz.jei.util;
public final class Log {
 public static int errors, debugs;
 private static final org.apache.logging.log4j.Logger LOGGER = (org.apache.logging.log4j.Logger) java.lang.reflect.Proxy.newProxyInstance(Log.class.getClassLoader(), new Class<?>[]{org.apache.logging.log4j.Logger.class}, (proxy, method, args) -> {
  if (method.getName().equals("error")) errors++;
  if (method.getName().equals("debug")) debugs++;
  if (method.getReturnType() == boolean.class) return false;
  if (method.getReturnType() == int.class) return 0;
  return null;
 });
 public static org.apache.logging.log4j.Logger get() { return LOGGER; }
}''',
    'mezz/jei/startup/StackHelper.java': '''package mezz.jei.startup;
public class StackHelper {
 public enum UidMode { FULL, NORMAL, WILDCARD }
 public String getUniqueIdentifierForStack(net.minecraft.item.ItemStack stack, UidMode mode) { return stack.toString(); }
 public void addSubtypesToList(java.util.List<net.minecraft.item.ItemStack> list, net.minecraft.item.Item item) { list.add(new net.minecraft.item.ItemStack(item)); }
}''',
}


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def run(tool, *args):
    command = [str(JDK / (tool + '.exe'))]
    if tool in ('javac', 'javap'):
        command += ['-J-Duser.language=en']
    result = subprocess.run(command + list(map(str, args)), cwd=ROOT, capture_output=True)
    output = (result.stdout + result.stderr).decode('utf-8', 'replace').replace('\r\n', '\n')
    print(output, end='', flush=True)
    OUTPUT.append(output)
    (HERE / 'test-results.txt').write_text(''.join(OUTPUT), encoding='utf-8')
    if result.returncode:
        raise RuntimeError(f'{tool} failed ({result.returncode})')
    return output


def cp(paths):
    return os.pathsep.join(map(str, paths))


def entries(path):
    with zipfile.ZipFile(path) as jar:
        assert len(jar.namelist()) == len(set(jar.namelist())), 'Duplicate JAR entries'
        return {info.filename: jar.read(info) for info in jar.infolist()}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apply', action='store_true')
    options = parser.parse_args()
    BUILD.mkdir(exist_ok=True)
    baseline = BUILD / 'baseline.jar'
    if not baseline.exists():
        shutil.copy2(JAR, baseline)
    before = entries(baseline)
    # Refuse to erase a separately installed edit to any of the classes owned by this patch.
    current = entries(JAR)
    for name in CHANGED:
        if current[name] != before[name]:
            report_path = HERE / 'verification.json'
            previous = json.loads(report_path.read_text(encoding='utf-8')) if report_path.exists() else {}
            assert digest(JAR) == previous.get('installed_sha256'), f'Target class drift: {name}'
    fixture_src = BUILD / 'fixture-src'
    fixture_classes = BUILD / 'fixture-classes'
    classes = BUILD / 'classes'
    tests = BUILD / 'test-classes'
    patched = BUILD / 'patched'
    for directory in (fixture_src, fixture_classes, classes, tests, patched):
        directory.mkdir(exist_ok=True)
    for name, text in FIXTURES.items():
        path = fixture_src / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding='utf-8')
    libs = [ROOT / 'instance/libraries/com/google/guava/guava/21.0/guava-21.0.jar',
            ROOT / 'instance/libraries/it/unimi/dsi/fastutil/8.5.18/fastutil-8.5.18.jar',
            ROOT / 'instance/game/mods/JustEnoughCharacters-1.12.0-3.5.0.jar',
            ROOT / 'instance/libraries/org/apache/logging/log4j/log4j-api/2.8.1/log4j-api-2.8.1.jar']
    asm = sorted((ROOT / 'instance/libraries/org/ow2/asm').rglob('*9.10.1.jar'))
    assert all(path.is_file() for path in libs) and len(asm) >= 3
    run('javac', '--release', '8', '-encoding', 'UTF-8', '-cp', cp([baseline] + libs),
        '-d', fixture_classes, *sorted(fixture_src.rglob('*.java')))
    run('javac', '--release', '8', '-encoding', 'UTF-8', '-cp', cp([fixture_classes, baseline] + libs),
        '-d', classes, HERE / 'RecipeIndexHelpers.java', HERE / 'StartupTextHelpers.java')
    run('javac', '-encoding', 'UTF-8', '-cp', cp([classes, baseline] + libs + asm), '-d', tests,
        ROOT / 'patches/JeiFoamPatchIO.java', *sorted(HERE.glob('Patch*.java')),
        HERE / 'tests/JeiStartupBytecodeTest.java')
    run('java', '-ea', '-cp', cp([tests, classes, baseline] + libs + asm), 'PatchJeiStartupV2', baseline, patched)
    replacements = {path.relative_to(patched).as_posix(): path.read_bytes()
                    for path in patched.rglob('*.class')}
    assert set(replacements) == CHANGED
    for name in ADDED:
        replacements[name] = (classes / name).read_bytes()
    assert all(int.from_bytes(data[6:8], 'big') == 52 for data in replacements.values())
    candidate = BUILD / 'JEI.candidate.jar'
    with zipfile.ZipFile(JAR) as source, zipfile.ZipFile(candidate, 'w') as target:
        for info in source.infolist():
            target.writestr(info, replacements.get(info.filename, current[info.filename]))
        for name in sorted(ADDED - current.keys()):
            target.writestr(name, replacements[name], compress_type=zipfile.ZIP_DEFLATED)
    after = entries(candidate)
    changed = sorted(name for name in before if before[name] != after[name])
    assert set(changed) == CHANGED
    assert set(after) - set(current) <= ADDED
    for name in current:
        assert name in CHANGED | ADDED or after[name] == current[name], name
    protected = sorted(name for name in current if name.startswith(('mezz/jei/suffixtree/',
        'mezz/jei/ingredients/ParallelSearchIndex')) or name in {
            'mezz/jei/startup/ProxyCommonClient.class', 'mezz/jei/ingredients/IngredientFilter.class',
            'mezz/jei/startup/StackHelper.class', 'mezz/jei/startup/JeiStarter.class'})
    assert protected and all(current[name] == after[name] for name in protected)
    run('java', '-ea', '-cp', cp([tests, baseline] + libs + asm), 'JeiStartupBytecodeTest',
        baseline, patched, tests)
    run('javac', '--release', '8', '-encoding', 'UTF-8',
        '-cp', cp([fixture_classes, classes, baseline] + libs), '-d', tests, HERE / 'tests/JeiStartupTest.java')
    runtime = [tests, fixture_classes]
    base_output = run('java', '-Xmx1G', '-ea', '-cp', cp(runtime + [baseline, classes] + libs), 'JeiStartupTest', 'false')
    new_output = run('java', '-Xmx1G', '-ea', '-cp', cp(runtime + [candidate] + libs), 'JeiStartupTest', 'true')
    snapshot = r'PARITY recipeSnapshot=([0-9a-f]{64})'
    assert re.search(snapshot, base_output).group(1) == re.search(snapshot, new_output).group(1)
    # Existing parallel-search harness operates on actual GST and actual FakeTree/PinyinTree.
    parallel = ROOT / 'patches/jei-parallel-search'
    run('javac', '--release', '8', '-encoding', 'UTF-8', '-cp', cp([candidate] + libs), '-d', tests,
        parallel / 'ParallelSearchTest.java', parallel / 'tests/IFMLLoadingPlugin.java')
    run('java', '-Xmx2G', '-ea', '-cp', cp([tests, candidate] + libs), 'mezz.jei.ingredients.ParallelSearchTest')
    run('javac', '-encoding', 'UTF-8', '-cp', cp([tests, candidate] + libs + asm), '-d', tests,
        parallel / 'JeiCompatibilityTest.java')
    filter_file = BUILD / 'IngredientFilter.class'
    filter_file.write_bytes(after['mezz/jei/ingredients/IngredientFilter.class'])
    run('java', '-ea', '-cp', cp([tests, candidate] + libs + asm), 'JeiCompatibilityTest',
        parallel / 'build/original.jar', filter_file)
    result = {
        'baseline_sha256': digest(baseline), 'candidate_sha256': digest(candidate),
        'changed_entries': changed, 'added_entries': sorted(ADDED),
        'unchanged_baseline_entries': len(before) - len(CHANGED),
        'protected_entries': protected, 'runtime_class_major': 52,
        'recipe_snapshot_sha256': re.search(snapshot, new_output).group(1),
        'tests_passed': True, 'retained_new_cache_fields': 0,
        'startup_timing_measured': False, 'live_6gb_rss_measured': False,
    }
    if options.apply:
        # The live file is replaced only once every offline check has passed.
        assert entries(JAR) == current, 'Live JEI changed while tests ran'
        os.replace(candidate, JAR)
        result['installed_sha256'] = digest(JAR)
        assert result['installed_sha256'] == result['candidate_sha256']
        print('PASS installed JEI SHA256=' + result['installed_sha256'], flush=True)
    (HERE / 'verification.json').write_text(json.dumps(result, indent=2) + '\n', encoding='utf-8')
    message = f"PASS integrity unchanged={len(before) - len(CHANGED)} protected={len(protected)} added=2 release=8"
    print(message, flush=True)
    OUTPUT.append(message + '\n')
    (HERE / 'test-results.txt').write_text(''.join(OUTPUT), encoding='utf-8')


if __name__ == '__main__':
    main()
