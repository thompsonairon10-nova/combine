# Nova Snaga Python Runner Isolation

Nova Snaga executes dynamically created Python tools only inside an operating-system sandbox. Python AST and text-pattern checks remain useful diagnostics, but they are not security controls.

## Platform boundaries

- On macOS, `sandbox-exec` confines reads from the owner's home to the tool's own workspace, denies writes outside that workspace, blocks network access unless `http_get` is declared, and blocks child-process creation unless `shell_exec` is declared.
- On Linux, `bwrap` is required. It exposes the system read-only, hides the owner's home except for the tool workspace, gives the tool a private `/tmp`, and isolates networking unless `http_get` is declared. Child processes remain inside that namespace.
- Unsupported platforms or missing sandbox runtimes fail closed. Python code is never run unsandboxed as a fallback.

Each run has a bounded timeout and bounded captured output. Tool entrypoints are resolved and checked to remain inside the registered tool workspace. Credentials are not passed in the tool environment.

## Verification

Run `python3 tests/test_snaga_runtime_sandbox.py` on macOS. The integration tests exercise a normal run and attempts to read a neighboring home file, write outside the workspace, use the network, and spawn a child process without the declared capability. Linux bubblewrap behavior requires verification on a Linux host with `bwrap` installed.

The runner supports only these operating-system controls. A manifest capability grants the corresponding scoped behavior, and source scanning alone never grants isolation.
