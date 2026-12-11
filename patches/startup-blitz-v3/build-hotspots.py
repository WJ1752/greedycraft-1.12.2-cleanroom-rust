"""Build, verify, benchmark and install two bounded edits; never launch the game."""
from pathlib import Path
import hashlib
import importlib.util
import json
import os
import shutil
import struct
import subprocess
import sys
sys.dont_write_bytecode = True
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
WORK = HERE / '.work'
JDK = Path('C:/Users/HP/AppData/Roaming/sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin')
MODS = ROOT / 'instance/game/mods'
ASM = sorted((ROOT / 'instance/libraries/org/ow2/asm').glob('*/*/*.jar'))
TINKER = 'TConstruct-1.12.2-2.13.0.183.jar'
ASTRAL = 'astralsorcery-1.12.2-1.10.27.jar'
ENTRIES = {TINKER: ('slimeknights/tconstruct/smeltery/TinkerSmeltery', 'gc112$pumpWindow'),
           ASTRAL: ('hellfirepvp/astralsorcery/client/util/image/MMCQ$VBox', 'avg')}

def sha(p): return hashlib.sha256(p.read_bytes()).hexdigest()
def cp(paths): return os.pathsep.join(map(str, paths))
def run(tool, args):
    r = subprocess.run([str(JDK / (tool + '.exe')), *map(str, args)], capture_output=True)
    text = (r.stdout + r.stderr).decode('utf-8', errors='replace')
    print(text, end='', flush=True)
    r.check_returncode()
    return text

def main():
    WORK.mkdir(exist_ok=True)
    verification = HERE / 'hotspot-verification.json'
    if verification.exists():
        previous = json.loads(verification.read_text())
        if all(sha(MODS / n) == v['patched_sha256'] for n, v in previous.items()):
            if WORK.exists(): shutil.rmtree(WORK)
            print('Verified artifacts are already installed; no rebuild or test repetition needed.')
            print(json.dumps(previous, indent=2)); return
    assert sha(MODS / TINKER) == 'e1fca9a40e5979df9f1f667212570e38c470fd9de7f34b31e31ef826dc7ac39a', 'Unexpected TConstruct baseline'
    classes = WORK / 'hotspot-classes'; classes.mkdir(exist_ok=True)
    fixtures = WORK / 'pump-fixtures'
    sources = {
        'net/minecraftforge/fml/relauncher/Side.java': 'package net.minecraftforge.fml.relauncher; public class Side { public boolean isClient(){return true;} }',
        'net/minecraftforge/fml/common/FMLCommonHandler.java': 'package net.minecraftforge.fml.common; public class FMLCommonHandler { static final FMLCommonHandler I=new FMLCommonHandler(); public static FMLCommonHandler instance(){return I;} public net.minecraftforge.fml.relauncher.Side getSide(){return new net.minecraftforge.fml.relauncher.Side();} }',
        'net/minecraftforge/fml/client/FMLClientHandler.java': 'package net.minecraftforge.fml.client; public class FMLClientHandler { public static int calls; static final FMLClientHandler I=new FMLClientHandler(); public static FMLClientHandler instance(){return I;} public void processWindowMessages(){calls++;} }',
    }
    generated = []
    for name, text in sources.items():
        p = fixtures / name; p.parent.mkdir(parents=True, exist_ok=True); p.write_text(text); generated.append(p)
    run('javac', ['--release', '8', '-cp', cp(ASM), '-d', classes, HERE / 'PatchHotspots.java',
                  HERE / 'HotspotTest.java', ROOT / 'patches/startup-blitz-v2/tests/VerifyOverlay.java', *generated])
    assert all(struct.unpack_from('>H', p.read_bytes(), 6)[0] == 52 for p in classes.rglob('*.class'))
    spec = importlib.util.spec_from_file_location('raw_jar', ROOT / 'patches/foamfix-dedup-presize/raw_jar.py')
    raw = importlib.util.module_from_spec(spec); spec.loader.exec_module(raw)
    reports = {}
    for jarname, (name, method) in ENTRIES.items():
        installed = MODS / jarname
        baseline = WORK / ('hotspot-before-' + jarname); baseline.write_bytes(installed.read_bytes())
        if jarname == TINKER:
            assert sha(baseline) == 'e1fca9a40e5979df9f1f667212570e38c470fd9de7f34b31e31ef826dc7ac39a', 'Concurrent/baseline change; use saved baseline for rebuilding'
        replacement = WORK / 'replacements' / (name + '.class')
        run('java', ['-Xverify:all', '-cp', cp([classes, *ASM]), 'PatchHotspots', baseline, name, replacement])
        raw.ENTRY = name + '.class'
        candidate = WORK / ('hotspot-after-' + jarname)
        audit = HERE / ('hotspot-' + jarname + '.json')
        sys.argv = ['raw_jar', str(baseline), str(replacement), str(candidate), str(audit)]
        raw.main()
        reports[jarname] = json.loads(audit.read_text())
        run('java', ['-Xverify:all', '-cp', cp([classes, *ASM]), 'VerifyOverlay', candidate, name + '.class'])
    result = run('java', ['-Xverify:all', '-ea', '-cp', cp([classes, *ASM]), 'HotspotTest',
                        WORK / ('hotspot-before-' + ASTRAL), WORK / ('hotspot-after-' + ASTRAL),
                        WORK / ('hotspot-before-' + TINKER), WORK / ('hotspot-after-' + TINKER)])
    (HERE / 'hotspot-test-results.txt').write_text(result, encoding='utf-8')
    subprocess.run([sys.executable, str(HERE / 'verify-hotspot-preservation.py')], check=True)
    # Protect against simultaneous writers; install only tested bytes atop the verified baseline.
    for name, report in reports.items():
        assert sha(MODS / name) == report['baseline_sha256'], 'Concurrent installed JAR modification'
        candidate = WORK / ('hotspot-after-' + name)
        assert sha(candidate) == report['patched_sha256']
    for name, report in reports.items():
        (MODS / name).write_bytes((WORK / ('hotspot-after-' + name)).read_bytes())
        assert sha(MODS / name) == report['patched_sha256']
        report['installed'] = True
    verification.write_text(json.dumps(reports, indent=2) + '\n')
    for name in reports:
        (WORK / ('hotspot-before-' + name)).unlink()
        (WORK / ('hotspot-after-' + name)).unlink()
    shutil.rmtree(WORK)
    print(json.dumps(reports, indent=2))

if __name__ == '__main__': main()
