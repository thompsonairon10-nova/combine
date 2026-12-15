# Nova elevation + phone update — 2026-12-09

This record covers the two changes made on 2026-12-09:

1. **Elevated runtime** — Nova's PC tool lane now runs as a full local
   administrator (one UAC approval, logon task). The phone/pairing link was
   not modified.
2. **Phone update** — rebuilt and signed vc226 / 15.5.134 from the Dec 9
   source, and served it for the phone to fetch.

The interactive `nova-powers` window that was already open (PID 16884,
Windows Terminal) is a separate user-level session and stays user-level.

---

## 1. Elevated runtime

### Files

| File | Role |
|---|---|
| `autostart/install-nova-elevated.ps1` | One-time elevated installer (UAC). Registers the task, retires the user-level MCP + keepalive/worker, starts the supervisor. |
| `autostart/start-nova-elevated.ps1` | Supervisor run by the task. Owns **only** the MCP server (17658) and `nova-local-runtime-keepalive.ps1 -Elevated`. Never touches the NOVA1 stream/pairing listener. |
| `autostart/start-nova-powers.ps1` | User-level startup. Now skips the 17658 MCP block when `.nova-cli\nova-elevated-runtime.on` exists; stream listener unchanged. |
| `autostart/nova-local-runtime-keepalive.ps1` | Added `-Elevated` switch and a marker early-return, so a user-level start cannot race the elevated owner. |

Deployed copies live in `C:\Users\Watson\.nova-cli\startup\` (the task
references that path); `C:\Users\Watson\NovaCLI\nova-local-runtime-keepalive.ps1`
is the live keepalive path.

### Task

- Name: **Nova Elevated Runtime**
- Trigger: AtLogOn (interactive user)
- RunLevel: **Highest**
- Action: `powershell -NoProfile -WindowStyle Hidden -ExecutionPolicy Bypass -File "...\start-nova-elevated.ps1"`

### Verified after installation

- Task `State=Running`, `RunLevel=Highest`.
- `.nova-cli/nova-elevated-status.json`: `elevated: true`,
  `mcpListening: true`, `workerRunning: true`.
- MCP `tools/list`: **65 tools** on `http://127.0.0.1:17658/mcp`.
- NOVA1 stream listener on 17655 stayed on its existing PID (untouched).
- Evidence from the tool lane itself (`nova_powers_run_command`):
  - `BUILTIN\Administrators` → **Enabled group** (not deny-only)
  - `Mandatory Label\High Mandatory Level`
  - `fsutil dirty query C:` → exit 0 (`Volume - C: is NOT Dirty`)
  - `SeDebugPrivilege` enabled; `SeLoadDriverPrivilege`,
    `SeImpersonatePrivilege`, `SeTakeOwnership`, `SeBackup/Restore` present

### What this is — and is not

- **Is:** elevated administrator = high-integrity user mode. Services,
  HKLM (including `HKLM\SYSTEM`), drivers, tasks, most of the filesystem.
- **Can reach:** SYSTEM-level user-mode execution via a `LocalSystem`
  service.
- **Is not:** kernel mode / ring 0. That requires loading driver code.
  Kernel access is a separate project (WDK driver + signing; on Secure
  Boot/HVCI systems, test signing requires changing boot security). Not
  enabled by this change.

### Rollback

```powershell
Unregister-ScheduledTask -TaskName 'Nova Elevated Runtime' -Confirm:$false
Remove-Item "$env:USERPROFILE\.nova-cli\nova-elevated-runtime.on" -Force
# then start the user-level stack again
& "$env:USERPROFILE\.nova-cli\startup\start-nova-powers.ps1"
```

---

## 2. Phone update

| | |
|---|---|
| Version | **227** / `15.5.135` (current; replaces 226) |
| Size | 21,672,144 bytes |
| SHA-256 | `d2c9b9b7816757ef57dbb94f9a3e38f565fc0c53081da2c9bd27febe42fffcc5` |
| URL | `https://desktop-tsl2l30.tail90a916.ts.net:8443/Nova-parity-dev.apk` |
| Signer | v2/v3 valid; SHA-256 `0602b9af6ecedfcafbe6f2b84d0d7e45c333c6e1ef5a7057d6308b631c8d389b` |

What changed in 227: the Sister turn gate no longer refuses and drops an
arriving `Sister ...` ask while a Sister run is live. It queues the ask in
arrival order (bounded at 10) and starts it automatically when the current
run settles; Stop clears the queue and says how many were dropped. The old
build posted a notice and then lost the request. Source commit
`403b981` in `thompsonairon10-nova/nova` (`main`).

Superseded build: **226** / `15.5.134`,
SHA-256 `f6e32ca735cb5d34b564af955697aae20c177cfa7aa6b881b77241cd55de03a7`
(21,672,144 bytes, same URL).

The phone fetches through `nova_update` (`mode=fetch`), verifies the staged
file from itself, then offers the installer; the final install tap is the
owner's.

Served over a **dedicated** tailnet HTTPS port (8443) so the existing
`/` and `/mcp` handlers on 443 were not modified.

### Build portability fixes (staging copy only)

The Windows staging build needed two changes in `workshop/build-nova/build.sh`:

1. The minSdk post-build gate used `grep -q "sdkVersion:'$MINSDK'"`; this
   toolchain's `aapt2` prints `minSdkVersion:'26'` (capital `S`), so the
   gate now uses `grep -qi`.
2. The bridge-method census reads two pinned lists from the original build
   VM (`~/workspace/nova-fw-phone1/work/bridge-methods.txt`,
   `~/workspace/nova-native/work/bridge-delta.txt`) and uses that host's
   `dexdump`. When those inputs are absent, the staging build skips **only**
   that gate with a loud message; every other gate stays fatal. Its
   security-critical negative half (forbidden subsystem traces in the shipped
   dexes + binary manifest) is run independently against the signed APK and
   passes.

All other post-build gates pass: signature, badging (vc/vn/minSdk/targetSdk/
launcher/permissions), asset SHA pins, dex surface, packaged libs, NEEDED
census.

---

## 3. Security note

This grants an AI agent a full administrator token on the PC. She can change
her own code and permissions, so the per-action approval gate on consequential
tools is now the real boundary, not Windows. Kernel-mode access was **not**
granted and should be treated as a separate, higher-risk project.
