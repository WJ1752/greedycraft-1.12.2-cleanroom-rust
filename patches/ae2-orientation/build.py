"""Use AE2's existing direction getters when serializing a newly created tile."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile
from zipfile import ZipFile


ENTRY = 'appeng/tile/AEBaseTile.class'


def build(source, output, jdk):
    repo = Path(__file__).resolve().parents[2]
    patch = Path(__file__).resolve().parent
    asm = sorted((repo / 'instance/libraries/org/ow2/asm').glob('*/*/*.jar'))
    if not asm:
        raise ValueError('Expected the installed ASM libraries')
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='ae2-orientation-', dir=output.parent) as folder:
        work = Path(folder)
        classes = work / 'classes'
        classes.mkdir()
        subprocess.run([jdk / 'bin/javac.exe', '-encoding', 'UTF-8', '-proc:none', '-cp',
                        os.pathsep.join(map(str, asm)), '-d', classes, repo / 'patches/JeiFoamPatchIO.java',
                        patch / 'PatchAe2Orientation.java'], check=True)
        subprocess.run([jdk / 'bin/java.exe', '-cp', os.pathsep.join(map(str, [classes, *asm])),
                        'PatchAe2Orientation', source, classes], check=True)
        replacement = (classes / ENTRY).read_bytes()
        candidate = work / output.name
        with ZipFile(source) as original, ZipFile(candidate, 'w') as result:
            result.comment = original.comment
            for entry in original.infolist():
                result.writestr(entry, replacement if entry.filename == ENTRY else original.read(entry))
        with ZipFile(source) as original, ZipFile(candidate) as result:
            if original.namelist() != result.namelist() or original.comment != result.comment:
                raise ValueError('The patched archive changed its entry order or archive comment')
            changed = [name for name in original.namelist() if original.read(name) != result.read(name)]
            if changed != [ENTRY]:
                raise ValueError(f'Unexpected changed entries {changed}')
        digest = hashlib.sha256(candidate.read_bytes()).hexdigest()
        os.replace(candidate, output)
        print(json.dumps({'output': str(output), 'sha256': digest, 'changed_entries': changed,
                          'class_sha256': hashlib.sha256(replacement).hexdigest()}, indent=2))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--input', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--jdk', type=Path, required=True)
    args = parser.parse_args()
    build(args.input.resolve(), args.output.resolve(), args.jdk.resolve())
