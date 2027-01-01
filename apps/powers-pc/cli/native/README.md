# Powers Rust diagnostics

With a Rust 2021 capable compiler on PATH, run `node native/install.mjs` from the CLI root on the host. Both CLI copies use the same per-user executable. Re-run after source updates. No Cargo downloads are needed.

Failed debug_run, repro and verify commands can include a diagnostic object. outputLine is one-based within the named captured stream, not a source file line. The scanner prefers specific errors over generic ones, checking stderr first. It is a heuristic, never a verification receipt. Successful commands, cancellations and timeouts do not trigger it.

Each redacted stream is limited to 1 MiB and a 1.5 second process timeout. Missing binaries, oversized input and unsupported output leave JavaScript diagnostics available. Set NOVA_RUST_DIAGNOSTICS=0 to disable it. The installer compiles before replacing the previous executable.
