#![cfg_attr(not(test), no_std)]
use core::ffi::c_void;

#[cfg(not(test))]
#[panic_handler]
fn panic(_: &core::panic::PanicInfo) -> ! { loop { core::hint::spin_loop() } }

// Values match NovaRustRecovery. Unknown output keeps the existing recovery path.
fn classify(log: &[u8]) -> i32 {
    for line in log.split(|&b| b == b'\n') {
        let line = line.trim_ascii_start();
        if matches!(line.first(), Some(b'"' | b'\'' | b'>' | b'$' | b'#' | b'`')) { continue; }
        let head = line.split(|b| matches!(b, b'"' | b'\'' | b'`')).next().unwrap_or_default();
        let has = |s: &[u8]| head.windows(s.len()).any(|w| w.eq_ignore_ascii_case(s));
        if has(b"no space left on device") || has(b"ENOSPC") { return 1; }
        if has(b"permission denied") || has(b"EACCES:") { return 2; }
        if has(b"command not found") || has(b"cannot find module") ||
           has(b"no such file or directory") || has(b"ModuleNotFoundError:") { return 3; }
        if has(b"unresolved reference") || has(b": error:") || line.starts_with(b"error[") ||
           line.starts_with(b"e: file:") || has(b"SyntaxError:") { return 4; }
        if has(b"AssertionError") || has(b"assertion failed") || line.starts_with(b"not ok ") { return 5; }
    }
    0
}

// JNI 1.4 stable table slots, GetDirectBufferAddress and GetDirectBufferCapacity.
// Only called with a private, freshly filled direct ByteBuffer. No retained pointers.
#[no_mangle]
pub unsafe extern "system" fn Java_com_nova_agent_NovaRustRecovery_diagnose(
    env: *const *const *const c_void, _: *mut c_void, buf: *mut c_void
) -> i32 {
    type Env = *const *const *const c_void;
    if env.is_null() || buf.is_null() { return 0; }
    let capacity: unsafe extern "system" fn(Env, *mut c_void) -> i64 =
        core::mem::transmute(*(*env).add(231));
    let n = capacity(env, buf);
    if !(1..=65536).contains(&n) { return 0; }
    let address: unsafe extern "system" fn(Env, *mut c_void) -> *const u8 =
        core::mem::transmute(*(*env).add(230));
    let data = address(env, buf);
    if data.is_null() { return 0; }
    classify(core::slice::from_raw_parts(data, n as usize))
}

#[test]
fn signals() {
    for (n, s) in ["ok", "ENOSPC", "Permission denied", "command not found",
                   "error[E0001]", "not ok 2"].iter().enumerate() {
        assert_eq!(classify(s.as_bytes()), n as i32);
    }
    assert_eq!(classify(b"\"Permission denied\""), 0);
}
