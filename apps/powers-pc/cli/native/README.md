# Powers native diagnostics, protocol v2

Run `node native/install.mjs` from either CLI root on the host with Rust 2021 support. No Cargo dependencies. The installer compiles locally, probes the candidate and installed executable, and restores the previous same-version executable on a failed post-install probe. If interrupted, inspect the version-specific .installing directory before clearing a stale lock.

The helper filename uses a source digest. Identical releases can share it. Changed source requires a fresh install. The digest distinguishes versions and does not authenticate an executable. Set NOVA_RUST_DIAGNOSTICS=0 to disable native processing.

Only failed debug_run, repro and verify commands trigger diagnosis. Powers sends both redacted streams to one process with a shared 1500 ms timeout. The first argument specifies stderr byte length. Native memory for a line is capped at 16 KiB. The scanner consumes later lines even if a line exceeds that bound. Existing command capture limits still apply. JavaScript still buffers the original command output.

Results contain engine, stream, category and a one-based line in the captured, trimmed stream. Specific errors take priority over generic ones. Classification is advisory and can miss unusual or quoted errors. It never establishes success. Timeouts, invalid replies or unavailable executables leave ordinary JavaScript diagnostics in place.

Sensitive assignments can cause the remainder of a line to be masked. Avoid logging credentials. Previously written logs are not modified.

## Runtime verification

Run `node native/verify.mjs` from the CLI root with `rustc` on PATH. The test compiles the helper in a temporary user profile, exercises real compiler success and failure through Powers, checks log scanning, redaction and fallback, and forces a failed post-install probe to verify rollback. It leaves the existing installation untouched.
