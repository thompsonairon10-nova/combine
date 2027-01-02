// NOVA SYSTEMS - SURFACE RULES FOR THIS FILE (Layer 4 placement; master: NOVA-SYSTEMS.md, Layer 0 Laws 2, 12, 13):
// This server carries the ONE connection: jobs, results, live steps, brain cards - nothing else rides it.
// Steps are written when the action happens, never batched or back-filled. A result surfaces exactly once
// (the ledger is claim-first); a lost ack never re-runs a job. Presence is this socket being live - never
// simulated. Keys never travel in brain cards; a card carrying a key is refused.
// Nova Stream Server - the ONE-CONNECTION link endpoint for Nova CLI (v1.11).
// The PC is the owner's server: this tiny listener is the sole link
// endpoint between phone Nova and PC Nova. The single WebSocket
// between them carries EVERYTHING: job envelopes, results, live
// steps, brain cards, and PC-originated phone jobs. There is no
// second road and no mailbox role in this server at all - the GitHub
// mailbox is RETIRED as a link transport (owner redirect, 2026-11-14).
// Patience lives on-device: each side keeps a persistent outbox on
// its own disk and delivers exactly-once when the connection is live.
// Presence = the connection itself (see stream-status.json below);
// there is no heartbeat.
//
// Shared on-disk contract (implemented exactly; Nova.ps1 implements
// the other half to the same names). The CLI home dir is the dir
// this file lives in at runtime (env NOVA_LINK_HOME overrides it).
// When this file runs from a "stream" subdir of the home dir (the
// watcher copies it there), the parent dir is treated as a second
// shared root and every shared write lands in BOTH roots, matching
// the watcher's dual-root merge-on-read behaviour.
//   nova-link-ledger.json - one JSON object:
//     { jobs: { <jobId>: { road, claimedAt, state, resultRoad } },
//       brain: { <cardId>: { road, at } } }
//     The single claim/delivery ledger across the whole link. All
//     writes atomic (temp file + rename).
//   stream-intake/  - durable inbound writes for the watcher:
//     <jobId>.json (envelope), <jobId>.result.json (phone-job
//     result), <cardId>.brain.json (brain card).
//   stream-outbox/  - watcher-queued outbound frames, one file per
//     frame named <id>.<kind>.json (kind: result|envelope|brain),
//     each containing the full frame to push (a bare result / job /
//     card object is also accepted and wrapped in its frame type).
//     Persistent until ACK-retired by this server; a push alone
//     never retires an entry. The watcher may also append live step
//     lines to <jobId>.steps.jsonl here; those are tailed and pushed
//     as { type:"step", ... } frames (live only, never ACK-retired).
//   stream-status.json - { connected, road, sinceISO }. This IS
//     the presence record the watcher and phone rely on.
//
// Claim rule: an authenticated phone envelope is claimed DURABLY
// before it is ACKed - the envelope lands in stream-intake/ and the
// claim is recorded in nova-link-ledger.json first, and only then
// does { type:"ack", id, road, duplicate:false } go out. A job id
// already in the ledger is never claimed or enqueued twice: the
// reply is the same ACK with duplicate:true (the first ACK may have
// been lost in a socket drop) and no second intake file is written.
//
// Roads: the phone connects over the home Wi-Fi (LAN) or, away from
// home, over the owner's mesh tunnel - both are just addresses on
// this PC, so the listener binds all interfaces and classifies each
// client by the address it arrived on. Road rule (the code's
// existing convention, roadOf below): loopback and RFC1918 private
// addresses (10/8, 172.16/12, 192.168/16) are "lan"; Tailscale-class
// mesh addresses in CGNAT 100.64.0.0/10 are "tunnel"; anything else
// is "internet". FIX3 amendment (D3): Nova's own WireGuard tunnel
// subnet 10.77.66.0/24 is also classified "tunnel" (checked before
// the 10/8 rule); FIX4 narrows the lock (3) exemption to the
// phone's tunnel address 10.77.66.1 exactly - see
// isTunnelPhoneAddress. Ledger/status/ACK records use these lowercase
// names (loopback normalises to "lan": it is the same-machine case).
//
// v1.11.13 - TAILSCALE PAIRING (owner order 2026-11-15 05:43 EST;
// Nova Systems Amendment 7): lock (3) below joins locks (1)-(2).
// The D1 signed-card design is superseded; the GitHub phone book
// is a legacy old method and nothing here publishes to it.
//
// Locks: (1) /event and /health's token check use the per-run token
// Nova.ps1 generated (NOVA_STREAM_TOKEN) - only this PC's own Nova
// can post events. (2) A WebSocket client must present the SHA-256
// hash of the LINK SECRET at upgrade, by any of three carriers
// (contract of record, v1.10.1 - do not regress this): the
// x-nova-secret-hash header, the Sec-WebSocket-Protocol value, or
// the ?h= query param. The phone's WebSocket lives in a WebView,
// which cannot set custom headers, so the header alone would be a
// door the phone can never walk through. Only his phone knows the
// secret, so only his phone can connect. (3) WHOIS IDENTITY CHECK
// (v1.11.13): for a NON-loopback client, presenting the secret's
// hash is necessary but no longer sufficient - this server runs
// `tailscale whois --json <remote-ip>` and accepts only when the
// whois login (UserProfile.LoginName) equals the owner's own
// tailnet login (from `tailscale status --json`, the .User entry
// whose ID is .Self.UserID) AND the whois node's UserID
// (Node.User) equals the owner's UserID. If tailscale is absent,
// not running, or whois
// errors, the connection is REFUSED and the refusal is journalled
// as a named DOWN (link-whois-journal.log in the shared roots) -
// never a silent accept. Loopback (127.0.0.1 / ::1) is exempt:
// it is this PC's own local clients. FIX3 amendment (D3): the
// phone's tunnel address was exempt on the same terms; FIX4
// narrows that exemption to 10.77.66.1 exactly (the only source
// the tunnel ever carries - the assumption it rests on is
// stated at isTunnelPhoneAddress), and lock (2)'s secret hash
// still applies in full.
// Dependency-free on purpose: node:http + node:crypto + node:fs,
// RFC 6455 framing implemented below. Exits after 45 idle minutes
// (no clients, no events); Nova.ps1 restarts it lazily.
//
// Fix batch (v1.11.0, 2026-11-14): M4 shared-ledger write discipline
// (see the ledger section - root order aligned with the watcher,
// merge-on-write, delivery states never regress, lock-file guard);
// M5 the 2 MB frame cap is honoured consistently (an over-cap frame
// is nacked and the connection stays up - it is never destroyed);
// m1 brain delivery merges into the existing brain entry; m2 the
// outbox signature is a content hash, so re-writing identical bytes
// never re-pushes a frame; m3 outbox push order honours the PC
// outbox sequence number the watcher stamps into each frame.
// Blocker-fix pass (v1.11.0, 2026-11-14): M-a - recordDelivery
// for an envelope now raises an existing entry's state to
// "envelope-delivered" (rank 4) when below it, and the entry
// merge also carries deliveredRoad with the rank-protected
// delivery fields, so deliveredAt is rank-protected end to end.
// R-1 confined-fix pass (v1.11.0, 2026-11-14): the sanctioned
// acked->queued outbox transition is confined to the write that
// originates it - readLedger merges rank-only (acked wins across
// divergent roots, exactly as pre-typefix), and writeLedger
// sanctions the transition ONLY for a single caller-named outbox
// id (its sanctionOutboxId argument). No current server caller
// names one - this server never originates an outbox queue (the
// outbox is watcher-owned) - so an unrelated server write (e.g.
// a brain ack) can no longer resurrect a stale queued copy over
// an acked entry. Mirrored identically in Nova.ps1.

import http from 'node:http';
import crypto from 'node:crypto';
import { execFile } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const PORT = parseInt(process.env.NOVA_STREAM_PORT || '17655', 10);
const TOKEN = process.env.NOVA_STREAM_TOKEN || '';
const SECRET_HASH = (process.env.NOVA_STREAM_SECRET_HASH || '').toLowerCase();
if (!/^[a-f0-9]{64}$/.test(SECRET_HASH)) {
  throw new Error('NOVA_STREAM_SECRET_HASH must be supplied by Nova with the current link secret.');
}
const IDLE_MS = parseInt(process.env.NOVA_STREAM_IDLE_MS || String(45 * 60 * 1000), 10);
const TOKEN_HASH = TOKEN ? crypto.createHash('sha256').update(TOKEN).digest('hex').slice(0, 8) : '';
const WS_GUID = '258EAFA5-E914-47DA-95CA-C5AB0DC85B11';
const SCAN_MS = 400;
const MAX_MESSAGE_BYTES = 2 * 1024 * 1024;
const STEP_DEDUPE_MS = 15000;

// FIX7: the phone's own WireGuard tunnel address, single-sourced
// in this file. The value of record is bridge/src/wg-config.mjs's
// WG_PHONE_ADDR export; this file deploys as ONE copied file (the
// supervisor copies it alone into the store's stream folder and
// spawns it there), so it cannot import that module - the FIX7
// census gate pins this constant to the export's value, so the
// two cannot drift ungated. Every code use below goes through
// this constant; the literal appears nowhere else in code.
const WG_PHONE_ADDR = '10.77.66.1';

// ---------------- shared on-disk contract ----------------

const SELF_DIR = path.dirname(fileURLToPath(import.meta.url));
const ROOTS = [];
function addRoot(dir) {
  if (!dir) return;
  const resolved = path.resolve(dir);
  if (!ROOTS.includes(resolved)) ROOTS.push(resolved);
}
if (process.env.NOVA_LINK_HOME) {
  addRoot(process.env.NOVA_LINK_HOME);
} else if (path.basename(SELF_DIR).toLowerCase() === 'stream') {
  // The watcher hosts a copy of this file in <home>/stream. Root
  // order is aligned with the watcher (Nova.ps1 Get-SharedRoots):
  // the CLI home dir is FIRST (authoritative), this stream subdir
  // second. Both halves read/merge in this order, so they can never
  // disagree about which copy of a shared file wins.
  addRoot(path.dirname(SELF_DIR));
  addRoot(SELF_DIR);
} else {
  addRoot(SELF_DIR);
}
const LEDGER_NAME = 'nova-link-ledger.json';
const INTAKE_NAME = 'stream-intake';
const OUTBOX_NAME = 'stream-outbox';
const STATUS_NAME = 'stream-status.json';

function nowISO() { return new Date().toISOString(); }

function ensureDirs() {
  for (const root of ROOTS) {
    try { fs.mkdirSync(path.join(root, INTAKE_NAME), { recursive: true }); } catch {}
    try { fs.mkdirSync(path.join(root, OUTBOX_NAME), { recursive: true }); } catch {}
  }
}

