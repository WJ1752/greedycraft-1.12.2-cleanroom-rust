"""Inspect actual TConstruct methods and decode Cleanroom's Ingredient patch without launching Minecraft."""
import hashlib
import io
import os
from pathlib import Path
import subprocess
import tempfile
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[2]
JDK = Path(os.environ['APPDATA']) / (
    'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin')
TC = ROOT / 'instance/game/mods/TConstruct-1.12.2-2.13.0.183.jar'
MANTLE = ROOT / 'instance/game/mods/Mantle-1.12-1.3.3.55.jar'
MC = ROOT / 'instance/versions/1.12.2/1.12.2.jar'
CLEANROOM = ROOT / 'instance/libraries/com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar'


def javap(jar, *classes):
    subprocess.run([str(JDK / 'javap.exe'), '-c', '-p', '-classpath', str(jar), *classes], check=True)


def main():
    javap(TC, 'slimeknights.tconstruct.smeltery.TinkerSmeltery',
          'slimeknights.tconstruct.library.smeltery.MeltingRecipe')
    javap(MANTLE, 'slimeknights.mantle.util.RecipeMatch$Item',
          'slimeknights.mantle.util.RecipeMatch$Oredict',
          'slimeknights.mantle.util.RecipeMatch$ItemCombination',
          'slimeknights.mantle.util.RecipeMatchRegistry')
    javap(CLEANROOM, 'net.minecraftforge.oredict.OreIngredient')
    with ZipFile(MC) as jar:
        original = jar.read('akq.class')
    with ZipFile(CLEANROOM) as jar, ZipFile(io.BytesIO(jar.read('binpatches.zip'))) as patches:
        patch = patches.read('binpatch/client/akq.class.binpatch')
    assert hashlib.sha256(original).digest() == patch[:32], 'Ingredient baseline mismatch'
    temp = Path(__file__).resolve().parent / 'build'
    temp.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='inspect-ingredient-', dir=temp) as folder:
        work = Path(folder)
        (work / 'original.class').write_bytes(original)
        (work / 'delta').write_bytes(patch[32:])
        source = work / 'InspectIngredient.java'
        source.write_text('''import java.nio.file.*;
public final class InspectIngredient {
    public static void main(String[] args) throws Exception {
        java.lang.reflect.Method decode = Class.forName("com.cleanroommc.util.patch.BinDelta")
            .getDeclaredMethod("decode", byte[].class, byte[].class);
        decode.setAccessible(true);
        byte[] bytes = (byte[]) decode.invoke(null, Files.readAllBytes(Paths.get(args[0])),
            Files.readAllBytes(Paths.get(args[1])));
        Files.write(Paths.get(args[2]), bytes);
    }
}
''', encoding='utf-8')
        subprocess.run([str(JDK / 'javac.exe'), '--release', '8', '-d', str(work), str(source)], check=True)
        subprocess.run([str(JDK / 'java.exe'), '--class-path', os.pathsep.join(map(str, [work, CLEANROOM])),
                        'InspectIngredient',
                        str(work / 'original.class'), str(work / 'delta'), str(work / 'akq.class')], check=True)
        subprocess.run([str(JDK / 'javap.exe'), '-c', '-p', str(work / 'akq.class')], check=True)


if __name__ == '__main__':
    main()
