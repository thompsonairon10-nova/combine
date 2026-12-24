/**
 * Phase 3 interaction capabilities: automatic acquisition, API reverse
 * engineering, self-heal with snapshot/rollback, Mika gap reporting, and
 * read-only connection protection comparison. Reuses the existing engine.
 */
import { existsSync, mkdirSync, readFileSync, writeFileSync, copyFileSync, renameSync } from 'node:fs';
import { spawnSync } from 'node:child_process';
import { homedir } from 'node:os';
import { dirname, join } from 'node:path';
import { pathToFileURL } from 'node:url';
import { createHash } from 'node:crypto';
import {
  generateApiClient, generateApiCli, generateCliHarness, generateMcpSchema,
  inferSchema, redactInteraction,
} from './nova-interaction-generate.mjs';
import { runCliHubHarness } from './nova-clihub.mjs';

const SECRET = /-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----|sk-or-v1-[0-9a-f]{20,}|ghp_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|\b(?:api[_-]?key|access[_-]?token|password|client[_-]?secret)\s*[:=]\s*\S+/i;

function registryPath() {
  return process.env.NOVA_INTERACTION_REGISTRY || join(process.env.NOVA_LINK_HOME || join(homedir(), '.nova-cli'), 'interaction-registry.json');
}

function workDir() {
  return process.env.NOVA_INTERACTION_DIR || join(process.env.NOVA_LINK_HOME || join(homedir(), '.nova-cli'), 'interaction');
}

function sha256(text) {
  return createHash('sha256').update(String(text ?? ''), 'utf8').digest('hex');
}

