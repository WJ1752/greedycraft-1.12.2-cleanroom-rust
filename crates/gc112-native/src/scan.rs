// SPDX-License-Identifier: MIT
#![forbid(unsafe_code)]

use std::fs::File;
use std::io::{self, BufReader, Read, Seek, SeekFrom};
use std::path::Path;

pub(crate) const CHUNK: usize = 256 * 1024;
const EOCD_LEN: usize = 22;

#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub(crate) struct Scan {
    pub(crate) bytes: u64,
    pub(crate) hash: u64,
    pub(crate) corrupt: bool,
    pub(crate) lines: u64,
    pub(crate) recipes: u64,
    pub(crate) stages: u64,
}

pub(crate) fn scan(path: &Path, jar: bool, verify_only: bool) -> io::Result<Scan> {
    let mut file = File::open(path)?;
    scan_file(&mut file, jar, verify_only, &mut vec![0; CHUNK])
}

pub(crate) fn scan_file(
    file: &mut File,
    jar: bool,
    verify_only: bool,
    buffer: &mut [u8],
) -> io::Result<Scan> {
    let mut result = Scan {
        hash: 0xcbf29ce484222325,
        ..Scan::default()
    };
    let mut line = Vec::new();
    let mut in_comment = false;
    loop {
        let n = match file.read(buffer) {
            Err(e) if e.kind() == io::ErrorKind::Interrupted => continue,
            read => read?,
        };
        if n == 0 {
            break;
        }
        let bytes = &buffer[..n];
        result.bytes += n as u64;
        for &b in bytes {
            result.hash = (result.hash ^ u64::from(b)).wrapping_mul(0x100000001b3);
        }
        if !jar && !verify_only {
            for part in bytes.split_inclusive(|&b| b == b'\n') {
                line.extend_from_slice(part);
                if part.ends_with(b"\n") {
                    count_line(&line, &mut in_comment, &mut result);
                    line.clear();
                }
            }
        }
    }
    if !line.is_empty() {
        count_line(&line, &mut in_comment, &mut result);
    }
    if jar {
        let mut reader = BufReader::new(file);
        result.corrupt = match valid_jar(&mut reader, result.bytes) {
            Err(e) if e.kind() == io::ErrorKind::UnexpectedEof => true,
            valid => !valid?,
        };
    }
    Ok(result)
}

/// Read into the OS page cache without hashing or reparsing an unchanged file.
pub(crate) fn warm_file(file: &mut File, buffer: &mut [u8]) -> io::Result<u64> {
    let mut bytes = 0;
    loop {
        match file.read(buffer) {
            Ok(0) => return Ok(bytes),
            Ok(n) => bytes += n as u64,
            Err(e) if e.kind() == io::ErrorKind::Interrupted => continue,
            Err(e) => return Err(e),
        }
    }
}

// Count physical lines and individual recipe/stage calls, skipping quoted text and comments.
fn count_line(line: &[u8], in_comment: &mut bool, result: &mut Scan) {
    result.lines += 1;
    let mut input = line;
    while !input.is_empty() {
        if *in_comment {
            let Some(end) = input.windows(2).position(|w| w == b"*/") else {
                break;
            };
            *in_comment = false;
            input = &input[end + 2..];
        } else if input.starts_with(b"/*") {
            *in_comment = true;
            input = &input[2..];
        } else if input.starts_with(b"//") || input[0] == b'#' {
            break;
        } else if matches!(input[0], b'"' | b'\'') {
            let quote = input[0];
            input = &input[1..];
            while let Some((&b, rest)) = input.split_first() {
                input = rest;
                if b == quote {
                    break;
                }
                if b == b'\\' && !input.is_empty() {
                    input = &input[1..];
                }
            }
        } else if input[0].is_ascii_alphabetic() {
            let end = input
                .iter()
                .position(|b| !b.is_ascii_alphanumeric() && !matches!(b, b'.' | b'_'))
                .unwrap_or(input.len());
            let name = &input[..end];
            input = input[end..].trim_ascii_start();
            if input.starts_with(b"(") {
                let recipe = name.windows(6).any(|w| w.eq_ignore_ascii_case(b"recipe"))
                    || name.eq_ignore_ascii_case(b"furnace.remove")
                    || name.eq_ignore_ascii_case(b"furnace.add");
                let stage = name.windows(5).any(|w| w.eq_ignore_ascii_case(b"stage"));
                result.recipes += u64::from(recipe);
                result.stages += u64::from(stage);
            }
        } else {
            input = &input[1..];
        }
    }
}

fn u16_at(bytes: &[u8], i: usize) -> u16 {
    u16::from_le_bytes(bytes[i..i + 2].try_into().unwrap())
}

fn u32_at(bytes: &[u8], i: usize) -> u32 {
    u32::from_le_bytes(bytes[i..i + 4].try_into().unwrap())
}

