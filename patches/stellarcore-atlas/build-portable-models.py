"""Apply the portable model fingerprint fix to the current atlas-patched StellarCore JAR."""

import argparse
import os
from pathlib import Path
import subprocess
import tempfile
from zipfile import ZipFile


def build(source, output, reference, jdk):
    repo = Path(__file__).resolve().parents[2]
    patches = Path(__file__).resolve().parent
    asm = sorted((repo / 'instance/libraries/org/ow2/asm').glob('*/*/*.jar'))
    if not asm or not reference.is_file():
        raise ValueError('Expected installed ASM libraries and an SRG compile-client reference JAR')
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='portable-models-', dir=output.parent) as folder:
        work = Path(folder)
        classes = work / 'classes'
        classes.mkdir()
        subprocess.run([jdk / 'bin/javac.exe', '-encoding', 'UTF-8', '-proc:none', '-cp',
                        os.pathsep.join(map(str, asm)), '-d', classes, repo / 'patches/JeiFoamPatchIO.java',
                        patches / 'PatchPortableModels.java'], check=True)
        subprocess.run([jdk / 'bin/java.exe', '-cp', os.pathsep.join(map(str, [classes, *asm])),
                        'PatchPortableModels', source, classes], check=True)
        subprocess.run([jdk / 'bin/javac.exe', '--release', '8', '-Xlint:-options', '-encoding',
                        'UTF-8', '-proc:none', '-cp', os.pathsep.join(map(str, [classes, source, reference])),
                        '-d', classes, patches / 'PortableModelFingerprint.java'], check=True)
        package = 'github/kasuminova/stellarcore/client/model/vanillacache/'
        replacements = {package + name + '.class': (classes / package / (name + '.class')).read_bytes()
                        for name in ('EnvironmentFingerprint', 'PortableModelFingerprint')}
        candidate = work / output.name
        with ZipFile(source) as original, ZipFile(candidate, 'w') as result:
            original.getinfo('github/kasuminova/stellarcore/client/texture/BundledAtlasLayout.class')
            for entry in original.infolist():
                if entry.filename == package + 'PortableModelFingerprint.class':
                    raise ValueError('Input already contains the portable model patch')
                result.writestr(entry, replacements.pop(entry.filename, original.read(entry)))
            for name, data in replacements.items():
                result.writestr(name, data)
        os.replace(candidate, output)
        print(output)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--input', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--reference', type=Path, required=True)
    parser.add_argument('--jdk', type=Path, required=True)
    args = parser.parse_args()
    build(args.input.resolve(), args.output.resolve(), args.reference.resolve(), args.jdk.resolve())
