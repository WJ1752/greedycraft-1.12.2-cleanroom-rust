"""Capture the CURRENT working JAR and disassemble it with the installed JDK 25."""
from pathlib import Path
import hashlib
import json
import os
import shutil
import subprocess
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
WORK = HERE / '.work'
JAR = ROOT / 'instance/libraries/com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar'
JDK = Path(os.environ['APPDATA']) / 'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin'


def main():
    WORK.mkdir(exist_ok=True)
    baseline = WORK / 'cleanroom.before.jar'
    if not baseline.exists():
        shutil.copy2(JAR, baseline)
    version = subprocess.run([str(JDK / 'java.exe'), '-version'], capture_output=True, text=True)
    print(version.stdout + version.stderr)
    with ZipFile(baseline) as jar:
        entries = {item.filename: hashlib.sha256(jar.read(item)).hexdigest() for item in jar.infolist()}
        (WORK / 'before-entries.json').write_text(json.dumps(entries, indent=2) + '\n', encoding='utf-8')
        scan = [item.filename[:-6].replace('/', '.') for item in jar.infolist()
                if item.filename.endswith('.class') and b'java/nio/file/FileSystems' in jar.read(item)
                and b'newFileSystem' in jar.read(item)]
    (HERE / 'filesystem-callers.json').write_text(json.dumps(scan, indent=2) + '\n', encoding='utf-8')
    for name in ['net.minecraftforge.common.crafting.CraftingHelper', *scan]:
        target = WORK / (name.rsplit('.', 1)[-1] + '.before.javap.txt')
        if target.exists():
            continue
        result = subprocess.run([str(JDK / 'javap.exe'), '-c', '-p', '-classpath', str(baseline), name],
                                capture_output=True, text=True, encoding='utf-8', errors='replace', check=True)
        target.write_text(result.stdout, encoding='utf-8')
    print(json.dumps({'baseline_sha256': hashlib.sha256(baseline.read_bytes()).hexdigest(),
                      'entries': len(entries), 'filesystem_callers': scan}, indent=2))


if __name__ == '__main__':
    main()