// Atomic write: temp file in the same directory, then rename over.
function atomicWriteSync(file, text) {
  fs.mkdirSync(path.dirname(file), { recursive: true });
  const tmp = file + '.tmp-' + process.pid + '-' + crypto.randomBytes(6).toString('hex');
  fs.writeFileSync(tmp, text, 'utf8');
  fs.renameSync(tmp, file);
}
function atomicWriteAllRoots(relName, text) {
  for (const root of ROOTS) {
    try { atomicWriteSync(path.join(root, relName), text); } catch {}
  }
}

// ---------------- M4: ONE write discipline for the shared ledger --
// Implemented identically in Nova.ps1 (Read/Save-LinkLedgerFull) -
// the two halves must never drift from these rules:
//   1. Root order is the same on both sides: CLI home first.
//   2. Writes are MERGE-ON-WRITE, per section: immediately before
//      writing, the fresh on-disk ledger is re-read and the writer's
//      entries are merged over it field-by-field, so a writer can
//      never clobber the other half's concurrent update to a
//      different entry (or a different field of the same entry).
//   3. Delivery states NEVER REGRESS: an entry whose state is a
//      delivered terminal ("result-delivered", "envelope-delivered",
//      "acked") or that carries delivered:true keeps that state
//      against any older snapshot's lesser state, and delivered:true
//      is sticky once set. An acked delivery can therefore never be
//      resurrected for a re-send by a stale write.
//   4. Where the platform allows, the write is guarded by an
//      exclusive lock file (open 'wx', retried, stale after 10 s).
//      The lock is best-effort: if it cannot be taken in ~2 s the
//      write proceeds anyway - rules 2+3 still bound the damage to
//      a lost non-delivery field update, never a lost delivery.
function ledgerStateRank(state) {
  switch (String(state || '')) {
    case 'claimed': return 1;
    case 'executing': return 2;
    case 'result-queued': case 'done': case 'interrupted': case 'handed-to-phone': return 3;
    case 'sent': return 2;
    case 'queued': return 1;
    case 'envelope-delivered': return 4;
    case 'result-delivered': case 'acked': return 5;
    default: return 0;
  }
}
// Field-merge two versions of one ledger entry: $priority's fields
// win, EXCEPT a delivered terminal state (or delivered:true) in
// $other always survives - rule 3. Pure data; no I/O.
function mergeLedgerEntry(priority, other, section, sanctionedArg) {
  if (!priority || typeof priority !== 'object') return other;
  if (!other || typeof other !== 'object') return priority;
  const out = { ...other, ...priority };
  // Type-aware sanctioned transition (type-aware retirement
  // pass), R-1 CONFINED (R-1 confined-fix pass) - OUTBOX-section
  // entries ONLY, and ONLY when the caller passes sanctionedArg
  // for THIS entry: when the existing entry is "acked" and the
  // incoming entry's type is present and DIFFERENT from the
  // existing entry's type, the incoming state wins - the
  // acked->queued transition is sanctioned for the new frame
  // kind (an acked envelope must not pin the entry acked over
  // that job's result frame). When the types are the same, or
  // either type is blank, the existing rank rules apply
  // unchanged and acked stays terminal. Jobs/brain sections are
  // untouched by this rule. R-1: sanctionedArg defaults off, so
  // READ merges (readLedger) are rank-only - divergent root
  // copies merge by rank and acked wins, exactly as pre-typefix;
  // writeLedger passes true ONLY for the single outbox id its
  // caller names as the entry it is actively writing in this
  // call (see writeLedger's sanctionOutboxId), so a stale
  // divergent copy riding along in an unrelated write can never
  // transition an entry that write is not setting. Mirrored
  // identically in Nova.ps1 (Merge-LedgerEntry).
  let sanctioned = false;
  if (section === 'outbox' && sanctionedArg) {
    const pType = (priority && typeof priority.type === 'string') ? priority.type : '';
    const oType = (other && typeof other.type === 'string') ? other.type : '';
    if (pType && oType && pType !== oType) {
      if (other.state === 'acked' && priority.state === 'queued') { sanctioned = true; }
      else if (priority.state === 'acked' && other.state === 'queued') { out.state = other.state; out.type = other.type; sanctioned = true; }
    }
  }
  if (!sanctioned && ledgerStateRank(other.state) > ledgerStateRank(priority.state)) {
    out.state = other.state;
    if (other.resultRoad !== undefined) out.resultRoad = other.resultRoad;
    if (other.deliveredAt !== undefined) out.deliveredAt = other.deliveredAt;
    if (other.deliveredRoad !== undefined) out.deliveredRoad = other.deliveredRoad;
  }
  if (other.delivered === true) out.delivered = true;
  return out;
}
const LEDGER_SECTIONS = ['jobs', 'brain', 'outbox'];
function readLedger() {
  const merged = { jobs: {}, brain: {}, outbox: {} };
  for (const root of ROOTS) {
    let obj = null;
    try { obj = JSON.parse(fs.readFileSync(path.join(root, LEDGER_NAME), 'utf8')); } catch {}
    if (!obj || typeof obj !== 'object') continue;
    // Preserve any other top-level keys the other half may keep.
    for (const k of Object.keys(obj)) {
      if (!LEDGER_SECTIONS.includes(k) && !(k in merged)) merged[k] = obj[k];
    }
    for (const section of LEDGER_SECTIONS) {
      const sec = obj[section];
      if (!sec || typeof sec !== 'object') continue;
      for (const id of Object.keys(sec)) {
        if (!(id in merged[section])) merged[section][id] = sec[id];
        // R-1: no sanction argument - a READ merge is rank-only
        // by construction.
        else merged[section][id] = mergeLedgerEntry(merged[section][id], sec[id], section);
      }
    }
  }
  return merged;
}
function sleepSync(ms) {
  try { Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, ms); } catch {}
}
function acquireLedgerLock(root) {
  const lockPath = path.join(root, LEDGER_NAME + '.lock');
  for (let i = 0; i < 40; i++) {
    try {
      const fd = fs.openSync(lockPath, 'wx');
      try { fs.writeFileSync(fd, String(process.pid)); } catch {}
      return { fd, lockPath };
    } catch {
      try {
        const st = fs.statSync(lockPath);
        if (Date.now() - st.mtimeMs > 10000) { fs.unlinkSync(lockPath); continue; }
      } catch {}
      sleepSync(50);
    }
  }
  return null; // best-effort - see rule 4 above
}
function releaseLedgerLock(lock) {
  if (!lock) return;
  try { fs.closeSync(lock.fd); } catch {}
  try { fs.unlinkSync(lock.lockPath); } catch {}
}
function writeLedger(ledger, sanctionOutboxId) {
  for (const root of ROOTS) {
    const lock = acquireLedgerLock(root);
    try {
      // Merge-on-write (rule 2): re-read the fresh merged ledger and
      // merge the caller's sections over it; other top-level keys
      // the caller or the fresh copy carry are preserved.
      // R-1 (confined-fix pass): the acked->queued outbox sanction
      // is enabled ONLY for the one entry named by
      // sanctionOutboxId - the entry the caller of THIS write is
      // actively queueing; every other entry in the caller's
      // snapshot is a ride-along and merges rank-only, and the
      // fresh re-read is itself a rank-only read merge, so no
      // entry this call is not writing can be transitioned by
      // it. No current caller passes sanctionOutboxId (this
      // server never originates an outbox queue), so server
      // writes are rank-only for outbox entries in practice.
      const fresh = readLedger();
      // R-1 convergence detail: for the ONE sanctioned entry, the
      // sanction is evaluated against each root's RAW copy of that
      // entry, not against the merged fresh view. A rank-only read
      // of divergent copies ({acked,envelope} in one root, the
      // just-written {queued,result} in the other) collapses to a
      // phantom {acked,result} that exists in no root, whose type
      // equals the incoming type - so a merged-view sanction could
      // never fire on the second root and the genuine queue would
      // not converge. Folding the caller's incoming entry over the
      // raw copies (root order) evaluates the sanction against
      // what is actually on disk, still only for the caller's own
      // entry, still only in this write.
      let rawSanctionCopies = null;
      if (sanctionOutboxId) {
        rawSanctionCopies = [];
        for (const r of ROOTS) {
          try {
            const o = JSON.parse(fs.readFileSync(path.join(r, LEDGER_NAME), 'utf8'));
            if (o && o.outbox && typeof o.outbox === 'object' && o.outbox[sanctionOutboxId] && typeof o.outbox[sanctionOutboxId] === 'object') rawSanctionCopies.push(o.outbox[sanctionOutboxId]);
          } catch {}
        }
      }
      const out = { ...fresh, ...ledger };
      for (const section of LEDGER_SECTIONS) {
        const fsec = (fresh[section] && typeof fresh[section] === 'object') ? fresh[section] : {};
        const isec = (ledger[section] && typeof ledger[section] === 'object') ? ledger[section] : {};
        const mergedSec = { ...fsec };
        for (const id of Object.keys(isec)) {
          if (section === 'outbox' && sanctionOutboxId && id === sanctionOutboxId && rawSanctionCopies && rawSanctionCopies.length) {
            let cand = isec[id];
            for (const raw of rawSanctionCopies) cand = mergeLedgerEntry(cand, raw, section, true);
            mergedSec[id] = cand;
          } else {
            mergedSec[id] = (id in fsec) ? mergeLedgerEntry(isec[id], fsec[id], section) : isec[id];
          }
        }
        out[section] = mergedSec;
      }
      try { atomicWriteSync(path.join(root, LEDGER_NAME), JSON.stringify(out, null, 2)); } catch {}
    } finally {
      releaseLedgerLock(lock);
    }
  }
}

function safeId(id) {
  const s = String(id || '');
  if (!/^[A-Za-z0-9][A-Za-z0-9._-]*$/.test(s) || s.includes('..')) return '';
  return s;
}

// Returns true when this call made the (first) claim, false when
// the id was already claimed. Intake + ledger are durable before
// this returns, so the caller may ACK immediately after.
function claimEnvelope(job, road) {
  const id = safeId(job && job.id);
  if (!id) return { ok: false };
  const ledger = readLedger();
  if (ledger.jobs[id]) return { ok: true, duplicate: true, id };
  // Durable intake first (the envelope itself, with its road noted
  // when the sender did not stamp one), then the ledger claim.
  const stored = { ...job };
  if (!stored.road) stored.road = road;
  // Stamp the authenticated secret hash (this server only claims
  // envelopes from already-upgraded, hash-proven clients). The
  // watcher validates this instead of a plaintext secret, which
  // never leaves the phone.
  stored.secretHash = SECRET_HASH;
  atomicWriteAllRoots(path.join(INTAKE_NAME, id + '.json'), JSON.stringify(stored, null, 2));
  ledger.jobs[id] = { road, claimedAt: nowISO(), state: 'claimed', resultRoad: '' };
  writeLedger(ledger);
  return { ok: true, duplicate: false, id };
}

