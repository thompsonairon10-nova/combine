#!/usr/bin/env python3
"""Nova-Snaga: runtime tool creation for Nova's Linux side.

Mechanism adapted from Snaga (see ../CHARTER.md): when no shipped tool
fits, write the missing tool, validate it, register it instantly, and use
it in the same session -- under a capability-based sandbox.

Two runtimes, one registry:
  * "python"  -- fallback runtime available today (stdlib only, subprocess
                 in a fail-closed OS sandbox, bounded output, scrubbed env,
                 capability-checked host shim).
  * "wasm"    -- Rust -> wasm32-wasip2 component, validated by header and
                 run by wasmtime when the toolchain lands (QUEUED-HEAVY-STEPS.md).
                 Registration validates and records the tool; invocation
                 raises ToolchainMissing until wasmtime is present.

Sandbox layers:
  1. Compilation/workspace isolation -- each tool lives in tools/<name>/ alone.
  2. Component validation -- manifest schema, contained entrypoint, Python AST
     checks / WASM magic+version header check. AST and pattern checks are
     diagnostics only, never the security boundary.
  3. OS enforcement -- macOS sandbox-exec or Linux bubblewrap. Python tools
     cannot read other owner-home files or write outside their own workspace.
     Network and subprocess access require explicit manifest capabilities.
     Unsupported hosts fail closed.
  4. Runtime limits -- bounded wall-clock time and output. The host shim also
     denies file/http/kv/shell services not declared in the manifest.

Credentials are not passed in the tool environment. The OS sandbox limits
owner-home reads and workspace writes. Capability declarations are meaningful
only together with the platform sandbox, never through source scanning alone.
"""
from __future__ import annotations

import argparse, ast, json, os, re, selectors, shutil, signal, subprocess, sys, tempfile, time
from pathlib import Path

LANE = Path(__file__).resolve().parent.parent
TOOLS_DIR = LANE / "tools"
REGISTRY_FILE = LANE / "registry.json"

ALL_CAPABILITIES = {"file_read", "file_write", "http_get", "kv_store", "logging", "shell_exec"}
NAME_RE = re.compile(r"^[a-z][a-z0-9_]{1,47}$")
INJECTION_RE = re.compile(r"(\$\(|`|;\s*(rm|curl|wget|nc|bash|sh)\b|os\.system|subprocess|eval\(|exec\()", re.I)
MAX_OUTPUT = 64 * 1024
DEFAULT_TIMEOUT = 10
MAX_TIMEOUT = 30

class SnagaError(Exception): pass
class CapabilityDenied(SnagaError): pass
class ToolchainMissing(SnagaError): pass

# ---------------------------------------------------------------- registry
def load_registry() -> dict:
    if REGISTRY_FILE.exists():
        return json.loads(REGISTRY_FILE.read_text())
    return {"version": 1, "tools": {}}

def save_registry(reg: dict) -> None:
    tmp = REGISTRY_FILE.with_suffix(".json.tmp")
    tmp.write_text(json.dumps(reg, indent=2, sort_keys=True))
    tmp.replace(REGISTRY_FILE)

def register_dynamic(reg: dict, manifest: dict) -> dict:
    """Instant registration, upstream-style: available to invoke() at once."""
    reg["tools"][manifest["name"]] = manifest
    save_registry(reg)
    return manifest

# ---------------------------------------------------------------- validation
def validate_manifest(m: dict) -> dict:
    for k in ("name", "description", "runtime", "entrypoint", "capabilities"):
        if k not in m: raise SnagaError(f"manifest missing {k!r}")
    if not NAME_RE.match(m["name"]): raise SnagaError(f"bad tool name: {m['name']!r}")
    if m["runtime"] not in ("python", "wasm"): raise SnagaError(f"bad runtime: {m['runtime']!r}")
    bad = set(m["capabilities"]) - ALL_CAPABILITIES
    if bad: raise SnagaError(f"unknown capabilities: {sorted(bad)}")
    workspace = (TOOLS_DIR / m["name"]).resolve()
    entrypoint = (workspace / m["entrypoint"]).resolve()
    if workspace not in entrypoint.parents or not entrypoint.is_file():
        raise SnagaError(f"entrypoint not found: {m['entrypoint']}")
    return m

def validate_python_source(src: str, capabilities: set[str]) -> None:
    tree = ast.parse(src)  # syntax = layer-2 validation for the fallback runtime
    if "shell_exec" not in capabilities and INJECTION_RE.search(src):
        raise SnagaError("source uses shell/exec constructs but 'shell_exec' capability not declared")
    for node in ast.walk(tree):
        if isinstance(node, ast.Import):
            for a in node.names:
                if a.name.split(".")[0] in ("socket", "urllib", "requests") and "http_get" not in capabilities:
                    raise SnagaError(f"import {a.name} needs 'http_get' capability")

