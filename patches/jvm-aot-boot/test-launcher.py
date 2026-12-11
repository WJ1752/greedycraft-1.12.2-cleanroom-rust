"""Exercise the real launcher in an isolated patch-local fixture, including cache publication."""
from pathlib import Path
import json
import os
import re
import shutil
import subprocess
import time
from zipfile import ZipFile, ZIP_DEFLATED

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
WORK = HERE / 'build/launcher-tests'
FIXTURE = WORK / 'fixture'
INSTANCE = FIXTURE / 'instance'
JDK = Path(os.environ['APPDATA']) / 'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin'
SHELL = shutil.which('pwsh') or shutil.which('powershell')
ROWS = []

def quote(text): return "'" + str(text).replace("'", "''") + "'"

def invoke(name, parameters, expected=0):
    command = '& ' + quote(FIXTURE / 'scripts/launch-greedycraft-112.ps1') + ' -NoPreflight ' + parameters
    start = time.perf_counter()
    result = subprocess.run([SHELL, '-NoProfile', '-NonInteractive', '-Command', command], cwd=ROOT,
        stdout=subprocess.PIPE, stderr=subprocess.STDOUT, encoding='utf-8', errors='replace', timeout=45)
    (WORK / (name + '.log')).write_text(result.stdout, encoding='utf-8')
    assert (result.returncode == 0) == (expected == 0), name + ': ' + result.stdout[-2500:]
    ROWS.append(dict(name=name, exit_code=result.returncode, wall_ms=round((time.perf_counter()-start)*1000, 3)))
    print('PASS ' + name, flush=True)
    return result.stdout

