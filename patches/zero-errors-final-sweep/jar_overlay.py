"""Overlay the current archive using the existing raw ZIP writer, including its audits."""
import contextlib
import hashlib
import importlib.util
import io
import json
from pathlib import Path
import shutil
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[2]

def overlay(source, output, replacements, audit):
    work = output.parent / (output.stem + '-overlay')
    work.mkdir(parents=True, exist_ok=True)
    spec = importlib.util.spec_from_file_location('gc112_raw_zip', ROOT / 'patches/foamfix-dedup-presize/raw_jar.py')
    writer = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(writer)
    with zipfile.ZipFile(source) as z:
        before = {n: z.read(n) for n in z.namelist()}
        assert len(before) == len(z.infolist()), 'Duplicate ZIP entries'
    changed = {n: data for n, data in replacements.items() if before.get(n) != data}
    current = source
    previous_argv = sys.argv
    try:
        for index, name in enumerate(sorted(changed.keys() & before.keys())):
            writer.ENTRY = name
            payload, candidate, entry_audit = (work / ('entry-' + str(index) + ext) for ext in ('.class', '.jar', '.json'))
            payload.write_bytes(changed[name])
            sys.argv = ['raw_jar.py', str(current), str(payload), str(candidate), str(entry_audit)]
            with contextlib.redirect_stdout(io.StringIO()):
                writer.main()
            current = candidate
        shutil.copyfile(current, output)
        with zipfile.ZipFile(output, 'a') as z:
            for name in sorted(changed.keys() - before.keys()):
                info = zipfile.ZipInfo(name, (2020, 1, 1, 0, 0, 0))
                info.compress_type = zipfile.ZIP_DEFLATED
                info.create_system, info.external_attr = 0, 0x20
                z.writestr(info, changed[name])
    finally:
        sys.argv = previous_argv
    with zipfile.ZipFile(output) as z:
        assert z.testzip() is None
        after = {n: z.read(n) for n in z.namelist()}
    assert all(after[n] == data for n, data in before.items() if n not in changed)
    assert all(after[n] == data for n, data in replacements.items())
    def raw_records(path):
        data = path.read_bytes()
        with zipfile.ZipFile(path) as z:
            ordered = sorted(z.infolist(), key=lambda i: i.header_offset)
            return {info.filename: data[info.header_offset:ordered[i+1].header_offset if i+1 < len(ordered) else z.start_dir]
                    for i, info in enumerate(ordered)}
    a, b = raw_records(source), raw_records(output)
    assert all(a[n] == b[n] for n in before if n not in changed), 'Unowned compressed record changed'
    result = {'source_sha256': hashlib.sha256(source.read_bytes()).hexdigest(),
              'output_sha256': hashlib.sha256(output.read_bytes()).hexdigest(),
              'changed_entries': sorted(changed.keys() & before.keys()),
              'added_entries': sorted(changed.keys() - before.keys()),
              'unchanged_entries_and_raw_records': len(before.keys() - changed.keys())}
    audit.write_text(json.dumps(result, indent=2) + '\n', encoding='utf-8')
    return result
