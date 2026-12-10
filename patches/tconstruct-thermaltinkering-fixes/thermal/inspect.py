"""Offline inspection; every generated file stays beside this script."""
import hashlib
from pathlib import Path
import re
import subprocess
import zipfile

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[2]
JAR = REPO / 'instance/game/mods/ThermalTinkering-1.12.2-2.0.1.jar'
LOGS = REPO.parent / 'launch-60s-qa/startup-wave3-final'
EVIDENCE = HERE / 'evidence'
EVIDENCE.mkdir(exist_ok=True)

def javap(jar, name, output):
    result = subprocess.run(['javap', '-c', '-p', '-s', '-classpath', str(jar), name],
                            capture_output=True, check=True)
    (EVIDENCE / output).write_bytes(result.stdout)
    return result.stdout.decode('utf-8', errors='replace')

print(javap(JAR, 'me.samboycoding.thermaltinkering.ThermalTinkering', 'original.javap.txt'))
pattern = re.compile(r'[[]thermaltinkering[]]: Fluid (\S+) should have at least one ingot "([^"]+)"')
records = {}
for filename in ('latest.log', 'smoke-client.log'):
    text = (LOGS / filename).read_text(encoding='utf-8', errors='replace')
    errors = [(i, match.group(1), match.group(2), line)
              for i, line in enumerate(text.splitlines(), 1)
              for match in [pattern.search(line)] if match]
    records[filename] = [(fluid, ore) for _, fluid, ore, _ in errors]
    (EVIDENCE / (filename + '.fluid-errors.tsv')).write_text(
        'line\tfluid\tlegacy_ore\tmessage\n' + '\n'.join(
            '%s\t%s\t%s\t%s' % record for record in errors) + '\n', encoding='utf-8')
    print(filename, 'errors=', len(errors), 'unique=', len(set(fluid for _, fluid, _, _ in errors)),
          'sha256=', hashlib.sha256((LOGS / filename).read_bytes()).hexdigest())
    print(', '.join(fluid for _, fluid, _, _ in errors))
assert records['latest.log'] == records['smoke-client.log']
assert len(records['latest.log']) == 86
print('Original JAR SHA256:', hashlib.sha256(JAR.read_bytes()).hexdigest())
with zipfile.ZipFile(JAR) as jar:
    for name in jar.namelist():
        if not name.endswith('.class') and not name.endswith('/'):
            print(name, jar.read(name).decode('utf-8', errors='replace')[:2000])
