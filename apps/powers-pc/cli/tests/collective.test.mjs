import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createHash } from 'node:crypto';
import { CollectiveLedger, fingerprintFile } from '../nova-collective.mjs';

function setup(opts = {}) {
  const dir = mkdtempSync(join(tmpdir(), 'nova-collective-test-'));
  const ledger = new CollectiveLedger(dir, opts);
  return { dir, ledger, cleanup: () => rmSync(dir, { recursive: true, force: true }) };
}

test('collective: duplicate create is idempotent, conflicting id rejected', () => {
  const { ledger, cleanup } = setup();
  try {
    const t = ledger.create('chat-1', 'fix the build', 'task-1');
    assert.equal(ledger.create('chat-1', 'fix the build', 'task-1'), t);
    assert.throws(() => ledger.create('other-chat', 'fix the build', 'task-1'), /conflict/);
  } finally { cleanup(); }
});

test('collective: two no-progress observes pivot once, then block; pivot needs a different method', () => {
  const { ledger, cleanup } = setup();
  try {
    const t = ledger.create('chat-1', 'fix', 't1');
    ledger.claim(t, 'a', 'one');
    assert.equal(ledger.observe(t, 'a', false, 'error one'), 'running');
    assert.equal(ledger.observe(t, 'a', false, 'error two'), 'pivot');
    assert.throws(() => ledger.claim(t, 'b', 'one'), /different method/);
    ledger.claim(t, 'b', 'two');
    assert.equal(ledger.observe(t, 'b', false, 'error three'), 'running');
    assert.equal(ledger.observe(t, 'b', false, 'error four'), 'blocked');
  } finally { cleanup(); }
});

test('collective: verified progress resets the failure counter', () => {
  const { ledger, cleanup } = setup();
  try {
    const t = ledger.create('chat-1', 'fix', 't1');
    ledger.claim(t, 'a', 'one');
    ledger.observe(t, 'a', false, 'error');
    assert.equal(ledger.observe(t, 'a', true, 'new artifact'), 'running');
    assert.equal(ledger.observe(t, 'a', false, 'error again'), 'running');
    assert.equal(ledger.get(t).failures, 1);
  } finally { cleanup(); }
});

test('collective: submit then independent verify; history is seq-ordered, conversation-scoped, after-filtered', () => {
  const { ledger, cleanup } = setup();
  try {
    const t = ledger.create('chat-1', 'fix', 't1');
    ledger.claim(t, 'a', 'one');
    ledger.submit(t, 'a', 'patch ready');
    assert.throws(() => ledger.verify(t, 'a', true, 'tests pass'), /independent/);
    ledger.verify(t, 'b', true, 'tests pass');
    assert.equal(ledger.get(t).state, 'done');
    const h = ledger.history('chat-1');
    assert.ok(h.length >= 4);
    assert.deepEqual(h.map(e => e.seq), [...h.map(e => e.seq)].sort((x, y) => x - y));
    assert.equal(new Set(h.map(e => e.seq)).size, h.length);
    assert.deepEqual(ledger.history('chat-1', h[0].seq), h.slice(1));
    assert.deepEqual(ledger.history('other'), []);
  } finally { cleanup(); }
});

test('collective: stop cancels, invokes the real stop hook once, and late submit fails', () => {
  const stopped = [];
  const { ledger, cleanup } = setup({ onStop: (task) => stopped.push(task.id) });
  try {
    const t = ledger.create('chat-1', 'fix', 't1');
    ledger.claim(t, 'a', 'one');
    const out = ledger.stop(t);
    assert.equal(out.stopped, true);
    assert.deepEqual(stopped, ['t1']);
    assert.equal(ledger.get(t).state, 'cancelled');
    assert.throws(() => ledger.submit(t, 'a', 'late'), /not active/);
    assert.equal(ledger.stop(t).stopped, false); // terminal: no-op, hook not re-fired
    assert.deepEqual(stopped, ['t1']);
  } finally { cleanup(); }
});