def main():
    WORK.mkdir(parents=True, exist_ok=True)
    for directory in ['scripts', 'instance/game/config', 'instance/game/mods', 'instance/game/scripts',
                      'instance/natives', 'instance/assets/indexes', 'instance/libraries']:
        (FIXTURE / directory).mkdir(parents=True, exist_ok=True)
    launcher = FIXTURE / 'scripts/launch-greedycraft-112.ps1'
    shutil.copy2(ROOT / 'scripts/launch-greedycraft-112.ps1', launcher)
    (INSTANCE / 'assets/indexes/1.12.json').write_text('{}')
    (INSTANCE / 'classpath.txt').write_text('libraries/probe.jar\n')
    mods = INSTANCE / 'game/mods/marker.jar'
    config = INSTANCE / 'game/config/probe.cfg'
    mods.write_bytes(b'fixture mod inventory')
    config.write_text('setting=true')
    src = WORK / 'Foundation.java'
    src.write_text('''package top.outlands.foundation.boot;
public final class Foundation {
 public static void main(String[] args) { System.out.println("PASS fixture Foundation"); }
}''', encoding='utf-8')
    subprocess.run([str(JDK / 'javac.exe'), '--release', '8', '-d', str(WORK), str(src)], check=True, capture_output=True)
    with ZipFile(INSTANCE / 'libraries/probe.jar', 'w', ZIP_DEFLATED) as jar:
        jar.write(WORK / 'top/outlands/foundation/boot/Foundation.class', 'top/outlands/foundation/boot/Foundation.class')
    for profile in ['auto', 'low', 'low60', 'balanced', 'high']:
        for gc in ['auto', 'g1', 'zgc']:
            options = '-DryRun -Profile ' + profile + ' -GC ' + gc
            dry = invoke('dry-' + profile + '-' + gc, options)
            record = invoke('record-dry-' + profile + '-' + gc, options + ' -RecordAOT')
            assert '-XX:AOTCacheOutput=' in record and '-XX:AOTCache=' not in record
            assert '-XX:AOTCacheOutput=' not in dry
            if profile == 'balanced':
                assert '-Xms2G -Xmx4096M' in dry and '-XX:MaxDirectMemorySize=320M' in dry
                flags = dry.split('"' + str(JDK / 'java.exe') + '" ', 1)[1].split(' -cp ', 1)[0].split()
                checked = subprocess.run([str(JDK / 'java.exe'), *flags, '-version'], cwd=INSTANCE / 'game', capture_output=True)
                assert checked.returncode == 0, checked.stderr.decode('utf-8', 'replace')
    assert not (INSTANCE / 'cleanroom-cache').exists(), 'DryRun created a cache directory'
    jfr = '-XX:StartFlightRecording=filename=../probe.jfr,settings=profile,dumponexit=true'
    dry = invoke('jfr-record-dry', '-DryRun -Profile balanced -RecordAOT -ExtraJvmArgs @(' + quote(jfr) + ')')
    assert jfr in dry and '-XX:AOTCacheOutput=' in dry
    invoke('no-aot-record-conflict', '-DryRun -NoAOT -RecordAOT', expected=1)
    invoke('override-record-conflict', "-DryRun -RecordAOT -ExtraJvmArgs @('-Xshare:off')", expected=1)
    # Real Java 25 one-step cache recording, then real automatic loading.
    recorded = invoke('record-real-balanced', '-Profile balanced -RecordAOT -LogOut ' + quote(WORK / 'fixture-client.log'))
    assert 'AOT cache published:' in recorded
    cache = INSTANCE / 'cleanroom-cache/aot-balanced-g1-4096m.aot'
    manifest = Path(str(cache) + '.json')
    assert cache.stat().st_size > 0 and json.loads(manifest.read_text())['version'] == 2
    fresh = invoke('fresh-balanced', '-DryRun -Profile balanced')
    assert '-XX:AOTMode=auto' in fresh and '-XX:AOTCache=' in fresh
    jfr_fresh = invoke('fresh-balanced-jfr', '-DryRun -Profile balanced -ExtraJvmArgs @(' + quote(jfr) + ')')
    assert '-XX:AOTCache=' in jfr_fresh and jfr in jfr_fresh
    # Config re-save with identical content should not invalidate the archive.
    os.utime(config, None)
    assert '-XX:AOTCache=' in invoke('config-identical-resave', '-DryRun -Profile balanced')
    for name, args in [('no-aot-fresh', '-NoAOT'), ('override-fresh', "-ExtraJvmArgs @('-Xshare:off')"), ('changed-heap', '-MinMem 1G')]:
        assert '-XX:AOTCache=' not in invoke(name, '-DryRun -Profile balanced ' + args)
    old = mods.read_bytes(); stat = mods.stat()
    mods.write_bytes(old + b'changed')
    assert '-XX:AOTCache=' not in invoke('mod-change', '-DryRun -Profile balanced')
    mods.write_bytes(old); os.utime(mods, ns=(stat.st_atime_ns, stat.st_mtime_ns))
    extra = mods.parent / 'new.jar'; extra.write_bytes(b'new mod')
    assert '-XX:AOTCache=' not in invoke('mod-added', '-DryRun -Profile balanced')
    extra.unlink()
    config.write_text('setting=false')
    assert '-XX:AOTCache=' not in invoke('config-change', '-DryRun -Profile balanced')
    config.write_text('setting=true')
    # Include classpath order and presence even if timestamps are older than the archive.
    cp_file = INSTANCE / 'classpath.txt'; stat = cp_file.stat()
    cp_file.write_text('libraries/probe.jar\n\n')
    assert '-XX:AOTCache=' not in invoke('classpath-change', '-DryRun -Profile balanced')
    cp_file.write_text('libraries/probe.jar\n'); os.utime(cp_file, ns=(stat.st_atime_ns, stat.st_mtime_ns))
    loaded = invoke('load-real-balanced', '-Profile balanced -Wait -LogOut ' + quote(WORK / 'fixture-reuse.log') +
                    " -ExtraJvmArgs @('-Xlog:aot=info')")
    assert 'AOT cache:' in loaded
    output = (WORK / 'fixture-reuse.log').read_text(encoding='utf-8', errors='replace')
    assert 'Opened AOT cache ' in output and 'PASS fixture Foundation' in output, output
    report = dict(status='PASS', scope='Copied production launcher, patch-local fixture Foundation; not Minecraft acceptance',
        cases=ROWS, recorded_cache_bytes=cache.stat().st_size,
        tested=['all profiles/GC dry runs and RecordAOT', 'actual record/publish/auto-load', 'JFR ExtraJvmArgs',
                'NoAOT and explicit overrides', 'mod addition/change', 'config hash vs identical resave', 'classpath and min heap changes'])
    (HERE / 'launcher-verification.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    print('PASS launcher cases=' + str(len(ROWS)))

if __name__ == '__main__': main()
