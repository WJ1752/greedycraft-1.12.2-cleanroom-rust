"""Build, differentially verify, then apply to the CURRENT Cleanroom JAR."""
from pathlib import Path
import hashlib, importlib.util, json, os, shutil, subprocess, zipfile
HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
WORK = HERE / '.work'
WORK.mkdir(exist_ok=True)
JDK = Path(os.environ['APPDATA']) / 'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin'
JAR = ROOT / 'instance/libraries/com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar'
ASM = sorted((ROOT / 'instance/libraries/org/ow2/asm').glob('*/9.10.1/*.jar'))
LIBS = [ROOT / 'instance' / line.strip() for line in (ROOT / 'instance/classpath.txt').read_text(encoding='utf-8-sig').splitlines() if line.strip()]
INV = next((ROOT / 'instance/game/mods').glob('InventoryTweaks-*.jar'))
CORE = next((ROOT / 'instance/game/mods/memory_repo').glob('**/EnderCore-*-core.jar'))
ENTRY = 'net/minecraftforge/fml/common/asm/ASMTransformerWrapper$TransformerWrapper.class'

def run(tool, args, cwd=ROOT):
    args = list(map(str, args))
    if tool == 'javac':
        argfile = WORK / 'javac.args'
        argfile.write_text(chr(10).join(chr(34) + a.replace(chr(92), chr(92)*2).replace(chr(34), chr(92)+chr(34)) + chr(34) for a in args), encoding='utf-8')
        args = ['@' + str(argfile)]
    p = subprocess.run([str(JDK / (tool + '.exe'))] + args, cwd=cwd, capture_output=True, text=True, encoding='utf-8', errors='replace')
    (WORK / (tool + '.last.log')).write_text(p.stdout + p.stderr, encoding='utf-8')
    print(p.stdout[-6000:], end='', flush=True)
    if p.returncode:
        print(p.stderr, flush=True)
        raise RuntimeError(tool + ' failed')
    return p.stdout

def signed_check():
    before = json.loads((HERE / 'signed-before.json').read_text(encoding='utf-8'))
    after = {name: hashlib.sha256((ROOT / name).read_bytes()).hexdigest() for name in before}
    assert before == after, 'A signed JAR changed'
    return after

