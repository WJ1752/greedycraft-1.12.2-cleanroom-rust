// SPDX-License-Identifier: MIT
//! C ABI v1 for FFM downcalls and JNI wrappers. Paths are length-delimited UTF-8.
//! Functions write outputs only on success (0). Negative statuses identify invalid
//! arguments (-1), invalid UTF-8 (-2), filesystem errors (-3), or a panic (-4).

use crate::warmer;
use std::ops::Range;
use std::panic::{UnwindSafe, catch_unwind};
use std::path::{Path, PathBuf};
use std::{slice, str};

const INVALID_ARGUMENT: i32 = -1;
const INVALID_UTF8: i32 = -2;
const IO_ERROR: i32 = -3;
const PANIC: i32 = -4;

fn status(f: impl FnOnce() -> Result<(), i32> + UnwindSafe) -> i32 {
    match catch_unwind(f) {
        Ok(Ok(())) => 0,
        Ok(Err(code)) => code,
        Err(_) => PANIC,
    }
}

fn address_range(address: usize, len: usize) -> Result<Range<usize>, i32> {
    if address == 0 || len == 0 || len > isize::MAX as usize {
        return Err(INVALID_ARGUMENT);
    }
    Ok(address..address.checked_add(len).ok_or(INVALID_ARGUMENT)?)
}

fn overlaps(a: &Range<usize>, b: &Range<usize>) -> bool {
    a.start < b.end && b.start < a.end
}

unsafe fn validate_path(ptr: *const u8, len: usize, outputs: &[*mut u64]) -> Result<PathBuf, i32> {
    let input = address_range(ptr.addr(), len)?;
    for (index, &output) in outputs.iter().enumerate() {
        let range = address_range(output.addr(), size_of::<u64>())?;
        // With u64 alignment checked, equal pointers are the only possible
        // overlapping outputs on platforms whose u64 alignment is 8. Compare
        // ranges directly so this check also works with smaller alignments.
        if !output.is_aligned() || overlaps(&input, &range) {
            return Err(INVALID_ARGUMENT);
        }
        for other in &outputs[..index] {
            if overlaps(&address_range(other.addr(), size_of::<u64>())?, &range) {
                return Err(INVALID_ARGUMENT);
            }
        }
    }
    // SAFETY: Caller supplies readable, initialized storage for the call;
    // range checks above exclude null, address overflow and oversized slices.
    let bytes = unsafe { slice::from_raw_parts(ptr, len) };
    let value = str::from_utf8(bytes).map_err(|_| INVALID_UTF8)?;
    if bytes.contains(&0) {
        return Err(INVALID_ARGUMENT);
    }
    Ok(Path::new(value).to_owned())
}

/// Returns the C ABI revision.
#[unsafe(no_mangle)]
pub extern "C" fn gc112_abi_version() -> u32 {
    1
}

/// Warms the given mods directory. Zero threads selects automatic parallelism.
/// Outputs report the scanned JAR count, bytes read, and corrupt JAR count.
///
/// # Safety
/// The caller must provide a readable allocation of `mods_dir_len` initialized
/// bytes and three distinct, aligned, writable u64 locations. Input and output
/// storage must remain live and disjoint for the call. Concurrent accesses must
/// respect Rust's shared-read and exclusive-write requirements.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn gc112_warm_mods(
    mods_dir_ptr: *const u8,
    mods_dir_len: usize,
    threads: u32,
    out_files: *mut u64,
    out_bytes: *mut u64,
    out_corrupt: *mut u64,
) -> i32 {
    status(|| {
        // SAFETY: The caller supplies readable path storage as documented.
        let path = unsafe {
            validate_path(
                mods_dir_ptr,
                mods_dir_len,
                &[out_files, out_bytes, out_corrupt],
            )?
        };
        let report = warmer::warm_mods(&path, threads as usize).map_err(|_| IO_ERROR)?;
        // SAFETY: Caller guarantees writable storage, validated for alignment
        // and pairwise disjointness before starting the scan.
        unsafe {
            out_files.write(report.jars_scanned);
            out_bytes.write(report.total_bytes_warmed);
            out_corrupt.write(report.corrupt_jars.len() as u64);
        }
        Ok(())
    })
}

