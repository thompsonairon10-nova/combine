/**
 * Authorized capability generation.
 * Builds CLI harnesses, API clients, and MCP schemas from owner-supplied
 * or official specs. Generated code is validated before registration.
 */
import { previewSource } from './nova-sandbox.mjs';

const SAFE_NAME = /^[a-z][a-z0-9-]{0,62}$/;
const SAFE_BIN = /^[A-Za-z0-9._+-]+$/;
const SAFE_OP = /^[a-z][A-Za-z0-9_]{0,62}$/;
const SECRET = /-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----|sk-or-v1-[0-9a-f]{20,}|ghp_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|\b(?:api[_-]?key|access[_-]?token|password|client[_-]?secret)\s*[:=]\s*\S+/i;

export function redactInteraction(text) {
  return String(text || '')
    .replace(/-----BEGIN [\s\S]*?-----END [^-]+-----/g, '[redacted-secret]')
    .replace(/\b(sk-or-v1-|ghp_|github_pat_|AIza)[A-Za-z0-9._-]+/g, '[redacted-secret]')
    .replace(/\b(authorization|cookie|set-cookie|api[_-]?key|access[_-]?token|password)\s*[:=]\s*\S+/gi, '$1=[redacted]');
}

export function inferSchema(sample) {
  if (sample === null) return { type: 'null' };
  if (Array.isArray(sample)) return { type: 'array', items: sample.length ? inferSchema(sample[0]) : {} };
  if (typeof sample === 'object') {
    const properties = {};
    for (const [key, value] of Object.entries(sample)) properties[key] = inferSchema(value);
    return { type: 'object', properties, required: Object.keys(properties) };
  }
  return { type: typeof sample };
}

export function reconstructOpenApi(spec) {
  if (!spec || typeof spec !== 'object') return { ok: false, error: 'OpenAPI document is missing.' };
  if (SECRET.test(JSON.stringify(spec))) return { ok: false, error: 'OpenAPI document contains secret-like material.' };
  const paths = spec.paths && typeof spec.paths === 'object' ? spec.paths : {};
  const operations = [];
  for (const [path, methods] of Object.entries(paths)) {
    if (!methods || typeof methods !== 'object') continue;
    for (const [method, op] of Object.entries(methods)) {
      if (!/^(get|post|put|patch|delete|head)$/i.test(method)) continue;
      const name = String(op.operationId || `${method}_${path.replace(/[^A-Za-z0-9]+/g, '_')}`).replace(/^[^A-Za-z]+/, 'op_');
      operations.push({
        name: name.replace(/[^A-Za-z0-9_]/g, '_').slice(0, 63),
        method: method.toUpperCase(),
        path,
        summary: String(op.summary || op.description || '').slice(0, 200),
      });
    }
  }
  if (!operations.length) return { ok: false, error: 'No authorized operations were found in the OpenAPI document.' };
  const servers = Array.isArray(spec.servers) ? spec.servers.map(s => s.url).filter(Boolean) : [];
  return { ok: true, title: spec.info?.title || 'generated-api', version: spec.info?.version || '1.0.0', servers, operations };
}

