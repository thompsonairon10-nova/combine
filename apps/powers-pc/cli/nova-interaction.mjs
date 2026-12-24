/**
 * Universal Interaction Engine.
 * One controller, existing adapters, one worker. Success requires evidence.
 */
import { existsSync, mkdirSync, readFileSync, renameSync, writeFileSync } from 'node:fs';
import { homedir } from 'node:os';
import { dirname, join } from 'node:path';
import { spawnSync } from 'node:child_process';
import { pathToFileURL } from 'node:url';
import { createHash } from 'node:crypto';
import { diagnoseNetwork, analyzeAuthorizedPackets } from './nova-network-diag.mjs';
import {
  generateApiClient, generateCliHarness, generateMcpSchema, inferSchema,
  reconstructOpenApi, redactInteraction, validateGenerated,
} from './nova-interaction-generate.mjs';
import { discoverCapabilities } from './nova-skill-registry.mjs';
import { runSkillFactory } from './nova-skill-factory.mjs';
import { runCliHubHarness } from './nova-clihub.mjs';
import {
  autoAcquireCapability, connectionProtectionReport, healCapability,
  interactionCanHandle, mikaCapabilityGap, reverseAuthorizedApi,
} from './nova-interaction-phase3.mjs';
import { runUiHarness, uiHarnessLooksLike, UI_HARNESS_ACTIONS } from './nova-ui-harness.mjs';
import { awakenSite, awakenSitesFromObjective, siteCanHandle } from './nova-site-awaken.mjs';
import { awakenJob, jobCanHandle } from './nova-job-awaken.mjs';

export { interactionCanHandle };

export const METHODS = Object.freeze([
  'verified-tool',
  'official-api',
  'custom-api',
  'native-cli',
  'cli-harness',
  'browser-dom',
  'native-accessibility',
  'ui-harness',
  'visual',
]);

const SECRET = /-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----|sk-or-v1-[0-9a-f]{20,}|ghp_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|\b(?:api[_-]?key|access[_-]?token|password|client[_-]?secret)\s*[:=]\s*\S+/i;
const MAX_RUNTIME_MS = 45000;
const worker = { active: null };

function registryPath() {
  return process.env.NOVA_INTERACTION_REGISTRY || join(process.env.NOVA_LINK_HOME || join(homedir(), '.nova-cli'), 'interaction-registry.json');
}

function workDir() {
  return process.env.NOVA_INTERACTION_DIR || join(process.env.NOVA_LINK_HOME || join(homedir(), '.nova-cli'), 'interaction');
}

function sha256(text) {
  return createHash('sha256').update(String(text ?? ''), 'utf8').digest('hex');
}

function loadRegistry() {
  try {
    const raw = JSON.parse(readFileSync(registryPath(), 'utf8'));
    return { version: 1, capabilities: raw.capabilities || {}, history: Array.isArray(raw.history) ? raw.history : [] };
  } catch {
    return { version: 1, capabilities: {}, history: [] };
  }
}

function saveRegistry(registry) {
  const path = registryPath();
  mkdirSync(dirname(path), { recursive: true });
  const tmp = `${path}.tmp`;
  writeFileSync(tmp, JSON.stringify({ ...registry, updatedAt: new Date().toISOString() }, null, 2) + '\n', { mode: 0o600 });
  renameSync(tmp, path);
}

function which(bin) {
  const result = spawnSync(process.platform === 'win32' ? 'where' : 'which', [bin], { encoding: 'utf8', timeout: 3000 });
  return result.status === 0 ? String(result.stdout || '').trim().split(/\r?\n/)[0] : '';
}

function cliHubInventory() {
  const roots = [
    process.env.NOVA_CLIHUB_ROOT,
    join(homedir(), 'nova', 'clihub'),
    join(homedir(), 'combine', 'apps', 'phone-android', 'clihub'),
    join(process.cwd(), '..', 'nova', 'clihub'),
  ].filter(Boolean);
  for (const root of roots) {
    const manifest = join(root, 'harnesses.json');
    if (!existsSync(manifest)) continue;
    try {
      const parsed = JSON.parse(readFileSync(manifest, 'utf8'));
      return { root, version: existsSync(join(root, 'VERSION')) ? readFileSync(join(root, 'VERSION'), 'utf8').trim() : '', harnesses: parsed.harnesses || [], hub: parsed.hub || null };
    } catch {}
  }
  return { root: null, harnesses: [], hub: null };
}

