import fs from 'node:fs';
import path from 'node:path';
import { homedir } from 'node:os';
import { randomBytes, createHash } from 'node:crypto';

// SISTER <-> NOVA LIVE STREAM BRIDGE
// The live link is the Nova stream server on the PC (default port
// 17655). It watches stream-outbox/ under the shared roots and pushes
// every envelope frame it finds to the connected phone. This module
// is the PC-side producer: it writes a real {type:"envelope", job}
// frame into those roots, so the stream server delivers it just like
// a job produced by Nova.ps1 itself.
//
// Frame law: the server only treats files named
// <id>.envelope.json as envelope jobs. The old bridge wrote to
// NovaCLI\stream-outbox and wrapped the job in a "payload" field,
// which the server never read. Both are fixed here.

const STORE = process.env.NOVA_LINK_HOME || path.join(homedir(), '.nova-cli');
const PORT = Number(process.env.NOVA_STREAM_PORT || 17655);
const PAIR_RECORD = path.join(STORE, 'pairing.json');
const PAIR_CODE_FILE = path.join(STORE, 'pair-code.txt');
const PAIR_CODE_SOURCE = path.join(homedir(), 'Desktop', 'NOVA-PAIR-CODE.txt');
const PAIR_CODE_RE = /NOVA1-[A-Za-z0-9_-]+/g;

let seqCounter = 0;
function nextSeq() {
  seqCounter = Math.max(seqCounter + 1, Date.now());
  return seqCounter;
}

function sharedRoots() {
  const roots = [STORE];
  const streamRoot = path.join(STORE, 'stream');
  if (fs.existsSync(streamRoot)) roots.push(streamRoot);
  return roots;
}

function outboxDirs() {
  return sharedRoots().map(root => path.join(root, 'stream-outbox'));
}

function countEnvelopes(dir) {
  try {
    return fs.readdirSync(dir).filter(name => /\.envelope\.json$/i.test(name)).length;
  } catch {
    return 0;
  }
}

function makeId(prefix = 'pcjob') {
  return `${prefix}-${Date.now().toString(36)}-${randomBytes(4).toString('hex')}`;
}

async function readHealth() {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 4000);
  try {
    const res = await fetch(`http://127.0.0.1:${PORT}/health`, { signal: controller.signal });
    if (!res.ok) return { error: `health HTTP ${res.status}` };
    return await res.json();
  } catch (e) {
    return { error: e?.message || String(e) };
  } finally {
    clearTimeout(timer);
  }
}

function readStreamStatus() {
  for (const root of sharedRoots()) {
    try {
      return JSON.parse(fs.readFileSync(path.join(root, 'stream-status.json'), 'utf8'));
    } catch {
      // try the next shared root
    }
  }
  return null;
}

function readPairingRecord() {
  try {
    const rec = JSON.parse(fs.readFileSync(PAIR_RECORD, 'utf8'));
    return {
      host: String(rec.host || ''),
      port: Number(rec.port || PORT),
      secretHash: String(rec.secretHash || '').toLowerCase(),
    };
  } catch {
    return null;
  }
}

// Read NOVA1 pairing codes without ever returning the bearer secret.
// Only the decoded host/port and the SHA-256 of the secret are kept,
// so a code can be compared to the server's pairing record safely.
function readPairCodes() {
  for (const file of [PAIR_CODE_FILE, PAIR_CODE_SOURCE]) {
    let text = '';
    try {
      text = fs.readFileSync(file, 'utf8');
    } catch {
      continue;
    }
    const codes = [];
    for (const match of text.match(PAIR_CODE_RE) || []) {
      try {
        const payload = match.slice('NOVA1-'.length).replace(/=+$/, '');
        const json = Buffer.from(payload.replace(/-/g, '+').replace(/_/g, '/'), 'base64').toString('utf8');
        const rec = JSON.parse(json);
        codes.push({
          host: String(rec.h || ''),
          port: Number(rec.p || PORT),
          hash: createHash('sha256').update(String(rec.s || '')).digest('hex'),
        });
      } catch {
        // a damaged code is skipped, never echoed
      }
    }
    if (codes.length) return { file, codes };
  }
  return { file: '', codes: [] };
}