/// Computes the streaming FNV-1a 64-bit digest of a file.
///
/// # Safety
/// The caller must provide a readable allocation of `path_len` initialized
/// bytes and a distinct, aligned, writable u64. Both must remain live for the
/// call, with exclusive write access to the output.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn gc112_fnv1a64_file(
    path_ptr: *const u8,
    path_len: usize,
    out_hash: *mut u64,
) -> i32 {
    status(|| {
        // SAFETY: Caller supplies readable path storage as documented.
        let path = unsafe { validate_path(path_ptr, path_len, &[out_hash])? };
        let hash = warmer::fnv1a64_file(&path).map_err(|_| IO_ERROR)?;
        // SAFETY: Caller guarantees writable storage and validation checked alignment.
        unsafe { out_hash.write(hash) };
        Ok(())
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::{fs, ptr};

    #[test]
    fn abi_scans_and_hashes() {
        assert_eq!(gc112_abi_version(), 1);
        let dir = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("target")
            .join(format!("ffi-test-{}", std::process::id()));
        fs::create_dir_all(&dir).unwrap();
        let file = dir.join("truncated.jar");
        fs::write(&file, b"hello").unwrap();
        let (mut files, mut bytes, mut corrupt, mut hash) = (0, 0, 0, 0);
        let path = dir.to_str().unwrap();
        let name = file.to_str().unwrap();
        // SAFETY: All path slices and distinct output variables outlive each call.
        unsafe {
            assert_eq!(
                gc112_warm_mods(
                    path.as_ptr(),
                    path.len(),
                    2,
                    &mut files,
                    &mut bytes,
                    &mut corrupt
                ),
                0
            );
            assert_eq!(gc112_fnv1a64_file(name.as_ptr(), name.len(), &mut hash), 0);
        }
        assert_eq!((files, bytes, corrupt), (1, 5, 1));
        assert_eq!(hash, 0xa430d84680aabd0b);
        fs::remove_file(&file).unwrap();
        // SAFETY: Path storage is live even though the named file was removed.
        assert_eq!(
            unsafe { gc112_fnv1a64_file(name.as_ptr(), name.len(), &mut hash) },
            IO_ERROR
        );
        assert_eq!(hash, 0xa430d84680aabd0b);
        fs::remove_dir(dir).unwrap();
    }

    #[test]
    fn abi_rejects_invalid_arguments_without_writing() {
        let (mut a, mut b, mut c) = (9, 10, 11);
        let invalid = [0xff];
        // SAFETY: Null/oversized/aliased arguments exercise checked rejection
        // paths. All other pointers refer to live buffers of the declared types.
        unsafe {
            assert_eq!(gc112_fnv1a64_file(ptr::null(), 1, &mut a), INVALID_ARGUMENT);
            assert_eq!(
                gc112_fnv1a64_file(invalid.as_ptr(), usize::MAX, &mut a),
                INVALID_ARGUMENT
            );
            assert_eq!(
                gc112_fnv1a64_file(invalid.as_ptr(), 1, ptr::null_mut()),
                INVALID_ARGUMENT
            );
            assert_eq!(
                gc112_fnv1a64_file(invalid.as_ptr(), 1, &mut a),
                INVALID_UTF8
            );
            assert_eq!(
                gc112_warm_mods(invalid.as_ptr(), 1, 0, &mut a, &mut b, &mut c),
                INVALID_UTF8
            );
            let output = &raw mut a;
            assert_eq!(
                gc112_warm_mods(invalid.as_ptr(), 1, 0, output, output, &mut c),
                INVALID_ARGUMENT
            );
        }
        assert_eq!((a, b, c), (9, 10, 11));
    }
}