function recordBrainInbound(id, card, road) {
  const file = path.join(INTAKE_NAME, id + '.brain.json');
  let exists = false;
  for (const root of ROOTS) { if (fs.existsSync(path.join(root, file))) { exists = true; break; } }
  if (exists) return false; // a repeated brain id: no second intake write
  const body = (card && typeof card === 'object' && !Array.isArray(card))
    ? { ...card, id: card.id || id }
    : { id, card: card === undefined ? null : card };
  atomicWriteAllRoots(file, JSON.stringify(body, null, 2));
  const ledger = readLedger();
  if (!ledger.brain[id]) {
    ledger.brain[id] = { road, at: nowISO() };
    writeLedger(ledger);
  }
  return true;
}

function retireOutbox(id, kind) {
  const name = id + '.' + kind + '.json';
  for (const root of ROOTS) {
    try { fs.unlinkSync(path.join(root, OUTBOX_NAME, name)); } catch {}
  }
  pushedSignatures.delete(name);
}

function recordDelivery(kind, id, road) {
  const ledger = readLedger();
  const at = nowISO();
  if (kind === 'brain') {
    // m1: MERGE into the existing brain entry (the watcher keeps
    // its adoption fields - watcherDirection / watcherState - in
    // the same entry); never replace it wholesale.
    const prev = (ledger.brain[id] && typeof ledger.brain[id] === 'object') ? ledger.brain[id] : {};
    ledger.brain[id] = { ...prev, road, at, delivered: true };
  } else if (kind === 'result') {
    const e = (ledger.jobs[id] && typeof ledger.jobs[id] === 'object')
      ? ledger.jobs[id]
      : { road, claimedAt: at, state: '', resultRoad: '' };
    // The watcher's direct-delivery wait loop keys on this state.
    e.state = 'result-delivered';
    e.resultRoad = road;
    e.deliveredAt = at;
    ledger.jobs[id] = e;
  } else { // envelope
    const e = (ledger.jobs[id] && typeof ledger.jobs[id] === 'object')
      ? ledger.jobs[id]
      : { road, claimedAt: at, state: 'envelope-delivered', resultRoad: '' };
    // M-a (blocker-fix pass): an envelope delivery RAISES the
    // entry's state to "envelope-delivered" (rank 4) whenever its
    // current rank is below that - previously an existing entry
    // (e.g. a "claimed" phone job) kept its lesser state, so the
    // delivery was invisible to rank rules and its deliveredAt was
    // not rank-protected on later merges.
    if (ledgerStateRank(e.state) < ledgerStateRank('envelope-delivered')) {
      e.state = 'envelope-delivered';
    }
    // R3 (residual-fix pass): deliveredAt/deliveredRoad describe
    // the HIGHEST-ranked delivery. On a rank-5 entry (a result
    // already delivered) an envelope ack must not overwrite the
    // fields that describe the result delivery, so they are only
    // written while the entry's rank is below 5. The state raise
    // above (to envelope-delivered for rank < 4) is unchanged.
    if (ledgerStateRank(e.state) < 5) {
      e.deliveredAt = at;
      e.deliveredRoad = road;
    }
    ledger.jobs[id] = e;
  }
  writeLedger(ledger);
}

// ---------------- connection status (presence) ----------------

let statusSinceISO = nowISO();
function writeStatus(connected, road) {
  atomicWriteAllRoots(STATUS_NAME, JSON.stringify({ connected: !!connected, road: road || '', sinceISO: statusSinceISO }, null, 2));
}
function refreshStatus() {
  if (clients.size > 0) {
    let road = '';
    for (const c of clients) road = linkRoad(c.road); // most recently attached wins, link road name
    writeStatus(true, road);
  } else {
    writeStatus(false, '');
  }
}

// ---------------- tailscale whois identity check (v1.11.13) ------
function tailscaleExeCandidates() {
  const out = [];
  if (process.env.TAILSCALE_EXE) out.push(process.env.TAILSCALE_EXE);
  out.push('tailscale');
  if (process.env.ProgramFiles) out.push(process.env.ProgramFiles + '\\Tailscale\\tailscale.exe');
  out.push('C:\\Program Files\\Tailscale\\tailscale.exe');
  return [...new Set(out)];
}
function runTailscaleJson(args) {
  // Try each candidate exe in order; resolve the parsed JSON of the
  // first that runs, reject when none does.
  const candidates = tailscaleExeCandidates();
  return new Promise((resolve, reject) => {
    let i = 0;
    const attempt = () => {
      if (i >= candidates.length) { reject(new Error('tailscale CLI unavailable')); return; }
      const exe = candidates[i++];
      execFile(exe, args, { timeout: 6000, windowsHide: true }, (err, stdout) => {
        if (err) { attempt(); return; }
        try { resolve(JSON.parse(String(stdout))); } catch { attempt(); }
      });
    };
    attempt();
  });
}
function ownerIdentityFromStatus(st) {
  // The owner's own tailnet login + user id, from `tailscale status
  // --json`: .User may be a single profile ({LoginName, ID}) or a map
  // of user-id -> profile; the owner's entry is the one whose ID is
  // .Self.UserID. There is NO first-profile fallback (C6 tightening,
  // 2026-11-15): if the owner's own entry cannot be identified, the
  // identity is unread and the caller refuses as unavailable -
  // guessing another profile's login would widen the gate to it.
  // Payload evidence: `tailscale status --json` always carries
  // .Self.UserID and keys .User by user ID (the harness fixture
  // mirrors that real shape), so the strict pick loses nothing.
  const out = { login: '', id: '' };
  if (!st || typeof st !== 'object') return out;
  const selfId = st.Self && st.Self.UserID !== undefined ? String(st.Self.UserID) : '';
  const user = st.User;
  if (user && typeof user === 'object') {
    if (user.LoginName) { out.login = String(user.LoginName); out.id = user.ID !== undefined ? String(user.ID) : selfId; return out; }
    for (const k of Object.keys(user)) {
      const prof = user[k];
      if (prof && prof.LoginName && selfId && (String(prof.ID) === selfId || k === selfId)) {
        out.login = String(prof.LoginName); out.id = prof.ID !== undefined ? String(prof.ID) : k; return out;
      }
    }
  }
  return out;
}
function journalWhoisRefusal(ip, reason) {
  const line = new Date().toISOString() + '  link: refused ' + ip + ' \u2014 ' + reason + '\n';
  try { console.log(line.trim()); } catch {}
  for (const root of ROOTS) {
    try { fs.appendFileSync(path.join(root, 'link-whois-journal.log'), line, 'utf8'); } catch {}
  }
}
async function checkWhoisIdentity(remoteIp) {
  // Accept ONLY the owner's own node. Any failure - tailscale
  // absent or not running, whois erroring, a foreign login, a node
  // that is not the owner's - is a refusal, journalled as a named
  // DOWN. There is no silent-accept path.
  let st;
  try { st = await runTailscaleJson(['status', '--json']); }
  catch { journalWhoisRefusal(remoteIp, 'Tailscale identity check unavailable (tailscale status failed)'); return false; }
  const owner = ownerIdentityFromStatus(st);
  if (!owner.login || !owner.id) { journalWhoisRefusal(remoteIp, 'Tailscale identity check unavailable (owner identity unread from tailscale status)'); return false; }
  let who;
  try { who = await runTailscaleJson(['whois', '--json', remoteIp]); }
  catch { journalWhoisRefusal(remoteIp, 'Tailscale identity check unavailable (tailscale whois failed)'); return false; }
  const login = who && who.UserProfile ? String(who.UserProfile.LoginName || '') : '';
  if (!login || login !== owner.login) {
    journalWhoisRefusal(remoteIp, 'identity mismatch (whois login is not the owner)');
    return false;
  }
  // The node leg (C6 tightening, 2026-11-15): the whois node's
  // UserID (Node.User - the user that owns the node, always present
  // in the real `tailscale whois --json` payload alongside
  // UserProfile) must equal the owner's UserID. The old disjunction
  // (profile ID, or the node merely standing in the owner's status
  // as Self or a Peer) accepted ANY node on the owner's tailnet
  // whose login matched - a peer's node included; it is removed.
  const nodeUser = who && who.Node && who.Node.User !== undefined ? String(who.Node.User) : '';
  if (!nodeUser || nodeUser !== owner.id) {
    journalWhoisRefusal(remoteIp, 'identity mismatch (whois node UserID is not the owner)');
    return false;
  }
  return true;
}
function isLoopbackAddress(address) {
  let a = String(address || '');
  if (a.startsWith('::ffff:')) a = a.slice(7);
  return a === '::1' || a.startsWith('127.');
}
function safeEqualStr(a, b) {
  const ba = Buffer.from(String(a || ''), 'utf8');
  const bb = Buffer.from(String(b || ''), 'utf8');
  if (ba.length !== bb.length) return false;
  return crypto.timingSafeEqual(ba, bb);
}
// Style H term doors gate (fix-all 2026-12-14, P0-1): the proxy
// supplies the :17656 term credential itself, so it must not be
// reachable unauthenticated off-box. Loopback (Electron/Mac) and
// the phone's own tunnel address (cryptokey identity, same
// narrowing as the WS whois exemption) pass; anything else must
// present the stream token.
function styleHTermAuthorized(req) {
  const remote = String(req.socket?.remoteAddress || '');
  if (isLoopbackAddress(remote) || isTunnelPhoneAddress(remote)) return true;
  return !!TOKEN && safeEqualStr(req.headers['x-nova-token'] || '', TOKEN);
}
// FIX3 (D3): Nova's own WireGuard tunnel subnet, 10.77.66.0/24
// (the phone is .1, this PC's endpoint is .2). Lock (2), the
// secret hash above, applies in full on every road.
// FIX4 narrowing (FIX3 Goldfish panel §6): the whois exemption
// is now the PHONE's address exactly - 10.77.66.1 is the only
// source that ever needs it, because the phone is the only
// client the tunnel carries (the PC endpoint's own config
// routes only 10.77.66.1/32). The rest of the subnet classifies
// as the tunnel road (roadOf below) but goes through lock (3)
// like any other non-loopback source. The exemption rests on
// an assumption about the owner's network, named here rather
// than stated as a fact: that no other attached network can
// source 10.77.66.1 at this machine - on the owner's home
// network the subnet exists only inside the WireGuard tunnel,
// whose cryptokey routing is the identity on that road.
function isTunnelSubnetAddress(address) {
  let a = String(address || '');
  if (a.startsWith('::ffff:')) a = a.slice(7);
  const m = a.match(/^10\.77\.66\.(\d{1,3})$/);
  return !!m && Number(m[1]) <= 255;
}
function isTunnelPhoneAddress(address) {
  let a = String(address || '');
  if (a.startsWith('::ffff:')) a = a.slice(7);
  return a === WG_PHONE_ADDR;
}

