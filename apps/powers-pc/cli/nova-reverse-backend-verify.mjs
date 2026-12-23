#!/usr/bin/env node
/**
 * NOVA-REVERSE-ENGINE · Backend Discovery and License Verification
 *
 * Discovers reverse-engineering analysis backends on the system, verifies
 * their versions, checks licenses, and reports availability status:
 *   installed · verified · unavailable · unsupported · license-required
 *
 * Never reports an unavailable backend as operational.
 */
import { execFileSync, spawnSync } from 'node:child_process';
import { accessSync, constants, existsSync, readFileSync } from 'node:fs';
import { homedir } from 'node:os';
import { join, dirname, delimiter } from 'node:path';

const BACKENDS = [
  // id,       label,              binaries to try,                    free?,   platform
  { id: 'rea', label: 'REA Static Diagnostic', bins: ['rea'], free: true, platforms: ['darwin', 'linux', 'win32'] },
  { id: 'die', label: 'Detect It Easy', bins: ['diec', 'detect-it-easy', 'die'], free: true, platforms: ['darwin', 'linux', 'win32'] },
  { id: 'floss', label: 'FLOSS', bins: ['floss'], free: true, platforms: ['darwin', 'linux', 'win32'] },
  { id: 'binwalk', label: 'Binwalk', bins: ['binwalk'], free: true, platforms: ['darwin', 'linux'] },
  { id: 'jadx', label: 'JADX', bins: ['jadx'], free: true, platforms: ['darwin', 'linux', 'win32'] },
  { id: 'ghidra', label: 'Ghidra', bins: ['ghidra'], free: true, platforms: ['darwin', 'linux', 'win32'] },
  { id: 'rizin', label: 'Rizin', bins: ['rizin'], free: true, platforms: ['darwin', 'linux', 'win32'] },
  { id: 'cutter', label: 'Cutter', bins: ['cutter'], free: true, platforms: ['darwin', 'linux', 'win32'] },
  { id: 'lldb', label: 'LLDB', bins: ['lldb'], free: true, platforms: ['darwin', 'linux'] },
  { id: 'gdb', label: 'GDB', bins: ['gdb'], free: true, platforms: ['darwin', 'linux'] },
  { id: 'pwndbg', label: 'Pwndbg', bins: ['pwndbg'], free: true, platforms: ['linux'] },
  { id: 'frida', label: 'Frida', bins: ['frida'], free: true, platforms: ['darwin', 'linux', 'win32'] },
  { id: 'dnspy', label: 'dnSpyEx', bins: ['dnspy'], free: true, platforms: ['win32', 'linux'] },
  { id: 'pe-bear', label: 'PE-bear', bins: ['pe-bear'], free: true, platforms: ['win32', 'linux'] },
  // x64dbg is free and open-source (GPLv3) — Windows-only, so it is
  // unsupported (not license-required) on this platform.
  { id: 'x64dbg', label: 'x64dbg', bins: ['x64dbg'], free: true, platforms: ['win32'] },
  { id: 'imhex', label: 'ImHex', bins: ['imhex'], free: true, platforms: ['darwin', 'linux', 'win32'], probeVersion: false, appPlist: join(homedir(), '.local', 'lib', 'ImHex.app', 'Contents', 'Info.plist'), automation: 'gui-app (limited CLI automation)' },
];

const STORE = join(homedir(), '.nova-cli');
const REA_ENV = process.env.NOVA_REA_CLI;

function findBinary(name) {
  // 1. Explicit env override
  if (name === 'rea' && REA_ENV) {
    try { accessSync(REA_ENV, constants.X_OK); return REA_ENV; } catch {}
  }
  // 2. PATH search
  const paths = (process.env.PATH || '').split(delimiter).filter(Boolean);
  for (const dir of paths) {
    const candidate = join(dir, name);
    try { accessSync(candidate, constants.X_OK); return candidate; } catch {}
  }
  // 3. Common install locations
  const common = [
    join(homedir(), '.local', 'bin', name),
    join(homedir(), 'bin', name),
    join('/usr/local/bin', name),
    join('/opt', name, 'bin', name),
    join('/opt', name, name),
  ];
  for (const candidate of common) {
    try { accessSync(candidate, constants.X_OK); return candidate; } catch {}
  }
  return null;
}

function plistVersion(plistPath) {
  try {
    const text = readFileSync(plistPath, 'utf8');
    const m = text.match(/CFBundleShortVersionString<\/key>\s*<string>([^<]+)<\/string>/);
    return m ? m[1] : null;
  } catch { return null; }
}

