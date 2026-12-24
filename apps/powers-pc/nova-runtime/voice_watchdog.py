#!/usr/bin/env python3
"""Nova live-voice watchdog: automatic error detection + self-heal.

Runs every 60s via LaunchAgent (com.nova.voicewatchdog). Detects:
  - loop process dead (lock-file pid gone / no local-voice-loop.py)
  - loop hung (pid alive but its log stale for >180s)
  - LLM/UI endpoint down (127.0.0.1:17661/api/status failing)
and heals by relaunching the loop (own Terminal window, flock makes
doubles impossible) or the UI server, detached.

Intentional stops are respected: Ctrl-C in the loop writes
/tmp/nova-live-stopped; while that marker exists the watchdog stands
down. `go_live` in Powers clears the marker before launching.

Gemini Live bridge is MANUAL ONLY (owner order 2026-12-14): this
watchdog never launches it. Start/stop it from Powers (`/gemini
start|stop`, the `live` command, or the web Gemini Live button).
"""
import glob
import json
import os
import subprocess
import sys
import time
import urllib.request

HOME = os.path.expanduser("~")
NOVA = os.path.join(HOME, "nova")
LOCK_FILE = "/tmp/nova-local-voice.lock"
STOP_FILE = "/tmp/nova-live-stopped"
UI_URL = "http://127.0.0.1:17661/api/status"
LOG_STALE_SECS = 180


def log(msg):
    print(f"[{time.strftime('%H:%M:%S')} watchdog] {msg}", flush=True)


def loop_pid():
    try:
        pid = int(open(LOCK_FILE).read().strip().splitlines()[0])
        os.kill(pid, 0)
        return pid
    except Exception:
        pass
    try:
        out = subprocess.run(["ps", "-axww", "-o", "pid=,command="], capture_output=True, text=True, timeout=15).stdout
        for line in out.splitlines():
            if "local-voice-loop.py" in line and "python3 -" not in line:
                return int(line.strip().split(None, 1)[0])
    except Exception:
        pass
    return None


def newest_loop_log():
    files = glob.glob("/tmp/nova-local-live*.log") + [os.path.expanduser("~/nova/logs/voice-loop.log")]
    if not files:
        return None, None
    newest = max(files, key=os.path.getmtime)
    return newest, os.path.getmtime(newest)


def gemini_key_present() -> bool:
    # Presence only — the key value never leaves ~/nova/.env.
    try:
        for line in open(os.path.join(NOVA, ".env")):
            if line.startswith("GEMINI_API_KEY=") and line.split("=", 1)[1].strip():
                return True
    except Exception:
        pass
    return bool(os.environ.get("GEMINI_API_KEY"))


def launch_loop():
    # Owner preference: while the local (quota-free) loop is the chosen
    # mode, the watchdog revives THAT loop and never the ElevenLabs one.
    # Mode comes from the status file written by whichever loop ran last.
    # Gemini Live bridge is MANUAL ONLY (owner order 2026-12-14): the
    # watchdog never launches it — Powers `/gemini start` or the Gemini
    # Live button starts it; see the manual-mode stand-down in main().
    pybin = "/usr/bin/python3"
    target = "local-voice-loop.py"
    logname = "local"
    stamp = time.strftime("%Y-%m-%dT%H-%M-%S")
    log_path = f"/tmp/nova-{logname}-live-{stamp}.log"
    script = f"sleep 1; cd {NOVA} && {pybin} {target} 2>&1 | tee {log_path}"
    try:
        r = subprocess.run(
            ["osascript", "-e", 'tell application "Terminal" to activate',
             "-e", f'tell application "Terminal" to do script "{script}"'],
            capture_output=True, text=True, timeout=30,
        )
        if r.returncode == 0:
            # Verify the process actually appeared (launchd Terminal
            # automation can silently no-op); fall back to detached if not.
            for _ in range(12):
                if loop_pid():
                    log(f"relaunched loop via Terminal (log {log_path})")
                    return True
                time.sleep(1)
            log("Terminal launch produced no loop process — falling back to detached")
        else:
            log(f"Terminal launch failed rc={r.returncode}: {(r.stderr or '')[:200]} — falling back to detached")
    except Exception as e:
        log(f"Terminal launch error {e} — falling back to detached")
    try:
        with open(log_path, "ab") as lf:
            subprocess.Popen([pybin, target], cwd=NOVA,
                             stdout=lf, stderr=subprocess.STDOUT, start_new_session=True)
        log(f"relaunched loop detached (log {log_path})")
        return True
    except Exception as e:
        log(f"detached launch failed: {e}")
        return False


