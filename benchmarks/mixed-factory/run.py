"""Build and run the GreedyCraft mixed factory workload in an isolated Windows instance."""
import argparse
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import uuid
import zipfile

HERE = Path(__file__).resolve().parent
MOD_PREFIXES = ('mantle-', 'tconstruct-', 'modularmachinery-', 'openblocks-', 'openmodslib-',
                'thermalexpansion-', 'cofhcore-', 'redstoneflux-', 'thermalfoundation-', 'codechickenlib-',
                'actuallyadditions-', 'extremereactors-', 'zerocore-', 'mekanism-', 'cofhworld-')
PHASE_TICKS = {'plantIdle': 300, 'plantStationary': 600, 'plantWalk': 600,
               'plantBlocked': 240, 'plantRecovery': 360}


def one(files, description):
    matches = list(files)
    if len(matches) != 1:
        raise ValueError(f'Expected one {description}, found {len(matches)}')
    return matches[0]


def full_jdk(preferred, install):
    candidates = [preferred] if preferred else [install / 'runtime/java-25', os.environ.get('JAVA_HOME')]
    if not preferred and shutil.which('javac'):
        candidates.append(Path(shutil.which('javac')).resolve().parent.parent)
    for candidate in filter(None, candidates):
        root = Path(candidate).resolve()
        release = root / 'release'
        if not release.is_file():
            continue
        version = re.search(r'^JAVA_VERSION="(\d+)', release.read_text(encoding='utf-8'), re.M)
        if version and int(version[1]) >= 25 and all((root / 'bin' / x).is_file() for x in ('java.exe','javac.exe')):
            return root / 'bin'
    raise ValueError('Set --jdk to a full Windows JDK 25 installation containing bin/java.exe and bin/javac.exe')


def inputs(install):
    instance = install / 'instance'
    for relative in ('scripts/launch-greedycraft-112.ps1','bin/gc112-preflight.exe','instance/classpath.txt',
                     'instance/game/options.txt','instance/assets/indexes/1.12.json'):
        if not (install / relative).is_file():
            raise ValueError(f'Missing install file {relative}')
    libs = []
    for path in (instance / 'classpath.txt').read_text(encoding='utf-8-sig').splitlines():
        if not path.strip():
            continue
        file = (instance / path.strip().replace('\\','/')).resolve()
        if not file.is_relative_to(instance) or not file.is_file():
            raise ValueError(f'Invalid launcher classpath entry {path}')
        libs.append(file)
    cleanroom = one((f for f in libs if f.name.startswith('cleanroom-') and f.name.endswith('-universal.jar')), 'Cleanroom universal JAR')
    vanilla = one((f for f in libs if f.name == '1.12.2.jar'), 'Minecraft client JAR')
    asm = [one((f for f in libs if re.fullmatch(name+r'-\d[^/]*\.jar', f.name)), name) for name in ('asm','asm-commons')]
    mods = list((instance / 'game/mods').glob('*.jar'))
    needed = [one((m for m in mods if m.name.lower().startswith(prefix)),prefix) for prefix in MOD_PREFIXES]
    buildlibs = [f for f in libs if f.name.startswith(('guava-', 'log4j-api-', 'authlib-', 'netty-buffer-', 'netty-common-'))]
    with zipfile.ZipFile(cleanroom) as jar:
        for required in ('deobf_data-1.12.2.tsrg','binpatches.zip','com/cleanroommc/util/patch/BinDelta.class'):
            jar.getinfo(required)
    # The machine suites also compile against the installed providers' own APIs.
    return vanilla, cleanroom, asm, needed + sorted(set(mods) - set(needed)), buildlibs


