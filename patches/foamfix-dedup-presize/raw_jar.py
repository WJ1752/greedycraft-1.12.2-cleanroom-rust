"""Replace one entry while copying every other ZIP local record verbatim."""
import copy
import hashlib
import io
import json
from pathlib import Path
import re
import struct
import sys
import zipfile

ENTRY = "pl/asie/foamfix/client/deduplicator/Deduplicator.class"


def require(condition, message):
    if not condition:
        raise ValueError(message)


def central_records(data, start, count):
    records = []
    position = start
    for _ in range(count):
        require(data[position:position + 4] == b"PK\x01\x02", "Invalid central directory")
        lengths = struct.unpack_from("<HHH", data, position + 28)
        end = position + 46 + sum(lengths)
        records.append(data[position:end])
        position = end
    return records, position


def main():
    baseline, replacement, output, audit = map(Path, sys.argv[1:])
    original = baseline.read_bytes()
    payload = replacement.read_bytes()
    with zipfile.ZipFile(baseline) as source:
        entries = source.infolist()
        names = [entry.filename for entry in entries]
        require(len(names) == len(set(names)), "Duplicate ZIP entries")
        require(ENTRY in names, "Missing target entry")
        require(not any(re.match(r"META-INF/[^/]+\.(SF|RSA|DSA|EC)$", name, re.I)
                        for name in names), "Refusing signed JAR")
        eocd = len(original) - 22 - len(source.comment)
        require(original[eocd:eocd + 4] == b"PK\x05\x06", "Invalid end record")
        disk, cd_disk, disk_count, count, cd_size, cd_offset = struct.unpack_from(
            "<HHHHII", original, eocd + 4)
        require(disk == cd_disk == 0 and disk_count == count == len(entries)
                and count < 65535 and cd_offset == source.start_dir, "Unsupported ZIP layout")
        records, central_end = central_records(original, cd_offset, count)
        require(central_end == eocd == cd_offset + cd_size, "Unexpected ZIP trailer")
        temporary = io.BytesIO()
        with zipfile.ZipFile(temporary, "w") as single:
            single.writestr(copy.copy(source.getinfo(ENTRY)), payload)
        packed = temporary.getvalue()
        with zipfile.ZipFile(io.BytesIO(packed)) as single:
            new_local = packed[:single.start_dir]
            new_central = central_records(packed, single.start_dir, 1)[0][0]

        ordered = sorted(entries, key=lambda entry: entry.header_offset)
        output_bytes = bytearray(original[:ordered[0].header_offset])
        offsets = {}
        raw_records = {}
        for index, entry in enumerate(ordered):
            end = ordered[index + 1].header_offset if index + 1 < count else cd_offset
            raw_records[entry.filename] = original[entry.header_offset:end]
            offsets[entry.filename] = len(output_bytes)
            output_bytes.extend(new_local if entry.filename == ENTRY
                                else raw_records[entry.filename])
        new_cd_offset = len(output_bytes)
        for entry, record in zip(entries, records):
            updated = bytearray(new_central if entry.filename == ENTRY else record)
            struct.pack_into("<I", updated, 42, offsets[entry.filename])
            output_bytes.extend(updated)
        trailer = bytearray(original[eocd:])
        struct.pack_into("<II", trailer, 12, len(output_bytes) - new_cd_offset, new_cd_offset)
        output_bytes.extend(trailer)
        output.write_bytes(output_bytes)

        with zipfile.ZipFile(output) as patched:
            require(patched.namelist() == names, "Entry inventory/order changed")
            require(patched.testzip() is None, "Bad ZIP CRC")
            changed = [name for name in names if source.read(name) != patched.read(name)]
            require(changed == [ENTRY], f"Unexpected changed entries: {changed}")
            new_order = sorted(patched.infolist(), key=lambda entry: entry.header_offset)
            for index, entry in enumerate(new_order):
                end = (new_order[index + 1].header_offset
                       if index + 1 < count else patched.start_dir)
                if entry.filename != ENTRY:
                    require(output_bytes[entry.header_offset:end] == raw_records[entry.filename],
                            f"Raw local record changed: {entry.filename}")
        report = {
            "entry_count": count, "changed_entries": changed,
            "unchanged_entries": count - 1,
            "unchanged_raw_local_records": count - 1,
            "baseline_sha256": hashlib.sha256(original).hexdigest(),
            "patched_sha256": hashlib.sha256(output_bytes).hexdigest(),
            "jar_unsigned": True,
        }
        audit.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
        print(json.dumps(report))


if __name__ == "__main__":
    main()