function pairingSummary() {
  const record = readPairingRecord();
  const { file, codes } = readPairCodes();
  const matches = codes.map(code => ({
    host: code.host,
    port: code.port,
    matchesServer: Boolean(record && code.hash === record.secretHash),
  }));
  return {
    ok: Boolean(record) && matches.some(m => m.matchesServer),
    serverHost: record?.host || '',
    serverPort: record?.port || PORT,
    codeFile: file ? path.basename(file) : '',
    codePresent: codes.length > 0,
    matchesServer: matches.some(m => m.matchesServer),
    codes: matches,
  };
}

export const SisterPhoneBridge = {
  // Current link state plus queue depth. connected is true only when
  // the stream server reports a live client or the status file says so.
  async status() {
    const health = await readHealth();
    const stream = readStreamStatus();
    const clients = Number.isFinite(health?.clients) ? health.clients : null;
    const connected = Boolean((clients !== null && clients > 0) || stream?.connected);
    return {
      ok: health?.ok === true,
      connected,
      clients,
      road: (Array.isArray(health?.roads) && health.roads[0]) || stream?.road || '',
      pending: outboxDirs().reduce((total, dir) => total + countEnvelopes(dir), 0),
      outbox: outboxDirs(),
      pairing: pairingSummary(),
      healthError: health?.error || '',
    };
  },

  // The pairing code nova-powers was given, checked against the
  // server's own pairing.json record. Secrets never leave this file:
  // only hosts, ports and a match answer are returned.
  async pairing() {
    return pairingSummary();
  },

  // Copy the fresh pairing code from the desktop into nova-powers'
  // own store, so this module keeps using the current code after the
  // desktop copy is deleted. The code itself is never logged.
  async adoptPairCode() {
    try {
      if (!fs.existsSync(PAIR_CODE_SOURCE)) {
        return { ok: fs.existsSync(PAIR_CODE_FILE), path: PAIR_CODE_FILE, adopted: false, reason: 'No desktop pairing code to adopt.' };
      }
      fs.mkdirSync(STORE, { recursive: true });
      fs.copyFileSync(PAIR_CODE_SOURCE, PAIR_CODE_FILE);
      return { ok: true, path: PAIR_CODE_FILE, adopted: true };
    } catch (e) {
      return { ok: false, adopted: false, error: e?.message || String(e) };
    }
  },

  // Queue one envelope job in every shared root. The stream server
  // pushes it when the phone is connected; otherwise it waits on disk
  // exactly like Nova's own PC outbox frames.
  async dispatchJob(job = {}) {
    const id = String(job.id || makeId());
    const payload = { ...job, id };
    const frame = {
      id,
      seq: nextSeq(),
      createdISO: new Date().toISOString(),
      type: 'envelope',
      job: payload,
    };
    const written = [];
    try {
      for (const dir of outboxDirs()) {
        fs.mkdirSync(dir, { recursive: true });
        const file = path.join(dir, `${id}.envelope.json`);
        fs.writeFileSync(file, JSON.stringify(frame, null, 2), 'utf8');
        written.push(file);
      }
    } catch (e) {
      return { ok: false, id, error: e?.message || String(e) };
    }
    return {
      ok: true,
      id,
      kind: payload.kind || '',
      outbox: written,
      msg: `Queued ${payload.kind || 'phone job'} ${id} for phone Nova over the live link.`,
    };
  },

  // Natural-language task for phone Nova's own brain/hands.
  async sendTask(text) {
    const clean = String(text || '').trim();
    if (!clean) return { ok: false, error: 'A phone task needs text.' };
    return this.dispatchJob({ kind: 'phone-task', text: clean });
  },

  async tap(x, y) {
    const px = Number(x);
    const py = Number(y);
    if (!Number.isFinite(px) || !Number.isFinite(py)) {
      return { ok: false, error: 'tap needs numeric x and y coordinates.' };
    }
    return this.dispatchJob({ kind: 'phone-tap', x: Math.round(px), y: Math.round(py) });
  },

  async swipe(x1, y1, x2, y2) {
    const values = [x1, y1, x2, y2].map(Number);
    if (values.some(v => !Number.isFinite(v))) {
      return { ok: false, error: 'swipe needs numeric x1, y1, x2, y2 coordinates.' };
    }
    const [ax, ay, bx, by] = values.map(Math.round);
    return this.dispatchJob({ kind: 'phone-swipe', x1: ax, y1: ay, x2: bx, y2: by });
  },

  async typeText(text) {
    const clean = String(text || '');
    if (!clean) return { ok: false, error: 'type needs text.' };
    return this.dispatchJob({ kind: 'phone-type', text: clean });
  },

  /**
   * Wait for the phone's result frame for a job id. The stream server
   * writes it to stream-intake/<id>.result.json; screenshot payloads are
   * saved under ~/.nova-cli/shots instead of returning raw base64.
   */
  async result(id, { timeoutMs = 30_000, pollMs = 400 } = {}) {
    const want = String(id || '').trim();
    if (!want) return { ok: false, error: 'result needs a phone job id.' };
    const dirs = sharedRoots().map(root => path.join(root, 'stream-intake'));
    const deadline = Date.now() + Math.max(1_000, Number(timeoutMs) || 30_000);
    while (Date.now() < deadline) {
      for (const dir of dirs) {
        const file = path.join(dir, `${want}.result.json`);
        let frame;
        try {
          frame = JSON.parse(fs.readFileSync(file, 'utf8'));
        } catch {
          continue;
        }
        const base64 = String(frame.imageBase64 || '');
        const extra = {};
        if (base64) {
          try {
            const shots = path.join(STORE, 'shots');
            fs.mkdirSync(shots, { recursive: true });
            const image = path.join(shots, `${want}.jpg`);
            fs.writeFileSync(image, Buffer.from(base64, 'base64'));
            extra.image = image;
          } catch (e) {
            extra.imageError = e?.message || String(e);
          }
        }
        return {
          ok: frame.ok === true,
          id: want,
          kind: frame.kind || '',
          text: frame.text || '',
          result: frame,
          image: extra.image || '',
          ...(extra.imageError ? { imageError: extra.imageError } : {}),
        };
      }
      await new Promise(resolve => setTimeout(resolve, Math.max(100, Number(pollMs) || 400)));
    }
    return { ok: false, id: want, error: `No phone result arrived within ${timeoutMs} ms.` };
  },

  async screenshot({ wait = true, timeoutMs = 30_000 } = {}) {
    const queued = await this.dispatchJob({ kind: 'phone-shot' });
    if (!queued.ok || !wait) return queued;
    const got = await this.result(queued.id, { timeoutMs });
    return { ...queued, ...got, outbox: queued.outbox };
  },

  async shell(command) {
    const clean = String(command || '').trim();
    if (!clean) return { ok: false, error: 'shell needs a command.' };
    return this.dispatchJob({ kind: 'phone-shell', cmd: clean });
  },

  /**
   * Push the shared-mind digest to the phone over the live stream link
   * (not ADB). The phone stores it in /sdcard/Nova/brain/memory.json
   * or its private files dir and reads it into every system prompt.
   */
  async pushMemory(digest, { wait = true, timeoutMs = 15_000 } = {}) {
    const d = digest && typeof digest === 'object' ? digest : null;
    if (!d) return { ok: false, error: 'pushMemory needs a digest object.' };
    const queued = await this.dispatchJob({ kind: 'phone-memory', digest: d });
    if (!queued.ok || !wait) return queued;
    const got = await this.result(queued.id, { timeoutMs });
    return { ...queued, ...got, outbox: queued.outbox };
  },
};