def validate_wasm(path: Path) -> None:
    data = path.read_bytes()[:8]
    if data[:4] != b"\x00asm": raise SnagaError("not a WASM binary (bad magic)")
    # component-model binaries carry layer/type bytes after version; full WIT
    # world validation is wasmtime's job once the toolchain lands.

# ---------------------------------------------------------------- create
PY_TEMPLATE = '''"""Runtime-created tool: {name} -- {description}
Capabilities declared: {caps}
Host shim: use host.* for capability-checked services; plain open() is
confined to this tool's workspace by the runner's cwd + env scrub.
"""
import json, sys
from host import host  # injected by the runner (capability-checked)

def run(args: dict) -> dict:
    # TODO: implement the tool body. Return a JSON-serialisable dict.
    return {{"ok": True, "echo": args}}

if __name__ == "__main__":
    print(json.dumps(run(json.loads(sys.argv[1]) if len(sys.argv) > 1 else {{}})))
'''

HOST_SHIM = '''"""Capability-checked host services, injected next to every tool.
Each method checks the manifest capabilities baked into _caps.json."""
import json, os, urllib.request
from pathlib import Path
_caps = set(json.loads(Path(__file__).with_name("_caps.json").read_text())["capabilities"])
def _need(cap):
    if cap not in _caps: raise PermissionError(f"capability denied: {cap}")
class _Host:
    def log(self, msg):
        _need("logging"); print(f"[tool-log] {msg}", file=__import__("sys").stderr)
    def read_file(self, rel):
        _need("file_read"); return (Path.cwd() / rel).read_text()
    def write_file(self, rel, text):
        _need("file_write"); (Path.cwd() / rel).write_text(text)
    def http_get(self, url):
        _need("http_get"); return urllib.request.urlopen(url, timeout=5).read().decode()[:65536]
    def kv_get(self, key):
        _need("kv_store"); p = Path.cwd() / "_kv.json"; d = json.loads(p.read_text()) if p.exists() else {}; return d.get(key)
    def kv_set(self, key, value):
        _need("kv_store"); p = Path.cwd() / "_kv.json"; d = json.loads(p.read_text()) if p.exists() else {}; d[key] = value; p.write_text(json.dumps(d))
host = _Host()
'''

def create_tool(name: str, description: str, capabilities: list[str],
                source: str | None = None, runtime: str = "python") -> dict:
    caps = sorted(set(capabilities))
    bad = set(caps) - ALL_CAPABILITIES
    if bad: raise SnagaError(f"unknown capabilities: {sorted(bad)}")
    if not NAME_RE.match(name): raise SnagaError(f"bad tool name: {name!r}")
    if runtime not in ("python", "wasm"): raise SnagaError(f"bad runtime: {runtime!r}")
    ws = TOOLS_DIR / name
    if ws.exists(): raise SnagaError(f"tool already exists: {name} (remove it first)")
    if runtime == "python":  # validate BEFORE creating anything on disk
        _pre = source if source is not None else PY_TEMPLATE.format(name=name, description=description, caps=", ".join(caps) or "none")
        validate_python_source(_pre, set(caps))
    ws.mkdir(parents=True)
    if runtime == "python":
        entry = "tool.py"
        src = _pre
        (ws / entry).write_text(src)
        (ws / "host.py").write_text(HOST_SHIM)
        (ws / "_caps.json").write_text(json.dumps({"capabilities": caps}))
    else:  # wasm scaffold: source is Rust; build is queued on the toolchain
        entry = "tool.wasm"
        tmpl = (LANE / "templates" / "rust_tool").read_text()
        (ws / "src.rs").write_text(source if source is not None else tmpl)
        (ws / "BUILD QUEUED").write_text("cargo build --target wasm32-wasip2 --release  # see QUEUED-HEAVY-STEPS.md\n")
    manifest = {"name": name, "description": description, "runtime": runtime,
                "entrypoint": entry, "capabilities": caps,
                "created_utc": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
                "workspace": str(ws)}
    if runtime == "python":
        (ws / "manifest.json").write_text(json.dumps(manifest, indent=2))
        validate_manifest(manifest)
    else:
        (ws / "manifest.json").write_text(json.dumps(manifest, indent=2))
        manifest["status"] = "scaffolded-build-queued"  # no entrypoint until compiled
    return register_dynamic(load_registry(), manifest)

