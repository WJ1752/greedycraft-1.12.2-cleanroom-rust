"""Read-only extraction of mapped vanilla and verified OptiFine patch evidence."""
import hashlib
import json
import io
import os
from pathlib import Path
import shutil
import subprocess
from concurrent.futures import ThreadPoolExecutor
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
WORK = HERE / '.work'
EVIDENCE = HERE / 'evidence'
JDK = Path(os.environ['APPDATA']) / 'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin'
TARGETS = ('chunk/ChunkRenderDispatcher', 'RegionRenderCacheBuilder', 'BufferBuilder',
           'chunk/ChunkRenderWorker', 'chunk/RenderChunk', 'GLAllocation',
           'WorldVertexBufferUploader')


def run(command, log):
    result = subprocess.run(list(map(str, command)), cwd=WORK,
                            stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    log.parent.mkdir(parents=True, exist_ok=True)
    log.write_bytes(result.stdout)
    if result.returncode:
        raise RuntimeError(result.stdout.decode(errors='replace'))


def inspect(item):
    target, obf, vanilla, patch, md5, binpatch = item
    name = target.split('/')[-1]
    destination = EVIDENCE / 'minecraft' / (name + '-vanilla.class')
    destination.parent.mkdir(exist_ok=True)
    destination.write_bytes(vanilla)
    run([shutil.which('javap'), '-J-Duser.language=en', '-J-Dfile.encoding=UTF-8',
         '-p', '-c', '-s', destination], destination.with_suffix('.javap.txt'))
    result = {'mapped_name': target, 'obfuscated_name': obf,
              'vanilla_sha256': hashlib.sha256(vanilla).hexdigest()}
    if binpatch:
        if hashlib.sha256(vanilla).digest() != binpatch[:32]:
            raise ValueError('Cleanroom input SHA256 mismatch: ' + name)
        delta = WORK / (name + '.bindelta')
        delta.write_bytes(binpatch[32:])
        cleanroom = ROOT / 'instance/libraries/com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar'
        patched = EVIDENCE / 'minecraft' / (name + '-cleanroom.class')
        run([JDK / 'java.exe', '-Xverify:all', '-cp', os.pathsep.join(map(str, [WORK / 'inspect-tools', cleanroom])),
             'DecodeBinPatch', destination, delta, patched],
            EVIDENCE / 'minecraft' / (name + '-bindelta.log'))
        result.update(cleanroom_input_sha256=binpatch[:32].hex(),
                      cleanroom_sha256=hashlib.sha256(patched.read_bytes()).hexdigest())
        run([shutil.which('javap'), '-J-Duser.language=en', '-J-Dfile.encoding=UTF-8',
             '-p', '-c', '-s', patched], patched.with_suffix('.javap.txt'))
    if patch:
        delta = WORK / (name + '.xdelta')
        delta.write_bytes(patch)
        patched = EVIDENCE / 'minecraft' / (name + '-optifine.class')
        optifine = ROOT / 'instance/game/mods/OptiFine_1.12.2_HD_U_G5.jar'
        run([shutil.which('java'), '-cp', optifine, 'optifine.xdelta.GDiffPatcher',
             destination, delta, patched], EVIDENCE / 'minecraft' / (name + '-xdelta.log'))
        actual = hashlib.md5(patched.read_bytes()).hexdigest()
        if actual != md5.strip():
            raise ValueError('OptiFine MD5 mismatch: ' + name)
        result.update(optifine_expected_md5=md5.strip(), optifine_actual_md5=actual,
                      optifine_sha256=hashlib.sha256(patched.read_bytes()).hexdigest())
        run([shutil.which('javap'), '-J-Duser.language=en', '-J-Dfile.encoding=UTF-8',
             '-p', '-c', '-s', patched], patched.with_suffix('.javap.txt'))
    return result


def main():
    cleanroom = ROOT / 'instance/libraries/com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar'
    optifine = ROOT / 'instance/game/mods/OptiFine_1.12.2_HD_U_G5.jar'
    vanilla = ROOT / 'instance/versions/1.12.2/1.12.2.jar'
    tools = WORK / 'inspect-tools'
    tools.mkdir(exist_ok=True)
    run([shutil.which('javac'), '--release', '8', '-encoding', 'UTF-8', '-proc:none',
         '-d', tools, HERE / 'DecodeBinPatch.java'], EVIDENCE / 'compile-inspect.log')
    with ZipFile(cleanroom) as archive:
        lines = archive.read('deobf_data-1.12.2.tsrg').decode().splitlines()
        mapping = {line.split()[1]: line.split()[0] for line in lines
                   if line and not line[0].isspace()}
        selected = []
        active = False
        for line in lines:
            if line and not line[0].isspace():
                active = line.split()[1] in ['net/minecraft/client/renderer/' + t for t in TARGETS]
            if active:
                selected.append(line)
        (EVIDENCE / 'minecraft-mappings.tsrg').write_text('\n'.join(selected) + '\n', encoding='utf-8')
    items = []
    with ZipFile(vanilla) as base, ZipFile(optifine) as patches, ZipFile(cleanroom) as cr:
      with ZipFile(io.BytesIO(cr.read('binpatches.zip'))) as binpatches:
        for suffix in TARGETS:
            target = 'net/minecraft/client/renderer/' + suffix
            obf = mapping[target]
            delta = 'patch/' + obf + '.class.xdelta'
            patch = patches.read(delta) if delta in patches.namelist() else None
            md5 = patches.read('patch/' + obf + '.class.md5').decode() if patch else None
            entry = 'binpatch/client/' + obf + '.class.binpatch'
            bp = binpatches.read(entry) if entry in binpatches.namelist() else None
            items.append((target, obf, base.read(obf + '.class'), patch, md5, bp))
    with ThreadPoolExecutor(max_workers=2) as executor:
        results = list(executor.map(inspect, items))
    (EVIDENCE / 'minecraft-classes.json').write_text(json.dumps(results, indent=2) + '\n', encoding='utf-8')
    print(json.dumps(results, indent=2))


if __name__ == '__main__':
    main()
