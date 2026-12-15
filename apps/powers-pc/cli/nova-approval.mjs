/**
 * Approval fast lane (vision item 5).
 * One-tap approval for consequential actions WITHOUT weakening the gate:
 *  - The owner taps ONE approve button in chat (or runs /approve <code>).
 *  - A short code binds to the EXACT action signature + a 60s expiry.
 *  - Single-use: consumed on first approved execution.
 *  - Never auto-approves: no code = no execution (approval still required).
 * Pure + testable. The server/UI renders the big approve button; this
 * module mints/verifies/consumes the code.
 */
import { createHmac, randomBytes } from 'node:crypto';
import { actionSignature } from './nova-recovery.mjs';

const TTL_MS = 60_000;
const store = new Map(); // code -> { sig, expiresAt, used }

function hmac(secret, data) {
  return createHmac('sha256', secret).update(data).digest('hex').slice(0, 12);
}

export function mintApproval(act = {}, secret = process.env.NOVA_APPROVAL_SECRET || 'nova-local') {
  const sig = actionSignature(act);
  const nonce = randomBytes(4).toString('hex');
  const expiresAt = Date.now() + TTL_MS;
  const code = hmac(secret, `${sig}|${nonce}|${expiresAt}`);
  store.set(code, { sig, expiresAt, used: false, tool: String(act.tool || 'unknown') });
  return { code, expiresAt, ttlSec: TTL_MS / 1000, sig };
}

export function verifyApproval(act = {}, code = '', secret = process.env.NOVA_APPROVAL_SECRET || 'nova-local') {
  if (!code) return { ok: false, reason: 'no-code' };
  const entry = store.get(code);
  if (!entry) return { ok: false, reason: 'unknown-code' };
  if (entry.used) return { ok: false, reason: 'already-used' };
  if (Date.now() > entry.expiresAt) { store.delete(code); return { ok: false, reason: 'expired' }; }
  const sig = actionSignature(act);
  if (sig !== entry.sig) return { ok: false, reason: 'signature-mismatch' };
  return { ok: true };
}

export function consumeApproval(act = {}, code = '') {
  const v = verifyApproval(act, code);
  if (!v.ok) return v;
  store.get(code).used = true;
  return { ok: true, consumed: true };
}

export function approvalCard(act = {}, secret) {
  const m = mintApproval(act, secret);
  return {
    kind: 'approval-fastlane',
    tool: String(act.tool || 'unknown'),
    code: m.code,
    expiresInSec: m.ttlSec,
    prompt: `Tap approve within ${m.ttlSec}s to run EXACTLY this action once: ${m.sig}`,
    action: 'approve',
  };
}

// Self-test: node nova-approval.mjs
if (import.meta.url === `file://${process.argv[1]}`) {
  const act = { tool: 'run_command', cmd: 'echo hi' };
  const card = approvalCard(act);
  console.log('card:', JSON.stringify(card));
  console.log('verify ok:', verifyApproval(act, card.code).ok === true);
  console.log('wrong action blocked:', verifyApproval({ tool: 'run_command', cmd: 'rm -rf /' }, card.code).ok === false);
  console.log('consume ok:', consumeApproval(act, card.code).ok === true);
  console.log('reuse blocked:', consumeApproval(act, card.code).ok === false);
  console.log('no-code blocked:', verifyApproval(act, '').ok === false);
}
