#!/usr/bin/env node
import { resolveAdb } from './nova-adb-path.mjs';
/**
 * SisterPhoneDebug - real ADB debugging hands for PC Nova.
 *
 * This is the missing half of the phone story: nova-phone-bridge.mjs
 * drives Nova over the live PC link (screenshots, taps, swipes), and
 * THIS module drives the phone's Android layer over USB/ADB - install,
 * launch, stop, logcat, crash buffer, dumpsys, meminfo, screencap,
 * input, pull/push. Between the two, PC Nova can do to the phone
 * everything the workshop can do by hand.
 *
 * Rules carried over from the rest of the suite:
 *  - never read or transfer signing material (keystore, .jks, .p12,
 *    private keys) to or from the phone;
 *  - every call returns { ok, output } and never throws;
 *  - output is capped so a runaway logcat cannot flood the REPL.
 */
import { execFile } from 'node:child_process';
import { existsSync, mkdirSync, statSync, writeFileSync } from 'node:fs';
import { dirname, isAbsolute, join, resolve } from 'node:path';
import { homedir } from 'node:os';

const ADB_PATH = resolveAdb();

const DEFAULT_PACKAGE = process.env.NOVA_PHONE_PACKAGE || 'com.nova.agent';
const MAX_OUTPUT = 60_000;
const KEY_MATERIAL = /(?:\.jks\b|\.p12\b|\.keystore\b|private[._-]?key|nova-release)/i;

let adbReady = false;

async function targetArgs(args) {
  if (['start-server', 'devices', 'connect', 'disconnect', 'pair', 'version', 'kill-server'].includes(args[0])) return { ok: true, args };
  const listing = await new Promise(resolve => execFile(ADB_PATH, ['devices', '-l'],
    { timeout: 15000, encoding: 'utf8', windowsHide: true },
    (err, stdout) => resolve({ err, stdout })));
  if (listing.err) return { ok: false, error: 'ADB device listing failed.' };
  const devices = String(listing.stdout || '').split(/\r?\n/).slice(1).map(line => line.trim()).filter(Boolean)
    .map(line => { const [serial, state] = line.split(/\s+/); return { serial, state }; });
  const selected = selectAdbDevice(devices, process.env.NOVA_ADB_SERIAL);
  return selected.ok ? { ok: true, args: ['-s', selected.device.serial, ...args] } : selected;
}

function cap(text) {
  const s = String(text || '').trim();
  if (s.length <= MAX_OUTPUT) return s;
  return `${s.slice(0, MAX_OUTPUT)}\n…[truncated ${s.length - MAX_OUTPUT} chars]`;
}

async function adb(args, { timeout = 30_000 } = {}) {
  const target = await targetArgs(args);
  if (!target.ok) return { ...target, output: target.error };
  return new Promise(resolve => {
    execFile(
      ADB_PATH,
      target.args,
      { timeout, maxBuffer: 16 * 1024 * 1024, windowsHide: true, encoding: 'utf8' },
      (err, stdout, stderr) => {
        const output = cap(err ? (stderr || stdout || err.message) : stdout);
        resolve({
          ok: !err,
          output,
          args: args.join(' '),
          ...(err?.killed ? { error: `timed out after ${timeout} ms` } : {}),
        });
      }
    );
  });
}

/** Binary pull of a screen capture straight to a local PNG file. */
async function adbBinary(args, { timeout = 30_000 } = {}) {
  const target = await targetArgs(args);
  if (!target.ok) return { ok: false, data: null, error: target.error };
  return new Promise(resolve => {
    execFile(
      ADB_PATH,
      target.args,
      { timeout, maxBuffer: 32 * 1024 * 1024, windowsHide: true, encoding: 'buffer' },
      (err, stdout) => resolve({ ok: !err, data: err ? null : stdout, error: err?.message })
    );
  });
}

async function ensure() {
  if (adbReady) return;
  await adb(['start-server'], { timeout: 60_000 });
  adbReady = true;
}

