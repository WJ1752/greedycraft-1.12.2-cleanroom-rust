"""Build, run one differential corpus pass, and optionally install BetterFoliage only."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import runpy
import shutil
import subprocess
import zipfile

PATCH = Path(__file__).resolve().parent
REPO = PATCH.parents[1]
WORK = PATCH / '.work'
TARGET = REPO / 'instance/game/mods/BetterFoliage-MC1.12-2.3.2.jar'
ENTRY = 'mods/octarinecore/metaprog/Transformer.class'
HELPER = 'mods/octarinecore/metaprog/BetterFoliageFastPath.class'

def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

def run(tool, args, log):
    args = list(map(str, args))
    if tool.stem == 'javac':
        argfile = WORK / (log + '.args')
        argfile.write_text('\n'.join('"' + a.replace('\\', '\\\\').replace('"', '\\"') + '"' for a in args), encoding='utf-8')
        args = ['@' + str(argfile)]
    result = subprocess.run([str(tool), *args], cwd=WORK, capture_output=True)
    (WORK / (log + '.log')).write_bytes(result.stdout + result.stderr)
    if result.returncode:
        print((result.stdout + result.stderr).decode(errors='replace'))
        raise RuntimeError(log + ' failed')

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source', type=Path, default=TARGET)
    parser.add_argument('--apply', action='store_true')
    options = parser.parse_args()
    WORK.mkdir(exist_ok=True)
    before = WORK / 'before.jar'
    source = options.source.resolve()
    if source != before:
        if before.exists() and sha(before) != sha(source):
            raise RuntimeError('Saved baseline differs; keep it intact and use --source .work/before.jar to reproduce')
        if not before.exists(): shutil.copy2(source, before)
    baseline_sha = sha(before)
    if options.apply and sha(TARGET) != baseline_sha:
        raise RuntimeError('Current target changed since baseline; refusing to overwrite')
    jdk = Path(os.environ['APPDATA']) / 'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon'
    javac, java = jdk / 'bin/javac.exe', jdk / 'bin/java.exe'
    asm = sorted((REPO / 'instance/libraries/org/ow2/asm').glob('*/9.10.1/*.jar'))
    foundation = REPO / 'instance/libraries/top/outlands/foundation/0.22.2/foundation-0.22.2.jar'
    forgelin = REPO / 'instance/game/mods/Forgelin-1.8.4.jar'
    log4j = [REPO / f'instance/libraries/org/apache/logging/log4j/log4j-{kind}/2.26.0/log4j-{kind}-2.26.0.jar' for kind in ('api', 'core')]
    tools, classes = WORK / 'tools', WORK / 'classes'
    tools.mkdir(exist_ok=True); classes.mkdir(exist_ok=True)
    cp = lambda entries: os.pathsep.join(map(str, entries))
    run(javac, ['--release', '21', '-encoding', 'UTF-8', '-proc:none', '-cp', cp(asm), '-d', tools,
                REPO / 'patches/JeiFoamPatchIO.java', PATCH / 'PatchBetterFoliage.java', PATCH / 'VerifyBetterFoliage.java'], 'compile-tools')
    run(javac, ['--release', '8', '-encoding', 'UTF-8', '-proc:none', '-implicit:none', '-cp', cp([before, forgelin, foundation, *asm, *log4j]),
                '-d', classes, PATCH / 'BetterFoliageFastPath.java'], 'compile-runtime')
    run(java, ['-Xverify:all', '-cp', cp([tools, *asm]), 'PatchBetterFoliage', before, classes], 'patch')
    # Reuse the established raw ZIP copier; no unrelated entry is recompressed.
    zip_io = runpy.run_path(str(REPO / 'patches/fml-transformer-fastpath/build.py'))
    candidate = WORK / 'candidate.jar'
    zip_io['write_candidate'](before, candidate, {ENTRY: (classes / ENTRY).read_bytes()}, {HELPER: (classes / HELPER).read_bytes()})
    preserved = 0
    with zipfile.ZipFile(before) as original, zipfile.ZipFile(candidate) as emitted, before.open('rb') as raw_old, candidate.open('rb') as raw_new:
        assert not any(n.upper().endswith(('.SF', '.RSA', '.DSA')) for n in original.namelist()), 'Expected unsigned target'
        assert emitted.namelist() == original.namelist() + [HELPER]
        old_entries, new_entries = original.infolist(), emitted.infolist()
        old_offsets = [e.header_offset for e in old_entries] + [original.start_dir]
        new_offsets = [e.header_offset for e in new_entries] + [emitted.start_dir]
        for i, entry in enumerate(old_entries):
            if entry.filename == ENTRY: continue
            assert original.read(entry) == emitted.read(entry.filename), entry.filename
            raw_old.seek(old_offsets[i]); raw_new.seek(new_offsets[i])
            assert raw_old.read(old_offsets[i+1] - old_offsets[i]) == raw_new.read(new_offsets[i+1] - new_offsets[i]), entry.filename
            preserved += 1
        assert emitted.testzip() is None
    # Resolve actual obfuscated Minecraft entries from installed Cleanroom mappings.
    cleanroom = REPO / 'instance/libraries/com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar'
    with zipfile.ZipFile(cleanroom) as jar:
        mapping = {}
        for line in jar.read('deobf_data-1.12.2.tsrg').decode().splitlines():
            if line and not line[0].isspace():
                obf, mapped = line.split()[:2]; mapping[mapped] = obf
    target_names = ['net.minecraft.client.multiplayer.WorldClient', 'net.minecraft.block.Block',
                    'net.minecraft.block.state.BlockStateContainer$StateImplementation',
                    'net.minecraft.client.renderer.chunk.RenderChunk',
                    'net.minecraft.client.renderer.BlockModelRenderer$AmbientOcclusionFace']
    vanilla = REPO / 'instance/versions/1.12.2/1.12.2.jar'
    target_lines = []
    with zipfile.ZipFile(vanilla) as jar:
        for i, name in enumerate(target_names):
            path = 'target-' + str(i) + '.class'
            entry = mapping[name.replace('.', '/')] + '.class'
            (WORK / path).write_bytes(jar.read(entry))
            target_lines.append(name + '\t' + path)
    (WORK / 'targets.tsv').write_text('\n'.join(target_lines), encoding='utf-8')
    mods = REPO / 'instance/game/mods'
    jars = [vanilla]
    for pattern in ('Chocolate_Quest_Repoured*.jar', 'Botania*.jar', 'jei_*.jar', 'TConstruct*.jar', 'Thaumcraft*.jar', 'appliedenergistics2*.jar', 'Forestry*.jar'):
        jars.extend(sorted(mods.glob(pattern)))
    corpus_sources, count = [], 0
    with zipfile.ZipFile(WORK / 'corpus.zip', 'w', zipfile.ZIP_STORED) as corpus:
        for jar_path in jars:
            with zipfile.ZipFile(jar_path) as jar:
                entries = sorted(n for n in jar.namelist() if n.endswith('.class') and not n.startswith('META-INF/'))
                selected = entries[::max(1, len(entries) // 900)][:1000]
                for entry in selected:
                    corpus.writestr(str(count) + '.class', jar.read(entry)); count += 1
                corpus_sources.append({'jar': str(jar_path.relative_to(REPO)), 'classes': len(selected)})
    assert count >= 5000, f'Only {count} corpus classes'
    runtime_cp = cp([tools, foundation, forgelin, *asm, *log4j])
    logging = WORK / 'log4j2.xml'
    logging.write_text('<Configuration status="OFF"><Appenders/><Loggers><Root level="OFF"/></Loggers></Configuration>', encoding='utf-8')
    run(java, ['-Xverify:all', '-Xmx1g', '-Dlog4j.configurationFile=' + str(logging), '-cp', runtime_cp, 'VerifyBetterFoliage', before, candidate, WORK, PATCH / 'results.json'], 'verify')
    results = json.loads((PATCH / 'results.json').read_text())
    verification = {'baseline_sha256': baseline_sha, 'candidate_sha256': sha(candidate), 'changed_entries': [ENTRY],
                    'added_entries': [HELPER], 'unrelated_raw_zip_entries_preserved': preserved,
                    'unrelated_entry_mismatches': 0, 'runtime_release': 8, 'asm_version': '9.10.1',
                    'basic_verifier': True, 'jvm_verify_all': True, 'corpus_sources': corpus_sources,
                    'minecraft_launched': False, 'applied': False}
    if options.apply:
        assert sha(TARGET) == baseline_sha, 'Target changed during verification'
        shutil.copy2(candidate, TARGET)
        assert sha(TARGET) == verification['candidate_sha256']
        verification['applied'] = True
    (PATCH / 'verification.json').write_text(json.dumps(verification, indent=2) + '\n', encoding='utf-8')
    print(json.dumps({'results': results, 'verification': verification}, indent=2))

if __name__ == '__main__': main()
