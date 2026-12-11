"""Compile Java 8, preserve raw ZIP records, verify once, atomically install."""
from pathlib import Path
import copy
import hashlib
import importlib.util
import json
import os
import shutil
import struct
import subprocess
import sys
import zlib
from zipfile import ZipFile

sys.dont_write_bytecode = True
from fixtures import write_sources

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
WORK = HERE / '.work'
JDK = Path(r'C:\Users\HP\AppData\Roaming\sunrise\launcher\minecraft\runtime\java-runtime-epsilon\windows-x64\java-runtime-epsilon')
JAR = ROOT / 'instance/game/mods/binnie-mods-1.12.2-2.5.1.203.jar'
OWNER = 'binnie/extratrees/machines/lumbermill/recipes/LumbermillRecipeManager'
HELPER = 'binnie/extratrees/machines/lumbermill/recipes/LumbermillRecipeIndex'
KEY = (b'getRecipeWithPlanksOutput', b'(Lnet/minecraft/item/ItemStack;Lnet/minecraft/world/World;)Lnet/minecraft/item/ItemStack;')
spec = importlib.util.spec_from_file_location('raw_zip_io', ROOT / 'patches/fml-transformer-fastpath/build.py')
existing = importlib.util.module_from_spec(spec)
spec.loader.exec_module(existing)


def require(value, message):
    if not value:
        raise AssertionError(message)


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def run(tool, args):
    result = subprocess.run([str(JDK / 'bin' / (tool + '.exe')), *map(str, args)],
                            cwd=ROOT, capture_output=True, text=True, encoding='utf-8', errors='replace')
    if result.stdout:
        print(result.stdout, end='', flush=True)
    if result.returncode:
        raise RuntimeError(result.stderr)
    return result.stdout


def pool_strings(data):
    strings, pos, i = {}, 10, 1
    count = int.from_bytes(data[8:10], 'big')
    sizes = {3:4,4:4,5:8,6:8,7:2,8:2,9:4,10:4,11:4,12:4,15:3,16:2,17:4,18:4,19:2,20:2}
    while i < count:
        tag = data[pos]
        pos += 1
        if tag == 1:
            length = int.from_bytes(data[pos:pos+2], 'big')
            pos += 2
            strings[i] = data[pos:pos+length]
            pos += length
        else:
            pos += sizes[tag]
            if tag in (5, 6):
                i += 1
        i += 1
    return strings


def attributes(member, strings):
    pos, result = 8, []
    for _ in range(int.from_bytes(member[6:8], 'big')):
        length = int.from_bytes(member[pos+2:pos+6], 'big')
        result.append((strings[int.from_bytes(member[pos:pos+2], 'big')], member[pos:pos+6+length]))
        pos += 6 + length
    require(pos == len(member), 'Trailing method bytes')
    return result


def replace_code(original, emitted):
    op, header, methods, tail = existing.class_parts(original)
    np, _, new_methods, _ = existing.class_parts(emitted)
    require(original[:8] == emitted[:8] and original[10:op] == emitted[10:op], 'Pool/version changed')
    old_strings, new_strings = pool_strings(original), pool_strings(emitted)
    replacement = dict(new_methods)[KEY]
    new_code = dict(attributes(replacement, new_strings))[b'Code']
    rewritten = []
    for key, member in methods:
        if key == KEY:
            member = member[:8] + b''.join(new_code if name == b'Code' else raw
                                          for name, raw in attributes(member, old_strings))
        rewritten.append(member)
    result = (emitted[:np] + header + struct.pack('>H', len(methods))
              + b''.join(rewritten) + tail)
    rp, rh, rm, rt = existing.class_parts(result)
    require(header == rh and tail == rt and original[:8] == result[:8], 'Class/field metadata changed')
    require([k for k, _ in methods] == [k for k, _ in rm], 'Method order/signatures changed')
    for (key, before), (_, after) in zip(methods, rm):
        if key == KEY:
            require(before[:8] == after[:8], 'Target signature changed')
            require([(n,b) for n,b in attributes(before, old_strings) if n != b'Code']
                    == [(n,b) for n,b in attributes(after, pool_strings(result)) if n != b'Code'],
                    'Target non-Code attributes changed')
            require(before != after, 'Target not patched')
        else:
            require(before == after, 'Unrelated method changed: ' + repr(key))
    return result, len(methods)-1


