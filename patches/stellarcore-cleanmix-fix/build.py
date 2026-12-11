"""Add the Cleanroom discovery guard to an existing StellarCore 1.6.11 JAR."""

import argparse
from copy import copy
from hashlib import sha256
import os
from pathlib import Path
import subprocess
import tempfile
import json
from zipfile import ZipFile


PATCH = Path(__file__).resolve().parent
REPO = PATCH.parents[1]
LOADER = 'github/kasuminova/stellarcore/mixin/StellarCoreEarlyMixinLoader.class'
ORIGINAL = '459a8e89e6e4cfd1100a290ee7b13f069ab4deb3a92e685ddd26af559af7e6cf'


def java8_patch_io(work):
    # Keep the shared ASM verifier/writer; only adapt its Java syntax in a local copy.
    source = (REPO / 'patches/JeiFoamPatchIO.java').read_text(encoding='utf-8')
    substitutions = {
        'var input =': 'java.io.InputStream input =',
        '.findFirst().orElseThrow();':
            '.findFirst().orElseThrow(() -> new IllegalArgumentException("Missing method " + name));',
        'for (var insn :': 'for (AbstractInsnNode insn :',
        'if (insn instanceof MethodInsnNode call && call.owner.equals(owner) && call.name.equals(name)) {':
            'if (insn instanceof MethodInsnNode) {\n'
            '                MethodInsnNode call = (MethodInsnNode) insn;\n'
            '                if (!call.owner.equals(owner) || !call.name.equals(name)) continue;',
    }
    for before, after in substitutions.items():
        if source.count(before) != 1:
            raise ValueError(f'Shared patch IO changed; review Java 8 adaptation: {before}')
        source = source.replace(before, after)
    output = work / 'JeiFoamPatchIO.java'
    output.write_text(source, encoding='utf-8')
    return output


def build(source, output, jdk):
    asm = sorted((REPO / 'instance/libraries/org/ow2/asm').glob('*/*/*.jar'))
    if not asm:
        raise ValueError('Expected the installed ASM libraries')

    with ZipFile(source) as original, tempfile.TemporaryDirectory(prefix='build-', dir=PATCH) as folder:
        if sha256(original.read(LOADER)).hexdigest() != ORIGINAL:
            raise ValueError('Expected the unpatched StellarCore 1.6.11 early loader')
        work = Path(folder)
        classes = work / 'classes'
        classes.mkdir()
        subprocess.run([jdk / 'bin/javac.exe', '--release', '8', '-Xlint:-options',
                        '-encoding', 'UTF-8', '-proc:none', '-cp',
                        os.pathsep.join(map(str, asm)), '-d', classes, java8_patch_io(work),
                        PATCH / 'PatchCleanMixGate.java'], check=True, cwd=work)
        helper_versions = {path.name: int.from_bytes(path.read_bytes()[6:8], 'big')
                           for path in classes.glob('*.class')}
        if not helper_versions or set(helper_versions.values()) != {52}:
            raise ValueError(f'Expected Java 8 build helpers: {helper_versions}')
        subprocess.run([jdk / 'bin/java.exe', '-cp', os.pathsep.join(map(str, [classes, *asm])),
                        'PatchCleanMixGate', source, classes], check=True, cwd=work)
        replacement = (classes / LOADER).read_bytes()
        if replacement[4:8] != b'\x00\x00\x00\x34':
            raise ValueError('Expected Java 8 bytecode')

        candidate = work / output.name
        with ZipFile(candidate, 'w') as result:
            result.comment = original.comment
            for entry in original.infolist():
                payload = replacement if entry.filename == LOADER else original.read(entry)
                result.writestr(copy(entry), payload)

        with ZipFile(candidate) as result:
            if result.testzip() is not None:
                raise ValueError('Invalid output JAR CRC')
            if result.namelist() != original.namelist():
                raise ValueError('JAR entry list changed')
            changed = [entry.filename for entry in original.infolist()
                       if original.read(entry) != result.read(entry.filename)]
            if changed != [LOADER]:
                raise ValueError(f'Unexpected JAR entry changes: {changed}')
            before = sha256(Path(source).read_bytes()).hexdigest()
            after = sha256(candidate.read_bytes()).hexdigest()
            report = {
                'input_sha256': before,
                'output_sha256': after,
                'changed_entries': changed,
                'unchanged_entries': len(original.infolist()) - len(changed),
                'loader_class_version': int.from_bytes(replacement[6:8], 'big'),
                'helper_class_versions': helper_versions,
            }

        original.close()
        os.replace(candidate, output)
        (PATCH / 'build-report.json').write_text(json.dumps(report, indent=2) + '\n')
    print(f'{sha256(output.read_bytes()).hexdigest()}  {output}')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--input', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--jdk', type=Path, required=True)
    args = parser.parse_args()
    build(args.input.resolve(), args.output.resolve(), args.jdk.resolve())
