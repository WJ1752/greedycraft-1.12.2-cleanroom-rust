from pathlib import Path
import subprocess
import sys
from zipfile import ZipFile
HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
JDK = Path('C:/Users/HP/AppData/Roaming/sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin')
jar = ROOT / sys.argv[1]
names = sys.argv[2:]
if names == ['chisel']:
    with ZipFile(jar) as z:
        names = [n[:-6].replace('/', '.') for n in z.namelist() if n.endswith('.class') and (('Features$' in n and b'addRecipes' in z.read(n)) or 'ChiselRecipe.class' in n or 'OreDictionaryUtil.class' in n)]
r = subprocess.run([str(JDK / 'javap.exe'), '-cp', str(jar), '-c', '-p', *names], capture_output=True)
text = (r.stdout + r.stderr).decode('utf-8', errors='replace').replace('\r\n', '\n')
out = HERE / '.work' / (jar.stem + '-additional.txt')
out.write_text(text, encoding='utf-8')
print(out, len(text))