def verify_archive(source, candidate, replacements, helpers):
    with ZipFile(source) as old, ZipFile(candidate) as new:
        require(old.testzip() is None and new.testzip() is None, 'ZIP CRC failure')
        require(new.namelist() == old.namelist() + sorted(helpers), 'ZIP order changed')
        require(old.comment == new.comment, 'ZIP comment changed')
        old_bytes, new_bytes = source.read_bytes(), candidate.read_bytes()
        old_infos, new_infos = old.infolist(), new.infolist()
        for i, info in enumerate(old_infos):
            after = new_infos[i]
            require(all(getattr(info, key) == getattr(after, key) for key in existing.METADATA),
                    'ZIP metadata changed: ' + info.filename)
            if info.filename in replacements:
                require(new.read(after) == replacements[info.filename], 'Replacement differs')
            else:
                old_end = old_infos[i+1].header_offset if i+1 < len(old_infos) else old.start_dir
                new_end = new_infos[i+1].header_offset
                require(old_bytes[info.header_offset:old_end] == new_bytes[after.header_offset:new_end],
                        'Raw ZIP entry changed: ' + info.filename)
                require(old.read(info) == new.read(after), 'Payload changed: ' + info.filename)
        for name, data in helpers.items():
            require(new.read(name) == data, 'Helper differs')
        return len(old_infos)-len(replacements)


def write_overlay(source, candidate, replacements, helpers):
    # Reuse raw-copy registration, including the original target's ZIP flags.
    # zipfile.writestr resets data-descriptor flags even when passed a copied ZipInfo.
    with ZipFile(source) as old, ZipFile(candidate, 'w') as new:
        new.comment = old.comment
        data = source.read_bytes()
        infos = old.infolist()
        require(len(set(old.namelist())) == len(infos), 'Duplicate ZIP entries')
        for i, info in enumerate(infos):
            end = infos[i+1].header_offset if i+1 < len(infos) else old.start_dir
            raw = data[info.header_offset:end]
            if info.filename in replacements:
                payload = replacements[info.filename]
                if info.compress_type == 8:
                    compressor = zlib.compressobj(9, zlib.DEFLATED, -15)
                    compressed = compressor.compress(payload) + compressor.flush()
                else:
                    require(info.compress_type == 0, 'Unsupported compression')
                    compressed = payload
                header_size = 30 + sum(struct.unpack_from('<HH', raw, 26))
                header = bytearray(raw[:header_size])
                crc = zlib.crc32(payload) & 0xffffffff
                sizes = (crc, len(compressed), len(payload))
                descriptor = bytearray(raw[header_size+info.compress_size:])
                if info.flag_bits & 8:
                    descriptor_offset = 4 if descriptor[:4] == b'PK\x07\x08' else 0
                    require(len(descriptor) >= descriptor_offset+12, 'Missing ZIP data descriptor')
                    struct.pack_into('<III', descriptor, descriptor_offset, *sizes)
                    for j, value in enumerate(sizes):
                        if struct.unpack_from('<I', header, 14+j*4)[0] != 0:
                            struct.pack_into('<I', header, 14+j*4, value)
                else:
                    struct.pack_into('<III', header, 14, *sizes)
                raw = bytes(header) + compressed + bytes(descriptor)
                info = copy.copy(info)
                info.CRC, info.compress_size, info.file_size = sizes
            existing.append_raw(new, info, raw)
        # Use the same established helper-entry metadata as the shared overlay.
        from zipfile import ZipInfo, ZIP_DEFLATED
        for name, payload in sorted(helpers.items()):
            require(name not in old.namelist(), 'Helper already exists')
            info = ZipInfo(name, date_time=(1980,1,1,0,0,0))
            info.compress_type = ZIP_DEFLATED
            info.create_system = 3
            info.external_attr = 0o100644 << 16
            new.writestr(info,payload,compresslevel=9)


