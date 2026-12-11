from pathlib import Path
import hashlib, json, os, subprocess, zipfile
HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
WORK = HERE / '.work'
WORK.mkdir(exist_ok=True)
JDK = Path(os.environ['APPDATA']) / 'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin'
signed = sorted(p for p in (ROOT / 'instance').rglob('*.jar') if p.name.startswith(('InventoryTweaks-', 'EnderCore-', 'HammerLib-', 'AbyssalCraft-')))
manifest = {str(p.relative_to(ROOT)).replace('\\', '/'): hashlib.sha256(p.read_bytes()).hexdigest() for p in signed}
baseline = HERE / 'signed-before.json'
if not baseline.exists():
    baseline.write_text(json.dumps(manifest, indent=2) + '\n', encoding='utf-8')
cleanroom = ROOT / 'instance/libraries/com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar'
classes = [('invtweaks.forge.asm.ContainerTransformer', next(p for p in signed if p.name.startswith('InventoryTweaks-'))), ('com.enderio.core.common.transform.SimpleMixinPatcher', next(p for p in signed if p.name.endswith('-core.jar'))), ('net.minecraftforge.fml.common.asm.ASMTransformerWrapper$TransformerWrapper', cleanroom)]
for name, jar in classes:
    result = subprocess.run([str(JDK / 'javap.exe'), '-classpath', str(jar), '-c', '-p', name], capture_output=True, text=True, encoding='utf-8', errors='replace', check=True)
    (HERE / (name.rsplit('.', 1)[-1] + '.javap.txt')).write_text(result.stdout, encoding='utf-8')
    print(name, jar.relative_to(ROOT))
for p in (ROOT / 'instance').rglob('*.jar'):
    if p.name == '1.12.2.jar' or p.name.startswith(('launchwrapper-', 'guava-', 'log4j-', 'commons-lang3-', 'jsr305-')):
        print(p.relative_to(ROOT))
print('signed_jars', len(signed))