def build(path, jdk, deps):
    vanilla, cleanroom, asm, mods, libs = deps
    classes, tool = path / 'classes', path / 'tools'
    classes.mkdir(); tool.mkdir()
    mapping, ref = path / 'client.tsrg', path / 'compile-client-srg.jar'
    with zipfile.ZipFile(cleanroom) as jar:
        mapping.write_bytes(jar.read('deobf_data-1.12.2.tsrg'))
    subprocess.run([jdk/'javac.exe','-encoding','UTF-8','-proc:none','-cp',os.pathsep.join(map(str,asm)),
                    '-d',tool,HERE/'CompileClassPath.java'],check=True)
    subprocess.run([jdk/'java.exe','-cp',os.pathsep.join(map(str,[tool,cleanroom,*asm])),
                    'CompileClassPath',mapping,vanilla,cleanroom,ref],check=True)
    # javac argument files also work under long Windows checkout names.
    flags = ['--release','8','-encoding','UTF-8','-Xlint:-options','-proc:none','-cp',
             os.pathsep.join(p.as_posix() for p in [ref,*mods,*libs]),'-d',classes.as_posix(),
             *(s.as_posix() for s in sorted((HERE / 'src').glob('*.java')))]
    args = path / 'javac.args'
    args.write_text('\n'.join('"'+s.replace('"','\\"')+'"' for s in flags),encoding='utf-8')
    subprocess.run([jdk/'javac.exe','-J-Dfile.encoding=UTF-8','@'+str(args)],check=True)
    out = path / 'gc112-mixed-factory.jar'
    with zipfile.ZipFile(out,'w',zipfile.ZIP_DEFLATED) as jar:
        for file in sorted(classes.rglob('*.class')):
            jar.write(file,file.relative_to(classes).as_posix())
    return out


def copy_instance(install, work, world, probe):
    src, dst = install/'instance', work/'instance'
    for folder in ('assets','libraries','natives','versions','cleanroom-cache'):
        source = src/folder
        if source.is_dir():
            shutil.copytree(source,dst/folder)
    shutil.copy2(src/'classpath.txt',dst/'classpath.txt')
    game = dst/'game'
    private = {'saves','backups','logs','screenshots','crash-reports','usercache.json','usernamecache.json',
               'session.lock','servers.dat','servers.dat_old','mixed-factory-results.txt','.gc112-benchmark-instance'}
    def exclude(folder, entries):
        if Path(folder) != src/'game':
            return []
        return [name for name in entries if name.lower() in private or name.lower().startswith(('xaerowaypoints','xaeroworldmap','config-backup-standard'))]
    shutil.copytree(src/'game',game,ignore=exclude)
    # Clean private reference worlds only through a copy. No hard links are made to source data.
    if world:
        shutil.copytree(world,game/'saves/gc112-mixed-factory',ignore=shutil.ignore_patterns('session.lock'))
    (work/'scripts').mkdir()
    shutil.copy2(install/'scripts/launch-greedycraft-112.ps1',work/'scripts')
    shutil.copytree(install/'bin',work/'bin')
    shutil.copy2(probe,game/'mods'/probe.name)
    opts = game/'options.txt'
    settings = opts.read_text(encoding='utf-8-sig').splitlines()
    overrides = {'overrideWidth':'1920','overrideHeight':'1080','fullscreen':'false'}
    settings = [line for line in settings if line.partition(':')[0] not in overrides]
    opts.write_text('\n'.join(settings+[k+':'+v for k,v in overrides.items()])+'\n',encoding='utf-8')
    (game/'.gc112-benchmark-instance').touch()
    return game


