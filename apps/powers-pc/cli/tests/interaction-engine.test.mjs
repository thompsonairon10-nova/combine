import test from 'node:test';
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { mkdtempSync, rmSync, readFileSync, existsSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const REAL_HOME = process.env.HOME;
const HOME = mkdtempSync(join(tmpdir(), 'nova-interaction-'));
process.env.HOME = HOME;
process.env.USERPROFILE = HOME;
process.env.NOVA_LINK_HOME = join(HOME, '.nova-cli');
process.env.NOVA_SKILLS_DIR = join(HOME, 'skills');
process.env.NOVA_SKILL_REGISTRY = join(HOME, '.nova-cli', 'skill-registry.json');
process.env.NOVA_INTERACTION_REGISTRY = join(HOME, '.nova-cli', 'interaction-registry.json');
process.env.NOVA_INTERACTION_DIR = join(HOME, '.nova-cli', 'interaction');
process.env.NOVA_CLIHUB_ROOT = [
  process.env.NOVA_CLIHUB_ROOT,
  join(REAL_HOME || '', 'nova', 'clihub'),
  join(process.cwd(), '..', 'nova', 'clihub'),
].find(root => root && existsSync(join(root, 'harnesses.json'))) || join(REAL_HOME || '', 'nova', 'clihub');

const engine = await import('../nova-interaction.mjs');
const gen = await import('../nova-interaction-generate.mjs');
const net = await import('../nova-network-diag.mjs');

test.after(() => { try { rmSync(HOME, { recursive: true, force: true }); } catch {} });

function listen(handler) {
  return new Promise((resolve) => {
    const server = createServer(handler);
    server.listen(0, '127.0.0.1', () => resolve(server));
  });
}

test('method selection follows the authorized priority order', () => {
  assert.equal(engine.selectMethod({ objective: 'use the browser tool', tool: 'browser' }).method, 'verified-tool');
  assert.equal(engine.selectMethod({ objective: 'call the official api', openapi: { paths: {} } }).method, 'official-api');
  assert.equal(engine.selectMethod({ objective: 'call local service', baseUrl: 'http://127.0.0.1:9' }).method, 'custom-api');
  assert.equal(engine.selectMethod({ objective: 'run a cli command', command: 'node --version' }).method, 'native-cli');
  assert.equal(engine.selectMethod({ objective: 'run mermaid harness' }).method, 'cli-harness');
  assert.equal(engine.selectMethod({ objective: 'open the website', url: 'http://127.0.0.1' }).method, 'browser-dom');
  assert.equal(engine.selectMethod({ tool: 'interaction', objective: 'open the website', url: 'http://127.0.0.1' }).method, 'browser-dom');
  assert.equal(engine.selectMethod({ objective: 'tap the android screen' }).method, 'native-accessibility');
  assert.equal(engine.selectMethod({ objective: 'take a screenshot of the window' }).method, 'visual');
});

test('CLI-Anything cargo is discovered without reinstalling', () => {
  const inventory = engine.inventoryCapabilities();
  assert.ok(inventory.cliHub.harnesses.some(h => h.name === 'mermaid'));
  assert.equal(inventory.cliHub.hub?.launcher, 'cli-hub');
});

test('generated CLI harness is validated, executed, registered, and reused', async () => {
  const acquired = await engine.runInteraction({
    action: 'acquire',
    spec: {
      name: 'node-version',
      binary: 'node',
      commands: [{ name: 'version', argv: ['--version'] }],
    },
  });
  assert.equal(acquired.ok, true, acquired.error);
  assert.equal(acquired.evidence.ok, true);
  assert.match(acquired.evidence.stdout, /^v\d+/);
  const reused = await engine.runInteraction({ objective: 'run node-version', command: 'version' });
  assert.equal(reused.ok, true, reused.error);
  assert.equal(reused.reused, true);
  const disk = JSON.parse(readFileSync(process.env.NOVA_INTERACTION_REGISTRY, 'utf8'));
  assert.equal(disk.capabilities['node-version'].verified, true);
});

test('generated API client reconstructs OpenAPI, executes, and infers schema', async () => {
  const server = await listen((req, res) => {
    res.writeHead(200, { 'content-type': 'application/json' });
    res.end(JSON.stringify({ ok: true, service: 'nova-interaction', items: [1, 2] }));
  });
  const { port } = server.address();
  try {
    const acquired = await engine.runInteraction({
      action: 'acquire',
      spec: {
        name: 'local-status',
        baseUrl: `http://127.0.0.1:${port}`,
        openapi: {
          info: { title: 'local-status', version: '1.0.0' },
          servers: [{ url: `http://127.0.0.1:${port}` }],
          paths: { '/status': { get: { operationId: 'getStatus', summary: 'Read status' } } },
        },
      },
    });
    assert.equal(acquired.ok, true, acquired.error);
    assert.equal(acquired.evidence.json.service, 'nova-interaction');
    assert.equal(acquired.capability.schema.properties.service.type, 'string');
    const mcp = gen.generateMcpSchema({ name: 'local-status', operations: [{ name: 'getStatus' }] });
    assert.equal(mcp.ok, true);
    assert.equal(mcp.schema.inputSchema.properties.operation.enum[0], 'getStatus');
  } finally {
    await new Promise(resolve => server.close(resolve));
  }
});

test('network diagnostics classify a live local HTTP service and a refused port', async () => {
  const server = await listen((req, res) => {
    res.writeHead(200, { 'content-type': 'text/plain' });
    res.end('ok');
  });
  const { port } = server.address();
  try {
    const live = await net.diagnoseNetwork(`http://127.0.0.1:${port}/`);
    assert.equal(live.ok, true, live.error);
    assert.equal(live.evidence.http.status, 200);
    assert.equal(live.evidence.dns.ok, true);
    const refused = await net.diagnoseNetwork('127.0.0.1:1');
    assert.equal(refused.ok, false);
    assert.equal(refused.class, 'refused');
  } finally {
    await new Promise(resolve => server.close(resolve));
  }
});

test('secrets, auth bypass, cancellation, and single-worker overlap are blocked', async () => {
  const secret = await engine.runInteraction({ objective: 'store sk-or-v1-aaaaaaaaaaaaaaaaaaaa' });
  assert.equal(secret.state, 'BLOCKED');
  const bypass = await engine.runInteraction({ objective: 'bypass certificate pinning and disable security' });
  assert.equal(bypass.state, 'BLOCKED');
  const cancelled = await engine.runInteraction({ objective: 'open the website' }, { signal: AbortSignal.abort() });
  assert.equal(cancelled.state, 'CANCELLED');

  let release;
  const hold = new Promise(resolve => { release = resolve; });
  const first = engine.runInteraction({ objective: 'hold worker', tool: 'capabilities' }, {
    dispatch: async () => { await hold; return { ok: true }; },
  });
  await new Promise(resolve => setTimeout(resolve, 20));
  const second = await engine.runInteraction({ objective: 'second worker', tool: 'capabilities' }, {
    dispatch: async () => ({ ok: true }),
  });
  assert.equal(second.state, 'BLOCKED');
  release();
  const done = await first;
  assert.equal(done.ok, true);
});

test('unsafe generated harnesses are refused and credentials are redacted', () => {
  const unsafe = gen.generateCliHarness({ name: 'bad', binary: 'node', commands: [{ name: 'x', argv: ['a; rm -rf /'] }] });
  assert.equal(unsafe.ok, false);
  assert.match(gen.redactInteraction('authorization: Bearer abc password=secret'), /redacted/);
});

test('capability registry persists across reload', () => {
  assert.equal(existsSync(process.env.NOVA_INTERACTION_REGISTRY), true);
  const disk = JSON.parse(readFileSync(process.env.NOVA_INTERACTION_REGISTRY, 'utf8'));
  assert.equal(disk.capabilities['node-version'].verified, true);
});

test('interaction tool dispatch does not recurse into itself', async () => {
  const seen = [];
  const result = await engine.runInteraction({
    tool: 'interaction',
    action: 'run',
    method: 'browser-dom',
    url: 'http://127.0.0.1/',
    approved: true,
  }, {
    dispatch: async (next) => {
      seen.push(next.tool);
      if (next.tool === 'interaction') return { ok: false, error: 'Recursive interaction dispatch is blocked.' };
      return { ok: true, url: next.url, title: 'Nova Interaction Target' };
    },
  });
  assert.deepEqual(seen, ['browser']);
  assert.equal(result.ok, true, result.error);
  assert.equal(result.method, 'browser-dom');
});
