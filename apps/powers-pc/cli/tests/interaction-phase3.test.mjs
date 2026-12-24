import test from 'node:test';
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { mkdtempSync, rmSync, readFileSync, writeFileSync, existsSync, mkdirSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const REAL_HOME = process.env.HOME;
const HOME = mkdtempSync(join(tmpdir(), 'nova-interaction-p3-'));
process.env.HOME = HOME;
process.env.USERPROFILE = HOME;
process.env.NOVA_LINK_HOME = join(HOME, '.nova-cli');
process.env.NOVA_INTERACTION_REGISTRY = join(HOME, '.nova-cli', 'interaction-registry.json');
process.env.NOVA_INTERACTION_DIR = join(HOME, '.nova-cli', 'interaction');
process.env.NOVA_CLIHUB_ROOT = [
  process.env.NOVA_CLIHUB_ROOT,
  join(REAL_HOME || '', 'nova', 'clihub'),
  join(process.cwd(), '..', 'nova', 'clihub'),
].find(root => root && existsSync(join(root, 'harnesses.json'))) || join(REAL_HOME || '', 'nova', 'clihub');
process.env.NOVA_PHONE_ROOT = [
  process.env.NOVA_PHONE_ROOT,
  join(REAL_HOME || '', 'nova'),
  join(process.cwd(), '..', 'nova'),
].find(root => root && existsSync(join(root, 'project', 'src', 'com', 'nova', 'agent', 'NovaLink.kt'))) || join(REAL_HOME || '', 'nova');
process.env.NOVA_POWERS_ROOT = process.cwd();

const engine = await import('../nova-interaction.mjs');
const hub = await import('../nova-clihub.mjs');
const phase3 = await import('../nova-interaction-phase3.mjs');
const net = await import('../nova-network-diag.mjs');
const gen = await import('../nova-interaction-generate.mjs');

test.after(() => { try { rmSync(HOME, { recursive: true, force: true }); } catch {} });

function listen(handler) {
  return new Promise((resolve) => {
    const server = createServer(handler);
    server.listen(0, '127.0.0.1', () => resolve(server));
  });
}

test('CLI-Hub mermaid and live2d execute meaningful operations and write artifacts', () => {
  const dir = join(HOME, 'clihub-run');
  mkdirSync(dir, { recursive: true });
  const project = join(dir, 'phase3.mmd.json');
  const created = hub.runCliHubHarness('mermaid', ['--json', 'project', 'new', '--sample', 'flowchart', '-o', project], { cwd: dir });
  assert.equal(created.ok, true, created.error || created.stderr);
  const updated = hub.runCliHubHarness('mermaid', ['--json', '--project', project, 'diagram', 'set', '--text', 'flowchart TD\n    A --> B'], { cwd: dir });
  assert.equal(updated.ok, true, updated.error || updated.stderr);
  const saved = hub.runCliHubHarness('mermaid', ['--json', '--project', project, 'project', 'save', project], { cwd: dir });
  assert.equal(saved.ok, true, saved.error);
  assert.equal(existsSync(project), true);
  assert.match(readFileSync(project, 'utf8'), /flowchart|A --> B|code/);

  const liveDir = join(dir, 'live2d');
  mkdirSync(liveDir, { recursive: true });
  const init = hub.runCliHubHarness('live2d', ['--json', 'init', 'phase3char', '-d', liveDir], { cwd: liveDir });
  assert.equal(init.ok, true, init.error || init.stderr);
  const model = join(liveDir, 'phase3char', 'phase3char.model3.json');
  assert.equal(existsSync(model), true);
  const inspect = hub.runCliHubHarness('live2d', ['--json', 'inspect', model], { cwd: liveDir });
  assert.equal(inspect.ok, true, inspect.error || inspect.stderr);
  assert.match(inspect.stdout, /phase3char/);
});

test('IntelWatch is inventoried and reports the upstream package blocker', () => {
  const help = hub.runCliHubHarness('intelwatch', ['--help']);
  assert.equal(help.ok, true, help.error || help.stderr);
  const probe = hub.runCliHubHarness('intelwatch', ['profile']);
  const inventory = engine.inventoryCapabilities();
  assert.ok(inventory.cliHub.harnesses.some(h => h.name === 'intelwatch'));
  assert.equal(probe.ok, false);
  assert.ok(probe.unsupported === true || /package|intelwatch|npx|MODULE_NOT_FOUND/i.test(`${probe.error} ${probe.stderr} ${probe.stdout}`));
});

test('unfamiliar jq task is acquired automatically, executed, registered, and reused', async () => {
  assert.equal(engine.interactionCanHandle('Pretty-print JSON with jq for this object'), true);
  const acquired = await engine.runInteraction({ action: 'run', objective: 'Pretty-print JSON with jq for this object' });
  assert.equal(acquired.ok, true, acquired.error);
  assert.equal(acquired.acquired, true);
  const disk = JSON.parse(readFileSync(process.env.NOVA_INTERACTION_REGISTRY, 'utf8'));
  assert.equal(disk.capabilities['jq-json'].verified, true);
  const sample = join(HOME, 'reuse.json');
  writeFileSync(sample, JSON.stringify({ reused: true }));
  const reused = await engine.runInteraction({ objective: 'run jq-json', command: 'compact', args: [sample] });
  assert.equal(reused.ok, true, reused.error);
  assert.equal(reused.reused, true);
  assert.match(reused.evidence.stdout, /reused/);
});

test('automatic mermaid acquisition writes a project artifact without the caller selecting the engine', async () => {
  const acquired = await engine.runInteraction({ objective: 'Create a mermaid flowchart for the phase three report' });
  assert.equal(acquired.ok, true, acquired.error);
  assert.equal(acquired.method, 'cli-harness');
  assert.equal(existsSync(acquired.artifacts.project), true);
  assert.match(readFileSync(acquired.artifacts.project, 'utf8'), /Phase3/);
});

test('authorized API reverse engineering discovers undocumented routes, validates auth, and persists client CLI MCP', async () => {
  const token = 'phase3-test-token';
  const source = `
    import { createServer } from 'node:http';
    export function start(port, secret) {
      return createServer((req, res) => {
        if (req.url === '/health') { res.writeHead(200, {'content-type':'application/json'}); res.end(JSON.stringify({ ok: true, service: 'notes' })); return; }
        if (req.url === '/notes') {
          if (req.headers.authorization !== 'Bearer ' + secret) { res.writeHead(401, {'content-type':'application/json'}); res.end(JSON.stringify({ ok: false, error: 'auth required' })); return; }
          res.writeHead(200, {'content-type':'application/json'}); res.end(JSON.stringify({ ok: true, notes: [{ id: 1, text: 'alpha' }] }));
          return;
        }
        res.writeHead(404); res.end('missing');
      }).listen(port, '127.0.0.1');
    }
  `;
  const sourcePath = join(HOME, 'notes-service.mjs');
  writeFileSync(sourcePath, source);
  const server = await listen((req, res) => {
    if (req.url === '/health') {
      res.writeHead(200, { 'content-type': 'application/json' });
      res.end(JSON.stringify({ ok: true, service: 'notes' }));
      return;
    }
    if (req.url === '/notes') {
      if (req.headers.authorization !== `Bearer ${token}`) {
        res.writeHead(401, { 'content-type': 'application/json' });
        res.end(JSON.stringify({ ok: false, error: 'auth required' }));
        return;
      }
      res.writeHead(200, { 'content-type': 'application/json' });
      res.end(JSON.stringify({ ok: true, notes: [{ id: 1, text: 'alpha' }] }));
      return;
    }
    res.writeHead(404);
    res.end('missing');
  });
  const { port } = server.address();
  try {
    const reversed = await engine.runInteraction({
      action: 'reverse-api',
      name: 'notes-api',
      baseUrl: `http://127.0.0.1:${port}`,
      sourcePath,
      token,
    });
    assert.equal(reversed.ok, true, reversed.error);
    assert.ok(reversed.discovered.some(op => op.path === '/health'));
    assert.ok(reversed.discovered.some(op => op.path === '/notes'));
    assert.equal(reversed.auth.denied.status, 401);
    assert.equal(reversed.auth.allowed.status, 200);
    assert.equal(reversed.schema.properties.service?.type || reversed.traces[0].json.service, reversed.schema.properties.service?.type ? 'string' : 'notes');
    assert.equal(reversed.mcp.name, 'nova_generated_notes_api');
    assert.ok(reversed.cli.name.endsWith('-cli'));
    const disk = JSON.parse(readFileSync(process.env.NOVA_INTERACTION_REGISTRY, 'utf8'));
    assert.equal(disk.capabilities['notes-api'].verified, true);
    const cli = gen.generateApiCli({ name: 'notes-api', baseUrl: `http://127.0.0.1:${port}`, operations: reversed.discovered });
    assert.equal(cli.ok, true);
  } finally {
    await new Promise(resolve => server.close(resolve));
  }
});

test('self-heal identifies CLI API and UI drift, snapshots, activates success, and rolls back failure', async () => {
  const existing = JSON.parse(readFileSync(process.env.NOVA_INTERACTION_REGISTRY, 'utf8'));
  assert.equal(existing.capabilities['jq-json'].verified, true);

  const registry = JSON.parse(readFileSync(process.env.NOVA_INTERACTION_REGISTRY, 'utf8'));
  registry.capabilities['jq-json'].binary = 'jq-missing';
  registry.capabilities['jq-json'].intendedBinary = 'jq';
  writeFileSync(process.env.NOVA_INTERACTION_REGISTRY, JSON.stringify(registry, null, 2));
  const sample = join(HOME, 'heal.json');
  writeFileSync(sample, JSON.stringify({ healed: true }));
  const cliHeal = await engine.runInteraction({ action: 'heal', name: 'jq-json', surface: 'cli', command: 'pretty', args: [sample], binary: 'jq' });
  assert.equal(cliHeal.ok, true, cliHeal.error);
  assert.match(cliHeal.identified.exact, /jq/);
  assert.equal(existsSync(cliHeal.snapshot), true);
  assert.equal(cliHeal.rolledBack, false);

  const failHeal = await engine.runInteraction({ action: 'heal', name: 'jq-json', surface: 'cli', command: 'pretty', args: [sample], forceFail: true, binary: 'jq' });
  assert.equal(failHeal.ok, false);
  assert.equal(failHeal.rolledBack, true);

  let path = '/v1/status';
  const server = await listen((req, res) => {
    if (req.url === path) {
      res.writeHead(200, { 'content-type': 'application/json' });
      res.end(JSON.stringify({ ok: true, version: path }));
      return;
    }
    res.writeHead(404, { 'content-type': 'application/json' });
    res.end(JSON.stringify({ ok: false }));
  });
  const { port } = server.address();
  try {
    const api = await engine.runInteraction({
      action: 'acquire',
      spec: { name: 'status-api', baseUrl: `http://127.0.0.1:${port}`, operations: [{ name: 'getStatus', method: 'GET', path: '/v1/status' }] },
    });
    assert.equal(api.ok, true, api.error);
    path = '/v2/status';
    const sourcePath = join(HOME, 'status-source.js');
    writeFileSync(sourcePath, "app.get('/v2/status', handler);\n");
    const apiHeal = await engine.runInteraction({
      action: 'heal',
      name: 'status-api',
      surface: 'api',
      path: '/v1/status',
      status: 404,
      sourcePath,
    });
    assert.equal(apiHeal.ok, true, apiHeal.error);
    assert.match(apiHeal.identified.exact, /\/v2\/status/);

    const htmlPath = join(HOME, 'ui.html');
    writeFileSync(htmlPath, '<html><body><h1 id="phase3-title">Nova</h1></body></html>');
    phase3.registerInteractionCapability({ name: 'ui-panel', method: 'browser-dom', kind: 'ui', selector: '#old-title', verified: true });
    const uiHeal = await engine.runInteraction({
      action: 'heal',
      name: 'ui-panel',
      surface: 'ui',
      selector: '#old-title',
      htmlPath,
    });
    assert.equal(uiHeal.ok, true, uiHeal.error);
    assert.equal(uiHeal.repair.kind, 'ui');
  } finally {
    await new Promise(resolve => server.close(resolve));
  }
});

test('authorized loopback packet analysis records session evidence without VPN or GPL source', async () => {
  const server = await listen((req, res) => {
    res.writeHead(200, { 'content-type': 'text/plain' });
    res.end('packet-ok');
  });
  const { port } = server.address();
  try {
    const denied = await net.analyzeAuthorizedPackets(`http://127.0.0.1:${port}/`, { authorized: false });
    assert.equal(denied.ok, false);
    const analyzed = await engine.runInteraction({ action: 'packet', target: `http://127.0.0.1:${port}/`, authorized: true });
    assert.equal(analyzed.ok, true, analyzed.error);
    assert.equal(analyzed.evidence.session.http.status, 200);
    assert.equal(analyzed.evidence.capture.attempted, true);
    assert.match(analyzed.evidence.notes.join(' '), /VPN/);
  } finally {
    await new Promise(resolve => server.close(resolve));
  }
});

test('Mika gap and connection protection reports stay explicit and read-only', () => {
  const gap = phase3.mikaCapabilityGap();
  assert.equal(gap.ok, true);
  assert.equal(gap.integrated, true);
  assert.equal(gap.evaluationOnly, false);
  assert.equal(gap.present.nativeUiHarness, true);
  assert.equal(gap.present.backgroundVirtualDisplays, true);
  assert.ok(gap.androidLimits.some(item => /MediaProjection/.test(item)));
  assert.ok(gap.notImported.some(item => /pairing/i.test(item)));
  const report = phase3.connectionProtectionReport();
  assert.equal(report.ok, true);
  assert.equal(report.build332, '975b5f4');
  assert.ok(report.notes.some(note => /not evidence of reconnection/.test(note)));
});