async function deviceList() {
  const res = await adb(['devices', '-l']);
  if (!res.ok) return { ok: false, devices: [], output: res.output };
  const devices = res.output
    .split(/\r?\n/)
    .slice(1)
    .map(line => line.trim())
    .filter(Boolean)
    .map(line => {
      const [serial, state, ...rest] = line.split(/\s+/);
      return { serial, state, detail: rest.join(' ') };
    });
  return { ok: true, devices, output: res.output };
}

// ADB authorizes each phone independently. Never choose among multiple
// devices implicitly or try to authorize or connect one automatically.
export function selectAdbDevice(devices, requested = '') {
  const serial = String(requested || '').trim();
  if (serial) {
    const device = devices.find(d => d.serial === serial);
    return device?.state === 'device' ? { ok: true, device } :
      { ok: false, error: 'The selected ADB device is missing or unauthorized.', devices };
  }
  const ready = devices.filter(d => d.state === 'device');
  if (ready.length === 1) return { ok: true, device: ready[0] };
  if (ready.length > 1) return { ok: false, error: 'Multiple authorized ADB devices. Set NOVA_ADB_SERIAL to the intended serial.', devices };
  return { ok: false, error: 'No authorized ADB device. Authorize this computer on the phone first.', devices };
}

async function pidOf(pkg) {
  const res = await adb(['shell', 'pidof', pkg]);
  return res.ok ? res.output.split(/\s+/).filter(Boolean)[0] || '' : '';
}

async function packageVersion(pkg) {
  const res = await adb(['shell', 'dumpsys', 'package', pkg]);
  if (!res.ok) return '';
  const match = res.output.match(/versionName=([^\s]+)/);
  const code = res.output.match(/versionCode=(\d+)/);
  return match ? `${match[1]}${code ? ` (vc${code[1]})` : ''}` : '';
}

function localPath(p) {
  if (!p) return '';
  return isAbsolute(p) ? p : resolve(p);
}

