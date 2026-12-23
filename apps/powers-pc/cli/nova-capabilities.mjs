/**
 * Capability discovery + registry, external-assistant adapters, model
 * routing policy, and the Tool Forge protocol (Phases 2–4).
 *
 * The registry (~/.nova-cli/capabilities.json) is generated from the real
 * MCP registrations and native TOOL_DEFS — never hand-maintained — so it
 * cannot drift from the code. Absorption/delegation move interfaces
 * only: never another system's credentials or private data.
 */
import { existsSync, mkdirSync, readFileSync, writeFileSync, readdirSync, accessSync, constants } from 'node:fs';
import { join, dirname, delimiter } from 'node:path';
import { homedir, tmpdir } from 'node:os';
import { fileURLToPath } from 'node:url';
import { spawnSync, execFile } from 'node:child_process';
import { SisterTools } from './nova-tools.mjs';
import { TOOL_CATALOG } from './nova-tool-catalog.mjs';
import { loadedIdentity, assessFreshness } from './nova-runtime-version.mjs';

const REPO_ROOT = dirname(fileURLToPath(import.meta.url));
const STORE = process.env.NOVA_LINK_HOME || join(homedir(), '.nova-cli');
const REGISTRY_FILE = join(STORE, 'capabilities.json');

function readRepoFile(name) {
  try { return readFileSync(join(REPO_ROOT, name), 'utf8'); } catch { return ''; }
}

function unique(list) { return [...new Set(list)]; }