test('collective: workspace lock blocks a conflicting claim until released', () => {
  const { ledger, cleanup } = setup();
  try {
    const ws = '/tmp/collective-test-ws';
    const t1 = ledger.create('chat-1', 'one', 't1');
    const t2 = ledger.create('chat-1', 'two', 't2');
    ledger.claim(t1, 'a', 'one', { workspace: ws });
    assert.throws(() => ledger.claim(t2, 'b', 'two', { workspace: ws }), /workspace/);
    ledger.submit(t1, 'a', 'done-ish');
    ledger.claim(t2, 'b', 'two', { workspace: ws }); // lock released at submit
  } finally { cleanup(); }
});

test('collective: artifact hashes are immutable evidence; evidence secrets are redacted', () => {
  const { dir, ledger, cleanup } = setup();
  try {
    const file = join(dir, 'artifact.txt');
    writeFileSync(file, 'hello');
    const before = fingerprintFile(file);
    const t = ledger.create('chat-1', 'fix', 't1');
    ledger.claim(t, 'a', 'one');
    ledger.observe(t, 'a', true, 'token=supersecretvalue123 salvaged');
    assert.ok(!ledger.get(t).evidence.includes('supersecretvalue123'));
    ledger.submit(t, 'a', 'patch', { artifacts: [file] });
    writeFileSync(file, 'tampered');
    const stored = ledger.get(t).artifacts[0];
    assert.equal(stored.sha256, before.sha256);
    assert.notEqual(stored.sha256, fingerprintFile(file).sha256);
    assert.equal(before.sha256, createHash('sha256').update('hello').digest('hex'));
  } finally { cleanup(); }
});

test('collective: capability gate rejects unauthorized agents at claim', () => {
  const { ledger, cleanup } = setup({ authorizedAgents: ['powers', 'antigravity'] });
  try {
    const t = ledger.create('chat-1', 'fix', 't1');
    assert.throws(() => ledger.claim(t, 'mystery-agent', 'one'), /not authorized/);
    ledger.claim(t, 'antigravity', 'one');
    assert.equal(ledger.get(t).state, 'running');
  } finally { cleanup(); }
});

test('collective: handoff transfers work with artifact refs and remaining-work payload', () => {
  const { dir, ledger, cleanup } = setup();
  try {
    const file = join(dir, 'work.txt');
    writeFileSync(file, 'partial');
    const t = ledger.create('chat-1', 'fix', 't1');
    ledger.claim(t, 'a', 'one');
    ledger.handoff(t, 'a', { toAgent: 'b', artifacts: [file], remainingWork: 'finish tests', verificationRequirements: 'npm test' });
    const task = ledger.get(t);
    assert.equal(task.agent, 'b');
    assert.equal(task.handoff.remainingWork, 'finish tests');
    assert.equal(task.handoff.artifacts[0].sha256, fingerprintFile(file).sha256);
    assert.throws(() => ledger.observe(t, 'a', true, 'old worker'), /not active/);
    assert.equal(ledger.observe(t, 'b', true, 'new artifact'), 'running');
  } finally { cleanup(); }
});

test('collective: second ledger instance on same dir respects workspace lock and claim transactionId', () => {
  const { dir, ledger, cleanup } = setup();
  try {
    const other = new CollectiveLedger(dir);
    const ws = '/tmp/collective-test-ws-race';
    const t1 = ledger.create('chat-1', 'one', 'r1');
    const t2 = other.create('chat-1', 'two', 'r2');
    ledger.claim(t1, 'a', 'one', { workspace: ws, transactionId: 'tx-123' });
    assert.equal(ledger.get(t1).transactionId, 'tx-123');
    assert.throws(() => other.claim(t2, 'b', 'two', { workspace: ws }), /workspace/);
    ledger.submit(t1, 'a', 'done-ish');
    other.claim(t2, 'b', 'two', { workspace: ws });
  } finally { cleanup(); }
});

test('collective: reconcile blocks a dead owner without replaying work', () => {
  const { ledger, cleanup } = setup();
  try {
    const t = ledger.create('chat-1', 'fix', 't1');
    ledger.claim(t, 'a', 'one', { pid: 999999 });
    const out = ledger.reconcile(t, { ownerAlive: false });
    assert.equal(out.state, 'blocked');
    assert.throws(() => ledger.claim(t, 'a', 'one'), /not claimable/);
  } finally { cleanup(); }
});
