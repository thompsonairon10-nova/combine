#!/usr/bin/env python3
"""Powers watchdog (Harness 2, part 1): automatic error detection +
self-heal for Sister CLI + MCP/UI/stream daemons.

Runs every 60s via LaunchAgent com.nova.powerswatchdog. Checks:
  - MCP daemon   http://127.0.0.1:17658/health   (system/com.nova.powers.mcp)
  - UI daemon    http://127.0.0.1:17660/api/status (system/com.nova.powers.ui)
  - Stream agent http://127.0.0.1:17655/health   (gui/com.nova.powers.stream)
  - Sister CLI   a node nova-powers.mjs process exists
  - Sister intake worker  cli/nova-sister-worker.mjs process exists
    (phone chat jobs; died unhealed in the 2026-12-13 07:28
    restart and silently ate a claimed "Hey" job)
Heals daemons via launchctl kickstart (bootstrap from plist if unloaded),
and relaunches the CLI in its own Terminal window. An intentional CLI
exit writes /tmp/nova-powers-stopped (Sister code) — while that marker
exists the watchdog leaves the CLI off. Crashes write no marker -> healed.
"""
import json
import os
import subprocess
import sys
import time
import urllib.request

HOME = os.path.expanduser("~")
REPO = os.path.join(HOME, "Nova-Powers-CLI")
STOP_FILE = "/tmp/nova-powers-stopped"
NODE = os.path.expanduser("~/.nvm/versions/node/v22.24.0/bin/node")

SERVICES = [
    # name, health_url, launchctl target, plist candidates
    ("mcp", "http://127.0.0.1:17658/health", "system/com.nova.powers.mcp",
     ["/Library/LaunchDaemons/com.nova.powers.mcp.daemon.plist"]),
    ("ui", "http://127.0.0.1:17660/api/status", "system/com.nova.powers.ui",
     ["/Library/LaunchDaemons/com.nova.powers.ui.daemon.plist"]),
    ("stream", "http://127.0.0.1:17655/health", f"gui/{os.getuid()}/com.nova.powers.stream",
     [os.path.join(HOME, "Library/LaunchAgents/com.nova.powers.stream.plist")]),
]


def log(msg):
    print(f"[{time.strftime('%H:%M:%S')} powers-watchdog] {msg}", flush=True)


def healthy(url, timeout=5):
    try:
        with urllib.request.urlopen(url, timeout=timeout) as r:
            return r.status == 200
    except Exception:
        return False


def sudo_launchctl(args, timeout=60):
    return subprocess.run(["sudo", "-n", "launchctl", *args], capture_output=True, text=True, timeout=timeout)


def heal_daemon(name, url, target, plists):
    log(f"{name} down — kickstart {target}")
    domain = target.split("/")[0]
    r = sudo_launchctl(["kickstart", "-k", target])
    if r.returncode != 0:
        plist = next((p for p in plists if os.path.exists(p)), None)
        if plist:
            log(f"{name} kickstart failed rc={r.returncode} — bootstrapping {plist}")
            sudo_launchctl(["bootstrap", domain, plist])
            sudo_launchctl(["kickstart", "-k", target])
    for _ in range(10):
        if healthy(url):
            log(f"{name} healed")
            return True
        time.sleep(2)
    log(f"{name} still down after heal attempt")
    return False


TS_CLI = "/Applications/Tailscale.app/Contents/MacOS/Tailscale"


def funnel_on():
    try:
        out = subprocess.run([TS_CLI, "funnel", "status"], capture_output=True, text=True, timeout=30).stdout
        return ":10000 (Funnel on)" in out
    except Exception:
        return False


def heal_funnel():
    if funnel_on():
        return "on"
    log("funnel :10000 off — re-enabling (public webhook/LLM endpoint)")
    try:
        subprocess.run([TS_CLI, "funnel", "--bg", "--yes", "--https=10000", "http://127.0.0.1:17661"],
                       capture_output=True, text=True, timeout=90)
    except Exception as e:
        log(f"funnel enable failed: {e}")
    return "healed" if funnel_on() else "still off"


def cli_pids():
    try:
        out = subprocess.run(["ps", "-axww", "-o", "pid=,command="], capture_output=True, text=True, timeout=15).stdout
    except Exception:
        return []
    res = []
    for line in out.splitlines():
        p = line.strip().split(None, 1)
        if len(p) == 2:
            toks = p[1].split()
            if len(toks) >= 2 and toks[0].endswith("/node") and os.path.basename(toks[1]) == "nova-powers.mjs":
                res.append(int(p[0]))
    return res


def relaunch_cli():
    script = f"sleep 1; cd {REPO} && exec {NODE} nova-powers.mjs"
    try:
        r = subprocess.run(
            ["osascript", "-e", 'tell application "Terminal" to activate',
             "-e", f'tell application "Terminal" to do script "{script}"'],
            capture_output=True, text=True, timeout=30,
        )
        if r.returncode == 0:
            for _ in range(15):
                if cli_pids():
                    log("Sister CLI relaunched via Terminal")
                    return True
                time.sleep(1)
        log(f"Terminal CLI launch unverified rc={r.returncode} err={(r.stderr or '')[:200]}")
    except Exception as e:
        log(f"Terminal CLI launch error: {e}")
    return False


def worker_pids():
    try:
        out = subprocess.run(["pgrep", "-f", "cli/nova-sister-worker.mjs"],
                             capture_output=True, text=True, timeout=10).stdout
        return [int(x) for x in out.split() if x.strip().isdigit()]
    except Exception:
        return []


def heal_sister_worker():
    # Phone chat intake: scans stream-intake/ every 400ms. If it
    # dies, claimed phone jobs stall forever (ledger stays
    # 'claimed', no reply) — respawn it detached.
    if worker_pids():
        return "up"
    try:
        logf = open("/tmp/sister-worker.log", "ab")
        subprocess.Popen([NODE, os.path.join(REPO, "cli", "nova-sister-worker.mjs")],
                         stdout=logf, stderr=logf, stdin=subprocess.DEVNULL,
                         start_new_session=True, cwd=REPO)
        time.sleep(2)
        ok = bool(worker_pids())
        if ok:
            log("sister intake worker relaunched")
        return "healed" if ok else "down"
    except Exception as e:
        log(f"sister-worker heal error: {e}")
        return "down"


def main():
    status = {"services": {}, "cli": "unknown", "funnel": "unknown", "actions": []}
    status["sister_worker"] = heal_sister_worker()
    if status["sister_worker"] == "healed":
        status["actions"].append("restarted sister intake worker")
    status["funnel"] = heal_funnel()
    if status["funnel"] == "healed":
        status["actions"].append("re-enabled Tailscale Funnel :10000")
    for name, url, target, plists in SERVICES:
        if healthy(url):
            status["services"][name] = "up"
        else:
            healed = heal_daemon(name, url, target, plists)
            status["services"][name] = "healed" if healed else "down"
            if healed:
                status["actions"].append(f"restarted {name} daemon")
    if os.path.exists(STOP_FILE):
        status["cli"] = "intentional-stop respected"
    elif cli_pids():
        status["cli"] = f"alive pids={cli_pids()}"
    else:
        log("Sister CLI not running — relaunching")
        ok = relaunch_cli()
        status["cli"] = "relaunched" if ok else "launch failed"
        if ok:
            status["actions"].append("relaunched Sister CLI")
    print(json.dumps(status))
    return 0


if __name__ == "__main__":
    sys.exit(main())
