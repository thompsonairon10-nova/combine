# Shell failure diagnostics

Only failed commands reach Rust. The first 16,384 UTF-16 units are scanned locally for storage, permission, dependency, compiler or test failures. Unknown results retain the generic failure type. No command execution, permission changes or automatic retries are added.

Install the Rust aarch64-linux-android target with rustup. The standalone Nova build auto-detects it. Set NOVA_RUST_RECOVERY=1 to require compilation or 0 to omit it. For a source-only checkout such as Combine, run `sh native/build.sh "$PWD/libnova_recovery.so"` and stage that library under lib/arm64-v8a in the Android packaging pipeline. Verify the final APK contains the library.

Run `rustc --edition 2021 --test native/recovery.rs -o /tmp/nova-tests && /tmp/nova-tests`. Check.kt is a host JNI smoke test. Compile it with NovaRustRecovery.kt and use the argument native with a host cdylib on java.library.path, or absent without one.
