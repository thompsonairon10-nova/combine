/**
 * Execute vendored CLI-Anything harnesses from the existing CLI-Hub cargo.
 * Uses PYTHONPATH to the cargo site-packages. Does not reinstall or change PATH.
 */
import { existsSync, readFileSync } from 'node:fs';
import { homedir } from 'node:os';
import { join } from 'node:path';
import { spawnSync } from 'node:child_process';

const SAFE_ARG = /^[A-Za-z0-9._+=:@%\/,-]+$/;
const HARNESSES = Object.freeze({
  mermaid: { kind: 'module', module: 'cli_anything.mermaid' },
  live2d: { kind: 'module', module: 'cli_anything.live2d' },
  intelwatch: { kind: 'click', module: 'cli_anything.intelwatch.intelwatch_cli' },
});

const INTELWATCH_BOOT = [
  'import sys',
  'sys.argv = ["intelwatch"] + sys.argv[1:]',
  'from cli_anything.intelwatch.intelwatch_cli import main',
  'raise SystemExit(main())',
].join('; ');

export function cliHubRoot() {
  const roots = [
    process.env.NOVA_CLIHUB_ROOT,
    join(homedir(), 'nova', 'clihub'),
    join(homedir(), 'combine', 'apps', 'phone-android', 'clihub'),
  ].filter(Boolean);
  for (const root of roots) {
    if (existsSync(join(root, 'harnesses.json')) && existsSync(join(root, 'site'))) return root;
  }
  return '';
}

export function cliHubManifest() {
  const root = cliHubRoot();
  if (!root) return { root: null, harnesses: [], hub: null, version: '' };
  try {
    const parsed = JSON.parse(readFileSync(join(root, 'harnesses.json'), 'utf8'));
    return {
      root,
      version: existsSync(join(root, 'VERSION')) ? readFileSync(join(root, 'VERSION'), 'utf8').trim() : '',
      harnesses: parsed.harnesses || [],
      hub: parsed.hub || null,
    };
  } catch (error) {
    return { root, harnesses: [], hub: null, version: '', error: error.message };
  }
}

function sanitizeArgv(argv) {
  if (!Array.isArray(argv)) return { ok: false, error: 'Harness arguments must be a list.' };
  const clean = [];
  for (const part of argv) {
    const text = String(part);
    if (!text || text.length > 4000) return { ok: false, error: 'Harness argument is empty or too long.' };
    if (/[;&|`$]/.test(text)) return { ok: false, error: 'Harness argument contains shell syntax.' };
    if (text.startsWith('-') || SAFE_ARG.test(text) || text.includes(' ') || text.includes('\n')) {
      clean.push(text);
      continue;
    }
    if (/^[A-Za-z0-9._+=:@%\/, \n-]+$/.test(text)) {
      clean.push(text);
      continue;
    }
    return { ok: false, error: `Unsafe harness argument: ${text.slice(0, 80)}` };
  }
  return { ok: true, argv: clean };
}

export function runCliHubHarness(name, argv = [], { cwd, timeoutMs = 20000 } = {}) {
  const harness = String(name || '').trim().toLowerCase();
  const spec = HARNESSES[harness];
  if (!spec) return { ok: false, error: `Unknown CLI-Hub harness: ${harness}` };
  const root = cliHubRoot();
  if (!root) return { ok: false, error: 'CLI-Hub cargo is not installed.' };
  const checked = sanitizeArgv(argv);
  if (!checked.ok) return checked;
  const python = process.env.NOVA_PYTHON || 'python3';
  const args = spec.kind === 'click'
    ? ['-c', INTELWATCH_BOOT, ...checked.argv]
    : ['-m', spec.module, ...checked.argv];
  const result = spawnSync(python, args, {
    encoding: 'utf8',
    timeout: timeoutMs,
    shell: false,
    cwd: cwd || process.cwd(),
    env: { ...process.env, PYTHONPATH: join(root, 'site'), PYTHONDONTWRITEBYTECODE: '1' },
  });
  const stdout = String(result.stdout || '').slice(0, 40000);
  const stderr = String(result.stderr || '').slice(0, 8000);
  const combined = `${stdout}\n${stderr}`;
  if (harness === 'intelwatch' && /ERR_MODULE_NOT_FOUND|Cannot find package/.test(combined)) {
    return {
      ok: false,
      harness,
      status: result.status,
      stdout,
      stderr,
      unsupported: true,
      error: 'IntelWatch launched, but the upstream package is incomplete (@recognity/pdf-report is missing from npm). Meaningful IntelWatch operations are unsupported on this host.',
    };
  }
  if (/CERTIFICATE_VERIFY_FAILED|certificate verify failed/i.test(combined)) {
    return {
      ok: false,
      harness,
      status: result.status,
      stdout,
      stderr,
      tlsBlocked: true,
      error: 'The harness reached a remote renderer, but TLS certificate verification failed. Certificate protections were left in place.',
    };
  }
  return {
    ok: result.status === 0,
    harness,
    status: result.status,
    stdout,
    stderr,
    error: result.error ? result.error.message : (result.status === 0 ? '' : 'CLI-Hub harness command failed.'),
  };
}