export const SisterPhoneDebug = {
  // ── device + app state ─────────────────────────────────────────
  async devices() {
    await ensure();
    return deviceList();
  },

  async state(pkg = DEFAULT_PACKAGE) {
    await ensure();
    const list = await deviceList();
    if (!list.ok) return { ok: false, error: 'ADB device listing failed.', output: list.output };
    const selected = selectAdbDevice(list.devices, process.env.NOVA_ADB_SERIAL);
    if (!selected.ok) return selected;
    const [model, release, sdk, size, density, pid, version, battery] = await Promise.all([
      adb(['shell', 'getprop', 'ro.product.model']),
      adb(['shell', 'getprop', 'ro.build.version.release']),
      adb(['shell', 'getprop', 'ro.build.version.sdk']),
      adb(['shell', 'wm', 'size']),
      adb(['shell', 'wm', 'density']),
      adb(['shell', 'pidof', pkg]),
      packageVersion(pkg),
      adb(['shell', 'dumpsys', 'battery']),
    ]);
    const level = (battery.output.match(/level:\s*(\d+)/) || [])[1] || '';
    return {
      ok: true,
      device: { serial: selected.device.serial, model: model.output, android: release.output, sdk: sdk.output },
      app: { package: pkg, pid: pid.ok ? pid.output.trim() || null : null, running: pid.ok && Boolean(pid.output.trim()), version },
      screen: { size: size.output, density: density.output },
      battery: level ? `${level}%` : '',
      output: [
        `${model.output} · Android ${release.output} (API ${sdk.output}) · ${selected.device.serial}`,
        `${pkg} · ${pid.ok && pid.output.trim() ? `pid ${pid.output.trim()}` : 'not running'}${version ? ` · ${version}` : ''}`,
        `${size.output} · ${density.output}${level ? ` · battery ${level}%` : ''}`,
      ].join('\n'),
    };
  },

  // ── logs ───────────────────────────────────────────────────────
  async logcat({ lines = 300, tag = '', level = '', pkg = '', buffer = '' } = {}) {
    await ensure();
    const count = Math.max(1, Math.min(Number(lines) || 300, 5000));
    const args = ['logcat', '-d', '-v', 'threadtime', '-t', String(count)];
    if (buffer) args.push('-b', String(buffer));
    if (tag) args.push('-s', `${tag}:${level || 'V'}`);
    else if (level) args.push('*:' + String(level).toUpperCase());
    const pid = pkg ? await pidOf(pkg) : '';
    if (pid) args.push('--pid=' + pid);
    const res = await adb(args, { timeout: 45_000 });
    return { ...res, lines: count, pid, pkg };
  },

  async crashLog(lines = 200) {
    return this.logcat({ lines, buffer: 'crash' });
  },

  async clearLog() {
    await ensure();
    return adb(['logcat', '-c']);
  },

  // ── process control ────────────────────────────────────────────
  async launch(pkg = DEFAULT_PACKAGE) {
    await ensure();
    const res = await adb(['shell', 'monkey', '-p', pkg, '-c', 'android.intent.category.LAUNCHER', '1'], { timeout: 45_000 });
    return { ...res, output: res.ok ? `Launched ${pkg}.` : res.output, pkg };
  },

  async forceStop(pkg = DEFAULT_PACKAGE) {
    await ensure();
    const res = await adb(['shell', 'am', 'force-stop', pkg]);
    return { ...res, output: res.ok ? `Stopped ${pkg}.` : res.output, pkg };
  },

  async restart(pkg = DEFAULT_PACKAGE) {
    await this.forceStop(pkg);
    await new Promise(r => setTimeout(r, 1200));
    return this.launch(pkg);
  },

  // ── install / uninstall ────────────────────────────────────────
  async install(apk, { downgrade = false, keepData = true } = {}) {
    await ensure();
    const file = localPath(apk);
    if (!file || !existsSync(file)) return { ok: false, error: `APK not found: ${apk}` };
    if (KEY_MATERIAL.test(file)) return { ok: false, error: 'Signing material cannot be installed as an app.' };
    const args = ['install'];
    if (keepData) args.push('-r');
    if (downgrade) args.push('-d');
    args.push(file);
    const res = await adb(args, { timeout: 300_000 });
    return { ...res, sizeBytes: statSync(file).size, apk: file };
  },

  async uninstall(pkg = DEFAULT_PACKAGE) {
    await ensure();
    return adb(['uninstall', pkg], { timeout: 120_000 });
  },

  // ── screen ─────────────────────────────────────────────────────
  async screencap(path) {
    await ensure();
    const out = localPath(path || `nova-phone-${Date.now()}.png`);
    const res = await adbBinary(['exec-out', 'screencap', '-p'], { timeout: 45_000 });
    if (!res.ok || !res.data || !res.data.length) {
      return { ok: false, error: res.error || 'screencap returned no data' };
    }
    try {
      mkdirSync(dirname(out), { recursive: true });
      writeFileSync(out, res.data);
      return { ok: true, path: out, sizeBytes: res.data.length, output: `Saved ${out} (${Math.round(res.data.length / 1024)} KB)` };
    } catch (e) {
      return { ok: false, error: e.message };
    }
  },

  // ── touch + text ───────────────────────────────────────────────
  async tap(x, y) {
    await ensure();
    const px = Math.round(Number(x)), py = Math.round(Number(y));
    if (!Number.isFinite(px) || !Number.isFinite(py)) return { ok: false, error: 'tap needs numeric x and y.' };
    return adb(['shell', 'input', 'tap', String(px), String(py)]);
  },

  async swipe(x1, y1, x2, y2, ms = 300) {
    await ensure();
    const v = [x1, y1, x2, y2, ms].map(Number);
    if (v.some(n => !Number.isFinite(n))) return { ok: false, error: 'swipe needs numeric x1, y1, x2, y2.' };
    const [ax, ay, bx, by, dur] = v.map(Math.round);
    return adb(['shell', 'input', 'swipe', String(ax), String(ay), String(bx), String(by), String(dur)]);
  },

  async text(value) {
    await ensure();
    const clean = String(value || '');
    if (!clean) return { ok: false, error: 'text needs a value.' };
    // adb input text treats spaces as %s and keeps shells out of it.
    const encoded = clean.replace(/ /g, '%s');
    const quoted = `'${encoded.replace(/'/g, `'\\''`)}'`;
    return adb(['shell', 'input', 'text', quoted]);
  },

  async key(code) {
    await ensure();
    const map = { home: 3, back: 4, recents: 187, enter: 66, delete: 67, wake: 224, sleep: 223, power: 26, menu: 82, search: 84 };
    const name = String(code || '').toLowerCase();
    const codeNum = map[name] || (Number.isFinite(Number(code)) ? Number(code) : NaN);
    if (!Number.isFinite(codeNum)) return { ok: false, error: `Unknown key "${code}". Use home, back, recents, enter, delete, wake, sleep, power, menu, search, or a numeric keycode.` };
    return adb(['shell', 'input', 'keyevent', String(codeNum)]);
  },

  // ── files ──────────────────────────────────────────────────────
  async pull(remote, local) {
    await ensure();
    const from = String(remote || '').trim();
    if (!from) return { ok: false, error: 'pull needs a remote path.' };
    if (KEY_MATERIAL.test(from)) return { ok: false, error: 'Signing material cannot be pulled off the phone.' };
    const to = localPath(local || from.split('/').pop() || 'phone-file');
    const res = await adb(['pull', from, to], { timeout: 120_000 });
    return { ...res, path: to };
  },

  async push(local, remote) {
    await ensure();
    const file = localPath(local);
    if (!file || !existsSync(file)) return { ok: false, error: `Local file not found: ${local}` };
    if (KEY_MATERIAL.test(file)) return { ok: false, error: 'Signing keys and certificates cannot be transferred to the phone.' };
    const dest = String(remote || '/sdcard/Download/').trim();
    const res = await adb(['push', file, dest], { timeout: 120_000 });
    return { ...res, path: dest };
  },

  // ── inspection ─────────────────────────────────────────────────
  async props() {
    await ensure();
    return adb(['shell', 'getprop'], { timeout: 60_000 });
  },

  async dumpsys(service = '') {
    await ensure();
    return adb(['shell', 'dumpsys', String(service || '').trim()].filter(Boolean), { timeout: 60_000 });
  },

  async meminfo(pkg = DEFAULT_PACKAGE) {
    await ensure();
    return adb(['shell', 'dumpsys', 'meminfo', pkg], { timeout: 60_000 });
  },

  async top() {
    await ensure();
    return adb(['shell', 'top', '-n', '1', '-b', '-o', 'PID,USER,%CPU,RES,ARGS'], { timeout: 45_000 });
  },

  async battery() {
    await ensure();
    return adb(['shell', 'dumpsys', 'battery']);
  },

  /** Arbitrary on-device shell, for anything the named actions miss. */
  async shell(command) {
    await ensure();
    const clean = String(command || '').trim();
    if (!clean) return { ok: false, error: 'shell needs a command.' };
    if (KEY_MATERIAL.test(clean)) return { ok: false, error: 'Signing material is out of bounds for phone shell access.' };
    return adb(['shell', clean], { timeout: 60_000 });
  },

  // ── one-shot diagnosis ─────────────────────────────────────────
  /**
   * Everything needed to explain "Nova is broken on the phone" in one
   * call: device/app state, the crash buffer, and the app's recent log.
   */
  async diagnose(pkg = DEFAULT_PACKAGE, { lines = 250 } = {}) {
    const state = await this.state(pkg);
    if (!state.ok) return state;
    const [crash, log] = await Promise.all([
      this.crashLog(120),
      this.logcat({ lines, pkg }),
    ]);
    return {
      ok: true,
      state,
      crash: crash.output,
      log: log.output,
      summary: `${state.output}\n\ncrash buffer: ${crash.output ? crash.output.split(/\r?\n/).length + ' lines' : 'empty'}\napp log: ${log.output || '(empty)'}`,
    };
  },
};
