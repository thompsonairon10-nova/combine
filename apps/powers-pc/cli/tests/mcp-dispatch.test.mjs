import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, writeFileSync, rmSync, existsSync, symlinkSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

const temp = mkdtempSync(join(tmpdir(), 'nova-mcp-test-'));
const store = join(temp, '.nova-cli');
const bin = join(temp, 'bin');
const artifacts = join(temp, 'artifacts');
for (const dir of [store, bin, artifacts]) mkdirSync(dir);
const full = `fixture-full-${'a'.repeat(40)}`;
const restricted = `fixture-read-${'b'.repeat(40)}`;
const tokenFile = join(store, 'nova-powers-mcp-token.txt');
writeFileSync(tokenFile, full);
writeFileSync(join(store, 'nova-powers-mcp-readonly-token.txt'), restricted);
const env = Object.assign(process.env, {
  HOME: temp, USERPROFILE: temp, NOVA_LINK_HOME: store, NOVA_STORE: store,
  NOVA_POWERS_ENTRY: fileURLToPath(new URL('../nova-powers.mjs', import.meta.url)),
  NOVA_TERMINAL_MIRROR: '0', NOVA_MCP_READ_ONLY_STARTUP: '1',
  NOVA_REA_CLI: join(bin, 'rea'), NOVA_REA_ARTIFACT_ROOT: artifacts,
  PATH: [bin, dirname(process.execPath), '/usr/bin', '/bin'].join(process.platform === 'win32' ? ';' : ':'),
});
const { startNovaPowersMcp } = await import('../nova-powers-mcp.mjs');
let id = 0;

async function start(t) {
  const { server } = await startNovaPowersMcp({ port: 0, quiet: true });
  t.after(() => new Promise(resolve => { server.close(resolve); server.closeAllConnections(); }));
  const rpc = async (token, method, params = {}, accept = 'application/json') => {
    const requestId = ++id;
    const response = await fetch(`http://127.0.0.1:${server.address().port}/mcp`, {
      method: 'POST', headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', accept },
      body: JSON.stringify({ jsonrpc: '2.0', id: requestId, method, params }), signal: AbortSignal.timeout(10000),
    });
    if (response.status !== 200) return { status: response.status };
    const text = await response.text();
    const body = response.headers.get('content-type').startsWith('text/event-stream')
      ? text.split('\n').filter(line => line.startsWith('data: ')).map(line => JSON.parse(line.slice(6))).find(msg => msg.id === requestId)
      : JSON.parse(text);
    assert.equal(body.id, requestId);
    return body;
  };
  const call = (token, name, args = {}, accept) => rpc(token, 'tools/call', { name, arguments: args }, accept);
  const catalog = async token => new Map((await rpc(token, 'tools/list')).result.tools.map(tool => [tool.name, tool]));
  return { rpc, call, catalog };
}
const text = response => response.result.content[0].text;
const payload = response => { assert.equal(response.result.isError, false, text(response)); return JSON.parse(text(response)); };
const denied = (response, pattern) => { assert.equal(response.result.isError, true); assert.match(text(response), pattern); };

async function untilState(call, taskId, expected) {
  const end = Date.now() + 6000;
  do {
    const progress = payload(await call(restricted, 'nova_assistant_progress', { taskId }));
    if (progress.state === expected) return progress;
    if (progress.state === 'cancelled') assert.fail('Advisory task unexpectedly cancelled');
    await delay(30);
  } while (Date.now() < end);
  assert.fail(`Task did not reach ${expected}`);
}