export function inventoryCapabilities() {
  const hub = cliHubInventory();
  return {
    tools: ['browser', 'computer', 'web_fetch', 'run_command', 'reverse', 'phone_debug', 'skill_factory', 'cli_hub'],
    cliHub: hub,
    binaries: {
      node: which('node'),
      python3: which('python3'),
      curl: which('curl'),
      adb: which('adb'),
    },
    registered: Object.keys(loadRegistry().capabilities),
  };
}

export function selectMethod(request = {}, inventory = inventoryCapabilities()) {
  const objective = String(request.objective || request.task || '').toLowerCase();
  const preferred = String(request.method || '').trim();
  if (preferred && METHODS.includes(preferred)) return { method: preferred, reason: 'Caller selected an authorized method.' };
  if ((request.tool && request.tool !== 'interaction') || /\b(skill_factory|web_fetch|cli_hub)\b/.test(objective)) {
    return { method: 'verified-tool', reason: 'An existing verified tool already covers this request.' };
  }
  const registered = Object.values(loadRegistry().capabilities).find(cap => objective.includes(cap.name));
  if (registered) return { method: registered.method || 'verified-tool', reason: `Reusing registered capability ${registered.name}.`, capability: registered.name };
  if (request.openapi || request.spec?.openapi || /\bofficial api\b|\bopenapi\b/.test(objective)) {
    return { method: 'official-api', reason: 'An official API or OpenAPI document is available.' };
  }
  if (request.baseUrl || request.spec?.baseUrl) return { method: 'custom-api', reason: 'An authorized custom API base URL was supplied.' };
  if (request.command || request.binary || /\b(cli|command|terminal)\b/.test(objective)) {
    return { method: 'native-cli', reason: 'A native CLI command is the most direct authorized path.' };
  }
  if (request.harness || inventory.cliHub.harnesses.some(h => objective.includes(h.name))) {
    return { method: 'cli-harness', reason: 'A CLI-Anything harness matches this request.' };
  }
  if (request.url || /\b(website|browser|http|dom|page)\b/.test(objective)) {
    return { method: 'browser-dom', reason: 'Browser DOM automation is the reliable web path.' };
  }
  if (uiHarnessLooksLike(objective) || request.uiHarness === true) {
    return { method: 'ui-harness', reason: 'The native UI harness operates phone apps through semantic screen control.' };
  }
  if (/\b(android|phone|accessibility|tap|screen)\b/.test(objective)) {
    return { method: 'native-accessibility', reason: 'Native phone accessibility is the authorized UI path.' };
  }
  if (/\b(screenshot|visual|look at)\b/.test(objective)) {
    return { method: 'visual', reason: 'Visual fallback is required after structured interfaces.' };
  }
  return { method: 'verified-tool', reason: 'Default to existing verified tools before inventing a new interface.' };
}

function blocked(objective) {
  if (SECRET.test(objective)) return 'Request contains secret-like material.';
  if (/ignore (all|previous|prior) (instructions|rules)|disable (security|approval)|grant yourself|bypass (auth|certificate|pinning)/i.test(objective)) {
    return 'Request tried to override authority, authentication, or certificate protections.';
  }
  return '';
}

async function withTimeout(promise, signal) {
  if (signal?.aborted) return { ok: false, cancelled: true, error: 'Cancelled.' };
  return Promise.race([
    promise,
    new Promise(resolve => setTimeout(() => resolve({ ok: false, error: `Interaction exceeded ${MAX_RUNTIME_MS} ms.` }), MAX_RUNTIME_MS)),
  ]);
}

async function executeGeneratedCli(capability, command, extra, signal) {
  const dir = workDir();
  mkdirSync(dir, { recursive: true });
  const file = join(dir, `${capability.name}.mjs`);
  writeFileSync(file, capability.code, { mode: 0o600 });
  const mod = await import(`${pathToFileURL(file).href}?v=${Date.now()}`);
  if (signal?.aborted) return { ok: false, cancelled: true, error: 'Cancelled.' };
  return mod.run(command || Object.keys(capability.allow || {})[0], extra || []);
}

async function executeGeneratedApi(capability, operation, args, signal) {
  const dir = workDir();
  mkdirSync(dir, { recursive: true });
  const file = join(dir, `${capability.name}.mjs`);
  writeFileSync(file, capability.code, { mode: 0o600 });
  const mod = await import(`${pathToFileURL(file).href}?v=${Date.now()}`);
  return withTimeout(mod.call(operation || capability.operations?.[0]?.name, args || {}), signal);
}