def build():
    before_signed = signed_check()
    installed_sha = hashlib.sha256(JAR.read_bytes()).hexdigest()
    baseline = WORK / 'cleanroom.before.jar'
    if not baseline.exists(): shutil.copy2(JAR, baseline)
    classes = WORK / 'classes'
    tools = WORK / 'tools'
    classes.mkdir(exist_ok=True)
    tools.mkdir(exist_ok=True)
    asmcp = os.pathsep.join(map(str, ASM))
    run('javac', ['--release', '21', '-encoding', 'UTF-8', '-proc:none', '-cp', asmcp, '-d', tools, ROOT/'patches/JeiFoamPatchIO.java', HERE/'PatchWrapperFastSkip.java'])
    run('java', ['-Xverify:all', '-cp', str(tools)+os.pathsep+asmcp, 'PatchWrapperFastSkip', baseline, classes])
    run('javac', ['--release', '8', '-encoding', 'UTF-8', '-proc:none', '-cp', os.pathsep.join(map(str, LIBS)), '-d', classes, HERE/'WrapperFastSkip.java'])
    replacements = {ENTRY: (classes / ENTRY).read_bytes()}
    helpers = {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob('WrapperFastSkip*.class')}
    assert all(int.from_bytes(v[6:8], 'big') == 52 for v in helpers.values())
    # Reuse the Wave 1 raw ZIP record copier, preserving prior fast paths exactly.
    spec = importlib.util.spec_from_file_location('wave1_io', ROOT/'patches/fml-transformer-fastpath/build.py')
    io = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(io)
    candidate = WORK / 'cleanroom.candidate.jar'
    io.write_candidate(baseline, candidate, replacements, helpers)
    with zipfile.ZipFile(baseline) as old, zipfile.ZipFile(candidate) as new:
        changed = [n for n in old.namelist() if old.read(n) != new.read(n)]
        assert changed == [ENTRY], changed
        assert set(new.namelist()) == set(old.namelist()) | set(helpers)
        preserved = len(old.namelist()) - 1
        assert int.from_bytes(old.read(ENTRY)[6:8], 'big') == int.from_bytes(new.read(ENTRY)[6:8], 'big')
    corpus = WORK/'corpus.zip'
    count = 0
    selected = set()
    with zipfile.ZipFile(corpus, 'w', compression=zipfile.ZIP_DEFLATED) as out:
        def add(jar, limit=None):
            nonlocal count
            with zipfile.ZipFile(jar) as z:
                added = 0
                for n in z.namelist():
                    if n.endswith('.class') and not n.startswith('META-INF/') and n not in selected:
                        selected.add(n)
                        out.writestr(n, z.read(n))
                        count += 1
                        added += 1
                        if limit is not None and added >= limit: break
        add(ROOT/'instance/versions/1.12.2/1.12.2.jar')
        for p in sorted((ROOT/'instance/game/mods').glob('*.jar')):
            if p.name.startswith(('EnderCore-', 'EnderIO-', 'InventoryTweaks-')): add(p)
        for p in sorted((ROOT/'instance/game/mods').glob('*.jar')):
            if count >= 6500: break
            add(p, 24)
    assert count >= 5000, count
    print('Corpus:', count, 'real classes', flush=True)
    runtime = [candidate, *ASM, INV, CORE, *[p for p in LIBS if p.resolve() != JAR.resolve()]]
    cp = os.pathsep.join(map(str, runtime))
    run('javac', ['--release', '8', '-encoding', 'UTF-8', '-proc:none', '-cp', cp, '-d', tools, HERE/'VerifyWrapperFastSkip.java'])
    sandbox = WORK/'sandbox'
    sandbox.mkdir(exist_ok=True)
    mapping = WORK/'classes.tsrg'
    with zipfile.ZipFile(baseline) as z: mapping.write_bytes(z.read('deobf_data-1.12.2.tsrg'))
    # A short verifier classpath avoids the Windows process command-line limit.
    manifestjar = WORK/'runtime.jar'
    with zipfile.ZipFile(manifestjar, 'w') as z:
        manifest = 'Manifest-Version: 1.0\r\nClass-Path: ' + ' '.join(p.resolve().as_uri() for p in runtime) + '\r\n\r\n'
        lines = []
        for line in manifest.split('\r\n'):
            while len(line) > 70:
                lines.append(line[:70]); line = ' ' + line[70:]
            lines.append(line)
        z.writestr('META-INF/MANIFEST.MF', '\r\n'.join(lines).encode('ascii'))
    logging = WORK/'log4j2.xml'
    logging.write_text('<Configuration status="ERROR"><Loggers><Root level="off"/></Loggers></Configuration>', encoding='utf-8')
    output = run('java', ['-Xverify:all', '-Xmx1g', '-Dlog4j.configurationFile='+logging.as_uri(), '-cp', str(tools)+os.pathsep+str(manifestjar), 'VerifyWrapperFastSkip', corpus, mapping, WORK/'differential.json'], cwd=sandbox)
    (HERE/'results.txt').write_text(output, encoding='utf-8')
    metrics = json.loads((WORK/'differential.json').read_text(encoding='utf-8'))
    assert metrics['mismatches'] == 0
    assert before_signed == signed_check()
    known = [hashlib.sha256(baseline.read_bytes()).hexdigest()]
    if (HERE/'verification.json').exists():
        known.append(json.loads((HERE/'verification.json').read_text(encoding='utf-8'))['jar_sha256'])
    assert installed_sha in known, 'Current JAR differs from saved baseline and our prior verified installation'
    assert hashlib.sha256(JAR.read_bytes()).hexdigest() == installed_sha, 'Current JAR changed during build'
    shutil.copy2(candidate, JAR)
    exception_report = (WORK/'differential.json.exceptions.txt').read_text(encoding='utf-8').splitlines()
    metrics.update({'exception_inputs': exception_report, 'changed_entries': changed, 'added_entries': sorted(helpers), 'preserved_entries': preserved, 'signed_jar_sha256': before_signed, 'signed_jars_unchanged': True, 'helper_major': 52, 'basic_verifier': 'passed', 'jvm_verify_all': 'passed', 'jar_sha256': hashlib.sha256(JAR.read_bytes()).hexdigest()})
    (HERE/'verification.json').write_text(json.dumps(metrics, indent=2) + '\n', encoding='utf-8')
    print(json.dumps(metrics, indent=2))

if __name__ == '__main__': build()