test('MCP runtime dispatch and scope over HTTP', { timeout: 45000 }, async t => {
  t.after(() => rmSync(temp, { recursive: true, force: true }));
  await t.test('ordinary mapping, unknown tools, JSON and SSE', async t => {
    const { rpc, call } = await start(t);
    assert.equal((await rpc('invalid', 'tools/list')).status, 401);
    assert.equal((await rpc(full, 'initialize')).result.protocolVersion, '2025-03-26');
    assert.equal((await call(full, 'nova_powers_not_a_tool')).error.code, -32602);
    assert.equal((await call(full, 'nova_assistant_undefined')).error.code, -32602);
    assert.equal((await call(full, 'constructor')).error.code, -32602);
    const args = { text: 'sample.mjs:12:4: error', tool: 'write_file' };
    for (const [token, accept] of [[restricted, 'application/json'], [full, 'text/event-stream']]) {
      const response = await call(token, 'nova_powers_parse_errors', args, accept);
      assert.equal(response.result.isError, false);
      assert.match(text(response), /sample\.mjs/);
    }
    assert.equal(payload(await call(restricted, 'nova_powers_jarvis', { action: 'status' }, 'text/event-stream')).ok, true);
  });
  await t.test('restricted catalog, Tool Forge, REA absence, and approval gate agree', async t => {
    const { call, catalog } = await start(t);
    const readTools = await catalog(restricted);
    const fullTools = await catalog(full);
    for (const name of ['nova_powers_parse_errors', 'nova_assistant_discover', 'nova_assistant_progress', 'nova_assistant_results', 'nova_rea_capabilities', 'nova_forge_protocol']) assert.ok(readTools.has(name), name);
    for (const name of ['nova_powers_write_file', 'nova_assistant_cancel', 'nova_android_shell']) {
      assert.ok(!readTools.has(name), name);
      assert.ok(fullTools.has(name), name);
    }
    assert.deepEqual(readTools.get('nova_powers_plan').inputSchema.properties.action.enum, ['get','show','list','status']);
    assert.equal(readTools.get('nova_powers_plan').inputSchema.properties.approved, undefined);
    assert.deepEqual(payload(await call(restricted, 'nova_powers_status')).tools, [...readTools.keys()]);
    const registry = payload(await call(restricted, 'nova_forge_protocol', { action: 'read' }));
    assert.deepEqual(registry.registry.mcpTools.map(({ name }) => name), [...readTools.keys()]);
    assert.ok(payload(await call(restricted, 'nova_forge_protocol', { capability: 'read sample' })).stages.length);
    assert.equal(payload(await call(restricted, 'nova_forge_protocol', { action: 'route', localOnly: true })).route, 'local-session-model');
    denied(await call(restricted, 'nova_forge_protocol', {action:'write', approved:true}), /Unsupported/);
    assert.equal(payload(await call(restricted, 'nova_rea_capabilities')).available, false);
    assert.ok(!fullTools.has('nova_rea_diagnostic'));
    denied(await call(full, 'nova_rea_diagnostic'), /unavailable/);
    denied(await call(restricted, 'nova_assistant_delegate', { approved:true }), /Read-only token/);
    denied(await call(full, 'nova_assistant_delegate'), /Approval required/);
    denied(await call(restricted, 'nova_powers_collective', { action:'verify', approved:true }), /Read-only token/);
    denied(await call(restricted, 'nova_powers_plan', { action:'set', approved:true }), /Read-only token/);
    denied(await call(restricted, 'nova_powers_disk_status', { prune:true, approved:true }), /Read-only token/);
    denied(await call(restricted, 'nova_powers_capabilities', { action:'registry', approved:true }), /Read-only token/);
    denied(await call(restricted, 'nova_powers_read_file', { path:tokenFile }), /Protected files/);
    const target = join(temp, 'approved-write.txt');
    const args = { path:target, content:'fixture' };
    denied(await call(restricted, 'nova_powers_write_file', { ...args, approved:true }), /Read-only token/);
    denied(await call(full, 'nova_powers_write_file', args), /Approval required/);
    assert.ok(!existsSync(target));
    assert.equal(payload(await call(full, 'nova_powers_write_file', { ...args, approved:true })).ok, true);
    assert.ok(existsSync(target));
  });
  await t.test('REA dispatch invokes only advertised offline artifact operations', { skip: process.platform === 'win32' }, async t => {
    writeFileSync(env.NOVA_REA_CLI, `#!/bin/sh
case "$1" in
  --version) echo 'rea 1.2.3' ;;
  --help) printf '  inspect-artifact  Inspect\n  compare-artifacts  Compare\n' ;;
  inspect-artifact) [ "$3" = --json ] && [ "$4" = --no-retain ] && [ -f "$2" ] && echo '{"normalized_result":{"observations":[{}],"limitations":[]}}' ;;
  compare-artifacts) [ "$3" = --json ] && [ "$4" = --no-retain ] && echo '{"normalized_result":{"status":"compared","summary":{"matches":2}}}' ;;
  *) exit 1 ;;
esac
`, { mode:0o700 });
    writeFileSync(join(artifacts,'current.zip'), 'fixture');
    writeFileSync(join(artifacts,'baseline.zip'), 'baseline fixture');
    symlinkSync(tokenFile, join(artifacts,'outside.zip'));
    const { call, catalog } = await start(t);
    assert.ok((await catalog(restricted)).has('nova_rea_diagnostic'));
    assert.deepEqual(payload(await call(restricted, 'nova_rea_capabilities')).operations, ['inspect','compare','regression']);
    assert.equal(payload(await call(restricted, 'nova_rea_diagnostic', { path:'current.zip' })).summary.observations, 1);
    assert.deepEqual(payload(await call(full, 'nova_rea_diagnostic', { operation:'regression', path:'current.zip', baseline:'baseline.zip' })).summary.counts, {matches:2});
    denied(await call(restricted, 'nova_rea_diagnostic', { path:'outside.zip' }), /outside/);
    denied(await call(restricted, 'nova_rea_diagnostic', { operation:'execute', path:'current.zip', approved:true }), /unavailable/);
  });
  await t.test('advisory lifecycle, reviewed results, single worker, and approved cancellation', { skip: process.platform === 'win32' }, async t => {
    writeFileSync(join(bin,'claude'), `#!/bin/sh
if [ "$1" = --help ]; then echo '--no-session-persistence --disable-slash-commands --setting-sources --strict-mcp-config --mcp-config --tools'; exit; fi
[ "$1" = --print ] && [ "$9" = --tools ] && [ "\${10}" = '' ] && [ "\${11}" = -- ] || exit 1
case "\${12}" in
  *hold*) while :; do :; done ;;
  *) echo 'simulated advisory review' ;;
esac
`, { mode:0o700 });
    const { call, catalog } = await start(t);
    assert.ok((await catalog(full)).has('nova_assistant_delegate'));
    assert.equal(payload(await call(restricted, 'nova_assistant_discover', { assistant:'claude' })).assistants[0].advisoryAvailable, true);
    const submit = objective => call(full, 'nova_assistant_delegate', { assistant:'claude', objective, approved:true, timeoutMs:5000 });
    const { taskId } = payload(await submit('review the sample'));
    const progress = await untilState(call, taskId, 'review');
    assert.deepEqual(progress.events.map(event => event.kind), ['queued','claimed','review']);
    denied(await call(restricted, 'nova_assistant_results', { taskId }), /verified/);
    denied(await call(restricted, 'nova_powers_collective', { action:'status', taskId, approved:true }), /Use advisory/);
    const review = { taskId, action:'verify', evidence:'Checked test fixture text independently', passed:true, approved:true };
    denied(await call(restricted, 'nova_powers_collective', { ...review, reviewer:'controller' }), /Read-only token/);
    denied(await call(full, 'nova_powers_collective', { ...review, approved:false, reviewer:'controller' }), /Approval/);
    denied(await call(full, 'nova_powers_collective', { ...review, reviewer:'CLAUDE' }), /Independent review/);
    assert.equal(payload(await call(full, 'nova_powers_collective', { ...review, reviewer:'controller' })).task.state, 'done');
    assert.equal(payload(await call(restricted, 'nova_assistant_results', { taskId })).result.summary.trim(), 'simulated advisory review');
    const held = payload(await submit('hold for cancellation'));
    t.after(async () => { await call(full, 'nova_assistant_cancel', { taskId:held.taskId, approved:true }).catch(() => {}); });
    denied(await submit('a second advisory task'), /already running/);
    denied(await call(restricted, 'nova_assistant_cancel', { taskId:held.taskId, approved:true }), /Read-only token/);
    denied(await call(full, 'nova_assistant_cancel', { taskId:held.taskId }), /Approval/);
    assert.equal(payload(await call(restricted, 'nova_assistant_progress', { taskId:held.taskId })).state, 'running');
    const stopped = payload(await call(full, 'nova_assistant_cancel', { taskId:held.taskId, approved:true }));
    assert.equal(stopped.state, 'cancelled');
    assert.equal(stopped.workerExited, true);
    denied(await call(restricted, 'nova_assistant_results', { taskId:held.taskId }), /verified/);
  });
});