export function parseMcpTools() {
  const src = readRepoFile('nova-powers-mcp.mjs');
  return unique([...src.matchAll(/\bA\('([a-z0-9_]+)'/g)].map(m => m[1]));
}

export function parseNativeTools() {
  return unique(TOOL_CATALOG.map(([name]) => name));
}

function listSkillNames() {
  const names = new Set();
  for (const base of [join(REPO_ROOT, 'skills'), join(STORE, 'skills')]) {
    try {
      for (const entry of readdirSync(base, { withFileTypes: true })) {
        if (entry.isDirectory()) names.add(entry.name);
        else if (entry.name.toLowerCase().endsWith('.md')) names.add(entry.name.replace(/\.md$/i, ''));
      }
    } catch {}
  }
  try {
    const shared = join(homedir(), 'skills');
    for (const entry of readdirSync(shared, { withFileTypes: true })) {
      if (entry.isDirectory()) names.add(entry.name);
    }
  } catch {}
  return [...names].sort();
}

const ASSISTANT_DEFS = {
  opencode: { label: 'OpenCode', versionArgs: ['--version'], buildArgs: prompt => ['run', prompt] },
  claude: { label: 'Claude Code', versionArgs: ['--version'], buildArgs: prompt => ['-p', prompt] },
  codex: { label: 'Codex', versionArgs: ['--version'], buildArgs: prompt => ['exec', prompt] },
  // Phase 2 final: the cli/ adapters are now advertised by capability discovery
  // (dynamic discovery from real binaries, never inferred from an agent name).
  antigravity: {
    label: 'Antigravity', binary: 'agy', versionArgs: ['--version'],
    buildArgs: prompt => ['--print', prompt, '--output-format', 'json'],
  },
  hermes: {
    label: 'Hermes Agent', binary: 'hermes', versionArgs: ['--version'],
    // The ~/.local/bin/hermes launcher points into root-owned ~/.hermes, which
    // this user cannot traverse; prefer the working venv binary when the
    // launcher target is unreachable (same rule as cli/nova-hermes.mjs).
    resolvePath: () => {
      const launcher = join(homedir(), '.local', 'bin', 'hermes');
      const target = join(homedir(), '.hermes', 'hermes-agent', '.hermes', 'bin', 'hermes');
      if (existsSync(launcher) && existsSync(target)) return launcher;
      const venv = join(homedir(), 'hermes-agent', '.venv', 'bin', 'hermes');
      return existsSync(venv) ? venv : launcher;
    },
    buildArgs: prompt => ['chat', '-q', prompt, '--oneshot'],
  },
};

function candidatePaths(name) {
  const dirs = String(process.env.PATH || '').split(delimiter).filter(Boolean);
  const known = [
    join(homedir(), '.local', 'bin'),
    join(homedir(), '.codex', 'packages', 'standalone', 'current', 'bin'),
    join(homedir(), '.opencode', 'bin'),
    join(homedir(), '.nvm', 'versions', 'node', 'v22.24.0', 'bin'),
    join(homedir(), '.cargo', 'bin'),
    '/opt/homebrew/bin', '/usr/local/bin', '/usr/bin', '/bin',
  ];
  return unique([...dirs, ...known].map(d => join(d, name)));
}

function findExecutable(name) {
  for (const p of candidatePaths(name)) {
    try { accessSync(p, constants.X_OK); if (existsSync(p)) return p; } catch {}
  }
  return '';
}

function isExecutable(p) {
  try { accessSync(p, constants.X_OK); return existsSync(p); } catch { return false; }
}

export function discoverAssistants({ probeVersions = true } = {}) {
  const assistants = [];
  for (const [name, def] of Object.entries(ASSISTANT_DEFS)) {
    let path = '';
    if (def.resolvePath) {
      try { const p = def.resolvePath(); if (p && isExecutable(p)) path = p; } catch {}
    }
    if (!path) path = findExecutable(def.binary || name);
    let version = '';
    let statusError = '';
    if (path && probeVersions) {
      try {
        const r = spawnSync(path, def.versionArgs, { encoding: 'utf8', timeout: 4000 });
        const line = String(r.stdout || r.stderr || '').trim().split('\n')[0].slice(0, 120);
        if (r.status === 0 && !r.error) version = line;
        else statusError = line || String(r.error?.message || 'version probe failed').slice(0, 120);
      } catch (e) { statusError = String(e?.message || e).slice(0, 120); }
    }
    assistants.push({
      name,
      label: def.label,
      installed: Boolean(path),
      path: path || null,
      version: version || null,
      interface: path ? `headless CLI (${def.buildArgs('<prompt>').join(' ')})` : null,
      verified: Boolean(path && version),
      ...(statusError ? { statusError } : {}),
    });
  }
  return assistants;
}

export function buildAssistantArgs(name, prompt) {
  const def = ASSISTANT_DEFS[String(name || '').toLowerCase()];
  if (!def) throw new Error(`Unknown assistant "${name}". Choose: ${Object.keys(ASSISTANT_DEFS).join(', ')}.`);
  return def.buildArgs(String(prompt || ''));
}

const ADVISORY_FLAGS = ['--no-session-persistence','--disable-slash-commands','--setting-sources','--strict-mcp-config','--mcp-config','--tools'];

export function discoverAdvisoryAssistants() {
  const claude = discoverAssistants({probeVersions:false}).find(a => a.name === 'claude' && a.installed);
  if (!claude) return [];
  const help = spawnSync(claude.path, ['--help'], { encoding:'utf8', timeout:4000, maxBuffer:256 * 1024 });
  return help.status === 0 && ADVISORY_FLAGS.every(flag => help.stdout.includes(flag)) ? [claude.name] : [];
}

/** Run a discovered external assistant headlessly. Controller-gated by callers. */
export function runAssistant(name, prompt, { cwd = '', timeoutMs = 120000, signal = null, advisoryOnly = false } = {}) {
  return new Promise(resolvePromise => {
    const key = String(name || '').toLowerCase();
    if (advisoryOnly && key !== 'claude') return resolvePromise({ok:false,error:'No tool-free advisory adapter for this assistant.'});
    if (signal?.aborted) return resolvePromise({ok:false,cancelled:true,error:'cancelled'});
    const found = discoverAssistants({ probeVersions: false }).find(a => a.name === key);
    if (!found?.installed) {
      resolvePromise({ ok: false, error: `Assistant "${key}" is not installed on this PC.`, assistant: key, installed: false });
      return;
    }
    const text = String(prompt || '').trim();
    if (!text) { resolvePromise({ ok: false, error: 'run_assistant needs a prompt/task.' }); return; }
    let args;
    try { args = buildAssistantArgs(key, text); } catch (e) { resolvePromise({ ok: false, error: e.message }); return; }
    const env = advisoryOnly ? Object.fromEntries(['HOME','USERPROFILE','PATH','TMPDIR','TMP','TEMP','SystemRoot','LANG'].filter(k => process.env[k] !== undefined).map(k => [k,process.env[k]])) : undefined;
    if (advisoryOnly) args = ['--print','--no-session-persistence','--disable-slash-commands','--setting-sources','','--strict-mcp-config','--mcp-config','{"mcpServers":{}}','--tools','','--', 'Give advisory feedback only; do not take actions.\n\n' + text];
    const timeout = Math.max(5000, Math.min(600000, Number(timeoutMs) || 120000));
    let reply;
    let closed = !advisoryOnly;
    const child = execFile(found.path, args, { cwd: advisoryOnly ? tmpdir() : cwd || process.cwd(), ...(env ? {env, killSignal:'SIGKILL'} : {}), timeout, ...(signal ? { signal } : {}), maxBuffer: 1024 * 1024, encoding: 'utf8' }, (err, stdout, stderr) => {
      const exitCode = err && typeof err.code === 'number' ? err.code : (err ? 1 : 0);
      reply = {
        ok: !err,
        assistant: key,
        exitCode,
        command: advisoryOnly ? key : `${found.path} ${args.map(a => (a === text ? '<prompt>' : a)).join(' ')}`,
        stdout: SisterTools._redact(String(stdout || '')).slice(0, 8000),
        stderr: SisterTools._redact(String(stderr || '')).slice(0, 2000),
        error: signal?.aborted ? 'cancelled' : err ? SisterTools._redact(err.message || String(err)).slice(0, 500) : '',
        ...(signal?.aborted ? { cancelled: true } : {}),
      };
      if (closed) resolvePromise(reply);
    });
    if (advisoryOnly) child.once('close', () => { closed = true; if (reply) resolvePromise(reply); });
  });
}

const SERVICE_PROBES = [
  ['mcp', 'http://127.0.0.1:17658/health'],
  ['ui', 'http://127.0.0.1:17660/api/status'],
  ['stream', 'http://127.0.0.1:17655/health'],
  ['nova-ui', 'http://127.0.0.1:17661/api/status'],
];

async function probeServices() {
  const services = [];
  for (const [name, url] of SERVICE_PROBES) {
    try {
      const r = await fetch(url, { signal: AbortSignal.timeout(1500) });
      services.push({ name, url, up: r.status < 500, status: r.status, checkedAt: new Date().toISOString() });
    } catch {
      services.push({ name, url, up: false, status: null, checkedAt: new Date().toISOString() });
    }
  }
  return services;
}

export async function buildCapabilityRegistry() {
  const assistants = discoverAssistants();
  const runtimeFreshness = assessFreshness();
  return {
    version: 1,
    generatedAt: new Date().toISOString(),
    runtime: {
      pid: process.pid,
      startedAt: loadedIdentity.startedAt,
      rootDir: loadedIdentity.rootDir,
      loadedHead: loadedIdentity.gitHead,
      loadedHeadShort: runtimeFreshness.loadedHeadShort,
      diskHead: runtimeFreshness.diskHead,
      diskHeadShort: runtimeFreshness.diskHeadShort,
      stale: runtimeFreshness.stale,
      verdict: runtimeFreshness.verdict,
      changedFiles: runtimeFreshness.changedFiles,
      missingFiles: runtimeFreshness.missingFiles,
      gitDirtyCount: loadedIdentity.gitDirtyCount,
    },
    source: 'generated from nova-powers-mcp.mjs registrations + nova-powers.mjs TOOL_DEFS (do not hand-edit)',
    mcpTools: parseMcpTools().map(name => ({ name })),
    nativeTools: parseNativeTools().map(name => ({ name })),
    skills: listSkillNames().map(name => ({ name })),
    assistants,
    services: await probeServices(),
  };
}

export async function writeCapabilityRegistry() {
  try {
    const registry = await buildCapabilityRegistry();
    mkdirSync(STORE, { recursive: true });
    const tmp = REGISTRY_FILE + '.tmp';
    writeFileSync(tmp, JSON.stringify(registry, null, 2) + '\n', 'utf8');
    const { renameSync } = await import('node:fs');
    renameSync(tmp, REGISTRY_FILE);
    return {
      ok: true,
      file: REGISTRY_FILE,
      registry,
      counts: { mcpTools: registry.mcpTools.length, nativeTools: registry.nativeTools.length, skills: registry.skills.length, assistantsInstalled: registry.assistants.filter(a => a.installed).length },
      output: `Capability registry written: ${registry.mcpTools.length} MCP tools, ${registry.nativeTools.length} native tools, ${registry.skills.length} skills, ${registry.assistants.filter(a => a.installed).length} external assistant(s) -> ${REGISTRY_FILE}`,
    };
  } catch (e) {
    return { ok: false, error: e?.message || String(e) };
  }
}

export function readCapabilityRegistry() {
  try {
    const registry = JSON.parse(readFileSync(REGISTRY_FILE, 'utf8'));
    return { ok: true, file: REGISTRY_FILE, registry, output: `Registry generated ${registry.generatedAt || 'unknown'}: ${(registry.mcpTools || []).length} MCP tools, ${(registry.nativeTools || []).length} native tools.` };
  } catch {
    return { ok: false, error: `No capability registry yet at ${REGISTRY_FILE}. Refresh with capabilities action=registry.` };
  }
}

/**
 * Model routing policy v1. Paid/premium routes are OFF unless the owner
 * explicitly approved paid use for the task (paidApproved:true).
 */
export function routeModelRequest({ kind = 'general', task = '', level = 'low', paidApproved = false, localOnly = false } = {}) {
  const k = String(kind || 'general').toLowerCase();
  const lvl = ['low', 'medium', 'high'].includes(String(level || '').toLowerCase()) ? String(level).toLowerCase() : 'low';
  const base = { ok: true, kind: k, level: lvl, paidApproved: paidApproved === true, localOnly: localOnly === true, policyVersion: 1 };
  if (localOnly) return { ...base, route: 'local-session-model', paid: false, requiresApproval: false, reason: 'localOnly requested: use the configured local session model.' };
  if (['vision', 'image'].includes(k)) {
    return paidApproved
      ? { ...base, route: 'cloud-vision', paid: true, requiresApproval: false, reason: 'Vision task with owner-approved paid use.' }
      : { ...base, route: 'blocked-paid-required', paid: false, requiresApproval: true, reason: 'Vision routes are paid by default here and are off until the owner approves paid use.' };
  }
  if (['premium', 'deep-reasoning', 'frontier'].includes(k)) {
    return paidApproved
      ? { ...base, route: 'cloud-premium', level: 'high', paid: true, requiresApproval: false, reason: 'Premium reasoning with owner-approved paid use.' }
      : { ...base, route: 'session-default', level: 'medium', paid: false, requiresApproval: true, reason: 'Premium routing is off by default; using the session default until paid use is approved.' };
  }
  if (['research', 'search', 'learn'].includes(k)) return { ...base, route: 'tools-first-low-model', paid: false, requiresApproval: false, reason: 'Research is tool-led (search/fetch/skills); keep the model at low level for synthesis.' };
  if (['coding', 'code', 'debug', 'debugging', 'build'].includes(k)) return { ...base, route: 'session-default', level: lvl === 'low' ? 'medium' : lvl, paid: false, requiresApproval: false, reason: 'Coding/debug work uses the configured session model; no premium upsell.' };
  return { ...base, route: 'session-default', paid: false, requiresApproval: false, reason: 'General task: configured session model at the requested level.' };
}

export function forgeProtocol(name = '') {
  const tool = String(name || 'new-tool').trim() || 'new-tool';
  return {
    ok: true,
    tool,
    stages: [
      'identify-gap: name the exact missing capability and why existing tools cannot do it',
      'research: check local skills/tools first (search_skills), then official docs',
      'inspect: read the closest existing module and follow its patterns/fences',
      'write: smallest tool implementing only the gap (owner approval for self-upgrade)',
      'test-isolated: syntax check + smallest safe invocation in a temp/sandbox context',
      'permission-audit: confirm no secret/signing/protected-path exposure; redact outputs',
      'register: evolve_tool registration or explicit dispatch entry; verify it loads',
      'document: skill or CAPABILITIES entry with evidence, then commit/push',
    ],
    output: `Tool Forge protocol for "${tool}": identify-gap -> research -> inspect -> write (approval-gated) -> test-isolated -> permission-audit -> register -> document.`,
  };
}

export const NovaCapabilities = {
  parseMcpTools, parseNativeTools, discoverAssistants, buildAssistantArgs, runAssistant,
  buildCapabilityRegistry, writeCapabilityRegistry, readCapabilityRegistry,
  routeModelRequest, forgeProtocol,
  paths: { REGISTRY_FILE, STORE },
};
