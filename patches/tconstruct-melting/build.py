"""Build and differentially verify the per-invocation oredict melting indexes (no game launch)."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile
from zipfile import ZipFile


TARGET = 'slimeknights/tconstruct/smeltery/TinkerSmeltery.class'
HELPER = 'slimeknights/tconstruct/smeltery/OredictMeltingIndex'


def run(jdk, tool, *args):
    subprocess.run([str(jdk / 'bin' / (tool + '.exe')), *map(str, args)], check=True)


def java8_patch_io(source, destination):
    # Reuse the shared ASM reader/writer/verifier; only lower its newer Java syntax.
    text = source.read_text(encoding='utf-8')
    substitutions = {
        'try (var input =': 'try (java.io.InputStream input =',
        'for (var insn :': 'for (AbstractInsnNode insn :',
        'if (insn instanceof MethodInsnNode call && call.owner.equals(owner) && call.name.equals(name)) {':
            'if (insn instanceof MethodInsnNode && ((MethodInsnNode) insn).owner.equals(owner)'
            ' && ((MethodInsnNode) insn).name.equals(name)) {\n'
            '                MethodInsnNode call = (MethodInsnNode) insn;',
        '.findFirst().orElseThrow();':
            '.findFirst().orElseThrow(() -> new IllegalArgumentException("Missing method " + name));',
    }
    for old, new in substitutions.items():
        if text.count(old) != 1:
            raise ValueError('Shared PatchIO changed; review Java 8 compatibility: ' + old)
        text = text.replace(old, new)
    destination.write_text(text, encoding='utf-8', newline='\n')


def build(source, output, jdk, baseline, install=False):
    repo = Path(__file__).resolve().parents[2]
    patch = Path(__file__).resolve().parent
    installed_jar = repo / 'instance/game/mods/TConstruct-1.12.2-2.13.0.183.jar'
    source_bytes = source.read_bytes()
    if install and source != installed_jar.resolve():
        raise ValueError('--install must build from the current installed TConstruct JAR to preserve model fixes')
    if output != patch and patch not in output.parents:
        raise ValueError('Candidate output must stay under patches/tconstruct-melting/')
    asm = sorted((repo / 'instance/libraries/org/ow2/asm').glob('*/*/*.jar'))
    dependencies = [
        repo / 'instance/game/mods/Mantle-1.12-1.3.3.55.jar',
        source,
        repo / 'instance/libraries/com/google/guava/guava/21.0/guava-21.0.jar',
        repo / 'instance/libraries/org/apache/commons/commons-lang3/3.5/commons-lang3-3.5.jar',
        repo / 'instance/libraries/org/apache/logging/log4j/log4j-api/2.8.1/log4j-api-2.8.1.jar',
    ]
    if not asm or not all(p.is_file() for p in dependencies):
        raise ValueError('Expected installed Mantle/TConstruct/ASM/Guava/Commons/Log4j dependencies')
    protected_sources = [patch / 'SingleStackCombination.java', repo / 'patches/PatchMeltingCombination.java']
    before_sources = {p: p.read_bytes() for p in protected_sources}
    temp_root = patch / 'build'
    temp_root.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='tconstruct-melting-', dir=temp_root) as folder:
        work = Path(folder)
        builders = work / 'builders'
        runtime = work / 'runtime'
        builders.mkdir()
        runtime.mkdir()
        asm_cp = os.pathsep.join(map(str, asm))
        shared_io = work / 'JeiFoamPatchIO.java'
        java8_patch_io(repo / 'patches/JeiFoamPatchIO.java', shared_io)
        run(jdk, 'javac', '--release', '8', '-encoding', 'UTF-8', '-proc:none', '-cp', asm_cp, '-d', builders,
            shared_io, patch / 'PatchOredictMelting.java')
        run(jdk, 'java', '-cp', os.pathsep.join(map(str, [builders, *asm])),
            'PatchOredictMelting', source, runtime)
        tests = sorted((patch / 'tests').rglob('*.java'))
        if not tests:
            raise ValueError('Expected the standalone differential verifier and its test-only API fixtures')
        cp = os.pathsep.join(map(str, [*asm, *dependencies]))
        # Test fixtures supply only the absent, named game API. They are never packaged in the mod.
        run(jdk, 'javac', '--release', '8', '-encoding', 'UTF-8', '-proc:none', '-cp', cp, '-d', runtime,
            patch / 'OredictMeltingIndex.java', *tests)
        for p in [*builders.rglob('*.class'), *runtime.rglob('*.class')]:
            if int.from_bytes(p.read_bytes()[6:8], 'big') != 52:
                raise ValueError('Java helper/fixture does not target Java 8: ' + str(p))
        replacements = {TARGET: (runtime / TARGET).read_bytes()}
        for p in sorted((runtime / 'slimeknights/tconstruct/smeltery').glob('OredictMeltingIndex*.class')):
            replacements[p.relative_to(runtime).as_posix()] = p.read_bytes()
        for name, content in replacements.items():
            if int.from_bytes(content[6:8], 'big') != 52:
                raise ValueError('Runtime class does not target Java 8: ' + name)
        candidate = work / output.name
        with ZipFile(source) as original, ZipFile(candidate, 'w') as result:
            result.comment = original.comment
            names = set(original.namelist())
            for entry in original.infolist():
                result.writestr(entry, replacements.get(entry.filename, original.read(entry)))
            for name in sorted(replacements.keys() - names):
                result.writestr(name, replacements[name])
        with ZipFile(source) as original, ZipFile(candidate) as result:
            old_names = original.namelist()
            if result.namelist()[:len(old_names)] != old_names or result.comment != original.comment:
                raise ValueError('Existing archive entry order/comment changed')
            changed = [n for n in old_names if original.read(n) != result.read(n)]
            if any(n != TARGET and not n.startswith(HELPER) for n in changed):
                raise ValueError('An unrelated class/resource changed: ' + repr(changed))
            added = [n for n in result.namelist() if n not in names]
            if any(not n.startswith(HELPER) or not n.endswith('.class') for n in added):
                raise ValueError('Unexpected new archive entries: ' + repr(added))
        verification = subprocess.run([str(jdk / 'bin/java.exe'), '-Xmx1g', '-Xverify:all', '-cp',
            os.pathsep.join(map(str, [runtime, *asm, *dependencies])), 'MeltingDifferentialTest',
            str(baseline), str(candidate), str(source)], stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        test_output = verification.stdout.decode('utf-8', errors='replace').replace('\r\n', '\n')
        print(test_output, end='')
        (patch / 'test-results.txt').write_text(test_output, encoding='utf-8', newline='\n')
        verification.check_returncode()
        if any(p.read_bytes() != content for p, content in before_sources.items()):
            raise ValueError('An existing melting patch source was modified')
        digest = hashlib.sha256(candidate.read_bytes()).hexdigest()
        output.parent.mkdir(parents=True, exist_ok=True)
        # Some Windows scanners allow file writes while briefly denying delete/rename sharing.
        try:
            os.replace(candidate, output)
        except PermissionError:
            output.write_bytes(candidate.read_bytes())
        if hashlib.sha256(output.read_bytes()).hexdigest() != digest:
            raise ValueError('Output archive differs from the verified candidate')
        if install:
            if installed_jar.read_bytes() != source_bytes:
                raise ValueError('Installed TConstruct changed concurrently')
            installed_jar.write_bytes(output.read_bytes())
            if hashlib.sha256(installed_jar.read_bytes()).hexdigest() != digest:
                raise ValueError('Installed TConstruct differs from the tested candidate')
        manifest = {'output': str(output), 'sha256': digest, 'source': str(source),
                    'source_sha256': hashlib.sha256(source_bytes).hexdigest(),
                    'baseline': str(baseline), 'changed_entries': changed,
                          'added_entries': added, 'runtime_class_major': 52,
                    'preserved_existing_patch_sources': True, 'installed': install}
        output.with_suffix('.json').write_text(json.dumps(manifest, indent=2) + '\n', encoding='utf-8')
        print(json.dumps(manifest, indent=2))


if __name__ == '__main__':
    repo = Path(__file__).resolve().parents[2]
    parser = argparse.ArgumentParser(description=__doc__)
    default_jar = Path(__file__).resolve().parent / 'artifacts/TConstruct-melting-candidate.jar'
    default_jdk = Path(os.environ.get('APPDATA', '')) / (
        'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon')
    parser.add_argument('--input', type=Path, required=True,
                        help='TConstruct input, preserving all existing patches (may already contain this index)')
    parser.add_argument('--baseline', type=Path,
                        help='Pre-index JAR for original-bytecode differential comparison; defaults to input')
    parser.add_argument('--output', type=Path, default=default_jar)
    parser.add_argument('--jdk', type=Path, default=default_jdk)
    parser.add_argument('--install', action='store_true', help='Install the verified overlay over the current model-patched JAR')
    args = parser.parse_args()
    build(args.input.resolve(), args.output.resolve(), args.jdk.resolve(),
          (args.baseline or args.input).resolve(), args.install)