def main():
    WORK.mkdir(exist_ok=True)
    current_sha = sha(JAR)
    source = WORK / 'input.jar'
    shutil.copy2(JAR, source)
    with ZipFile(source) as archive:
        require(HELPER+'.class' not in archive.namelist(), 'Already patched')
        require(not any(n.upper().startswith('META-INF/') and n.upper().endswith(('.SF','.RSA','.DSA','.EC'))
                        for n in archive.namelist()), 'Signed archive')
        original = archive.read(OWNER+'.class')
    api, classes, tools = (WORK / name for name in ['api','classes','tools'])
    for directory in [api, classes, tools]:
        directory.mkdir(exist_ok=True)
    sources = write_sources(WORK / 'fixtures')
    run('javac', ['--release','8','-encoding','UTF-8','-proc:none','-d',api,*sources])
    run('javac', ['--release','8','-encoding','UTF-8','-proc:none','-cp',api,'-d',classes,
                  HERE / 'LumbermillRecipeIndex.java'])
    asm = [ROOT / ('instance/libraries/org/ow2/asm/'+name+'/9.10.1/'+name+'-9.10.1.jar')
           for name in ['asm','asm-tree','asm-analysis']]
    asm_cp = os.pathsep.join(map(str, asm))
    run('javac', ['--release','8','-encoding','UTF-8','-proc:none','-cp',asm_cp,'-d',tools,
                  HERE / 'PatchLumbermill.java'])
    cleanroom = ROOT / 'instance/libraries/com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar'
    with ZipFile(cleanroom) as forge:
        mappings = forge.read('deobf_data-1.12.2.tsrg').decode('utf-8')
    for mapping in ['fi net/minecraft/util/NonNullList', 'a (II)Z func_194133_a',
                    'func_174888_l', 'func_70299_a', 'func_77571_b', 'func_77572_b', 'func_77569_a']:
        require(mapping in mappings, 'Missing installed SRG mapping: ' + mapping)
    tool_cp = os.pathsep.join([str(tools),asm_cp])
    patch_output = run('java', ['-Xverify:all','-cp',tool_cp,
                               'PatchLumbermill',source,classes,cleanroom])
    manager_path = classes / (OWNER+'.class')
    manager, preserved_methods = replace_code(original, manager_path.read_bytes())
    manager_path.write_bytes(manager)
    patch_output += run('java', ['-Xverify:all','-cp',tool_cp,'PatchLumbermill','--verify',
                                 manager_path,classes / (HELPER+'.class')])
    helper = (classes / (HELPER+'.class')).read_bytes()
    require(all(int.from_bytes(data[6:8], 'big') == 52 for data in [manager,helper]), 'Not Java 8')
    guava = sorted((ROOT / 'instance/libraries/com/google/guava/guava').glob('*/*.jar'))
    require(guava, 'Installed Guava not found')
    cp = os.pathsep.join(map(str,[api,classes,source,*guava]))
    run('javac', ['--release','8','-encoding','UTF-8','-proc:none','-cp',cp,'-d',api,
                  HERE / 'AcceptanceTest.java'])
    for directory in [api,classes,tools]:
        require(all(int.from_bytes(p.read_bytes()[6:8], 'big') == 52 for p in directory.rglob('*.class')),
                'Compiled class not Java 8: ' + str(directory))
    test_log = run('java', ['-Xverify:all','-Xms128m','-Xmx512m','-cp',cp,'AcceptanceTest'])
    tests = json.loads(test_log.strip().splitlines()[-1])
    (HERE / 'test-results.txt').write_text(patch_output + test_log,encoding='utf-8')
    require(tests['status'] == 'PASS' and tests['differential_comparisons'] >= 100, 'Tests failed')
    candidate = WORK / 'verified.jar'
    replacements = {OWNER+'.class':manager}
    helpers = {HELPER+'.class':helper}
    write_overlay(source,candidate,replacements,helpers)
    preserved_entries = verify_archive(source,candidate,replacements,helpers)
    report = dict(old_sha256=current_sha,new_sha256=sha(candidate),java_major=52,
                  preserved_methods=preserved_methods,preserved_entries=preserved_entries,
                  raw_zip_records_preserved=True,zip_crc='PASS',asm_basic_verifier='PASS',
                  jdk25_verify_all='PASS (actual patched manager loaded without initialization; exact method probes and helper executed against fixture APIs)',
                  installed_forge_binnie_abi='PASS',
                  minecraft_launched=False,tests=tests,changed_entries=sorted(replacements),
                  added_entries=sorted(helpers),installed=True)
    require(sha(JAR) == current_sha, 'Target changed during verification')
    os.replace(candidate,JAR)
    require(sha(JAR) == report['new_sha256'], 'Installed digest differs')
    (HERE / 'verification.json').write_text(json.dumps(report,indent=2)+'\n',encoding='utf-8')
    (HERE / 'test-results.txt').write_text(patch_output + test_log,encoding='utf-8')
    shutil.rmtree(WORK)
    print(json.dumps(report,indent=2),flush=True)


if __name__ == '__main__':
    main()