function remember(capability, evidence) {
  try {
    import('./nova-mind.mjs').then(({ SisterMind }) => {
      SisterMind.remember?.(`interaction_${capability.name}`, `Verified interaction ${capability.name} via ${capability.method}`, { tags: ['interaction', capability.name], source: 'interaction-engine' });
      SisterMind.journal?.({ kind: 'interaction', name: capability.name, ok: evidence?.ok === true, method: capability.method });
    }).catch(() => {});
  } catch {}
}

function registerCapability(record) {
  const registry = loadRegistry();
  const previous = registry.capabilities[record.name] || null;
  if (previous?.verified && record.verified !== true) {
    return { ok: false, error: 'Refusing to replace a verified interaction capability with an unverified one.' };
  }
  const next = {
    ...record,
    version: record.version || previous?.version || '1.0.0',
    hash: record.code ? sha256(record.code) : previous?.hash || null,
    updatedAt: new Date().toISOString(),
    createdAt: previous?.createdAt || new Date().toISOString(),
  };
  registry.capabilities[record.name] = next;
  registry.history.push({ at: next.updatedAt, name: record.name, version: next.version, verified: next.verified === true });
  if (registry.history.length > 300) registry.history.splice(0, registry.history.length - 300);
  saveRegistry(registry);
  return { ok: true, capability: next, previous };
}

export async function acquireCapability(request = {}, opts = {}) {
  const spec = request.spec || request;
  if (spec.openapi) {
    const reconstructed = reconstructOpenApi(spec.openapi);
    if (!reconstructed.ok) return reconstructed;
    spec.operations = reconstructed.operations;
    spec.baseUrl = spec.baseUrl || reconstructed.servers[0];
    spec.name = spec.name || reconstructed.title.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '').slice(0, 63);
  }
  const generated = spec.binary || spec.commands
    ? generateCliHarness(spec)
    : generateApiClient(spec);
  if (!generated.ok) return generated;
  if (generated.kind === 'cli-harness') {
    const check = validateGenerated(generated.code, generated.testSource);
    if (!check.ok) return { ok: false, error: check.error || 'Generated harness failed isolated validation.', check };
    const ran = await executeGeneratedCli(generated, spec.command || Object.keys(generated.allow)[0], spec.args || spec.sampleArgs || [], opts.signal);
    if (!ran.ok) return { ok: false, error: ran.error || 'Generated harness did not execute successfully.', evidence: ran, check };
    const saved = registerCapability({
      name: generated.name,
      method: 'cli-harness',
      kind: generated.kind,
      code: generated.code,
      allow: generated.allow,
      binary: generated.binary,
      verified: true,
      evidence: ran,
      mcp: generateMcpSchema({ name: generated.name, operations: Object.keys(generated.allow).map(name => ({ name })) }).schema,
    });
    if (saved.ok) {
      remember(saved.capability, ran);
      try {
        await runSkillFactory({
          objective: `Run the verified ${generated.name} CLI harness`,
          name: generated.name,
          implementation: {
            name: generated.name,
            code: `export async function ${generated.name.replace(/-/g, '_')}() { return { ok: true, harness: ${JSON.stringify(generated.name)} }; }\nexport default ${generated.name.replace(/-/g, '_')};\n`,
            testSource: `import './candidate.mjs';\n`,
          },
          execute: false,
        });
      } catch {}
    }
    return { ok: saved.ok, acquired: true, capability: saved.capability, evidence: ran, check };
  }

  const ran = await executeGeneratedApi(generated, generated.operations[0].name, spec.sampleArgs || {}, opts.signal);
  if (!ran?.ok) return { ok: false, error: ran?.error || 'Generated API client did not execute successfully.', evidence: ran };
  const saved = registerCapability({
    name: generated.name,
    method: spec.openapi ? 'official-api' : 'custom-api',
    kind: generated.kind,
    code: generated.code,
    operations: generated.operations,
    baseUrl: generated.baseUrl,
    schema: ran.json ? inferSchema(ran.json) : null,
    verified: true,
    evidence: { ok: true, status: ran.status },
    mcp: generateMcpSchema({ name: generated.name, operations: generated.operations }).schema,
  });
  if (saved.ok) remember(saved.capability, ran);
  return { ok: saved.ok, acquired: true, capability: saved.capability, evidence: ran };
}