def validate(report):
    lines = report.read_text(encoding='utf-8').splitlines()
    if 'PASS' not in lines or 'END' not in lines or any(s.startswith('FAIL') for s in lines):
        raise ValueError(f'Production did not pass, see {report}')
    for phase, expected in PHASE_TICKS.items():
        if not any(s.startswith(f'TICK {phase} n={expected} ') for s in lines):
            raise ValueError(f'Missing {expected} server ticks for {phase}')
        if not any(s.startswith(f'FRAME {phase} ') for s in lines):
            raise ValueError(f'Missing frame samples for {phase}')
    if not any('menu_to_player_ms=' in s and 'framebuffer=1920x1080' in s for s in lines):
        raise ValueError('Missing 1920x1080 framebuffer measurement')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--install',type=Path,default=HERE.parents[1],help='extracted pack or repository with instance/')
    parser.add_argument('--jdk',type=Path,help='root of a full Windows JDK 25+')
    parser.add_argument('--world',type=Path,help='optional world directory containing level.dat to copy')
    parser.add_argument('--output',type=Path,help='a new empty run location (must not exist)')
    parser.add_argument('--profile',choices=['balanced','low60','high'],default='balanced')
    parser.add_argument('--suite',choices=['mixed','modular','technology','magic','altars','summoning-altars','ritual-variants','abyssal-life','networks','network-structures','storage','forestry-foundry','forestry-extra','forestry-modes','forestry-remaining','forestry-lifecycle','forestry-natural-swarm','transport','portal-structures','vanilla-structures','draconic-structures','linked-storage','automation-links','technical-functional','technical-coverage','extra-utilities','magic-functional','magic-coverage','astral-coverage','mirror-coverage','botanic-coverage','botanic-altars','flux-coverage','extra-utilities-rainbow','mekanism-transport-coverage','vanilla-end-coverage','xnet-coverage','astral-infrastructure','rftools-infrastructure','blood-infrastructure','ae2-infrastructure','thaumic-infrastructure','emc-infrastructure','thaumic-void','logistics-coverage','all'],default='mixed')
    parser.add_argument('--case', action='append', default=[], help='full case ID to run, repeatable for targeted checks')
    mode=parser.add_mutually_exclusive_group()
    mode.add_argument('--dry-run','-DryRun',action='store_true',help='read-only path and dependency validation')
    mode.add_argument('--build-only',action='store_true',help='compile the probe without running Minecraft')
    args=parser.parse_args()
    install=args.install.resolve(); world=args.world.resolve() if args.world else None
    out=(args.output or (Path(os.environ.get('TEMP') or Path.home())/('gc112-factory-'+uuid.uuid4().hex[:12]))).resolve()
    sources = [install, world] if world else [install]
    if out.exists() or any(out.is_relative_to(root) or root.is_relative_to(out) for root in sources):
        raise ValueError('Choose a new --output outside the install and source world')
    if world and not (world/'level.dat').is_file():
        raise ValueError('--world must contain level.dat')
    jdk=full_jdk(args.jdk,install); deps=inputs(install)
    print(f'Install: {install}\nJDK: {jdk.parent}\nWorld: {world or "new creative BoP world, seed 286612"}\nOutput: {out}\nProfile: {args.profile}')
    if args.dry_run:
        return
    out.mkdir(parents=True,exist_ok=False)
    build_dir=out/'build'; build_dir.mkdir()
    probe=build(build_dir,jdk,deps)
    print(f'Built {probe}',flush=True)
    if args.build_only:
        return
    game=copy_instance(install,out,world,probe)
    shell=shutil.which('pwsh.exe') or shutil.which('powershell.exe')
    if not shell:
        raise ValueError('PowerShell is required to run the pack launcher')
    subprocess.run([shell,'-NoProfile','-ExecutionPolicy','Bypass','-File',out/'scripts/launch-greedycraft-112.ps1',
                    '-JavaExe',jdk/'java.exe','-Profile',args.profile,'-PlayerName','Steve','-Wait','-VisibleWindow',
               '-LogOut',out/'client.log'],cwd=out,env=dict(os.environ,GC112_FACTORY_BENCHMARK='1',GC112_MACHINE_SUITE=args.suite,
                                              GC112_MACHINE_CASES=','.join(args.case)),check=True)
    report=game/'mixed-factory-results.txt'
    if args.suite == 'mixed':
        validate(report)
    else:
        lines=report.read_text(encoding='utf-8').splitlines()
        machines=[line for line in lines if line.startswith('MACHINE ')]
        if 'END' not in lines or 'SUITES_FINISHED' not in lines or not machines:
            raise ValueError(f'Incomplete machine suite, see {report}')
        if any(line.split(maxsplit=3)[2] != 'PASS' for line in machines) or any(line.startswith('FAIL') for line in lines):
            raise ValueError(f'Machine cases remain unresolved, see {report}')
    print(f'PASS {report}')


if __name__=='__main__':
    try:
        main()
    except (ValueError, OSError, KeyError, zipfile.BadZipFile, subprocess.CalledProcessError) as error:
        sys.exit(str(error))