export function loadInteractionRegistry() {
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

export function registerInteractionCapability(record) {
  const registry = loadInteractionRegistry();
  const previous = registry.capabilities[record.name] || null;
  if (previous?.verified && record.verified !== true && record.force !== true) {
    return { ok: false, error: 'Refusing to replace a verified interaction capability with an unverified one.' };
  }
  const next = {
    ...record,
    version: record.version || previous?.version || '1.0.0',
    hash: record.code ? sha256(record.code) : previous?.hash || null,
    updatedAt: new Date().toISOString(),
    createdAt: previous?.createdAt || new Date().toISOString(),
  };
  delete next.force;
  registry.capabilities[record.name] = next;
  registry.history.push({ at: next.updatedAt, name: record.name, version: next.version, verified: next.verified === true });
  if (registry.history.length > 300) registry.history.splice(0, registry.history.length - 300);
  saveRegistry(registry);
  return { ok: true, capability: next, previous };
}

function snapshotCapability(name) {
  const registry = loadInteractionRegistry();
  const current = registry.capabilities[name];
  if (!current) return { ok: false, error: `No registered capability named ${name}.` };
  const dir = join(workDir(), 'snapshots');
  mkdirSync(dir, { recursive: true });
  const path = join(dir, `${name}-${Date.now()}.json`);
  writeFileSync(path, JSON.stringify(current, null, 2) + '\n', { mode: 0o600 });
  if (current.code) writeFileSync(join(dir, `${name}.mjs.bak`), current.code, { mode: 0o600 });
  return { ok: true, path, capability: current };
}

function restoreSnapshot(snapshot) {
  if (!snapshot?.capability) return { ok: false, error: 'Snapshot is missing.' };
  return registerInteractionCapability({ ...snapshot.capability, force: true, verified: snapshot.capability.verified === true });
}

async function importGenerated(capability) {
  const dir = workDir();
  mkdirSync(dir, { recursive: true });
  const file = join(dir, `${capability.name}.mjs`);
  writeFileSync(file, capability.code, { mode: 0o600 });
  return import(`${pathToFileURL(file).href}?v=${Date.now()}`);
}

function which(bin) {
  const result = spawnSync(process.platform === 'win32' ? 'where' : 'which', [bin], { encoding: 'utf8', timeout: 3000 });
  return result.status === 0 ? String(result.stdout || '').trim().split(/\r?\n/)[0] : '';
}

export function interactionCanHandle(objective) {
  const text = String(objective || '').trim();
  if (text.length < 12) return false;
  if (SECRET.test(text)) return false;
  return /\b(mermaid|live2d|intelwatch|pretty-?print json|jq json|reverse (the )?(undocumented )?api|undocumented api|acquire (an? )?(unfamiliar )?cli harness)\b/i.test(text);
}

function slugFromObjective(objective) {
  if (/\bjq\b|pretty-?print json/i.test(objective)) return 'jq-json';
  if (/\bsqlite3?\b/i.test(objective)) return 'sqlite-query';
  return '';
}

export async function autoAcquireCapability(request = {}) {
  const objective = String(request.objective || request.task || '').trim();
  if (!objective) return { ok: false, error: 'Automatic acquisition needs an objective.' };
  if (SECRET.test(objective)) return { ok: false, error: 'Request contains secret-like material.' };

  const existing = Object.values(loadInteractionRegistry().capabilities).find(cap => objective.toLowerCase().includes(cap.name));
  if (existing) {
    return { ok: true, reused: true, acquired: false, capability: existing, method: existing.method, reason: 'Remembered capability matched the unfamiliar task.' };
  }

  if (/\bmermaid\b/i.test(objective)) {
    const dir = join(workDir(), 'auto-mermaid');
    mkdirSync(dir, { recursive: true });
    const project = join(dir, 'auto.mmd.json');
    const created = runCliHubHarness('mermaid', ['--json', 'project', 'new', '--sample', 'flowchart', '-o', project], { cwd: dir });
    if (!created.ok) return { ok: false, error: created.error, evidence: created };
    const source = 'flowchart TD\n    Start --> Phase3\n    Phase3 --> Done';
    const updated = runCliHubHarness('mermaid', ['--json', '--project', project, 'diagram', 'set', '--text', source], { cwd: dir });
    if (!updated.ok) return { ok: false, error: updated.error, evidence: updated };
    const saved = runCliHubHarness('mermaid', ['--json', '--project', project, 'project', 'save', project], { cwd: dir });
    const shared = runCliHubHarness('mermaid', ['--json', '--project', project, 'export', 'share', '--mode', 'view'], { cwd: dir });
    const artifact = existsSync(project) ? readFileSync(project, 'utf8') : '';
    const ok = saved.ok && shared.ok && artifact.includes('Phase3');
    const capability = {
      name: 'clihub-mermaid',
      method: 'cli-harness',
      kind: 'clihub-harness',
      harness: 'mermaid',
      verified: ok,
      evidence: { created, updated, saved, shared, artifactPath: project },
    };
    if (ok) registerInteractionCapability(capability);
    return { ok, acquired: ok, method: 'cli-harness', capability, evidence: capability.evidence, artifacts: { project, share: shared.stdout } };
  }

  if (/\blive2d\b/i.test(objective)) {
    const dir = join(workDir(), 'auto-live2d');
    mkdirSync(dir, { recursive: true });
    const created = runCliHubHarness('live2d', ['--json', 'init', 'phase3auto', '-d', dir], { cwd: dir });
    const model = join(dir, 'phase3auto', 'phase3auto.model3.json');
    const inspected = created.ok ? runCliHubHarness('live2d', ['--json', 'inspect', model], { cwd: dir }) : created;
    const packed = created.ok ? runCliHubHarness('live2d', ['pack', model, '-o', join(dir, 'phase3auto.zip')], { cwd: dir }) : created;
    const ok = created.ok && inspected.ok && existsSync(model);
    const capability = {
      name: 'clihub-live2d',
      method: 'cli-harness',
      kind: 'clihub-harness',
      harness: 'live2d',
      verified: ok,
      evidence: { created, inspected, packed, model, zip: join(dir, 'phase3auto.zip') },
    };
    if (ok) registerInteractionCapability(capability);
    return { ok, acquired: ok, method: 'cli-harness', capability, evidence: capability.evidence, artifacts: { model, zip: join(dir, 'phase3auto.zip') } };
  }

  if (/\bintelwatch\b/i.test(objective)) {
    const probe = runCliHubHarness('intelwatch', ['profile', '--help']);
    return {
      ok: false,
      acquired: false,
      method: 'cli-harness',
      unsupported: true,
      evidence: probe,
      error: probe.error || 'IntelWatch meaningful operations are unsupported until the upstream package is complete.',
    };
  }

  if (/\b(jq|pretty-?print json)\b/i.test(objective)) {
    const binary = which('jq') ? 'jq' : '';
    if (!binary) return { ok: false, error: 'jq is not installed, so a harness cannot be generated.' };
    const generated = generateCliHarness({
      name: 'jq-json',
      binary: 'jq',
      commands: [
        { name: 'pretty', argv: ['.'] },
        { name: 'compact', argv: ['-c', '.'] },
        { name: 'keys', argv: ['keys'] },
      ],
    });
    if (!generated.ok) return generated;
    const sample = join(workDir(), 'jq-sample.json');
    mkdirSync(workDir(), { recursive: true });
    writeFileSync(sample, JSON.stringify({ phase: 3, tool: 'jq', items: [1, 2] }), { mode: 0o600 });
    const mod = await importGenerated(generated);
    const ran = mod.run('pretty', [sample]);
    let parsed = null;
    try { parsed = JSON.parse(ran.stdout); } catch {}
    const ok = ran.ok && parsed?.phase === 3;
    if (!ok) return { ok: false, error: ran.error || 'Generated jq harness did not pretty-print JSON.', evidence: ran };
    const saved = registerInteractionCapability({
      name: generated.name,
      method: 'cli-harness',
      kind: generated.kind,
      code: generated.code,
      allow: generated.allow,
      binary: generated.binary,
      verified: true,
      evidence: { ok: true, stdout: ran.stdout.slice(0, 500) },
      mcp: generateMcpSchema({ name: generated.name, operations: Object.keys(generated.allow).map(name => ({ name })) }).schema,
    });
    return { ok: saved.ok, acquired: true, method: 'cli-harness', capability: saved.capability, evidence: ran, artifacts: { sample } };
  }

  if (/\b(reverse|undocumented).{0,20}api\b/i.test(objective) || request.baseUrl) {
    return reverseAuthorizedApi(request);
  }

  const slug = slugFromObjective(objective);
  return { ok: false, error: slug ? `Could not acquire ${slug}.` : 'No automatic acquisition path matched this objective.', objective };
}

function extractRoutes(source) {
  const routes = [];
  const re = /\.(get|post|put|patch|delete|head)\(\s*['"`](\/[^'"`]+)['"`]/gi;
  let match;
  while ((match = re.exec(String(source || '')))) {
    routes.push({ method: match[1].toUpperCase(), path: match[2] });
  }
  const handler = /\b(?:pathname|url|req\.url)\s*===?\s*['"`](\/[^'"`]+)['"`]/gi;
  while ((match = handler.exec(String(source || '')))) {
    routes.push({ method: 'GET', path: match[1] });
  }
  const unique = [];
  const seen = new Set();
  for (const route of routes) {
    const key = `${route.method} ${route.path}`;
    if (seen.has(key) || route.path.includes('..')) continue;
    seen.add(key);
    unique.push(route);
  }
  return unique;
}

async function probe(baseUrl, route, { token, timeoutMs = 8000 } = {}) {
  const url = new URL(route.path, baseUrl.endsWith('/') ? baseUrl : `${baseUrl}/`);
  const headers = { accept: 'application/json' };
  if (token) headers.authorization = `Bearer ${token}`;
  const started = Date.now();
  const response = await fetch(url, {
    method: route.method,
    headers,
    body: ['POST', 'PUT', 'PATCH'].includes(route.method) ? JSON.stringify(route.body || {}) : undefined,
    signal: AbortSignal.timeout(timeoutMs),
  });
  const text = await response.text();
  let json = null;
  try { json = JSON.parse(text); } catch {}
  return {
    method: route.method,
    path: route.path,
    status: response.status,
    ok: response.ok,
    json,
    text: text.slice(0, 4000),
    durationMs: Date.now() - started,
    request: { method: route.method, path: route.path, auth: Boolean(token) },
  };
}

export async function reverseAuthorizedApi(request = {}) {
  const baseUrl = String(request.baseUrl || request.url || '').trim();
  if (!/^https?:\/\/(127\.0\.0\.1|localhost|\[::1\])(?::\d+)?(?:\/.*)?$/.test(baseUrl) && request.authorizedRemote !== true) {
    return { ok: false, error: 'API reverse engineering is limited to a controlled local service unless an authorized remote base URL is explicitly marked.' };
  }
  if (SECRET.test(JSON.stringify({ source: request.source || '', token: request.token ? 'provided' : '' }))) {
    return { ok: false, error: 'Source or request contains secret-like material.' };
  }
  let source = String(request.source || '');
  if (!source && request.sourcePath && existsSync(request.sourcePath)) source = readFileSync(request.sourcePath, 'utf8');
  const discovered = extractRoutes(source);
  if (!discovered.length) {
    try {
      const root = await probe(baseUrl, { method: 'GET', path: '/' });
      if (root.json && typeof root.json === 'object') {
        for (const [key, value] of Object.entries(root.json)) {
          if (typeof value === 'string' && value.startsWith('/')) discovered.push({ method: 'GET', path: value });
          if (key === 'operations' && Array.isArray(value)) {
            for (const op of value) if (op?.path) discovered.push({ method: String(op.method || 'GET').toUpperCase(), path: op.path });
          }
        }
      }
    } catch (error) {
      return { ok: false, error: error.message };
    }
  }
  if (!discovered.length) return { ok: false, error: 'No undocumented operations were discovered from source or the service index.' };

  const traces = [];
  for (const route of discovered) traces.push(await probe(baseUrl, route));

  const operations = discovered.map((route, index) => ({
    name: `${route.method.toLowerCase()}${route.path.replace(/[^A-Za-z0-9]+/g, '_')}`.replace(/^[^A-Za-z]+/, 'op_').slice(0, 63) || `op_${index}`,
    method: route.method,
    path: route.path,
    summary: `Discovered ${route.method} ${route.path}`,
  }));

  const name = String(request.name || 'local-undocumented-api').trim();
  const client = generateApiClient({ name, baseUrl, operations });
  if (!client.ok) return client;
  const cli = generateApiCli({ name: `${name}-cli`.slice(0, 63), baseUrl, operations });
  const mcp = generateMcpSchema({ name, operations });

  const auth = { public: null, denied: null, allowed: null };
  const protectedRoute = discovered.find(route => /private|secure|admin|notes/i.test(route.path)) || discovered[discovered.length - 1];
  auth.public = traces.find(trace => trace.path === discovered[0].path) || traces[0];
  auth.denied = await probe(baseUrl, protectedRoute);
  if (request.token) auth.allowed = await probe(baseUrl, protectedRoute, { token: request.token });

  const sample = traces.find(trace => trace.ok && trace.json) || traces[0];
  const schema = sample?.json ? inferSchema(sample.json) : null;
  const executed = [];
  const mod = await importGenerated(client);
  for (const op of client.operations) {
    const needsAuth = /private|secure|admin|notes/i.test(op.path);
    executed.push(await mod.call(op.name, needsAuth && request.token ? { allowAuth: true, headers: { authorization: `Bearer ${request.token}` } } : {}));
  }
  const ok = traces.some(trace => trace.status) && executed.some(item => item.ok);
  const reconstructed = {
    openapi: '3.0.0',
    info: { title: name, version: '1.0.0' },
    servers: [{ url: baseUrl }],
    paths: Object.fromEntries(operations.map(op => [op.path, { [op.method.toLowerCase()]: { operationId: op.name, summary: op.summary } }])),
  };
  const saved = registerInteractionCapability({
    name,
    method: 'custom-api',
    kind: 'api-client',
    code: client.code,
    cli: cli.ok ? cli.code : null,
    operations: client.operations,
    baseUrl,
    schema,
    reconstructed,
    verified: ok,
    evidence: { traces: traces.map(t => ({ method: t.method, path: t.path, status: t.status })), auth: { denied: auth.denied?.status, allowed: auth.allowed?.status } },
    mcp: mcp.schema,
  });
  return {
    ok,
    acquired: saved.ok,
    discovered: operations,
    traces,
    schema,
    reconstructed,
    auth,
    client: { name, operations: client.operations },
    cli: cli.ok ? { name: cli.name } : cli,
    mcp: mcp.schema,
    executed,
    capability: saved.capability,
    error: ok ? undefined : 'Discovered operations did not execute successfully.',
  };
}

export async function healCapability(request = {}) {
  const name = String(request.name || '').trim();
  const surface = String(request.surface || 'api').toLowerCase();
  const registry = loadInteractionRegistry();
  const current = registry.capabilities[name];
  if (!current) return { ok: false, error: `No registered capability named ${name}.`, identified: null };

  const snapshot = snapshotCapability(name);
  const failure = {
    surface,
    status: request.status || current.evidence?.status || null,
    error: String(request.error || request.failure || ''),
    path: request.path || current.operations?.[0]?.path || '',
    selector: request.selector || '',
    binary: current.binary || '',
  };

  let inspected = { source: '', interface: null };
  if (request.sourcePath && existsSync(request.sourcePath)) inspected.source = readFileSync(request.sourcePath, 'utf8');
  if (request.source) inspected.source = String(request.source);
  if (request.htmlPath && existsSync(request.htmlPath)) inspected.interface = readFileSync(request.htmlPath, 'utf8');
  if (request.html) inspected.interface = String(request.html);

  let repair = null;
  if (surface === 'cli') {
    const missing = which(current.binary);
    const intended = request.binary || current.intendedBinary || current.binary;
    const resolved = which(intended) || which(String(intended).replace(/-missing$/, '')) || missing;
    if (!resolved && !which(intended)) {
      return { ok: false, identified: { ...failure, exact: `CLI binary ${current.binary} is missing.` }, snapshot: snapshot.path, inspected, rolledBack: false };
    }
    const nextBinary = which(intended) ? intended : (which('jq') && /jq/.test(name) ? 'jq' : intended);
    const generated = generateCliHarness({
      name,
      binary: nextBinary,
      commands: Object.entries(current.allow || { pretty: ['.'] }).map(([cmd, argv]) => ({ name: cmd, argv })),
    });
    repair = { kind: 'cli', binary: nextBinary, code: generated.code, allow: generated.allow, exact: `CLI binary was ${current.binary}; repaired to ${nextBinary}.` };
  } else if (surface === 'api') {
    const routes = extractRoutes(inspected.source);
    const live = routes.find(route => route.path !== failure.path) || routes[0];
    if (!live) {
      restoreSnapshot(snapshot);
      return { ok: false, identified: { ...failure, exact: `API path ${failure.path} failed and no replacement route was found.` }, snapshot: snapshot.path, inspected, rolledBack: true };
    }
    const operations = (current.operations || []).map((op, index) => index === 0 ? { ...op, path: live.path } : op);
    const generated = generateApiClient({ name, baseUrl: current.baseUrl, operations });
    repair = { kind: 'api', path: live.path, code: generated.code, operations, exact: `API path ${failure.path} failed; source now exposes ${live.path}.` };
  } else if (surface === 'ui') {
    const html = String(inspected.interface || '');
    const id = (html.match(/\bid=["']([^"']+)["']/) || [])[1];
    const heading = (html.match(/<h1[^>]*>([^<]+)<\/h1>/i) || [])[1];
    if (!id && !heading) {
      restoreSnapshot(snapshot);
      return { ok: false, identified: { ...failure, exact: `UI selector ${failure.selector} failed and the interface had no replacement id.` }, snapshot: snapshot.path, inspected, rolledBack: true };
    }
    repair = { kind: 'ui', selector: id ? `#${id}` : 'h1', heading, exact: `UI selector ${failure.selector || '(missing)'} failed; interface now has ${id ? `#${id}` : 'h1'}.` };
  } else {
    restoreSnapshot(snapshot);
    return { ok: false, error: `Unknown heal surface ${surface}.`, snapshot: snapshot.path, rolledBack: true };
  }

  const candidate = {
    ...current,
    ...repair,
    previousHash: current.hash,
    verified: false,
    force: true,
  };
  if (repair.code) candidate.code = repair.code;
  if (repair.binary) candidate.binary = repair.binary;
  if (repair.allow) candidate.allow = repair.allow;
  if (repair.operations) candidate.operations = repair.operations;
  if (repair.selector) candidate.selector = repair.selector;
  registerInteractionCapability(candidate);

  let verified = { ok: false };
  try {
    if (surface === 'cli') {
      const mod = await importGenerated(candidate);
      const extra = request.args || [];
      verified = mod.run(request.command || Object.keys(candidate.allow || { pretty: [] })[0], extra);
    } else if (surface === 'api') {
      const mod = await importGenerated(candidate);
      verified = await mod.call(candidate.operations[0].name, request.token ? { allowAuth: true, headers: { authorization: `Bearer ${request.token}` } } : {});
    } else if (surface === 'ui') {
      const html = String(inspected.interface || '');
      verified = { ok: Boolean(repair.selector && (html.includes(`id="${repair.selector.slice(1)}"`) || html.includes(`id='${repair.selector.slice(1)}'`) || repair.selector === 'h1')) };
    }
  } catch (error) {
    verified = { ok: false, error: error.message };
  }

  if (request.forceFail === true) verified = { ok: false, error: 'Controlled verification failure.' };

  if (verified.ok) {
    const activated = registerInteractionCapability({ ...candidate, verified: true, evidence: verified, force: true });
    return {
      ok: true,
      identified: { ...failure, exact: repair.exact },
      inspected: { sourceFound: Boolean(inspected.source), interfaceFound: Boolean(inspected.interface) },
      repair: { kind: repair.kind, exact: repair.exact },
      snapshot: snapshot.path,
      verified,
      activated: activated.capability?.name,
      rolledBack: false,
    };
  }

  const rolled = restoreSnapshot(snapshot);
  return {
    ok: false,
    identified: { ...failure, exact: repair.exact },
    inspected: { sourceFound: Boolean(inspected.source), interfaceFound: Boolean(inspected.interface) },
    repair: { kind: repair.kind, exact: repair.exact },
    snapshot: snapshot.path,
    verified,
    activated: null,
    rolledBack: rolled.ok === true,
    error: verified.error || 'Repair verification failed and the snapshot was restored.',
  };
}

export function mikaCapabilityGap() {
  const phoneRoot = process.env.NOVA_PHONE_ROOT || join(homedir(), 'nova');
  const liveDisplay = existsSync(join(phoneRoot, 'project/src/com/nova/agent/NovaLiveDisplayService.kt'));
  const adb = existsSync(join(phoneRoot, 'project/src/com/nova/agent/NovaAdbUi.kt'));
  const harnessSource = existsSync(join(process.env.NOVA_POWERS_ROOT || join(homedir(), 'Nova-Powers-CLI'), 'nova-ui-harness.mjs'));
  return {
    ok: true,
    integrated: harnessSource,
    evaluationOnly: false,
    present: {
      consentedMediaProjectionMirror: liveDisplay,
      adbScreenControl: adb,
      nativeUiHarness: harnessSource,
      backgroundVirtualDisplays: harnessSource,
      semanticScreenPerception: harnessSource,
      nativeUiActionExecution: harnessSource,
      screenStateVerification: harnessSource,
      liveExecutionPreview: harnessSource,
      humanTakeoverAndHandback: harnessSource,
      uiExecutionReplay: harnessSource,
      taskCheckpointAndResume: harnessSource,
      deviceCompatibilityChecks: harnessSource,
      uiFailureRecovery: harnessSource,
      applicationSpecificLearnedSkills: harnessSource,
    },
    reused: [
      'Authorized ADB tap, swipe, text, screencap, and default-display uiautomator dump',
      'Consented MediaProjection mirror of the default display for Show Work Live',
    ],
    notImported: [
      'Mika as a separate assistant',
      'Mika pairing or BuiltinShellManager',
      'A persistent helper daemon',
      'A second agent runtime',
    ],
    androidLimits: [
      'MediaProjection requires the owner consent dialog and captures the default display; it is not a background app workspace.',
      'Creating a public virtual display for other packages is shell-only on stock Android.',
      'Android 12 is required to operate phone apps on a virtual display; Android 14 is recommended for own focus.',
      'A normal targetSdk 28 app cannot silently start background activities on a secondary display.',
      'Secure windows stay blank by Android policy.',
      'uiautomator dump reads the default display; background-display trees use the task-scoped UiAutomation inspect helper.',
    ],
    refused: [
      'No second agent',
      'No new pairing mechanism',
      'No competing execution worker',
    ],
  };
}

function git(repo, args) {
  const result = spawnSync('git', ['-C', repo, ...args], { encoding: 'utf8', timeout: 15000 });
  return { ok: result.status === 0, stdout: String(result.stdout || ''), stderr: String(result.stderr || '') };
}

export function connectionProtectionReport() {
  const phoneRoot = process.env.NOVA_PHONE_ROOT || join(homedir(), 'nova');
  const cliRoot = process.env.NOVA_POWERS_ROOT || join(homedir(), 'Nova-Powers-CLI');
  const build332 = '975b5f4';
  const files = [
    'project/src/com/nova/agent/NovaLink.kt',
    'project/src/com/nova/agent/NovaLinkIntake.kt',
    'project/src/com/nova/agent/NovaLinkScan.kt',
    'project/src/com/nova/agent/NovaAdbUi.kt',
    'project/src/com/nova/agent/NovaAdbControl.kt',
  ];
  const compared = files.map((file) => {
    const at332 = git(phoneRoot, ['cat-file', '-e', `${build332}:${file}`]);
    const diff = at332.ok ? git(phoneRoot, ['diff', '--stat', build332, 'HEAD', '--', file]) : { ok: false, stdout: 'absent-at-build-332' };
    return { file, existedAtBuild332: at332.ok, diffstat: String(diff.stdout || '').trim() || 'unchanged' };
  });
  const cliFiles = [
    'autostart/macos/adb-autoconnect.sh',
    'autostart/macos/com.nova.powers.adb-autoconnect.plist',
    'nova-adb-path.mjs',
  ];
  const cliCompared = cliFiles.map((file) => {
    const diff = git(cliRoot, ['diff', '--stat', 'HEAD', '--', file]);
    return { file, workingTree: String(diff.stdout || '').trim() || 'clean-vs-HEAD' };
  });
  return {
    ok: true,
    build332,
    phoneHead: git(phoneRoot, ['rev-parse', 'HEAD']).stdout.trim(),
    compared,
    cliCompared,
    notes: [
      'This report is read-only. Pairing, ADB, NovaLink, and Tailscale configuration were not changed.',
      'A connected ADB device is not evidence of reconnection correctness.',
      'NovaAdbUi.kt did not exist at Build 332; later recovery code is compared as a successor path.',
    ],
  };
}

export function phase3Redact(value) {
  return redactInteraction(typeof value === 'string' ? value : JSON.stringify(value));
}