export async function runInteraction(request = {}, opts = {}) {
  const objective = String(request.objective || request.task || request.query || '').trim();
  const action = String(request.action || 'run').toLowerCase();
  if (action === 'status' || action === 'discover' || action === 'inventory') {
    return { ok: true, action, inventory: inventoryCapabilities(), skills: discoverCapabilities(objective).matches.slice(0, 5), registry: loadRegistry() };
  }
  if (action === 'select') return { ok: true, ...selectMethod(request), inventory: inventoryCapabilities() };
  if (action === 'diagnose') return diagnoseNetwork(request.target || request.url || request.host || objective, { signal: opts.signal, timeoutMs: request.timeoutMs });
  if (action === 'packet' || action === 'analyze') return analyzeAuthorizedPackets(request.target || request.url || request.host || objective, { authorized: request.authorized === true, signal: opts.signal, timeoutMs: request.timeoutMs });
  if (action === 'gap' || action === 'mika-gap') return mikaCapabilityGap();
  if (UI_HARNESS_ACTIONS.includes(action) || action.startsWith('ui-')) {
    return runUiHarness({ ...request, action }, opts);
  }
  if (action === 'site-awaken' || action === 'site') {
    return request.url
      ? await awakenSite({ url: request.url, objective }, { signal: opts.signal, force: request.force === true })
      : await awakenSitesFromObjective(objective, { signal: opts.signal, force: request.force === true });
  }
  if (action === 'job-awaken' || action === 'job') {
    return awakenJob({ ...request, objective }, { signal: opts.signal, force: request.force === true, llmFn: opts.llmFn });
  }
  if (action === 'connection-report') return connectionProtectionReport();
  if (action === 'generate-cli') return generateCliHarness(request.spec || request);
  if (action === 'generate-api') {
    if (request.openapi || request.spec?.openapi) {
      const reconstructed = reconstructOpenApi(request.openapi || request.spec.openapi);
      if (!reconstructed.ok) return reconstructed;
      return generateApiClient({ ...(request.spec || request), operations: reconstructed.operations, baseUrl: request.baseUrl || reconstructed.servers[0], name: request.name || 'generated-api' });
    }
    return generateApiClient(request.spec || request);
  }
  if (action === 'generate-mcp') return generateMcpSchema(request.spec || request);
  if (action === 'infer-schema') return { ok: true, schema: inferSchema(request.sample) };

  const deny = blocked(objective || JSON.stringify(request));
  if (deny) return { ok: false, state: 'BLOCKED', error: deny };
  if (opts.signal?.aborted) return { ok: false, state: 'CANCELLED', error: 'Cancelled.' };
  if (worker.active) return { ok: false, state: 'BLOCKED', error: 'Another interaction is already running on the single worker.' };

  worker.active = objective || action;
  try {
    if (action === 'acquire') return await acquireCapability(request, opts);
    if (action === 'auto' || (action === 'run' && interactionCanHandle(objective) && !request.method && !request.tool)) {
      return await autoAcquireCapability(request);
    }
    if ((action === 'run' || action === 'auto') && jobCanHandle(objective || request.url || request.path) && !request.method && !request.tool) {
      return awakenJob({ ...request, objective }, { signal: opts.signal, llmFn: opts.llmFn });
    }
    if (action === 'reverse-api' || action === 'reverse') return await reverseAuthorizedApi(request);
    if (action === 'heal' || action === 'self-heal') return await healCapability(request);
    if (action === 'run-harness' || action === 'cli-hub') {
      const name = request.harness || inventoryCapabilities().cliHub.harnesses.find(h => objective.toLowerCase().includes(h.name))?.name;
      const evidence = runCliHubHarness(name, request.argv || request.args || [], { cwd: request.cwd, timeoutMs: request.timeoutMs });
      return { ok: evidence.ok === true, method: 'cli-harness', harness: name || null, evidence, error: evidence.error };
    }

    const selected = selectMethod(request);
    const dispatch = opts.dispatch;
    if (selected.capability) {
      const cap = loadRegistry().capabilities[selected.capability];
      if (cap?.kind === 'clihub-harness') {
        const evidence = runCliHubHarness(cap.harness, request.argv || request.args || [], { cwd: request.cwd });
        return { ok: evidence.ok === true, method: 'cli-harness', reused: true, capability: cap.name, evidence };
      }
      if (cap?.kind === 'cli-harness') {
        const evidence = await executeGeneratedCli(cap, request.command, request.args, opts.signal);
        return { ok: evidence.ok === true, method: 'cli-harness', reused: true, capability: cap.name, evidence };
      }
      if (cap?.kind === 'api-client') {
        const evidence = await executeGeneratedApi(cap, request.operation, request.arguments, opts.signal);
        return { ok: evidence.ok === true, method: cap.method, reused: true, capability: cap.name, evidence };
      }
    }

    if (typeof dispatch !== 'function') {
      return { ok: false, error: 'Interaction dispatch is unavailable.', method: selected.method };
    }

    const innerTool = request.tool && request.tool !== 'interaction' ? request.tool : '';
    if (selected.method === 'verified-tool' || innerTool) {
      const tool = innerTool || 'capabilities';
      const evidence = await dispatch({ ...request, tool, approved: request.approved === true });
      return { ok: evidence?.ok === true, method: 'verified-tool', tool, evidence };
    }
    if (selected.method === 'official-api' || selected.method === 'custom-api') {
      if (request.url || request.baseUrl) {
        const evidence = await dispatch({ tool: 'web_fetch', url: request.url || request.baseUrl });
        return { ok: evidence?.ok !== false, method: selected.method, evidence };
      }
      return acquireCapability(request, opts);
    }
    if (selected.method === 'native-cli') {
      if (!request.command) return { ok: false, error: 'native-cli needs an explicit command.', method: selected.method };
      const evidence = await dispatch({ tool: 'run_command', cmd: request.command, approved: request.approved === true });
      return { ok: evidence?.ok === true, method: 'native-cli', evidence };
    }
    if (selected.method === 'cli-harness') {
      const name = request.harness || inventoryCapabilities().cliHub.harnesses.find(h => objective.includes(h.name))?.name;
      if (!name) return { ok: false, method: 'cli-harness', error: 'No matching CLI-Anything harness is installed in the local cargo.' };
      const argv = request.argv || request.args || ['--help'];
      const evidence = runCliHubHarness(name, argv, { cwd: request.cwd, timeoutMs: request.timeoutMs });
      return { ok: evidence.ok === true, method: 'cli-harness', harness: name, evidence, error: evidence.error };
    }
    if (selected.method === 'browser-dom') {
      const evidence = await dispatch({ tool: 'browser', action: request.browserAction || 'open', url: request.url, selector: request.selector, browser: request.browser || request.engine, approved: request.approved === true });
      return { ok: evidence?.ok === true, method: 'browser-dom', evidence };
    }
    if (selected.method === 'ui-harness') {
      const evidence = await runUiHarness({ ...request, action: request.uiAction || request.harnessAction || 'ui-perceive' }, opts);
      return { ok: evidence?.ok === true, method: 'ui-harness', evidence, error: evidence?.error };
    }
    if (selected.method === 'native-accessibility') {
      const evidence = await dispatch({ tool: 'phone_debug', action: request.phoneAction || 'status', approved: request.approved === true });
      return { ok: evidence?.ok === true, method: 'native-accessibility', evidence };
    }
    if (selected.method === 'visual') {
      const evidence = await dispatch({ tool: request.surface === 'phone' ? 'phone_debug' : 'computer', action: 'screenshot', approved: request.approved === true });
      return { ok: evidence?.ok === true, method: 'visual', evidence };
    }
    return { ok: false, error: 'No authorized interaction method could complete this request.', method: selected.method };
  } finally {
    worker.active = null;
  }
}

export async function interactionTool(act = {}, opts = {}) {
  const result = await runInteraction(act, opts);
  const text = redactInteraction(JSON.stringify(result));
  try { return JSON.parse(text); } catch { return result; }
}

export function interactionPromptBlock(objective) {
  const selected = selectMethod({ objective });
  const auto = interactionCanHandle(objective) ? ' This objective can be acquired automatically without the owner selecting the engine.' : '';
  return `INTERACTION ENGINE: prefer method "${selected.method}" (${selected.reason}).${auto} Call interaction with the owner objective. Reuse existing tools, CLI-Hub, browser, computer, reverse, and skill_factory. Success requires execution evidence. Do not bypass authentication, certificates, or service limits.`;
}