// ---------------- WebSocket framing ----------------

const clients = new Set();
let idleTimer = null;

function resetIdle() {
  if (idleTimer) clearTimeout(idleTimer);
  idleTimer = setTimeout(() => shutdown(), IDLE_MS);
}
function shutdown() {
  try { statusSinceISO = nowISO(); writeStatus(false, ''); } catch {}
  for (const c of clients) { try { c.socket.destroy(); } catch {} }
  process.exit(0);
}
process.on('SIGTERM', shutdown);
process.on('SIGINT', shutdown);

function roadOf(address) {
  let a = String(address || '');
  if (a.startsWith('::ffff:')) a = a.slice(7);
  if (a === '::1' || a.startsWith('127.')) return 'local';
  // Tailscale and other CGNAT mesh networks live in 100.64.0.0/10.
  const m = a.match(/^100\.(\d+)\./);
  if (m && parseInt(m[1], 10) >= 64 && parseInt(m[1], 10) <= 127) return 'tunnel';
  // FIX3 (D3): Nova's own WireGuard tunnel subnet is a tunnel
  // road, not LAN - checked before the 10/8 rule below.
  if (isTunnelSubnetAddress(a)) return 'tunnel';
  if (a.startsWith('10.') || a.startsWith('192.168.')) return 'lan';
  const m2 = a.match(/^172\.(\d+)\./);
  if (m2 && parseInt(m2[1], 10) >= 16 && parseInt(m2[1], 10) <= 31) return 'lan';
  return 'internet';
}
// Ledger / status / ACK records use the link's road names; loopback
// is the same-machine case and counts as the LAN road.
function linkRoad(rawRoad) { return rawRoad === 'local' ? 'lan' : rawRoad; }

function encodeTextFrame(text) {
  const payload = Buffer.from(text, 'utf8');
  const len = payload.length;
  let header;
  if (len < 126) {
    header = Buffer.alloc(2);
    header[1] = len;
  } else if (len < 65536) {
    header = Buffer.alloc(4);
    header[1] = 126;
    header.writeUInt16BE(len, 2);
  } else {
    header = Buffer.alloc(10);
    header[1] = 127;
    header.writeBigUInt64BE(BigInt(len), 2);
  }
  header[0] = 0x81; // FIN + text
  return Buffer.concat([header, payload]);
}
function encodeFrame(opcode, payload) {
  const len = payload.length;
  let header;
  if (len < 126) { header = Buffer.alloc(2); header[1] = len; }
  else if (len < 65536) { header = Buffer.alloc(4); header[1] = 126; header.writeUInt16BE(len, 2); }
  else { header = Buffer.alloc(10); header[1] = 127; header.writeBigUInt64BE(BigInt(len), 2); }
  header[0] = 0x80 | opcode;
  return Buffer.concat([header, payload]);
}

function sendTo(client, obj) {
  try { client.socket.write(encodeTextFrame(JSON.stringify(obj))); return true; }
  catch { clients.delete(client); return false; }
}
function broadcast(obj) {
  if (obj?.type === 'linux-exec' || obj?.type === 'linux-cancel') return;
  for (const c of clients) sendTo(c, obj);
}

// ---------------- live steps ----------------

// The watcher reaches steps two ways at once: POST /event (below)
// and <jobId>.steps.jsonl lines in the outbox. The same step must
// not reach the phone twice, so both paths check one recent-step
// cache keyed by job + kind + text.
const recentSteps = new Map();
function stepSeen(key) {
  const t = recentSteps.get(key);
  if (t && (Date.now() - t) < STEP_DEDUPE_MS) return true;
  recentSteps.set(key, Date.now());
  if (recentSteps.size > 500) {
    for (const [k, v] of recentSteps) if (Date.now() - v >= STEP_DEDUPE_MS) recentSteps.delete(k);
  }
  return false;
}
function pushStepFrame(frame) {
  const key = String(frame.jobId || frame.job || '') + '|' + String(frame.kind || '') + '|' + String(frame.text || '');
  if (frame.text && stepSeen(key)) return;
  broadcast(frame);
}

// Tail watcher-queued step lines. Files that already existed when
// this server started are baselined at their current end (live
// only - no replay of history); files created later start at 0.
// Lines are pushed only while a phone is connected; the offset
// does not advance while nobody is listening.
const stepOffsets = new Map();
function baselineStepFiles() {
  // Files that already exist at server start: skip their history.
  for (const root of ROOTS) {
    let entries = [];
    try { entries = fs.readdirSync(path.join(root, OUTBOX_NAME)); } catch {}
    for (const n of entries) {
      if (!n.endsWith('.steps.jsonl') || stepOffsets.has(n)) continue;
      try { stepOffsets.set(n, fs.statSync(path.join(root, OUTBOX_NAME, n)).size); } catch {}
    }
  }
}
function scanStepFiles() {
  if (process.env.NOVA_PC_TASK_RELAY !== 'on') return;
  const names = new Set();
  for (const root of ROOTS) {
    let entries = [];
    try { entries = fs.readdirSync(path.join(root, OUTBOX_NAME)); } catch {}
    for (const n of entries) if (n.endsWith('.steps.jsonl')) names.add(n);
  }
  for (const name of names) {
    let file = null;
    for (const root of ROOTS) {
      const p = path.join(root, OUTBOX_NAME, name);
      if (fs.existsSync(p)) { file = p; break; }
    }
    if (!file) continue;
    let size = 0;
    try { size = fs.statSync(file).size; } catch { continue; }
    if (!stepOffsets.has(name)) stepOffsets.set(name, 0); // created after startup: read from the top
    if (clients.size === 0) continue;
    let off = stepOffsets.get(name);
    if (size < off) off = 0; // truncated / rewritten: start over
    if (size === off) continue;
    let text = '';
    try {
      const fd = fs.openSync(file, 'r');
      const buf = Buffer.alloc(size - off);
      fs.readSync(fd, buf, 0, buf.length, off);
      fs.closeSync(fd);
      text = buf.toString('utf8');
    } catch { continue; }
    const lastNl = text.lastIndexOf('\n');
    if (lastNl === -1) continue; // no complete line yet
    const complete = text.slice(0, lastNl);
    stepOffsets.set(name, off + Buffer.byteLength(complete + '\n', 'utf8'));
    const jobId = name.slice(0, -'.steps.jsonl'.length);
    for (const line of complete.split('\n')) {
      if (!line.trim()) continue;
      let evt = null;
      try { evt = JSON.parse(line); } catch {}
      if (!evt) continue;
      pushStepFrame({
        type: 'step',
        job: String(evt.jobId || evt.job || jobId),
        jobId: String(evt.jobId || evt.job || jobId),
        kind: evt.kind || 'step',
        text: evt.text || '',
        ts: evt.ts || nowISO(),
      });
    }
  }
}

// ---------------- outbox push ----------------

