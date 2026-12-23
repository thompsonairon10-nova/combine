#!/usr/bin/env node
/**
 * NOVA-REVERSE-ENGINE · Evidence Contract and State Machine
 *
 * Every analysis result carries a structured evidence record with a
 * deterministic state machine. States:
 *   PENDING → RUNNING → PASS | FAIL | BLOCKED | UNSUPPORTED | CANCELLED → VERIFY
 *
 * Secrets are redacted from all evidence before storage or return.
 */
import { createHash } from 'node:crypto';

// Redaction rules: [pattern, replacement] (consistent with nova-mind.mjs)
const SECRET_REDACTION_RULES = [
  [/(authorization\s*[:=]\s*(?:bearer|basic)\s+)[^\s"']+/gi, '$1[redacted]'],
  [/((?:api[_-]?key|access[_-]?token|auth[_-]?token|token|password|passwd|secret|client[_-]?secret)\s*[:=]\s*)[^\s"',}]+/gi, '$1[redacted]'],
  [/\b(?:sk|rk|pk)-[A-Za-z0-9_-]{8,}\b/g, '[redacted]'],
  [/\b(?:ghp|github_pat)_[A-Za-z0-9_]{8,}\b/g, '[redacted]'],
  [/\bBearer\s+[A-Za-z0-9._~+\-/]{8,}/g, 'Bearer [redacted]'],
  [/-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----.*?-----END \1-----?/gs, '[redacted private key]'],
];

export const EvidenceState = {
  PENDING: 'PENDING',
  RUNNING: 'RUNNING',
  PASS: 'PASS',
  FAIL: 'FAIL',
  BLOCKED: 'BLOCKED',
  UNSUPPORTED: 'UNSUPPORTED',
  CANCELLED: 'CANCELLED',
  VERIFY: 'VERIFY',
};

// Valid state transitions: from → [allowed to]
const VALID_TRANSITIONS = {
  [EvidenceState.PENDING]: [EvidenceState.RUNNING, EvidenceState.BLOCKED, EvidenceState.UNSUPPORTED],
  [EvidenceState.RUNNING]: [EvidenceState.PASS, EvidenceState.FAIL, EvidenceState.BLOCKED, EvidenceState.CANCELLED, EvidenceState.UNSUPPORTED],
  [EvidenceState.PASS]: [EvidenceState.VERIFY],
  [EvidenceState.FAIL]: [EvidenceState.VERIFY],
  [EvidenceState.BLOCKED]: [EvidenceState.VERIFY],
  [EvidenceState.UNSUPPORTED]: [EvidenceState.VERIFY],
  [EvidenceState.CANCELLED]: [EvidenceState.VERIFY],
  [EvidenceState.VERIFY]: [], // terminal
};

function redactSecrets(value) {
  if (typeof value === 'string') {
    let redacted = value;
    for (const [pattern, replacement] of SECRET_REDACTION_RULES) {
      redacted = redacted.replace(pattern, replacement);
    }
    return redacted;
  }
  if (Array.isArray(value)) return value.map(v => redactSecrets(v));
  if (value && typeof value === 'object') {
    const out = {};
    for (const [k, v] of Object.entries(value)) {
      const keyLower = String(k).toLowerCase();
      if (/key|token|secret|password|passwd|credential|authorization/.test(keyLower)) {
        out[k] = '[redacted]';
      } else {
        out[k] = redactSecrets(v);
      }
    }
    return out;
  }
  return value;
}

function sha256(data) {
  return createHash('sha256').update(data).digest('hex');
}

export function fingerprintFile(filePath, content) {
  return sha256(`${filePath}\0${content || ''}`);
}

export function createEvidence({ taskId, operation, backend, inputFingerprint } = {}) {
  if (!taskId) throw new Error('createEvidence requires taskId');
  if (!operation) throw new Error('createEvidence requires operation');
  if (!backend) throw new Error('createEvidence requires backend');
  if (!inputFingerprint) throw new Error('createEvidence requires inputFingerprint');

  const now = new Date().toISOString();
  return {
    taskId,
    operation,
    backend,
    backendVersion: null,
    inputFingerprint,
    state: EvidenceState.PENDING,
    exitCode: null,
    durationMs: 0,
    findings: null,
    evidenceRefs: [],
    confidence: 0,
    limitations: [],
    resourceUsage: null,
    errors: [],
    blockers: [],
    recommendedNextAction: null,
    createdAt: now,
    updatedAt: now,
  };
}

export function transitionState(evidence, newState, options = {}) {
  const current = evidence.state;
  const allowed = VALID_TRANSITIONS[current] || [];

  if (!allowed.includes(newState)) {
    throw new Error(
      `Invalid state transition: ${current} → ${newState}. Allowed from ${current}: [${allowed.join(', ')}]`
    );
  }

  evidence.state = newState;
  evidence.updatedAt = new Date().toISOString();

  if (options.exitCode !== undefined) evidence.exitCode = options.exitCode;
  if (options.durationMs !== undefined) evidence.durationMs = options.durationMs;
  if (options.findings !== undefined) evidence.findings = redactSecrets(options.findings);
  if (options.evidenceRefs !== undefined) evidence.evidenceRefs = options.evidenceRefs;
  if (options.confidence !== undefined) evidence.confidence = options.confidence;
  if (options.limitations !== undefined) evidence.limitations = options.limitations;
  if (options.resourceUsage !== undefined) evidence.resourceUsage = options.resourceUsage;
  if (options.errors !== undefined) evidence.errors = options.errors.map(e => String(e));
  if (options.blockers !== undefined) evidence.blockers = options.blockers.map(b => String(b));
  if (options.recommendedNextAction !== undefined) evidence.recommendedNextAction = options.recommendedNextAction;
  if (options.backendVersion !== undefined) evidence.backendVersion = options.backendVersion;

  return evidence;
}

export function serializeEvidence(evidence) {
  return JSON.stringify(redactSecrets(evidence), null, 2);
}

export function isTerminalState(state) {
  return state === EvidenceState.VERIFY;
}

export function isActiveState(state) {
  return state === EvidenceState.PENDING || state === EvidenceState.RUNNING;
}

// CLI mode for testing
if (process.argv[1] && process.argv[1].includes('nova-reverse-evidence.mjs')) {
  const ev = createEvidence({
    taskId: 'test-001',
    operation: 'identify',
    backend: 'test-backend',
    inputFingerprint: 'abc123',
  });
  console.log(serializeEvidence(ev));
  transitionState(ev, EvidenceState.RUNNING);
  transitionState(ev, EvidenceState.PASS, {
    exitCode: 0,
    durationMs: 1500,
    findings: { format: 'ELF', arch: 'x86_64' },
    confidence: 95,
  });
  console.log(serializeEvidence(ev));
}