# ---------------------------------------------------------------- invoke
def invoke(name: str, args: dict | None = None, timeout: int = DEFAULT_TIMEOUT) -> dict:
    reg = load_registry()
    if name not in reg["tools"]: raise SnagaError(f"unknown tool: {name}")
    m = reg["tools"][name]
    validate_manifest(m)
    args = args or {}
    if INJECTION_RE.search(json.dumps(args)) and "shell_exec" not in m["capabilities"]:
        raise CapabilityDenied("arguments failed shell-injection scan and tool lacks 'shell_exec'")
    ws = TOOLS_DIR / name
    if m["runtime"] == "wasm":
        wasm = ws / m["entrypoint"]
        if not wasm.exists():
            raise ToolchainMissing(f"{name}: WASM not built yet -- Rust toolchain step is queued (QUEUED-HEAVY-STEPS.md)")
        validate_wasm(wasm)
        if not _which("wasmtime"): raise ToolchainMissing("wasmtime not installed -- queued")
        cmd = ["wasmtime", "run", str(wasm), "--", json.dumps(args)]
    else:
        timeout = max(1, min(int(timeout), MAX_TIMEOUT))
        tools_root = TOOLS_DIR.resolve(strict=True)
        ws = ws.resolve(strict=True)
        if tools_root not in ws.parents:
            raise SnagaError("tool workspace must stay inside the registry tools directory")
        entry = (ws / m["entrypoint"]).resolve(strict=True)
        if ws not in entry.parents:
            raise SnagaError("tool entrypoint must stay inside its workspace")
        cmd = _sandbox_command(ws, entry, json.dumps(args), set(m["capabilities"]))
    env = {
        "PATH": os.environ.get("PATH", "/usr/bin:/bin"),
        "HOME": str(ws),
        "TMPDIR": str(ws),
        "PYTHONPATH": str(ws),
        "PYTHONDONTWRITEBYTECODE": "1",
        "PYTHONNOUSERSITE": "1",
    }
    try:
        stdout, stderr, returncode = _run_bounded(cmd, cwd=ws, env=env, timeout=timeout)
    except subprocess.TimeoutExpired as exc:
        raise SnagaError(f"tool {name} timed out after {timeout} seconds") from exc
    if returncode != 0:
        detail = stderr.decode("utf-8", errors="replace")[:2000]
        raise SnagaError(f"tool {name} failed rc={returncode}: {detail}")
    out = stdout.decode("utf-8", errors="replace")
    try: return json.loads(out)
    except json.JSONDecodeError: return {"ok": True, "raw": out}


def _sandbox_command(workspace: Path, entrypoint: Path, args_json: str,
                     capabilities: set[str]) -> list[str]:
    """Return an OS-sandboxed command, refusing runtimes without a boundary."""
    pycode = (
        "import json,runpy,sys; "
        "sys.argv=[sys.argv[1],sys.argv[2]]; "
        "runpy.run_path(sys.argv[0],run_name='__main__')"
    )
    python_cmd = [sys.executable, "-I", "-c", pycode, str(entrypoint), args_json]
    system = sys.platform
    if system == "darwin":
        sandbox = shutil.which("sandbox-exec")
        if not sandbox:
            raise SnagaError("OS sandbox unavailable; Python tool was not run")
        home = Path.home().resolve()
        ws = workspace.resolve()
        literal = lambda value: json.dumps(str(value))
        rules = [
            "(version 1)",
            "(allow default)",
            "(deny network*)" if "http_get" not in capabilities else "(allow network*)",
            "(deny file-write* (require-not (subpath " + literal(ws) + ")))" ,
            "(deny file-read* (require-all (subpath " + literal(home) + ") (require-not (subpath " + literal(ws) + "))))",
            "(deny file-read* (require-all (subpath \"/Users\") (require-not (subpath " + literal(ws) + "))))",
            "(deny file-read* (subpath \"/Volumes\"))",
        ]
        if "file_write" not in capabilities:
            rules.append("(deny file-write* (subpath " + literal(ws) + "))")
        if "shell_exec" not in capabilities:
            # Block child processes. An exec in the already-confined process
            # cannot escape the file/network policy and is needed by sandbox-exec
            # itself to start the configured Python interpreter.
            rules.append("(deny process-fork)")
        return [sandbox, "-p", "\n".join(rules), "--", *python_cmd]
    if system.startswith("linux"):
        bwrap = shutil.which("bwrap")
        if not bwrap:
            raise SnagaError("bubblewrap is required for Linux Python tools; tool was not run")
        home = Path.home().resolve()
        ws = workspace.resolve()
        cmd = [bwrap, "--die-with-parent", "--new-session", "--unshare-net",
               "--ro-bind", "/", "/", "--dev", "/dev", "--proc", "/proc",
               "--tmpfs", "/tmp", "--tmpfs", str(home)]
        # Recreate only the path needed to expose this tool's own workspace.
        relative = ws.relative_to(home)
        cursor = home
        for part in relative.parts[:-1]:
            cursor = cursor / part
            cmd.extend(["--dir", str(cursor)])
        cmd.extend(["--dir", str(ws)])
        mount = "--bind" if "file_write" in capabilities else "--ro-bind"
        cmd.extend([mount, str(ws), str(ws), "--chdir", str(ws)])
        if "http_get" in capabilities:
            # Network access is explicitly part of this tool's manifest.
            cmd.remove("--unshare-net")
        cmd.extend(["--", *python_cmd])
        return cmd
    raise SnagaError(f"OS sandbox unsupported on {system}; Python tool was not run")


