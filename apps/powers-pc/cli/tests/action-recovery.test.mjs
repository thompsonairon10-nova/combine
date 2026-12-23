import test from 'node:test';
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { mkdtempSync, readFileSync, existsSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

// Isolate all Nova state before importing the CLI module.
const STORE = mkdtempSync(join(tmpdir(), 'nova-action-recovery-'));
process.env.NOVA_LINK_HOME = STORE;
process.env.NOVA_STORE = STORE;
const { runSisterRequest } = await import('../nova-powers.mjs');

/**
 * Deterministic fake local model: OpenAI-compatible SSE streaming.
 * `scripted` is consumed one response per request; the last entry
 * repeats. Each entry is the exact assistant text (which may itself
 * contain malformed action JSON — transport escaping is faithful).
 */
function startFakeModel(scripted) {
  const state = { hits: 0, requests: [] };
  const server = createServer((req, res) => {
    let body = '';
    req.on('data', c => { body += c; });
    req.on('end', () => {
      state.hits++;
      state.requests.push(body);
      const text = scripted[Math.min(state.hits - 1, scripted.length - 1)];
      res.writeHead(200, { 'Content-Type': 'text/event-stream' });
      res.end(`data: ${JSON.stringify({ choices: [{ delta: { content: text } }] })}\n\ndata: [DONE]\n\n`);
    });
  });
  return new Promise(resolve => {
    server.listen(0, '127.0.0.1', () => {
      resolve({
        url: `http://127.0.0.1:${server.address().port}/v1`,
        state,
        close: () => new Promise(r => server.close(r)),
      });
    });
  });
}

async function runWithFake(scripted, input, opts = {}) {
  const fake = await startFakeModel(scripted);
  const prevUrl = process.env.NOVA_LOCAL_MODEL_URL;
  process.env.NOVA_LOCAL_MODEL_URL = fake.url;
  try {
    const reply = await runSisterRequest(input, {
      localOnly: true,
      model: 'fake-model',
      level: 'low',
      recordHistory: false,
      ...opts,
    });
    return { reply, hits: fake.state.hits, requests: fake.state.requests };
  } finally {
    if (prevUrl === undefined) delete process.env.NOVA_LOCAL_MODEL_URL;
    else process.env.NOVA_LOCAL_MODEL_URL = prevUrl;
    await fake.close();
  }
}

test('control-char action is repaired and executes exactly once, then task continues', async () => {
  const work = mkdtempSync(join(tmpdir(), 'nova-action-rec-'));
  try {
    const outFile = join(work, 'out.txt');
    // Model emits literal newline inside the JSON string value.
    const malformed = '```action\n{"tool":"write_file","path":"' + outFile + '","content":"line1\nline2"}\n```';
    const { reply, hits } = await runWithFake(
      [malformed, 'Wrote the file and verified it.'],
      'Write a two-line file using the write_file tool, then report done.',
    );
    assert.equal(readFileSync(outFile, 'utf8'), 'line1\nline2');
    assert.match(reply, /verified/);
    assert.ok(hits >= 2, `expected tool round + final round, hits=${hits}`);
  } finally {
    rmSync(work, { recursive: true, force: true });
  }
});

test('syntactically malformed action enters bounded recovery without duplicate execution', async () => {
  const work = mkdtempSync(join(tmpdir(), 'nova-action-rec-'));
  try {
    const sentinel = join(work, 'sentinel.txt');
    const malformed = '```action\n{"tool":"write_file","path":"' + sentinel + '","content":}\n```';
    const valid = '```action\n{"tool":"write_file","path":"' + sentinel + '","content":"recovered"}\n```';
    const { reply } = await runWithFake(
      [malformed, valid, 'Recovered and verified.'],
      'Write recovered to the sentinel file.',
    );
    assert.equal(readFileSync(sentinel, 'utf8'), 'recovered');
    assert.match(reply, /Recovered/);
  } finally {
    rmSync(work, { recursive: true, force: true });
  }
});

test('malformed action after a successful tool does not kill the turn or repeat the tool', async () => {
  const work = mkdtempSync(join(tmpdir(), 'nova-action-rec-'));
  try {
    const a = join(work, 'a.txt');
    const b = join(work, 'b.txt');
    const first = '```action\n{"tool":"write_file","path":"' + a + '","content":"first"}\n```';
    const malformed = '```action\n{"tool":"write_file","path":"' + b + '","content":}\n```';
    const valid = '```action\n{"tool":"write_file","path":"' + b + '","content":"second"}\n```';
    const verifyAct = '```action\n{"tool":"verify","cmd":"test -f a.txt && test -f b.txt && echo ok","cwd":"' + work + '"}\n```';
    const { reply } = await runWithFake(
      [first, malformed, valid, verifyAct, 'Both files written and verified.'],
      'Write first to a.txt and second to b.txt.',
    );
    assert.equal(readFileSync(a, 'utf8'), 'first');
    assert.equal(readFileSync(b, 'utf8'), 'second');
    assert.match(reply, /Both files/);
  } finally {
    rmSync(work, { recursive: true, force: true });
  }
});

test('persistent malformation returns a blocker (not a throw) after bounded retries', async () => {
  const malformed = '```action\n{"tool":"read_file","path":}\n```';
  const { reply, hits } = await runWithFake(
    [malformed, malformed, malformed, malformed, malformed],
    'Read a file.',
  );
  assert.match(reply, /Action parsing failed after bounded recovery/);
  assert.match(reply, /did not run/);
  assert.ok(hits <= 4, `recovery must be bounded, hits=${hits}`);
});

test('pre-aborted signal cancels instead of executing', async () => {
  const controller = new AbortController();
  controller.abort(new Error('cancelled by test'));
  await assert.rejects(
    runWithFake(['should not run'], 'Read a file.', { signal: controller.signal }),
    /cancelled/i,
  );
});

test('recovery during a self-heal shaped request still completes via a valid action', async () => {
  const malformed = '```action\n{"tool":"self_heal","action":"inspect","file":}\n```';
  const valid = '```action\n{"tool":"self_heal","action":"inspect","file":"nova-powers.mjs"}\n```';
  const { reply } = await runWithFake(
    [malformed, valid, 'Self-heal inspection already checked.'],
    'Inspect your own nova-powers.mjs module with self_heal.',
  );
  assert.match(reply, /checked/);
});

test.after(() => {
  rmSync(STORE, { recursive: true, force: true });
});
