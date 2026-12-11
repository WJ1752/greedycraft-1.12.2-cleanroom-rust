"""Reuse the existing menu acceptance harness inside this worker's ignored directory."""
import importlib.util
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
PREVIOUS = ROOT / 'patches/startup-blitz-v2'
sys.path.insert(0, str(PREVIOUS))
import build
spec = importlib.util.spec_from_file_location('previous_live_qa', PREVIOUS / 'live_qa.py')
qa = importlib.util.module_from_spec(spec)
spec.loader.exec_module(qa)
mode = sys.argv[1] if len(sys.argv) > 1 else 'before'
work = HERE / '.work' / mode
work.mkdir(parents=True, exist_ok=True)
(work / 'qa').mkdir(exist_ok=True)
(work / 'qa/StartupProbe.java').write_bytes((PREVIOUS / 'qa/StartupProbe.java').read_bytes())
qa.HERE = work
qa.BUILD = work
qa.QA = work / 'acceptance'
qa.GAME = qa.QA / 'instance/game'
build.HERE = work
build.BUILD = work
build.JARS = {}
qa.main()