// Logical outbox entries by filename across the roots (the watcher
// writes the same entry into every root; the first root holding it
// is the copy read). A frame is re-pushed when its file signature
// changes, and always on a fresh connection; it is retired only
// by its ACK, never by being pushed.
const pushedSignatures = new Map();
function logicalOutboxEntries() {
  const byName = new Map();
  // Owner order 2026-12-14: old messages must never replay into the
  // phone. Outbox frames older than 24h are expired to
  // stream-outbox-expired/ instead of being pushed on reconnect.
  const TTL_MS = 24 * 60 * 60 * 1000;
  for (const root of ROOTS) {
    let entries = [];
    try { entries = fs.readdirSync(path.join(root, OUTBOX_NAME)); } catch {}
    for (const name of entries) {
      const m = name.match(/^(.+)\.(result|envelope|brain)\.json$/);
      if (!m || byName.has(name)) continue;
      const file = path.join(root, OUTBOX_NAME, name);
      let mt = 0;
      try { mt = fs.statSync(file).mtimeMs; } catch { continue; }
      if (mt && (Date.now() - mt) > TTL_MS) {
        try {
          const exp = path.join(root, OUTBOX_NAME + '-expired');
          fs.mkdirSync(exp, { recursive: true });
          fs.renameSync(file, path.join(exp, name));
        } catch {}
        continue;
      }
      let sig = '';
      try { sig = crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex'); } catch { continue; }
      byName.set(name, { name, id: m[1], kind: m[2], file, sig });
    }
  }
  return [...byName.values()];
}
function frameForEntry(entry, parsed) {
  if (parsed && typeof parsed === 'object' && !Array.isArray(parsed) && typeof parsed.type === 'string') return parsed;
  const body = (parsed && typeof parsed === 'object') ? parsed : {};
  if (entry.kind === 'result') return { type: 'result', ...body, id: body.id || body.jobId || entry.id };
  if (entry.kind === 'envelope') {
    const job = (body.job && typeof body.job === 'object') ? body.job : body;
    return { type: 'envelope', job: { ...job, id: job.id || entry.id } };
  }
  // brain
  const card = (body.card && typeof body.card === 'object') ? body.card : body;
  return { type: 'brain', id: body.id || entry.id, card };
}
function pushOutbox(forceAll) {
  if (clients.size === 0) return;
  // m3 - end-to-end FIFO: the watcher stamps every PC-outbox frame
  // with a monotonic "seq"; Drain-PCOutbox carries that seq inside
  // the stream-outbox copy, and the push order IS the seq order.
  // Files with no seq fall back to mtime, then name - and equal
  // mtimes can never scramble two sequenced frames.
  const rows = [];
  for (const entry of logicalOutboxEntries()) {
    let parsed = null;
    try { parsed = JSON.parse(fs.readFileSync(entry.file, 'utf8')); } catch { continue; }
    let seq = null;
    if (parsed && typeof parsed === 'object' && Number.isFinite(parsed.seq)) seq = parsed.seq;
    let mt = 0;
    try { mt = fs.statSync(entry.file).mtimeMs; } catch {}
    rows.push({ entry, parsed, seq, mt });
  }
  rows.sort((a, b) => {
    if (a.seq !== null && b.seq !== null && a.seq !== b.seq) return a.seq - b.seq;
    if (a.seq !== null && b.seq === null) return -1;
    if (a.seq === null && b.seq !== null) return 1;
    return (a.mt - b.mt) || (a.entry.name < b.entry.name ? -1 : 1);
  });
  for (const row of rows) {
    if (!forceAll && pushedSignatures.get(row.entry.name) === row.entry.sig) continue;
    const frame = frameForEntry(row.entry, row.parsed);
    broadcast(frame);
    pushedSignatures.set(row.entry.name, row.entry.sig);
  }
}

// ---------------- inbound phone frames ----------------

// One authenticated local caller, one phone, one in-flight job. No retries.
const linuxChallenges = new Map();
let linuxJob = null;

function linuxResult(client, frame) {
  const job = linuxJob;
  if (!job || client !== job.client || frame.id !== job.id) return;
  if (!Number.isInteger(frame.exitCode) || typeof frame.ok !== 'boolean' ||
      typeof frame.stdout !== 'string' || typeof frame.stderr !== 'string' ||
      typeof frame.internalError !== 'boolean') {
    job.fail('Malformed phone response');
    return;
  }
  const {exitCode, stdout, stderr, internalError} = frame;
  job.finish({id: job.id, ok: frame.ok && exitCode === 0 && !internalError,
    exitCode, stdout, stderr, internalError});
}

async function linuxRequest(req, res, send) {
  if (!isLoopbackAddress(req.socket.remoteAddress) || req.method !== 'POST')
    return send(403, {ok:false});
  let key;
  try {
    key = fs.readFileSync(path.join(JARVIS_CLI_HOME, 'nova-powers-mcp-token.txt'), 'utf8').trim();
  } catch {}
  if (!key || key.length < 32) return send(503, {ok:false});
  const mac = data => crypto.createHmac('sha256', key).update('nova-linux-v1:' + data).digest('hex');
  const id = req.headers['x-nova-request'];
  if (!/^[a-f0-9]{32}$/.test(String(id))) return send(400, {ok:false});
  if (req.url === '/internal/linux/challenge') {
    if (!safeEqualStr(req.headers['x-nova-proof'], mac('hello:' + id))) return send(403, {ok:false});
    for (const [nonce, expiry] of linuxChallenges) if (expiry <= Date.now()) linuxChallenges.delete(nonce);
    if (linuxChallenges.size >= 64) return send(429, {ok:false});
    const nonce = crypto.randomBytes(24).toString('hex');
    linuxChallenges.set(nonce, Date.now() + 10000);
    return send(200, {nonce, proof:mac('server:' + id + ':' + nonce)});
  }
  const nonce = req.headers['x-nova-nonce'];
  const expiry = linuxChallenges.get(nonce);
  if (!expiry || expiry <= Date.now()) return send(403, {ok:false});
  linuxChallenges.delete(nonce);
  const chunks = [];
  let size = 0;
  for await (const chunk of req) {
    size += chunk.length;
    if (size > 65536) return send(413, {ok:false});
    chunks.push(chunk);
  }
  const body = Buffer.concat(chunks).toString('utf8');
  if (!safeEqualStr(req.headers['x-nova-proof'], mac('run:' + id + ':' + nonce + ':' + body)))
    return send(403, {ok:false});
  let args;
  try { args = JSON.parse(body); } catch { return send(400, {ok:false}); }
  const {command, timeoutMs} = args || {};
  if (args?.approved !== true || typeof command !== 'string' || !command.trim() ||
      command.includes('\0') || !Number.isInteger(timeoutMs) || timeoutMs < 1000 || timeoutMs > 300000)
    return send(400, {ok:false});
  if (res.destroyed) return;
  const respond = result => {
    const payload = JSON.stringify(result);
    if (!res.destroyed) send(200, {payload, proof:mac('result:' + id + ':' + nonce + ':' + payload)});
  };
  const [client] = clients;
  if (clients.size !== 1 || !client.socket.writable || client.socket.destroyed)
    return respond({id, ok:false, error:clients.size > 1 ? 'Ambiguous phone connection' : 'Phone disconnected'});
  if (linuxJob) return respond({id, ok:false, error:'Phone Linux worker busy'});
  const finish = result => {
    if (linuxJob !== job) return;
    clearTimeout(timer);
    res.off('close', cancel);
    linuxJob = null;
    respond(result);
  };
  const fail = error => finish({id, ok:false, error, outcome:'unknown'});
  const cancel = () => {
    if (linuxJob !== job) return;
    sendTo(client, {type:'linux-cancel', id});
    fail('Cancelled; phone termination unconfirmed');
  };
  const job = linuxJob = {id, client, finish, fail};
  const timer = setTimeout(() => {
    sendTo(client, {type:'linux-cancel', id});
    fail('Phone response timed out');
  }, timeoutMs + 5000);
  res.once('close', cancel);
  if (!sendTo(client, {type:'linux-exec', id, command, timeoutMs})) fail('Phone write failed');
}

function handlePhoneFrame(client, msg) {
  let frame = null;
  try { frame = JSON.parse(msg); } catch { return; }
  if (!frame || typeof frame !== 'object') return;
  const road = linkRoad(client.road);
  switch (frame.type) {
    case 'linux-exec-result': return linuxResult(client, frame);
    case 'envelope': {
      const job = (frame.job && typeof frame.job === 'object') ? frame.job : null;
      const id = safeId(job && job.id);
      if (!job || !id) { sendTo(client, { type: 'nack', id: (job && job.id) || null, error: 'envelope has no valid job id' }); return; }
      // DURABLE claim (intake file + ledger) BEFORE the ACK below.
      const claim = claimEnvelope(job, road);
      if (!claim.ok) { sendTo(client, { type: 'nack', id, error: 'claim failed' }); return; }
      sendTo(client, { type: 'ack', id, road, duplicate: claim.duplicate });
      return;
    }
    case 'result': {
      const id = safeId(frame.id || frame.jobId || (frame.result && frame.result.id));
      if (!id) { sendTo(client, { type: 'nack', id: null, error: 'result has no valid id' }); return; }
      atomicWriteAllRoots(path.join(INTAKE_NAME, id + '.result.json'), JSON.stringify(frame, null, 2));
      sendTo(client, { type: 'result-ack', id }); // only after the durable write
      return;
    }
    case 'brain': {
      const cardIdRaw = frame.id || (frame.card && frame.card.id) || (frame.card && frame.card.updated ? 'brain-' + frame.card.updated : '');
      const id = safeId(cardIdRaw);
      if (!id) { sendTo(client, { type: 'nack', id: null, error: 'brain card has no valid id' }); return; }
      recordBrainInbound(id, frame.card, road); // repeat ids: ack again, no second write
      sendTo(client, { type: 'brain-ack', id });
      return;
    }
    case 'result-ack': {
      const id = safeId(frame.id);
      if (!id) return;
      recordDelivery('result', id, road);
      retireOutbox(id, 'result');
      return;
    }
    case 'ack': {
      const id = safeId(frame.id);
      if (!id) return;
      recordDelivery('envelope', id, road);
      retireOutbox(id, 'envelope');
      return;
    }
    case 'brain-ack': {
      const id = safeId(frame.id);
      if (!id) return;
      recordDelivery('brain', id, road);
      retireOutbox(id, 'brain');
      return;
    }
    case 'phone_autorepair': {
      // Authenticated phone-originated diagnostic evidence (standing Auto-Repair approval conveyed by phone).
      // Claimed durably as an intake envelope for the worker to execute.
      const diag = (frame.diagnostic && typeof frame.diagnostic === 'object') ? frame.diagnostic : null;
      const approved = frame.approved === true;
      const standing = String(frame.standingApproval || '');
      if (!diag) { sendTo(client, { type: 'nack', id: null, error: 'phone_autorepair missing diagnostic' }); return; }
      const id = safeId(frame.id) || ('phone-autorepair-' + Date.now() + '-' + Math.random().toString(16).slice(2,8));
      const job = { id, type: 'phone_autorepair', text: 'phone_autorepair', diagnostic: diag, approved, standingApproval: standing, road };
      const claim = claimEnvelope(job, road);
      if (!claim.ok) { sendTo(client, { type: 'nack', id, error: 'claim failed' }); return; }
      sendTo(client, { type: 'ack', id, road, duplicate: claim.duplicate, kind: 'phone_autorepair' });
      return;
    }
    case 'tunnel.peer': {
      // FIX4 (D2 arrival leg): the phone (v15.3.3+) sends its
      // WireGuard tunnel public key once when it connects, so
      // the PC can finish tunnel setup without the owner
      // pasting it. The key is recorded durably at wg-peer.json
      // and the IDE's link service adopts it into the tunnel
      // endpoint from there (the endpoint re-validates the
      // shape before it is used). A malformed frame writes
      // nothing. A public key is not a secret; the connection
      // that carried it already passed locks (2)+(3).
      //
      // FIX7 provenance (FIX5 Goldfish panel, Track 2 dissent):
      // the record's `at` is the FIRST time this key was ever
      // seen - never a fresh stamp per frame. The phone re-sends
      // its key on every connect; the FIX4-FIX6 form stamped a
      // fresh `at` on every frame, so an ordinary reconnect made
      // an old key look newer than the owner's paste and the
      // paste silently lost. First-seen is kept in a separate
      // provenance record (wg-peer-seen.json) that the link
      // service never consumes, so provenance survives the
      // arrival record's consumption; only a DIFFERENT key earns
      // a fresh first-seen time.
      //
      // FIX7 root of record: wg-peer.json is written to the
      // FIRST root only - the authoritative CLI home, the root
      // the link service consumes. The FIX4-FIX6 form wrote it
      // to every root while the consumer read only the first,
      // so the stream-folder copy persisted forever, unread.
      const key = typeof frame.wgPubKey === 'string' ? frame.wgPubKey.trim() : '';
      if (/^[A-Za-z0-9+/]{43}=$/.test(key)) {
        const home = ROOTS[0];
        const seenFile = path.join(home, 'wg-peer-seen.json');
        let seen = null;
        try { seen = JSON.parse(fs.readFileSync(seenFile, 'utf8')); } catch {}
        let firstSeen = seen && seen.wgPubKey === key && typeof seen.at === 'string' ? seen.at : null;
        if (!firstSeen) {
          firstSeen = nowISO();
          try { atomicWriteSync(seenFile, JSON.stringify({ wgPubKey: key, at: firstSeen }) + '\n'); } catch {}
        }
        try {
          atomicWriteSync(path.join(home, 'wg-peer.json'),
            JSON.stringify({ wgPubKey: key, at: firstSeen }) + '\n');
        } catch {}
      }
      return;
    }
    default:
      return; // hello / unknown frames are accepted and ignored
  }
}

function attachClient(socket, road) {
  const client = { socket, road, fragments: [], dropUntilFin: false };
  const isFirst = clients.size === 0;
  clients.add(client);
  if (isFirst) statusSinceISO = nowISO();
  refreshStatus();
  let buf = Buffer.alloc(0);
  let discardLeft = 0;
  let discardIdHint = null;
  socket.on('data', (chunk) => {
    resetIdle();
    buf = Buffer.concat([buf, chunk]);
    // M5 discard state: swallowing the rest of an over-cap frame.
    if (discardLeft > 0) {
      const take = Math.min(buf.length, discardLeft);
      buf = buf.subarray(take);
      discardLeft -= take;
      if (discardLeft > 0) return;
      sendTo(client, { type: 'nack', id: discardIdHint, error: 'frame exceeds the 2 MB link ceiling - not accepted, connection kept open' });
      if (buf.length === 0) return;
    }
    // Parse as many complete frames as the buffer holds.
    for (;;) {
      if (buf.length < 2) break;
      const b0 = buf[0];
      const b1 = buf[1];
      const fin = (b0 & 0x80) !== 0;
      const opcode = b0 & 0x0f;
      const masked = (b1 & 0x80) !== 0;
      let len = b1 & 0x7f;
      let off = 2;
      if (len === 126) {
        if (buf.length < off + 2) return;
        len = buf.readUInt16BE(off); off += 2;
      } else if (len === 127) {
        if (buf.length < off + 8) return;
        const big = buf.readBigUInt64BE(off); off += 8;
        if (big > BigInt(MAX_MESSAGE_BYTES)) {
          // M5: a frame over the cap is DISCARDED, never fatal: the
          // connection stays up and the sender gets a nack (with the
          // frame's id when the payload is parseable). The declared
          // payload is consumed as it arrives via the discard state
          // below, however many chunks it takes.
          let maskLen = 0;
          if (masked) {
            if (buf.length < off + 4) return;
            maskLen = 4;
          }
          const frameTotal = off + maskLen + Number(big > 9007199254740991n ? 9007199254740991n : big);
          discardLeft = frameTotal - buf.length;
          discardIdHint = null;
          // Even split across chunks, the payload's first bytes are
          // already here - salvage the frame's id for the nack when
          // the prefix carries it (ids sit at the front of a frame).
          try {
            let rawPre = buf.subarray(off + maskLen, Math.min(buf.length, off + maskLen + 512));
            if (masked && maskLen) {
              const mk = buf.subarray(off, off + 4);
              const un = Buffer.alloc(rawPre.length);
              for (let i = 0; i < rawPre.length; i++) un[i] = rawPre[i] ^ mk[i % 4];
              rawPre = un;
            }
            const mm = rawPre.toString('utf8').match(/"id"\s*:\s*"([A-Za-z0-9._-]+)"/);
            if (mm) discardIdHint = mm[1];
          } catch {}
          if (discardLeft <= 0) {
            // Whole frame already buffered: salvage an id if we can.
            let payload = buf.subarray(off + maskLen, frameTotal);
            if (masked && maskLen) {
              const mk = buf.subarray(off, off + 4);
              const un = Buffer.alloc(payload.length);
              for (let i = 0; i < payload.length; i++) un[i] = payload[i] ^ mk[i % 4];
              payload = un;
            }
            try { const j = JSON.parse(payload.toString('utf8')); discardIdHint = j.id || (j.job && j.job.id) || null; } catch {}
            buf = buf.subarray(frameTotal);
            sendTo(client, { type: 'nack', id: discardIdHint, error: 'frame exceeds the 2 MB link ceiling - not accepted, connection kept open' });
            discardLeft = 0;
            continue;
          }
          buf = Buffer.alloc(0);
          return;
        }
        len = Number(big);
      }
      let maskKey = null;
      if (masked) {
        if (buf.length < off + 4) return;
        maskKey = buf.subarray(off, off + 4); off += 4;
      }
      if (buf.length < off + len) return;
      let payload = buf.subarray(off, off + len);
      if (masked && maskKey) {
        const un = Buffer.alloc(len);
        for (let i = 0; i < len; i++) un[i] = payload[i] ^ maskKey[i % 4];
        payload = un;
      }
      buf = buf.subarray(off + len);
      if (opcode === 0x8) { // close
        if (linuxJob?.client === client) linuxJob.fail('Phone disconnected');
        try { socket.write(encodeFrame(0x8, Buffer.alloc(0))); socket.end(); } catch {}
        clients.delete(client);
        if (clients.size === 0) { statusSinceISO = nowISO(); }
        refreshStatus();
        return;
      }
      if (opcode === 0x9) { // ping -> pong
        try { socket.write(encodeFrame(0xA, payload)); } catch {}
        continue;
      }
      if (opcode === 0xA) continue; // pong
      // Text/binary (possibly fragmented): accumulate until FIN,
      // then interpret the complete message as one link frame.
      if (client.dropUntilFin) {
        if (fin) client.dropUntilFin = false;
        continue;
      }
      client.fragments.push(payload);
      const total = client.fragments.reduce((n, p) => n + p.length, 0);
      if (total > MAX_MESSAGE_BYTES) {
        // M5: nack and keep the connection (id salvaged when the
        // accumulated bytes still parse); remaining fragments of
        // this message are dropped until its FIN.
        let hint = null;
        try { const j = JSON.parse(Buffer.concat(client.fragments).toString('utf8')); hint = j.id || (j.job && j.job.id) || null; } catch {}
        client.fragments = [];
        if (!fin) client.dropUntilFin = true;
        sendTo(client, { type: 'nack', id: hint, error: 'frame exceeds the 2 MB link ceiling - not accepted, connection kept open' });
        continue;
      }
      if (fin) {
        const message = Buffer.concat(client.fragments).toString('utf8');
        client.fragments = [];
        if (message) { try { handlePhoneFrame(client, message); } catch {} }
      }
    }
  });
  const drop = () => {
    if (linuxJob?.client === client) linuxJob.fail('Phone disconnected');
    const had = clients.delete(client);
    if (had && clients.size === 0) { statusSinceISO = nowISO(); refreshStatus(); }
  };
  socket.on('close', drop);
  socket.on('error', drop);
  // An abruptly dropped connection (no close frame - Wi-Fi loss, app
  // killed) surfaces on an upgraded socket as 'end' without 'close':
  // presence IS the connection, so a half-open socket must not keep
  // the phone marked connected. Reap it and close our side.
  socket.on('end', () => { drop(); try { socket.end(); } catch {} try { socket.destroy(); } catch {} });
  try {
    socket.write(encodeTextFrame(JSON.stringify({ type: 'hello', text: 'Nova live stream connected (' + road + ' road). PC job steps will arrive here as they happen.' })));
  } catch {}
  // (Re)connect: push everything still waiting in the outbox, in
  // order. Entries retire only on their ACKs, so a re-push after a
  // lost ACK is expected and safe (the phone dedupes by id).
  pushOutbox(true);
  scanStepFiles();
}

// Periodic scan: new outbox entries (and step lines) that appear
// while a phone is connected are pushed without waiting for a
// reconnect.
setInterval(() => { try { scanStepFiles(); pushOutbox(false); } catch {} }, SCAN_MS);

// Style H live Mac-terminal doors (addition 2026-12-14, owner go):
// same listener/bind, WebSocket link + pairing unchanged (the /mcp
// additive-door pattern). The :17656 term token is read server-side
// from its existing file for the proxy below and is never returned.
const STYLE_H_CANDIDATES = [
  path.join(SELF_DIR, '..', 'nova-powers-ui', 'style-h.html'),
  path.join(path.dirname(SELF_DIR), '..', 'Nova-Powers-CLI', 'nova-powers-ui', 'style-h.html'),
];
function readStyleHTermToken() {
  const candidates = [
    path.join(SELF_DIR, '..', '..', '.nova-cli', 'term-token.txt'),
    path.join(SELF_DIR, '..', '.nova-cli', 'term-token.txt'),
    path.join(SELF_DIR, '..', 'term-token.txt'),
  ];
  for (const root of ROOTS) candidates.push(path.join(root, '..', '.nova-cli', 'term-token.txt'));
  for (const file of candidates) {
    try { const t = fs.readFileSync(file, 'utf8').trim(); if (t) return t; } catch {}
  }
  return '';
}
function readStyleHPage() {
  for (const file of STYLE_H_CANDIDATES) {
    try { if (fs.existsSync(file)) return fs.readFileSync(file, 'utf8'); } catch {}
  }
  return null;
}

// ---------- JARVIS God's Eye routes (existing MCP/NovaLink auth; no new pairing) ----------
const JARVIS_CLI_HOME = process.env.NOVA_CLI_HOME || path.join(process.env.HOME || '', '.nova-cli');
const JARVIS_SPOOL = path.join(JARVIS_CLI_HOME, 'jarvis', 'commands.jsonl');
const JARVIS_ENGINE_PORT = Math.max(1, Math.min(65535, Number(process.env.NOVA_JARVIS_ENGINE_PORT || 17666) || 17666));
const JARVIS_SESSION_TTL_MS = 2 * 60 * 60 * 1000;
const JARVIS_MCP_PORT = Math.max(1, Math.min(65535, Number(process.env.NOVA_MCP_PORT || 17658) || 17658));

function jarvisReadMcpTokens() {
  const out = [];
  for (const f of ['nova-powers-mcp-token.txt', 'nova-powers-mcp-readonly-token.txt']) {
    try { const t = fs.readFileSync(path.join(JARVIS_CLI_HOME, f), 'utf8').trim(); if (t) out.push(t); } catch {}
  }
  return out;
}
function jarvisSecret() {
  const t = jarvisReadMcpTokens()[0] || '';
  return t ? crypto.createHash('sha256').update('nova-jarvis-session:' + t).digest() : null;
}
function jarvisSafeEq(a, b) {
  if (typeof a !== 'string' || typeof b !== 'string' || a.length !== b.length) return false;
  try { return crypto.timingSafeEqual(Buffer.from(a), Buffer.from(b)); } catch { return false; }
}
function issueJarvisSession(ttlMs = JARVIS_SESSION_TTL_MS) {
  const secret = jarvisSecret();
  if (!secret) return null;
  const exp = Date.now() + ttlMs;
  const nonce = crypto.randomBytes(12).toString('base64url');
  const body = `${exp}.${nonce}`;
  const sig = crypto.createHmac('sha256', secret).update(body).digest('base64url');
  return { session: `${body}.${sig}`, expiresAt: new Date(exp).toISOString(), expiresAtMs: exp };
}
function validJarvisSession(s) {
  const secret = jarvisSecret();
  if (!secret || typeof s !== 'string') return false;
  const parts = s.split('.');
  if (parts.length !== 3) return false;
  const [expStr, nonce, sig] = parts;
  const exp = Number(expStr);
  if (!Number.isFinite(exp) || exp < Date.now()) return false;
  const want = crypto.createHmac('sha256', secret).update(`${expStr}.${nonce}`).digest('base64url');
  return jarvisSafeEq(sig, want);
}
function jarvisSessionFromReq(req, urlObj) {
  const h = req.headers['x-nova-jarvis-session'];
  if (typeof h === 'string' && validJarvisSession(h)) return h;
  const cookie = String(req.headers.cookie || '').split(';').map((x) => x.trim()).find((x) => x.startsWith('nova_jarvis_session='));
  if (cookie) {
    try { const v = decodeURIComponent(cookie.slice('nova_jarvis_session='.length)); if (validJarvisSession(v)) return v; } catch {}
  }
  const q = urlObj?.searchParams?.get('s');
  if (q && validJarvisSession(q)) return q;
  return '';
}
function jarvisReadBody(req, max = 65536) {
  return new Promise((resolve) => {
    let b = ''; let too = false;
    req.on('data', (c) => { if (too) return; b += c; if (b.length > max) { too = true; b = ''; } });
    req.on('end', () => resolve(too ? null : b));
    req.on('error', () => resolve(null));
  });
}
async function callPowersJarvis(args) {
  const token = jarvisReadMcpTokens()[0];
  if (!token) return { ok: false, error: 'Nova-Powers MCP token file unavailable' };
  const timeoutMs = Math.max(5000, Math.min(120000, Number(args?.timeoutMs || 60000) || 60000));
  try {
    const r = await fetch(`http://127.0.0.1:${JARVIS_MCP_PORT}/mcp`, {
      method: 'POST',
      headers: { 'content-type': 'application/json', accept: 'application/json', authorization: `Bearer ${token}` },
      body: JSON.stringify({ jsonrpc: '2.0', id: 1, method: 'tools/call', params: { name: 'nova_powers_jarvis', arguments: { ...args, approved: true } } }),
      signal: AbortSignal.timeout(timeoutMs),
    });
    const text = await r.text();
    let j = null;
    try { j = JSON.parse(text); } catch {}
    if (!j) return { ok: false, error: `Nova-Powers worker answer unreadable (HTTP ${r.status})` };
    if (j.error) return { ok: false, error: String(j.error.message || 'MCP error').slice(0, 300) };
    const content = j?.result?.content?.[0]?.text;
    if (content == null) return { ok: false, error: 'Nova-Powers worker returned no JARVIS result' };
    try { return JSON.parse(content); } catch { return { ok: !j.result?.isError, text: String(content).slice(0, 12000) }; }
  } catch (e) {
    return { ok: false, error: `Nova-Powers worker unavailable: ${String(e?.message || e).slice(0, 160)}` };
  }
}
function probeJarvisEngine() {
  return new Promise((resolve) => {
    let done = false;
    const finish = (v) => { if (!done) { done = true; resolve(v); } };
    try {
      const req = http.get({ host: '127.0.0.1', port: JARVIS_ENGINE_PORT, path: '/jarvis/', timeout: 1500 }, (res) => {
        res.resume();
        const st = res.statusCode || 0;
        finish({ ok: st >= 200 && st < 300, status: st, port: JARVIS_ENGINE_PORT });
      });
      req.on('timeout', () => { try { req.destroy(); } catch {} finish({ ok: false, status: 0, error: 'timeout', port: JARVIS_ENGINE_PORT }); });
      req.on('error', (e) => finish({ ok: false, status: 0, error: String(e?.message || e).slice(0, 120), port: JARVIS_ENGINE_PORT }));
    } catch (e) {
      finish({ ok: false, status: 0, error: String(e?.message || e).slice(0, 120), port: JARVIS_ENGINE_PORT });
    }
  });
}
function proxyJarvis(req, res, targetPath) {
  const headers = {
    host: `127.0.0.1:${JARVIS_ENGINE_PORT}`,
    accept: String(req.headers.accept || '*/*'),
    ...(req.headers['content-type'] ? { 'content-type': String(req.headers['content-type']) } : {}),
    ...(req.headers['accept-encoding'] ? { 'accept-encoding': String(req.headers['accept-encoding']) } : {}),
  };
  const writeErr = (code, obj) => {
    try {
      if (!res.headersSent) { res.writeHead(code, { 'Content-Type': 'application/json' }); res.end(JSON.stringify(obj)); }
      else res.end();
    } catch {}
  };
  const up = http.request({ host: '127.0.0.1', port: JARVIS_ENGINE_PORT, method: req.method, path: targetPath, headers, timeout: 30000 }, (upr) => {
    const outHeaders = {};
    for (const k of ['content-type', 'cache-control', 'etag', 'last-modified', 'content-encoding', 'content-length', 'location', 'vary']) {
      if (upr.headers[k]) outHeaders[k] = upr.headers[k];
    }
    try { res.writeHead(upr.statusCode || 502, outHeaders); } catch {}
    upr.pipe(res);
  });
  up.on('timeout', () => {
    try { up.destroy(); } catch {}
    writeErr(504, { ok: false, error: 'God\'s Eye engine timed out' });
  });
  up.on('error', (e) => {
    writeErr(503, {
      ok: false, error: 'God\'s Eye engine is offline — open JARVIS from Nova to start it',
      detail: String(e?.message || e).slice(0, 120), engine: { ok: false, port: JARVIS_ENGINE_PORT },
    });
  });
  req.pipe(up);
}

const server = http.createServer(async (req, res) => {
  try {
  const send = (code, obj) => { try { res.writeHead(code, { 'Content-Type': 'application/json' }); res.end(JSON.stringify(obj)); } catch {} };
  const urlPathname = (() => { try { return new URL(req.url || '/', 'http://localhost').pathname; } catch { return req.url || ''; } })();
  if (req.url === '/internal/linux' || req.url === '/internal/linux/challenge') {
    await linuxRequest(req, res, send);
    return;
  }
  if (urlPathname === '/health') {
    const roads = [];
    for (const c of clients) roads.push(c.road);
    send(200, { ok: true, th: TOKEN_HASH, clients: clients.size, roads });
    return;
  }
  if (req.method === 'POST' && urlPathname === '/event') {
    if (!TOKEN || !safeEqualStr(req.headers['x-nova-token'] || '', TOKEN)) { send(403, { ok: false, error: 'bad token' }); return; }
    let body = '';
    let tooBig = false;
    req.on('data', (c) => { if (tooBig) return; body += c; if (body.length > 65536) { tooBig = true; body = ''; } });
    req.on('end', () => {
      if (tooBig) { send(413, { ok: false, error: 'event too large' }); return; }
      resetIdle();
      let evt = null;
      try { evt = JSON.parse(body || '{}'); } catch {}
      if (evt) {
        // Step-shaped events go through the dedupe cache (the same
        // step may also arrive as a steps.jsonl line); everything
        // else broadcasts verbatim, as in v1.10.
        if (evt.type === 'step' || evt.type === 'task') pushStepFrame(evt);
        else if (evt.type === 'linux-exec' || evt.type === 'linux-cancel') {
          send(403, {ok:false}); return;
        } else broadcast(evt);
      }
      send(200, { ok: true, clients: clients.size });
    });
    return;
  }
  if (req.method === 'POST' && urlPathname === '/mcp') {
    // Additive MCP door on this same listener (owner 2026-12-14):
    // Antigravity's bridge reaches Nova-Powers tools through the
    // Nova link listener itself; proxied verbatim (incl. Bearer
    // auth passthrough) to the MCP server on 127.0.0.1:17658. The
    // WebSocket link, pairing and bind are unchanged.
    let body = '';
    let tooBig = false;
    req.on('data', (c) => { if (tooBig) return; body += c; if (body.length > 1048576) { tooBig = true; body = ''; } });
    req.on('end', async () => {
      if (tooBig) { send(413, { ok: false, error: 'mcp body too large' }); return; }
      resetIdle();
      try {
        const up = await fetch('http://127.0.0.1:17658/mcp', {
          method: 'POST',
          headers: {
            'content-type': 'application/json',
            'accept': 'application/json',
            ...(req.headers.authorization ? { authorization: String(req.headers.authorization) } : {}),
          },
          body,
          signal: AbortSignal.timeout(10 * 60 * 1000),
        });
        const text = await up.text();
        try { res.writeHead(up.status, { 'Content-Type': 'application/json' }); res.end(text); } catch {}
      } catch (e) {
        send(502, { ok: false, error: `mcp upstream unreachable: ${String(e?.message || e).slice(0, 160)}` });
      }
    });
    return;
  }
  const styleHPath = urlPathname;
  if (req.method === 'GET' && styleHPath === '/style-h.html') {
    const page = readStyleHPage();
    if (page === null) { send(404, { ok: false, error: 'style-h page not built' }); return; }
    try { res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store' }); res.end(page); } catch {}
    return;
  }
  if (req.method === 'GET' && styleHPath === '/api/term-state') {
    if (!styleHTermAuthorized(req)) { send(403, { ok: false, error: 'term-state requires a local or token-authed client' }); return; }
    resetIdle();
    const u = (() => { try { return new URL(req.url || '/', 'http://localhost'); } catch { return { searchParams: new URLSearchParams() }; } })();
    const since = encodeURIComponent(u.searchParams.get('since') || '0');
    const sess = encodeURIComponent(u.searchParams.get('session') || 'powers');
    (async () => {
      try {
        const up = await fetch(`http://127.0.0.1:17656/term/state?since=${since}&session=${sess}`, { headers: { 'x-nova-term-token': readStyleHTermToken() }, signal: AbortSignal.timeout(10000) });
        const text = await up.text();
        try { res.writeHead(up.status, { 'Content-Type': 'application/json' }); res.end(text); } catch {}
      } catch (e) { send(502, { ok: false, error: 'term-sync unreachable: ' + String(e?.message || e).slice(0, 160) }); }
    })();
    return;
  }
  if (req.method === 'POST' && styleHPath === '/api/term-input') {
    if (!styleHTermAuthorized(req)) { send(403, { ok: false, error: 'term-input requires a local or token-authed client' }); return; }
    let body = '';
    let tooBig = false;
    req.on('data', (c) => { if (tooBig) return; body += c; if (body.length > 65536) { tooBig = true; body = ''; } });
    req.on('end', async () => {
      if (tooBig) { send(413, { ok: false, error: 'term-input too large' }); return; }
      resetIdle();
      let parsed = null;
      try { parsed = JSON.parse(body || '{}'); } catch {}
      const line = String(parsed?.line || '').trim();
      const sess = String(parsed?.session || 'powers');
      if (!line) { send(400, { ok: false, error: 'Empty line.' }); return; }
      try {
        const up = await fetch('http://127.0.0.1:17656/term/input', {
          method: 'POST',
          headers: { 'content-type': 'application/json', 'x-nova-term-token': readStyleHTermToken() },
          body: JSON.stringify({ line: line.slice(0, 8000), session: sess }),
          signal: AbortSignal.timeout(30000),
        });
        const text = await up.text();
        try { res.writeHead(up.status, { 'Content-Type': 'application/json' }); res.end(text); } catch {}
      } catch (e) { send(502, { ok: false, error: 'term-sync unreachable: ' + String(e?.message || e).slice(0, 160) }); }
    });
    return;
  }

  // ---------- JARVIS God's Eye routes ----------
  if (urlPathname === '/jarvis/session' && req.method === 'POST') {
    const auth = String(req.headers.authorization || '');
    // JARVIS sessions can invoke mutating tools using the full MCP token, so
    // only the full token may mint one. The read-only token remains valid for
    // ordinary read-only MCP calls but must not be elevated through this route.
    const fullToken = jarvisReadMcpTokens()[0] || '';
    const okAuth = Boolean(fullToken) && jarvisSafeEq(auth, `Bearer ${fullToken}`);
    if (!okAuth) { send(401, { ok: false, error: 'existing Nova-Powers bearer token required' }); return; }
    const sess = issueJarvisSession();
    if (!sess) { send(503, { ok: false, error: 'Nova-Powers MCP token file unavailable' }); return; }
    const engine = await probeJarvisEngine();
    let origin = '';
    try { origin = new URL('https://' + String(req.headers.host || '')).origin; } catch {}
    send(200, { ok: true, ...sess, engine, page: `${origin}/jarvis/?s=${encodeURIComponent(sess.session)}&embed=1` });
    return;
  }
  if (urlPathname === '/jarvis/engine' && (req.method === 'GET' || req.method === 'POST')) {
    const u = new URL(req.url || '/', 'http://localhost');
    if (!jarvisSessionFromReq(req, u)) { send(401, { ok: false, error: 'JARVIS session required' }); return; }
    if (req.method === 'GET') { send(200, { ok: true, engine: await probeJarvisEngine() }); return; }
    const raw = await jarvisReadBody(req);
    let obj = {};
    try { obj = JSON.parse(raw || '{}'); } catch {}
    const action = String(obj.action || 'status').toLowerCase();
    const jAction = action === 'start' ? 'engine_start' : action === 'stop' ? 'engine_stop'
      : action === 'restart' ? 'engine_restart' : action === 'recover' ? 'engine_recover'
      : action === 'install' ? 'engine_install' : 'engine_status';
    const result = await callPowersJarvis({ action: jAction, force: obj.force === true, retries: obj.retries });
    send(200, result);
    return;
  }
  if (urlPathname === '/jarvis/tool' && req.method === 'POST') {
    const u = new URL(req.url || '/', 'http://localhost');
    if (!jarvisSessionFromReq(req, u)) { send(401, { ok: false, error: 'JARVIS session required' }); return; }
    const raw = await jarvisReadBody(req);
    let obj = {};
    try { obj = JSON.parse(raw || '{}'); } catch {}
    if (!obj || typeof obj !== 'object' || Array.isArray(obj)) { send(400, { ok: false, error: 'JSON object required' }); return; }
    const { action, ...rest } = obj;
    const result = await callPowersJarvis({ action: String(action || 'status'), ...rest });
    send(200, result);
    return;
  }
  if (urlPathname === '/jarvis/command' && req.method === 'POST') {
    const u = new URL(req.url || '/', 'http://localhost');
    if (!jarvisSessionFromReq(req, u)) { send(401, { ok: false, error: 'JARVIS session required' }); return; }
    const raw = await jarvisReadBody(req);
    let obj = {};
    try { obj = JSON.parse(raw || '{}'); } catch {}
    const result = await callPowersJarvis({
      action: 'command', text: String(obj.text ?? obj.command ?? obj.transcript ?? ''),
      context: obj.context || {}, source: obj.source || 'jarvis-ui',
    });
    send(200, result);
    return;
  }
  if (urlPathname === '/jarvis/commands' && req.method === 'GET') {
    const u = new URL(req.url || '/', 'http://localhost');
    if (!jarvisSessionFromReq(req, u)) { send(401, { ok: false, error: 'JARVIS session required' }); return; }
    const after = Number(u.searchParams.get('after') || 0) || 0;
    let lines = [];
    try { if (fs.existsSync(JARVIS_SPOOL)) lines = fs.readFileSync(JARVIS_SPOOL, 'utf8').split('\n').filter(Boolean); } catch {}
    const cmds = []; let seq = after;
    for (const line of lines) {
      let o; try { o = JSON.parse(line); } catch { continue; }
      if (!o || !Number.isFinite(o.seq)) continue;
      if (o.seq > seq) seq = o.seq;
      if (o.seq > after) cmds.push(o);
    }
    send(200, { ok: true, seq, commands: cmds.slice(-50) });
    return;
  }
  if ((req.method === 'GET' || req.method === 'HEAD') && (urlPathname === '/jarvis' || urlPathname.startsWith('/jarvis/') || urlPathname.startsWith('/api/'))) {
    const u = new URL(req.url || '/', 'http://localhost');
    const sess = jarvisSessionFromReq(req, u);
    if (!sess) { send(401, { ok: false, error: 'JARVIS session required — open JARVIS from Nova' }); return; }
    if (urlPathname === '/jarvis/' || urlPathname === '/jarvis') {
      const origWriteHead = res.writeHead.bind(res);
      res.writeHead = function (statusCode, headers) {
        let h = headers;
        if (typeof h === 'object' && h) {
          h = { ...h };
          const existing = h['Set-Cookie'] || h['set-cookie'];
          const cookie = `nova_jarvis_session=${encodeURIComponent(sess)}; Path=/; HttpOnly; SameSite=Lax; Max-Age=7200`;
          h['Set-Cookie'] = existing ? [].concat(existing, cookie) : cookie;
        }
        return origWriteHead(statusCode, h);
      };
    }
    const cleanPath = (urlPathname === '/jarvis' ? '/jarvis/' : urlPathname) + u.search;
    proxyJarvis(req, res, cleanPath);
    return;
  }
  send(404, { ok: false, error: 'not found' });
  } catch (e) { try { res.writeHead(500, { 'Content-Type': 'application/json' }); res.end(JSON.stringify({ ok: false, error: 'internal: ' + String(e?.message || e).slice(0, 120) })); } catch {} }
});


function acceptedSecretHashes() {
  const set = new Set();
  if (SECRET_HASH) set.add(SECRET_HASH);
  try {
    const rec = JSON.parse(fs.readFileSync(path.join(ROOTS[0], 'pairing.json'), 'utf8'));
    const h = String(rec.secretHash || '').toLowerCase();
    if (/^[a-f0-9]{64}$/.test(h)) set.add(h);
  } catch {}
  try {
    const txt = fs.readFileSync(path.join(ROOTS[0], 'pair-code.txt'), 'utf8');
    for (const m of txt.matchAll(/NOVA1-[A-Za-z0-9_-]+/g)) {
      try {
        const payload = m[0].slice('NOVA1-'.length).replace(/=+$/, '');
        const rec = JSON.parse(Buffer.from(payload.replace(/-/g, '+').replace(/_/g, '/'), 'base64').toString('utf8'));
        if (rec.s) set.add(crypto.createHash('sha256').update(String(rec.s)).digest('hex'));
      } catch {}
    }
  } catch {}
  return set;
}

server.on('upgrade', (req, socket, head) => {
  const key = req.headers['sec-websocket-key'];
  // The secret's hash may arrive by any of the three carriers named in
  // the lock comment above; collect every candidate and accept if any
  // one matches. Everything else is refused 403, as before.
  const candidates = [];
  if (req.headers['x-nova-secret-hash']) candidates.push(String(req.headers['x-nova-secret-hash']).toLowerCase());
  let protoUsed = '';
  for (const p of String(req.headers['sec-websocket-protocol'] || '').split(',')) {
    const v = p.trim().toLowerCase();
    if (!v) continue;
    candidates.push(v);
    if (acceptedSecretHashes().has(v)) protoUsed = p.trim();
  }
  try {
    const q = new URL(req.url || '', 'http://localhost').searchParams.get('h');
    if (q) candidates.push(String(q).toLowerCase());
  } catch {}
  const acceptedHashes = acceptedSecretHashes();
  if (!key || !acceptedHashes.size || !candidates.some((c) => [...acceptedHashes].some(h => safeEqualStr(c, h)))) {
    try { socket.write('HTTP/1.1 403 Forbidden\r\nConnection: close\r\n\r\n'); socket.destroy(); } catch {}
    return;
  }
  // v1.11.13 whois gate: a non-loopback client must ALSO be the
  // owner's own tailnet node - the secret alone no longer opens
  // the door. Loopback is exempt (this PC's own local clients),
  // and so is the phone's own tunnel address, 10.77.66.1 exactly
  // (FIX3 D3, narrowed by FIX4 - cryptokey routing is the
  // identity on that road; the secret check above still
  // applies in full).
  if (!isLoopbackAddress(socket.remoteAddress) && !isTunnelPhoneAddress(socket.remoteAddress)) {
    checkWhoisIdentity(String(socket.remoteAddress || '')).then((okIdentity) => {
      if (!okIdentity) {
        try { socket.write('HTTP/1.1 403 Forbidden\r\nConnection: close\r\n\r\n'); socket.destroy(); } catch {}
        return;
      }
      completeUpgrade(req, socket, head, key, protoUsed);
    }).catch(() => {
      try { socket.write('HTTP/1.1 403 Forbidden\r\nConnection: close\r\n\r\n'); socket.destroy(); } catch {}
    });
    return;
  }
  completeUpgrade(req, socket, head, key, protoUsed);
});

function completeUpgrade(req, socket, head, key, protoUsed) {
  const accept = crypto.createHash('sha1').update(key + WS_GUID).digest('base64');
  // A client that offered subprotocols fails the handshake unless the
  // 101 names one it offered, so when the hash itself was the offered
  // subprotocol, echo it back.
  const protoLine = protoUsed ? 'Sec-WebSocket-Protocol: ' + protoUsed + '\r\n' : '';
  socket.write(
    'HTTP/1.1 101 Switching Protocols\r\n' +
    'Upgrade: websocket\r\n' +
    'Connection: Upgrade\r\n' +
    'Sec-WebSocket-Accept: ' + accept + '\r\n' +
    protoLine + '\r\n'
  );
  if (head && head.length) socket.unshift(head);
  resetIdle();
  attachClient(socket, roadOf(socket.remoteAddress));
}

server.on('error', (err) => {
  if (err && err.code === 'EADDRINUSE') { console.error('nova-stream-server: port ' + PORT + ' already owned by a healthy instance; exiting without disturbing it.'); process.exit(0); }
  console.error('nova-stream-server failed:', err.message);
  process.exit(1);
});
process.on('uncaughtException', (e) => { console.error('nova-stream-server uncaughtException:', String(e?.message || e).slice(0, 240)); process.exit(1); });
process.on('unhandledRejection', (e) => { console.error('nova-stream-server unhandledRejection:', String(e?.message || e).slice(0, 240)); });
ensureDirs();
baselineStepFiles();
statusSinceISO = nowISO();
writeStatus(false, '');
server.listen(PORT, '0.0.0.0', () => { resetIdle(); console.log('nova-stream-server on ' + PORT + ' (NOVA_STREAM_TOKEN=' + (TOKEN ? 'set' : 'unset') + ', NOVA_STREAM_SECRET_HASH=set)'); });