export function generateCliHarness(spec = {}) {
  const name = String(spec.name || '').trim();
  const binary = String(spec.binary || '').trim();
  const commands = Array.isArray(spec.commands) ? spec.commands : [];
  if (!SAFE_NAME.test(name)) return { ok: false, error: 'Harness name must be a lowercase slug.' };
  if (!SAFE_BIN.test(binary)) return { ok: false, error: 'Harness binary must be a bare executable name.' };
  if (!commands.length) return { ok: false, error: 'Harness needs at least one allowlisted command.' };
  const allow = {};
  for (const command of commands) {
    const cmd = String(command.name || '').trim();
    if (!SAFE_OP.test(cmd) && !/^[a-z][a-z0-9-]{0,62}$/.test(cmd)) return { ok: false, error: `Unsafe command name: ${cmd}` };
    const argv = Array.isArray(command.argv) ? command.argv.map(String) : [];
    if (argv.some(part => /[;&|`$<>]/.test(part))) return { ok: false, error: `Command ${cmd} contains shell syntax.` };
    allow[cmd] = argv;
  }
  const code = `import { spawnSync } from 'node:child_process';
const ALLOW = ${JSON.stringify(allow, null, 2)};
const binary = ${JSON.stringify(binary)};
export function run(command, extra = []) {
  if (!Object.prototype.hasOwnProperty.call(ALLOW, command)) return { ok: false, error: 'Command is not allowlisted.' };
  if (!Array.isArray(extra) || extra.some(part => typeof part !== 'string' || /[;&|\`$<>]/.test(part))) {
    return { ok: false, error: 'Extra arguments must be plain strings.' };
  }
  const result = spawnSync(binary, [...ALLOW[command], ...extra], { encoding: 'utf8', timeout: 15000, shell: false });
  return {
    ok: result.status === 0,
    status: result.status,
    stdout: String(result.stdout || '').slice(0, 20000),
    stderr: String(result.stderr || '').slice(0, 4000),
    error: result.error ? result.error.message : (result.status === 0 ? '' : 'Harness command failed.'),
  };
}
export default run;
`;
  const testSource = `import assert from 'node:assert/strict';
import { run } from './candidate.mjs';
const denied = run('not-a-command');
assert.equal(denied.ok, false);
assert.equal(typeof run, 'function');
`;
  return { ok: true, name, kind: 'cli-harness', code, testSource, allow, binary };
}

export function generateApiClient(spec = {}) {
  const name = String(spec.name || '').trim();
  const baseUrl = String(spec.baseUrl || '').trim();
  const operations = Array.isArray(spec.operations) ? spec.operations : [];
  if (!SAFE_NAME.test(name)) return { ok: false, error: 'Client name must be a lowercase slug.' };
  if (!/^https?:\/\/[A-Za-z0-9._:-]+(?:\/.*)?$/.test(baseUrl)) return { ok: false, error: 'Client baseUrl must be an http(s) URL.' };
  if (!operations.length) return { ok: false, error: 'Client needs at least one operation.' };
  const ops = [];
  for (const op of operations) {
    const opName = String(op.name || '').trim();
    const method = String(op.method || 'GET').toUpperCase();
    const path = String(op.path || '');
    if (!SAFE_OP.test(opName)) return { ok: false, error: `Unsafe operation name: ${opName}` };
    if (!/^(GET|POST|PUT|PATCH|DELETE|HEAD)$/.test(method)) return { ok: false, error: `Unsupported method ${method}` };
    if (!path.startsWith('/') || path.includes('..')) return { ok: false, error: `Unsafe path ${path}` };
    ops.push({ name: opName, method, path });
  }
  const code = `const BASE = ${JSON.stringify(baseUrl)};
const OPS = ${JSON.stringify(Object.fromEntries(ops.map(op => [op.name, op])), null, 2)};
export async function call(operation, { query = {}, body, headers = {}, allowAuth = false } = {}) {
  const op = OPS[operation];
  if (!op) return { ok: false, error: 'Operation is not allowlisted.' };
  const url = new URL(op.path, BASE.endsWith('/') ? BASE : BASE + '/');
  for (const [key, value] of Object.entries(query || {})) url.searchParams.set(key, String(value));
  const safeHeaders = { accept: 'application/json', ...headers };
  if (!allowAuth) {
    delete safeHeaders.authorization;
    delete safeHeaders.Authorization;
  }
  const response = await fetch(url, {
    method: op.method,
    headers: safeHeaders,
    body: body == null || op.method === 'GET' || op.method === 'HEAD' ? undefined : JSON.stringify(body),
  });
  const text = await response.text();
  let json = null;
  try { json = JSON.parse(text); } catch {}
  return { ok: response.ok, status: response.status, json, text: text.slice(0, 20000) };
}
export default call;
`;
  return { ok: true, name, kind: 'api-client', code, operations: ops, baseUrl, network: true };
}

export function generateApiCli(spec = {}) {
  const client = generateApiClient(spec);
  if (!client.ok) return client;
  const name = `${String(spec.name || client.name).replace(/-cli$/, '')}-cli`.slice(0, 63);
  const code = `${client.code}
const operation = process.argv[2];
const payload = process.argv[3] ? JSON.parse(process.argv[3]) : {};
const result = await call(operation, payload);
process.stdout.write(JSON.stringify(result) + '\\n');
process.exit(result.ok ? 0 : 1);
`;
  return { ok: true, name, kind: 'api-cli', code, operations: client.operations, baseUrl: client.baseUrl };
}

export function generateMcpSchema(spec = {}) {
  const name = String(spec.name || '').trim();
  if (!SAFE_NAME.test(name)) return { ok: false, error: 'MCP tool name must be a lowercase slug.' };
  const operations = Array.isArray(spec.operations) ? spec.operations : [];
  return {
    ok: true,
    schema: {
      name: `nova_generated_${name.replace(/-/g, '_')}`,
      title: spec.title || name,
      description: spec.description || `Generated authorized tool for ${name}. Success requires execution evidence.`,
      inputSchema: {
        type: 'object',
        properties: {
          operation: { type: 'string', enum: operations.map(op => op.name).filter(Boolean) },
          arguments: { type: 'object' },
        },
        required: ['operation'],
      },
    },
  };
}

export function validateGenerated(candidate, testSource = '') {
  if (SECRET.test(String(candidate || '') + String(testSource || ''))) {
    return { ok: false, error: 'Generated code contains secret-like material.' };
  }
  if (/\b(eval\(|Function\(|child_process\.exec\(|shell:\s*true)\b/.test(candidate)) {
    return { ok: false, error: 'Generated code requested a forbidden execution primitive.' };
  }
  return previewSource(candidate, testSource);
}
