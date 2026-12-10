"""Capture the owned OptiRefine baseline and local bytecode evidence only."""
import hashlib
import json
from pathlib import Path
import shutil
import subprocess
from concurrent.futures import ThreadPoolExecutor
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
WORK = HERE / '.work'
EVIDENCE = HERE / 'evidence'
JAR = ROOT / 'instance/game/mods/optirefine-0.3.0-alpha.jar'


def sha(data):
    return hashlib.sha256(data).hexdigest()


def disassemble(item):
    label, jar, names = item
    with ZipFile(jar) as archive:
        for name in names:
            output = EVIDENCE / label / name
            output.parent.mkdir(parents=True, exist_ok=True)
            output.write_bytes(archive.read(name))
            result = subprocess.run([shutil.which('javap'), '-p', '-c', '-s', '-v', str(output)],
                                    stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
            output.with_suffix('.javap.txt').write_bytes(result.stdout)
            if result.returncode:
                raise RuntimeError(result.stdout.decode(errors='replace'))
    return label, len(names)


def main():
    WORK.mkdir(parents=True, exist_ok=True)
    EVIDENCE.mkdir(exist_ok=True)
    baseline = WORK / 'optirefine-before-memory.jar'
    if not baseline.exists():
        baseline.write_bytes(JAR.read_bytes())
    with ZipFile(baseline) as archive:
        entries = {e.filename: {'sha256': sha(archive.read(e)), 'size': e.file_size,
                               'compressed_size': e.compress_size, 'crc32': '%08x' % e.CRC,
                               'compress_type': e.compress_type, 'flags': e.flag_bits}
                   for e in archive.infolist()}
        selected = [name for name in entries if any(token in name for token in
                    ('ChunkRenderDispatcher', 'RegionRenderCacheBuilder', 'BufferBuilder',
                     'ChunkRenderWorker', 'CtmSpriteBridge', 'MixinTileEntitySignRenderer',
                     'MixinShaders.class', 'AtlasPack', 'ConnectedTextures.class'))
                    and name.endswith('.class')]
        manifests = [name for name in entries if name.endswith('.json') and
                     ('mixin' in name.lower() or 'refmap' in name.lower())]
        for name in manifests:
            output = EVIDENCE / 'config' / name
            output.parent.mkdir(parents=True, exist_ok=True)
            output.write_bytes(archive.read(name))
    report = {'jar': str(JAR.relative_to(ROOT)), 'sha256': sha(baseline.read_bytes()),
              'entry_count': len(entries), 'entries': entries}
    (EVIDENCE / 'baseline.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    with ThreadPoolExecutor(max_workers=2) as executor:
        results = list(executor.map(disassemble, [('optirefine-before', baseline, selected)]))
    print(json.dumps({'baseline_sha256': report['sha256'], 'entry_count': len(entries),
                      'disassembled': results, 'selected_entries': selected}, indent=2))


if __name__ == '__main__':
    main()
