"""Build the early feed guard on the current JAR; the final-sweep runner verifies and installs."""
import argparse
import importlib.util
from pathlib import Path
import runpy
import shutil
import sys

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
OUT = HERE / 'out'
TARGET = ROOT / 'instance/game/mods/JustEnoughCharacters-1.12.0-3.5.0.jar'
ENTRY = 'me/towdium/jecharacters/util/FeedFetcher.class'

def build(coremod=None):
    OUT.mkdir(exist_ok=True)
    before = OUT / 'baseline.jar'
    if not before.exists():
        shutil.copyfile(TARGET, before)
    support = runpy.run_path(str(ROOT / 'patches/abyssalcraft-startup/build.py'))
    candidate = Path(coremod) if coremod else ROOT / 'patches/abyssalcraft-startup/.build/gc112-abyssalcraft-startup-1.0.jar'
    classes = OUT / 'classes'
    support['compile_java'](classes, [HERE / 'PatchFeedFetcher.java', HERE / 'EarlyFeedVerifier.java'], candidate)
    support['run']([support['JDK'] / 'bin/java.exe', '-Xverify:all', '-cp',
        support['classpath'](classes, candidate, *support['DEPS']), 'PatchFeedFetcher', TARGET, classes])
    spec = importlib.util.spec_from_file_location('gc112_overlay', ROOT / 'patches/zero-errors-final-sweep/jar_overlay.py')
    writer = importlib.util.module_from_spec(spec); spec.loader.exec_module(writer)
    output = OUT / TARGET.name
    result = writer.overlay(TARGET, output, {ENTRY: (classes / ENTRY).read_bytes()}, OUT / 'preservation.json')
    # The patched JAR precedes every original dependency; no runtime transformer is created.
    support['run']([support['JDK'] / 'bin/java.exe', '-Xverify:all', '-cp',
        support['classpath'](classes, output, candidate, *support['DEPS']), 'EarlyFeedVerifier'])
    assert all(int.from_bytes(path.read_bytes()[6:8], 'big') == 52 for path in classes.rglob('*.class'))
    print('JECharacters candidate SHA-256', result['output_sha256'])
    return output

if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--coremod')
    build(parser.parse_args().coremod)