def heal_ui():
    try:
        with urllib.request.urlopen(UI_URL, timeout=5) as r:
            if r.status == 200:
                return True
    except Exception:
        pass
    log("LLM/UI endpoint down — relaunching ui/server.py")
    try:
        with open("/tmp/nova-ui-server.log", "ab") as lf:
            subprocess.Popen(["python3", os.path.join(NOVA, "ui", "server.py")], cwd=NOVA,
                             stdout=lf, stderr=subprocess.STDOUT, start_new_session=True)
        time.sleep(3)
        with urllib.request.urlopen(UI_URL, timeout=5) as r:
            healed = r.status == 200
        log(f"ui/server.py heal: {'ok' if healed else 'still down'}")
        return healed
    except Exception as e:
        log(f"ui heal failed: {e}")
        return False


def main():
    status = {"loop": "unknown", "endpoint": "unknown", "actions": []}
    # Endpoint (LLM brain + webhook receiver) self-heal first: cheap check.
    try:
        with urllib.request.urlopen(UI_URL, timeout=5) as r:
            status["endpoint"] = "up" if r.status == 200 else f"http{r.status}"
    except Exception:
        status["endpoint"] = "down"
        if heal_ui():
            status["actions"].append("restarted ui/server.py")
            status["endpoint"] = "healed"

    if os.path.exists(STOP_FILE):
        status["loop"] = "intentional-stop respected"
        print(json.dumps(status))
        return 0

    # Local (quota-free) loop active -> stand down from ElevenLabs loop mgmt.
    try:
        out = subprocess.run(["ps", "-axww", "-o", "pid=,command="], capture_output=True, text=True, timeout=15).stdout
        local_pids = [l.strip().split(None, 1)[0] for l in out.splitlines()
                      if "local-voice-loop.py" in l and "python3 -" not in l and "/bin/zsh" not in l]
    except Exception:
        local_pids = []
    if local_pids:
        status["loop"] = f"local-loop active pids={local_pids}"
        print(json.dumps(status))
        return 0

    # Gemini Live bridge active -> it IS the loop; stand down (its
    # handler threads may block on the run_command confirm, which
    # must never read as a hang).
    try:
        out = subprocess.run(["ps", "-axww", "-o", "pid=,command="], capture_output=True, text=True, timeout=15).stdout
        gemini_pids = [l.strip().split(None, 1)[0] for l in out.splitlines()
                       if "gemini_live_bridge.py" in l and "python3 -" not in l]
    except Exception:
        gemini_pids = []
    if gemini_pids:
        status["loop"] = f"gemini-live active pids={gemini_pids}"
        print(json.dumps(status))
        return 0

    # Gemini manual mode: the bridge ran last (status gemini:true) and is
    # not running now -> do NOT auto-start anything in its place. It
    # starts only when the owner starts it from Powers (2026-12-14).
    try:
        st = json.load(open("/tmp/nova-live-status.json"))
        gemini_manual = bool(st.get("gemini"))
    except Exception:
        gemini_manual = False
    if gemini_manual:
        status["loop"] = "gemini manual mode — not auto-started (use /gemini start in Powers)"
        print(json.dumps(status))
        return 0

    pid = loop_pid()
    if pid:
        log_path, mtime = newest_loop_log()
        age = (time.time() - mtime) if mtime else None
        # Quota-aware: during a known ElevenLabs quota backoff the loop is
        # asleep by design (no fresh log lines) — that is not a hang.
        quota_blocked = False
        try:
            for cand in glob.glob("/tmp/nova-gemini-live*.log"):
                if time.time() - os.path.getmtime(cand) > 600:
                    continue
                if "quota/unavailable detected" in open(cand, errors="ignore").read()[-4000:]:
                    quota_blocked = True
                    break
        except Exception:
            pass
        # Harness-v2 status file fresher than the log is also liveness proof.
        status_fresh = False
        try:
            sp = "/tmp/nova-live-status.json"
            if os.path.exists(sp) and time.time() - os.path.getmtime(sp) < 120:
                status_fresh = True
        except Exception:
            pass
        if quota_blocked and age is not None and age < 400:
            status["loop"] = f"quota-blocked pid={pid} (expected backoff)"
        elif age is not None and age > LOG_STALE_SECS and not status_fresh:
            log(f"loop pid {pid} alive but log stale {age:.0f}s — treating as hung, killing for restart")
            try:
                os.kill(pid, 15)
                time.sleep(3)
                try:
                    os.kill(pid, 9)
                except OSError:
                    pass
            except OSError:
                pass
            status["actions"].append(f"killed hung loop pid {pid}")
            status["loop"] = "hung->restarted" if launch_loop() else "hung, restart failed"
        else:
            status["loop"] = f"alive pid={pid} log_age={age:.0f}s" if age is not None else f"alive pid={pid}"
    else:
        log("loop not running — relaunching")
        status["loop"] = "relaunched" if launch_loop() else "launch failed"
        if status["loop"] == "relaunched":
            status["actions"].append("relaunched voice loop")
    print(json.dumps(status))
    return 0


if __name__ == "__main__":
    sys.exit(main())