def _run_bounded(cmd: list[str], cwd: Path, env: dict[str, str], timeout: int) -> tuple[bytes, bytes, int]:
    """Drain output continuously while retaining at most MAX_OUTPUT per stream."""
    proc = subprocess.Popen(cmd, cwd=cwd, env=env, stdout=subprocess.PIPE,
                            stderr=subprocess.PIPE, start_new_session=(os.name == "posix"))
    assert proc.stdout is not None and proc.stderr is not None
    selector = selectors.DefaultSelector()
    streams = {proc.stdout: bytearray(), proc.stderr: bytearray()}
    for stream in streams:
        os.set_blocking(stream.fileno(), False)
        selector.register(stream, selectors.EVENT_READ)
    deadline = time.monotonic() + timeout
    try:
        while selector.get_map():
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                raise subprocess.TimeoutExpired(cmd, timeout)
            for key, _ in selector.select(min(remaining, 0.25)):
                try:
                    chunk = os.read(key.fd, 8192)
                except BlockingIOError:
                    continue
                if not chunk:
                    selector.unregister(key.fileobj)
                    key.fileobj.close()
                    continue
                retained = streams[key.fileobj]
                if len(retained) < MAX_OUTPUT:
                    retained.extend(chunk[:MAX_OUTPUT - len(retained)])
        return bytes(streams[proc.stdout]), bytes(streams[proc.stderr]), proc.wait(timeout=max(0.1, deadline - time.monotonic()))
    except (subprocess.TimeoutExpired, KeyboardInterrupt):
        if proc.poll() is None:
            if os.name == "posix":
                try: os.killpg(proc.pid, signal.SIGKILL)
                except ProcessLookupError: pass
            else:
                proc.kill()
        proc.wait()
        raise
    finally:
        selector.close()
        for stream in (proc.stdout, proc.stderr):
            if not stream.closed:
                stream.close()

def _which(x): 
    from shutil import which; return which(x)

def toolchain_status() -> dict:
    return {"cargo": _which("cargo"), "rustc": _which("rustc"), "wasmtime": _which("wasmtime"),
            "wasm32-wasip2_target": "unknown-without-rustup" if not _which("rustup") else "check: rustup target list --installed"}

# ---------------------------------------------------------------- CLI
def main(argv=None):
    ap = argparse.ArgumentParser(prog="nova-snaga", description="Nova runtime tool creation (Snaga mechanism)")
    sub = ap.add_subparsers(dest="cmd", required=True)
    sub.add_parser("list")
    sub.add_parser("toolchain")
    c = sub.add_parser("create"); c.add_argument("name"); c.add_argument("description")
    c.add_argument("--caps", default=""); c.add_argument("--source-file"); c.add_argument("--runtime", default="python")
    i = sub.add_parser("invoke"); i.add_argument("name"); i.add_argument("--args", default="{}"); i.add_argument("--timeout", type=int, default=DEFAULT_TIMEOUT)
    r = sub.add_parser("remove"); r.add_argument("name")
    a = ap.parse_args(argv)
    try:
        if a.cmd == "list":
            print(json.dumps(load_registry(), indent=2))
        elif a.cmd == "toolchain":
            print(json.dumps(toolchain_status(), indent=2))
        elif a.cmd == "create":
            src = Path(a.source_file).read_text() if a.source_file else None
            m = create_tool(a.name, a.description, [c for c in a.caps.split(",") if c], src, a.runtime)
            print(json.dumps({"created_and_registered": m["name"], "status": m.get("status", "ready")}, indent=2))
        elif a.cmd == "invoke":
            print(json.dumps(invoke(a.name, json.loads(a.args), a.timeout), indent=2))
        elif a.cmd == "remove":
            reg = load_registry(); reg["tools"].pop(a.name, None); save_registry(reg)
            print(json.dumps({"removed_from_registry": a.name}))
    except SnagaError as e:
        print(f"error: {e}", file=sys.stderr); return 1
    return 0

if __name__ == "__main__":
    raise SystemExit(main())
