"""Reuse the repository's QA builder/copy/sampler for one record and one warm menu launch.

All mutable game state and evidence is confined to this patch's build directory.
"""
from pathlib import Path
from datetime import datetime
import json
import os
import runpy
import shutil
import subprocess
import sys
import time

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
sys.dont_write_bytecode = True

def main():
    benchmark = runpy.run_path(str(ROOT / 'benchmarks/mixed-factory/run.py'))
    memory = runpy.run_path(str(ROOT / 'benchmarks/mixed-factory/windows_memory.py'))
    work = HERE / 'build' / ('live-menu-' + datetime.now().strftime('%Y%m%d-%H%M%S'))
    work.mkdir(parents=True)
    print('Live evidence: ' + str(work), flush=True)
    jdk = Path(os.environ['APPDATA']) / 'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin'
    build = work / 'build'; build.mkdir()
    with (work / 'probe-build.log').open('wb') as log:
        # The existing builder is reused without changing any benchmark sources.
        command = "import runpy,sys;from pathlib import Path;b=runpy.run_path(sys.argv[1]);b['build'](Path(sys.argv[2]),Path(sys.argv[3]),b['inputs'](Path(sys.argv[4])))"
        subprocess.run([sys.executable, '-B', '-c', command, str(ROOT / 'benchmarks/mixed-factory/run.py'), str(build), str(jdk), str(ROOT)],
                       stdout=log, stderr=subprocess.STDOUT, check=True)
    print('Copying isolated production instance', flush=True)
    game = benchmark['copy_instance'](ROOT, work, None, build / 'gc112-mixed-factory.jar')
    launcher = work / 'scripts/launch-greedycraft-112.ps1'
    config = dict(launcher=str(launcher), java=str(jdk / 'java.exe'), log=str(work / 'client-record.log'))
    (work / 'launch.json').write_text(json.dumps(config), encoding='utf-8')
    wrapper = work / 'launch.ps1'
    wrapper.write_text("param([switch]$Record)\n$ErrorActionPreference='Stop'\n"
        "$data=Get-Content -Raw -Encoding UTF8 -LiteralPath (Join-Path $PSScriptRoot 'launch.json') | ConvertFrom-Json\n"
        "$p=@{JavaExe=$data.java;Profile='balanced';Wait=$true;NoPreflight=$true;LogOut=$data.log}\n"
        "if($Record){$p.RecordAOT=$true}\n& $data.launcher @p\nexit $LASTEXITCODE\n", encoding='utf-8')
    env = {k: v for k, v in os.environ.items() if not k.startswith(('GC112_QA_', 'GC112_MACHINE_'))}
    env.update(GC112_FACTORY_BENCHMARK='1', GC112_QA_MENU_ONLY='1', GC112_MACHINE_SUITE='technical-coverage')
    reports = []
    for kind in ['record', 'warm-reuse']:
        report_file = game / 'mixed-factory-results.txt'
        if report_file.exists(): report_file.unlink()
        config['log'] = str(work / ('client-' + kind + '.log'))
        (work / 'launch.json').write_text(json.dumps(config), encoding='utf-8')
        command = [shutil.which('pwsh') or shutil.which('powershell'), '-NoProfile', '-NonInteractive', '-File', str(wrapper)]
        if kind == 'record': command.append('-Record')
        started = time.perf_counter()
        with (work / ('launcher-' + kind + '.log')).open('wb') as stream:
            process = subprocess.Popen(command, cwd=work, env=env, stdout=stream, stderr=subprocess.STDOUT,
                                       creationflags=subprocess.CREATE_NO_WINDOW)
            sampler = memory['DescendantMemorySampler'](process.pid)
            menu_ms = None
            try:
                while process.poll() is None:
                    elapsed = time.perf_counter() - started
                    if elapsed > 360:
                        # Only this launch tree is stopped; no global Java/process-name kills.
                        subprocess.run(['taskkill', '/PID', str(process.pid), '/T', '/F'], capture_output=True)
                        process.wait(timeout=15)
                        break
                    sampler.sample(elapsed * 1000, 'startup' if menu_ms is None else 'menu', kind)
                    if menu_ms is None and report_file.exists() and 'menu framebuffer=' in report_file.read_text(encoding='utf-8', errors='replace'):
                        menu_ms = round(elapsed * 1000)
                        print(kind + ' menu_ms=' + str(menu_ms), flush=True)
                    time.sleep(0.1)
            finally:
                sampler.close()
        latest = game / 'logs/latest.log'
        log_text = latest.read_text(encoding='utf-8', errors='replace') if latest.exists() else ''
        (work / ('latest-' + kind + '.log')).write_text(log_text, encoding='utf-8')
        if report_file.exists(): shutil.copy2(report_file, work / ('qa-' + kind + '.txt'))
        row = dict(kind=kind, menu_ms=menu_ms, exit_code=process.returncode,
                   jei_timings=[line for line in log_text.splitlines() if '[jei]' in line and ' took ' in line],
                   samples=sampler.samples, sampler_errors=sampler.errors)
        reports.append(row)
        (work / 'results.json').write_text(json.dumps(dict(scope='Isolated real production menu, record then same-copy warm launch; no world gameplay', runs=reports), indent=2), encoding='utf-8')
        print(kind + ' exit=' + str(process.returncode), flush=True)
        for line in row['jei_timings']: print(line, flush=True)
        if process.returncode != 0 or menu_ms is None: break
    print('Completed live evidence: ' + str(work), flush=True)

if __name__ == '__main__': main()