function getVersion(binary, backend) {
  if (backend?.probeVersion === false) {
    return backend.appPlist ? plistVersion(backend.appPlist) : null;
  }
  for (const args of [['--version'], ['-v'], ['--help'], ['-h'], ['version']]) {
    let out = '';
    try {
      out = execFileSync(binary, args, { encoding: 'utf8', timeout: 8000, maxBuffer: 65536, stdio: ['ignore', 'pipe', 'pipe'] });
    } catch (e) {
      // Many tools print usage/version to stdout/stderr before exiting
      // nonzero (e.g. binwalk treats --version as a filename, Ghidra
      // prints usage). Harvest whatever they printed.
      out = String(e.stdout || '') + String(e.stderr || '');
    }
    const match = out.match(/(?:^|[^0-9])v?(\d+\.\d+(?:\.\d+)?(?:\+[A-Za-z0-9]+)?)/);
    if (match) return match[1];
  }
  return null;
}

function checkPlatform(platforms) {
  const current = process.platform;
  return platforms.includes(current) || platforms.includes('all');
}

// Discovery probes every binary (some version probes spawn JVMs /
// Python interpreters and take seconds). Backends do not change
// mid-session, so cache the scan briefly instead of re-probing on
// every getBackend/isBackendAvailable lookup.
let _discoveryCache = null;
let _discoveryAt = 0;
const DISCOVERY_TTL_MS = 60_000;
export function refreshBackendDiscovery() {
  _discoveryCache = null;
  _discoveryAt = 0;
  return discoverBackends();
}

export function discoverBackends() {
  if (_discoveryCache && Date.now() - _discoveryAt < DISCOVERY_TTL_MS) return _discoveryCache;
  const results = [];
  for (const backend of BACKENDS) {
    const binary = findBinary(backend.id === 'rea' ? 'rea' : backend.bins[0]);
    // Try all known binary names
    let foundBinary = null;
    for (const binName of backend.bins) {
      const b = findBinary(binName);
      if (b) { foundBinary = b; break; }
    }

    const appInstalled = backend.appPlist ? existsSync(backend.appPlist) : false;
    const installed = !!foundBinary || appInstalled;
    let version = null;
    let verified = false;
    let licenseRequired = !backend.free;
    let platformSupported = checkPlatform(backend.platforms);
    let status = 'unavailable';
    let error = null;

    if (!installed) {
      status = 'unavailable';
      error = `Backend binary not found: ${backend.bins.join(', ')}`;
    } else if (!platformSupported) {
      status = 'unsupported';
      error = `Platform ${process.platform} not supported by ${backend.label}`;
    } else if (licenseRequired) {
      status = 'license-required';
      error = `${backend.label} requires a commercial license`;
    } else if (backend.probeVersion === false) {
      version = getVersion(foundBinary, backend);
      status = 'installed';
      error = `${backend.label} installed as GUI app; automation limited (${backend.automation || 'no CLI probe'})`;
    } else {
      version = getVersion(foundBinary, backend);
      if (version) {
        verified = true;
        status = 'verified';
      } else {
        status = 'installed';
        error = `${backend.label} found but version could not be determined`;
      }
    }

    results.push({
      id: backend.id,
      label: backend.label,
      binary: foundBinary,
      installed,
      verified,
      version,
      status,
      error,
      licenseRequired,
      platformSupported,
      free: backend.free,
      platforms: backend.platforms,
      automation: backend.automation || null,
    });
  }
  _discoveryCache = results;
  _discoveryAt = Date.now();
  return results;
}

export function getBackend(id) {
  return discoverBackends().find(b => b.id === id);
}

export function isBackendAvailable(id) {
  const b = getBackend(id);
  return b ? b.status === 'verified' : false;
}

export function discoverBackendsSummary() {
  const backends = discoverBackends();
  return {
    total: backends.length,
    verified: backends.filter(b => b.status === 'verified').length,
    installed: backends.filter(b => b.status === 'installed').length,
    unavailable: backends.filter(b => b.status === 'unavailable').length,
    unsupported: backends.filter(b => b.status === 'unsupported').length,
    licenseRequired: backends.filter(b => b.status === 'license-required').length,
    backends,
  };
}

// CLI mode
if (process.argv[1] && process.argv[1].includes('reverse-backend-verify.mjs')) {
  const summary = discoverBackendsSummary();
  console.log(JSON.stringify(summary, null, 2));
}