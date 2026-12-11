"""Shared offline tooling for the narrowly scoped, locally rebuilt mod JARs."""
import copy
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import subprocess
import struct
import sys
from zipfile import ZipFile

sys.dont_write_bytecode = True
HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
spec = importlib.util.spec_from_file_location('existing_raw_zip', ROOT / 'patches/fml-transformer-fastpath/build.py')
copier = importlib.util.module_from_spec(spec)
spec.loader.exec_module(copier)


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def default_jdk():
    return Path(os.environ.get('APPDATA', '')) / 'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon'


class Java:
    def __init__(self, jdk, work):
        self.jdk, self.work = jdk.resolve(), work.resolve()
        self.work.mkdir(parents=True, exist_ok=True)
        self.asm = sorted((ROOT / 'instance/libraries/org/ow2/asm').glob('*/9.10.1/*.jar'))
        self.asm_cp = os.pathsep.join(map(str, self.asm))

    def run(self, tool, args, name):
        args = list(map(str, args))
        if tool == 'javac':
            argfile = self.work / (name + '.args')
            argfile.write_text('\n'.join('"' + a.replace(chr(92), chr(92) * 2).replace(chr(34), chr(92) + chr(34)) + '"'
                                         for a in args) + '\n', encoding='utf-8')
            args = ['@' + str(argfile)]
        process = subprocess.run([str(self.jdk / 'bin' / (tool + '.exe')), *args], cwd=self.work,
                                 capture_output=True, text=True, encoding='utf-8', errors='replace')
        output = process.stdout + process.stderr
        (self.work / (name + '.log')).write_text(output, encoding='utf-8')
        if process.returncode:
            raise RuntimeError(name + ': ' + output[-7000:])
        return output


def signatures(jar):
    return [n for n in jar.namelist() if n.upper().startswith('META-INF/') and
            (n.upper().endswith(('.SF', '.RSA', '.DSA', '.EC')) or n.upper().rsplit('/', 1)[-1].startswith('SIG-'))]


def unsigned_manifest(data):
    sections = []
    for section in data.decode('utf-8').replace('\r\n', '\n').split('\n\n'):
        lines = []
        for line in section.splitlines():
            if line.startswith(' ') and lines:
                lines[-1] += line[1:]
            else:
                lines.append(line)
        kept = [line for line in lines if ':' in line and 'digest' not in line.split(':', 1)[0].lower()
                and line.split(':', 1)[0].lower() not in ('signature-version', 'magic')]
        if kept and not (len(kept) == 1 and kept[0].startswith('Name:')):
            wrapped = []
            for line in kept:
                raw = line.encode('utf-8')
                while len(raw) > 70:
                    cut = 70
                    while raw[cut] & 0xc0 == 0x80:
                        cut -= 1
                    wrapped.append(raw[:cut])
                    raw = b' ' + raw[cut:]
                wrapped.append(raw)
            sections.append(b'\r\n'.join(wrapped))
    return b'\r\n\r\n'.join(sections) + b'\r\n\r\n'


def prepare_unsigned(java, baseline, output, host):
    with ZipFile(baseline) as jar:
        removed = signatures(jar)
        fingerprints = [n for n in jar.namelist() if n.endswith('.class')
                        and b'certificateFingerprint' in jar.read(n)] if removed else []
        replacements = {}
        if removed:
            replacements['META-INF/MANIFEST.MF'] = unsigned_manifest(jar.read('META-INF/MANIFEST.MF'))
            annotation_cache = 'META-INF/fml_cache_annotation.json'
            if annotation_cache in jar.namelist():
                annotations = json.loads(jar.read(annotation_cache))
                for name in fingerprints:
                    for annotation in annotations.get(name[:-6], {}).get('annotations', []):
                        if annotation.get('name') == 'Lnet/minecraftforge/fml/common/Mod;':
                            annotation.get('values', {}).pop('certificateFingerprint', None)
                replacements[annotation_cache] = (json.dumps(annotations, indent=2) + chr(10)).encode('utf-8')
    if fingerprints:
        java.run('java', ['-Xverify:all', '-cp', os.pathsep.join([str(host), java.asm_cp]),
                         'UnsignedModJar', '--strip', baseline, output, *fingerprints], 'strip-fingerprints')
        replacements.update({n: (output / n).read_bytes() for n in fingerprints})
    return replacements, removed, fingerprints


def package(baseline, candidate, replacements, helpers, removed):
    # Reuse the repository's raw ZIP copier, adding only signature removal.
    with ZipFile(baseline) as before, baseline.open('rb') as raw, ZipFile(candidate, 'w') as after:
        after.comment = before.comment
        entries = before.infolist()
        offsets = [i.header_offset for i in entries] + [before.start_dir]
        assert len({i.filename for i in entries}) == len(entries)
        for index, info in enumerate(entries):
            if info.filename in removed:
                continue
            if info.filename in replacements:
                after.writestr(copy.copy(info), replacements[info.filename], compresslevel=9)
            else:
                raw.seek(offsets[index])
                copier.append_raw(after, info, raw.read(offsets[index + 1] - offsets[index]))
        for name, data in sorted(helpers.items()):
            info = copy.copy(entries[0])
            info.filename = name
            info.compress_type = 8
            info.extra = b''
            after.writestr(info, data, compresslevel=9)
    with ZipFile(baseline) as before, ZipFile(candidate) as after:
        assert after.namelist() == [n for n in before.namelist() if n not in removed] + sorted(helpers)
        untouched = 0
        for info in before.infolist():
            if info.filename in removed:
                continue
            emitted = after.getinfo(info.filename)
            metadata = copier.METADATA if info.filename not in replacements else tuple(
                a for a in copier.METADATA if a not in ('flag_bits', 'external_attr'))
            assert all(getattr(info, a) == getattr(emitted, a) for a in metadata), info.filename
            if info.filename not in replacements:
                assert before.read(info) == after.read(emitted), info.filename
                untouched += 1
        assert not signatures(after)
        if removed and 'META-INF/fml_cache_annotation.json' in after.namelist():
            assert b'certificateFingerprint' not in after.read('META-INF/fml_cache_annotation.json')
        assert after.testzip() is None
    return untouched


def verify_methods(before, after, changed=(), annotation_only=False, added=()):
    old_pool, old_fields, old_methods, old_attrs = copier.class_parts(before)
    new_pool, new_fields, new_methods, new_attrs = copier.class_parts(after)
    assert before[:8] == after[:8]
    assert before[10:old_pool] == after[10:old_pool]
    assert old_fields == new_fields
    assert [k for k, _ in old_methods] + list(added) == [k for k, _ in new_methods]
    for (key, old), (_, new) in zip(old_methods, new_methods):
        if key[0].decode() not in changed:
            assert old == new, key
    if not annotation_only:
        def attributes(data):
            offset = 2
            result = []
            for _ in range(int.from_bytes(data[:2], 'big')):
                length = struct.unpack_from('>I', data, offset + 2)[0]
                result.append(data[offset:offset + 6 + length])
                offset += 6 + length
            assert offset == len(data)
            return sorted(result)
        assert attributes(old_attrs) == attributes(new_attrs)


def install(target, candidate, original_sha, apply):
    if apply:
        if sha(target) != original_sha:
            raise RuntimeError('Target changed during acceptance; refusing overwrite')
        expected = sha(candidate)
        os.replace(candidate, target)
        assert sha(target) == expected


def report(path, value):
    path.write_text(json.dumps(value, indent=2, ensure_ascii=False) + '\n', encoding='utf-8')
    print(json.dumps(value, indent=2, ensure_ascii=False))
