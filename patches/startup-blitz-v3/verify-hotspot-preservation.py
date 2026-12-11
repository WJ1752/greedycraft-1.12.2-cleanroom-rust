"""One existing recipe equivalence suite; window gate is tested separately."""
from pathlib import Path
import ast
import os
import struct
import subprocess
from zipfile import ZipFile
ROOT = Path(__file__).resolve().parents[2]
HERE = Path(__file__).resolve().parent
WORK = HERE / '.work'
def candidate(jar):
    staged = WORK / ('hotspot-after-' + jar)
    return staged if staged.exists() else ROOT / 'instance/game/mods' / jar
JDK = Path('C:/Users/HP/AppData/Roaming/sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin')
source = ast.parse((ROOT / 'patches/startup-blitz-v2/build.py').read_text())
function = next(n for n in source.body if isinstance(n, ast.FunctionDef) and n.name == 'method_bytes')
scope = {'struct': struct}; exec(compile(ast.Module(body=[function], type_ignores=[]), '<existing method parser>', 'exec'), scope)
for jar, changed in [('TConstruct-1.12.2-2.13.0.183.jar', 'gc112$pumpWindow'),
                     ('astralsorcery-1.12.2-1.10.27.jar', 'avg')]:
    with ZipFile(WORK / ('hotspot-before-' + jar)) as old, ZipFile(candidate(jar)) as new:
        for entry in old.namelist():
            if old.read(entry) == new.read(entry): continue
            a, b = scope['method_bytes'](old.read(entry)), scope['method_bytes'](new.read(entry))
            for key, data in a.items():
                if key[0] != changed: assert b[key] == data, (entry, key)
            print('PASS all unrelated method_info bytes identical:', entry)
lib = ROOT / 'instance/libraries'
cp = [WORK / 'recipe-tests', ROOT / 'patches/startup-blitz-v2/.build/tests',
      ROOT / 'instance/game/mods/Mantle-1.12-1.3.3.55.jar',
      ROOT / 'instance/game/mods/TConstruct-1.12.2-2.13.0.183.jar']
cp += list((lib / 'org/ow2/asm').glob('*/*/*.jar'))
cp += [lib / 'com/google/guava/guava/21.0/guava-21.0.jar',
       lib / 'org/apache/logging/log4j/log4j-api/2.8.1/log4j-api-2.8.1.jar',
       lib / 'org/apache/commons/commons-lang3/3.5/commons-lang3-3.5.jar']
test = (ROOT / 'patches/tconstruct-melting/tests/MeltingDifferentialTest.java').read_text()
needle = '"ingredientMatches", "lambda$registerRecipeOredictMelting$0", "gc112$pumpWindow"'
assert needle in test
test = test.replace(needle, '"ingredientMatches", "lambda$registerRecipeOredictMelting$0"')
test = test.replace('original control flow/lambda/ingredientMatches/pump preserved', 'original recipe control flow/lambda/ingredientMatches preserved; pump tested separately')
p = WORK / 'MeltingDifferentialTest.java'; p.write_text(test)
classpath = os.pathsep.join(map(str, cp))
subprocess.run([str(JDK / 'javac.exe'), '--release', '8', '-cp', classpath, '-d', cp[0], p], check=True)
r = subprocess.run([str(JDK / 'java.exe'), '-Xverify:all', '-ea', '-cp', classpath, 'MeltingDifferentialTest',
                    ROOT / 'instance/tmp/w1-2/TConstruct-original.jar',
                    candidate('TConstruct-1.12.2-2.13.0.183.jar'),
                    WORK / 'hotspot-before-TConstruct-1.12.2-2.13.0.183.jar'], capture_output=True)
text = (r.stdout + r.stderr).decode('utf-8', errors='replace')
(HERE / 'hotspot-melting-differential.txt').write_text(text)
print(text); r.check_returncode()