fn u64_at(bytes: &[u8], i: usize) -> u64 {
    u64::from_le_bytes(bytes[i..i + 8].try_into().unwrap())
}

fn valid_jar(reader: &mut BufReader<impl Read + Seek>, len: u64) -> io::Result<bool> {
    if len < 30 + 46 + EOCD_LEN as u64 {
        return Ok(false);
    }
    reader.rewind()?;
    let mut sig = [0; 4];
    reader.read_exact(&mut sig)?;
    if sig != *b"PK\x03\x04" {
        return Ok(false);
    }
    // EOCD can precede a full 65535-byte comment, including embedded signatures.
    let tail_len = len.min((EOCD_LEN + u16::MAX as usize) as u64);
    let start = len - tail_len;
    reader.seek(SeekFrom::Start(start))?;
    let mut tail = vec![0; tail_len as usize];
    reader.read_exact(&mut tail)?;
    for i in (0..=tail.len() - EOCD_LEN).rev() {
        let end = &tail[i..];
        if !end.starts_with(b"PK\x05\x06")
            || end.len() != EOCD_LEN + usize::from(u16_at(end, 20))
            || end[4..8] != [0; 4]
            || u16_at(end, 8) != u16_at(end, 10)
        {
            continue;
        }
        let mut directory_end = start + i as u64;
        let mut entries = u64::from(u16_at(end, 10));
        let mut size = u64::from(u32_at(end, 12));
        let mut offset = u64::from(u32_at(end, 16));
        if directory_end >= 20 {
            let mut locator = [0; 20];
            reader.seek(SeekFrom::Start(directory_end - 20))?;
            reader.read_exact(&mut locator)?;
            if locator.starts_with(b"PK\x06\x07") {
                let pos = u64_at(&locator, 8);
                if directory_end < 76
                    || pos > directory_end - 76
                    || u32_at(&locator, 4) != 0
                    || u32_at(&locator, 16) != 1
                {
                    continue;
                }
                reader.seek(SeekFrom::Start(pos))?;
                let mut record = [0; 56];
                reader.read_exact(&mut record)?;
                if !record.starts_with(b"PK\x06\x06")
                    || record[16..24] != [0; 8]
                    || u64_at(&record, 24) != u64_at(&record, 32)
                    || u64_at(&record, 4) != directory_end - 20 - pos - 12
                {
                    continue;
                }
                entries = u64_at(&record, 32);
                size = u64_at(&record, 40);
                offset = u64_at(&record, 48);
                directory_end = pos;
            }
        }
        if entries == 0
            || entries > size / 46
            || offset < 30
            || offset.checked_add(size) != Some(directory_end)
        {
            continue;
        }
        reader.seek(SeekFrom::Start(offset))?;
        let mut remaining = size;
        let mut header = [0; 46];
        let mut parsed = 0;
        while parsed < entries {
            if remaining < 46 {
                break;
            }
            reader.read_exact(&mut header)?;
            if !header.starts_with(b"PK\x01\x02") {
                break;
            }
            let variable = [28, 30, 32]
                .into_iter()
                .map(|i| u64::from(u16_at(&header, i)))
                .sum::<u64>();
            if remaining < 46 + variable {
                break;
            }
            remaining -= 46 + variable;
            reader.seek_relative(variable as i64)?;
            parsed += 1;
        }
        if parsed == entries && remaining == 0 {
            return Ok(true);
        }
    }
    Ok(false)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Cursor;

    #[test]
    fn checks_directory_and_zip_comment_boundary() {
        let mut jar = vec![0; 30 + 1 + 46 + 1 + 22];
        jar[..4].copy_from_slice(b"PK\x03\x04");
        jar[26] = 1;
        jar[30] = b'a';
        jar[31..35].copy_from_slice(b"PK\x01\x02");
        jar[59] = 1;
        jar[77] = b'a';
        jar[78..82].copy_from_slice(b"PK\x05\x06");
        jar[86] = 1;
        jar[88] = 1;
        jar[90] = 47;
        jar[94] = 31;
        jar[98..100].copy_from_slice(&u16::MAX.to_le_bytes());
        jar.extend(std::iter::repeat_n(0, u16::MAX as usize));
        let valid =
            |b: &[u8]| valid_jar(&mut BufReader::new(Cursor::new(b)), b.len() as u64).unwrap();
        assert!(valid(&jar));
        assert!(!valid(&jar[..jar.len() - 1]));
        jar[31] = 0;
        assert!(!valid(&jar));
    }

    #[test]
    fn script_calls_skip_comments_and_literals() {
        let mut result = Scan::default();
        let mut comment = false;
        for line in [
            b"/* recipes.add()".as_slice(),
            b"*/ recipes.remove(x); recipes.addShaped(y);",
            b"ItemStages.addItemStage(\"recipes.add()\"); // stage()",
            b"",
        ] {
            count_line(line, &mut comment, &mut result);
        }
        assert_eq!((result.lines, result.recipes, result.stages), (4, 2, 1));
    }
}
