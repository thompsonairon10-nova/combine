# Wireless Phone Control & Network Stack (verified 2026-12-16)

Owner's network stack — every route below was executed and verified live on this Mac (airons-macbook-pro, Tailscale 100.109.8.46).

## Wireless ADB over Tailscale (cable-free phone control) — VERIFIED
- Device: Samsung SM-A166U at `100.80.5.3:5555` (adb over Tailscale WiFi, no USB).
- ADB binary: `/Users/aironthompson/platform-tools/adb`
- Check: `adb devices` → `100.80.5.3:5555  device` = authorized.
- Shell: `adb -s 100.80.5.3:5555 shell <cmd>` (verified: getprop, uptime).
- Screenshot: `adb -s 100.80.5.3:5555 exec-out screencap -p > /tmp/shot.png` → 1080x2340 PNG (~256KB).
- UI control: `cmd statusbar expand-notifications` / `collapse` works over WiFi.
- Second A16 profile `airons-a16` (100.121.25.5) may be offline — always re-check `Tailscale status`.

## Tailscale mesh — VERIFIED
- CLI: `/Applications/Tailscale.app/Contents/MacOS/Tailscale status`
- Mac = 100.109.8.46; phone 100.80.5.3 shows `active; direct` (peer-to-peer, no relay).

## SSH tunnel — VERIFIED
- Local tunnel on port 9123 serving a test page: verify with `curl -s http://localhost:9123/` → `tunnel-test-page-12345`.

## MCP servers on this Mac — VERIFIED
- Mine: port 17655 `/mcp` (JSON-RPC 2.0, bearer-token gated; auth error response = protocol proof, token lives in config, never echo it).
- Antigravity: port 17663 `/mcp` (JSON-RPC 2.0, bearer gated).
- Probe: POST initialize `{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"probe","version":"1"}}}`.
- Port map: 17655 MCP HTTP, 17663 Antigravity MCP, 17659+17661 phone display, 17662 Nova UI, 4096 opencode, 11434 Ollama, 5037 ADB server, 8123 Python service, 9123 SSH tunnel.

## WiFi & Network Health ladder (MS-support method, adapted to macOS) — VERIFIED
Run in order, first failing layer is the problem:
1. Link: `ifconfig en0 | grep 'status: active'`
2. Gateway: `route -n get default` → ping gateway (192.168.4.1, ~6ms)
3. DNS: `dig +short <host>`
4. External: `ping -c 1 1.1.1.1` (~22-60ms)
5. TCP: `nc -z -w 2 1.1.1.1 443`
6. Multiple hosts: ping github.com (isolates single-site outages)

## Speed baseline (recorded 2026-12-16) — VERIFIED
- Tool: built-in `networkQuality` (no install needed).
- Baseline: downlink ~98 Mbps, uplink ~37 Mbps, idle latency ~44ms.
- Known trait: bufferbloat — under load latency spikes to ~560ms (106 RPM). Heavy transfers (APK pushes, clones) should be throttled/scheduled to avoid laggy-feeling network.
- Any future "slow" complaint: re-run `networkQuality` and compare to this baseline to separate link vs ISP.

## Lessons
- `which scrcpy` fails because scrcpy lives at `~/.scrcpy/` (not on PATH); skill file exists at Nova-Powers-CLI/skills/scrcpy-screen-mirroring-mac.md.
- WiFi SSID/BSSID gets redacted in some tool output; use ipconfig getsummary + link-quality proxies (loss/latency) instead.
- `networkQuality` takes ~25s; grep its SUMMARY block.
- Long inline commands get truncated — write scripts to file first.
- memory remember with bare `text` can store empty — always verify with recall and re-store if value comes back "".

## Owner rule (2026-12-16)
- NEVER change/re-pair/reconnect any pairing or connection setting (ADB wireless, Tailscale, phone link, MCP, tunnels) without asking the owner first AND showing a plan first (what changes, why, rollback). Status checks and reads are always fine; only settings changes are gated.

## This machine hardware profile (verified 2026-12-16)
- MacBook Pro Retina 15" Late 2013 (MacBookPro11,3), Intel Core i7-4980HQ @ 2.80GHz (8 threads, Haswell, Iris Pro 5200), 16 GB RAM.
- macOS 15.8.3 Sequoia build 24H241 — ABOVE official max (Big Sur) => OpenCore Legacy Patcher in use; OS updates via OLP, Metal/GPU slower on Haswell.
- Hostname airons-macbook-pro, Tailscale IP 100.109.8.46.
