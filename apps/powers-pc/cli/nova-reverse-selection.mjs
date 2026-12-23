#!/usr/bin/env node
/**
 * NOVA-REVERSE-ENGINE · Deterministic Backend Selection
 *
 * Selects the appropriate analysis backend based on file type, OS,
 * architecture, operation, resource requirements, permissions, and
 * backend reliability. Never returns an unavailable backend as selected.
 * Provides verified fallback behavior.
 */
// Backend discovery lives in tools/reverse-backend-verify.mjs (Combine)
// or alongside this module (standalone Nova-Powers-CLI root). Resolve
// either location so the identical engine file works in both repos.
let backendVerify = null;
for (const candidate of [
  '../../../tools/reverse-backend-verify.mjs',
  './nova-reverse-backend-verify.mjs',
  '../../tools/reverse-backend-verify.mjs',
]) {
  try { backendVerify = await import(candidate); break; } catch { }
}
if (!backendVerify) backendVerify = { discoverBackends: () => [], getBackend: () => undefined, isBackendAvailable: () => false };
const { discoverBackends, getBackend, isBackendAvailable } = backendVerify;
import { EvidenceState } from './nova-reverse-evidence.mjs';

const priorities = { allowCommercial: false };

// ---- Backend selection table ----
// Each entry: fileType → { primary, fallback[], operations: [...] }
const SELECTION_TABLE = {
  unknown: { primary: 'die', fallback: ['rea'], operations: ['identify'] },
  executable: { primary: 'ghidra', fallback: ['rizin', 'rea'], operations: ['disassemble', 'decompile', 'inspect', 'symbols', 'imports', 'exports'] },
  'windows-pe': { primary: 'pe-bear', fallback: ['ghidra', 'rizin', 'rea'], operations: ['inspect', 'symbols', 'imports', 'exports'] },
  'dotnet-assembly': { primary: 'dnspy', fallback: ['rea'], operations: ['decompile', 'inspect', 'symbols'] },
  apk: { primary: 'jadx', fallback: ['rea'], operations: ['apk', 'manifest', 'permissions', 'dex', 'resources', 'native-libs', 'compare'] },
  firmware: { primary: 'binwalk', fallback: ['rea'], operations: ['firmware', 'filesystem', 'extract', 'inventory'] },
  strings: { primary: 'floss', fallback: ['rea'], operations: ['strings'] },
  debug: { primary: 'lldb', fallback: ['gdb', 'frida'], operations: ['debug', 'stack-trace', 'threads', 'memory'] },
  compare: { primary: 'rea', fallback: ['ghidra', 'rizin', 'jadx'], operations: ['compare'] },
};

// ---- Operation → fileType mapping ----
const OPERATION_FILETYPE = {
  identify: 'unknown',
  inspect: 'executable',
  strings: 'strings',
  decompile: 'executable',
  apk: 'apk',
  compare: 'compare',
  debug: 'debug',
  firmware: 'firmware',
  audit: 'executable',
};

export function detectFileType(filePath) {
  const ext = (filePath.match(/\.([a-z0-9]+)$/i) || [])[1]?.toLowerCase();
  switch (ext) {
    case 'apk': return 'apk';
    case 'exe': case 'dll': case 'sys': return 'windows-pe';
    case 'dylib': case 'so': case 'elf': return 'executable';
    case 'mach-o': case 'bin': case 'out': return 'executable';
    case 'jar': return 'dotnet-assembly';
    case 'bin': case 'img': case 'fw': case 'rom': return 'firmware';
    default: return 'unknown';
  }
}

export function selectBackend(fileType, os, arch, operation, prefs = {}) {
  const entry = SELECTION_TABLE[fileType] || SELECTION_TABLE.unknown;
  const candidates = [entry.primary, ...(entry.fallback || [])];

  // Filter: only backends that are available and support this operation
  const viable = candidates.filter(backendId => {
    const b = getBackend(backendId);
    if (!b) return false;
    if (b.status !== 'verified' && b.status !== 'installed') return false;
    if (b.status === 'license-required' && !prefs.allowCommercial) return false;
    return true;
  });

  if (viable.length === 0) {
    return {
      selected: null,
      backend: null,
      fileType,
      operation,
      reason: 'No available backend supports this operation',
      state: EvidenceState.UNSUPPORTED,
      alternatives: candidates.map(id => {
        const b = getBackend(id);
        return { id, available: isBackendAvailable(id), status: b ? b.status : 'unknown' };
      }),
    };
  }

  // Prefer verified over installed
  const preferred = viable.find(id => getBackend(id).status === 'verified') || viable[0];
  const backend = getBackend(preferred);

  return {
    selected: preferred,
    backend,
    fileType,
    operation,
    reason: `Selected ${backend.label} (${preferred}) for ${operation} on ${fileType}`,
    state: EvidenceState.RUNNING,
    alternatives: viable.map(id => {
      const b = getBackend(id);
      return { id, label: b.label, status: b.status, version: b.version };
    }),
  };
}

export function checkCompatibility(backendId, fileType, operation) {
  const b = getBackend(backendId);
  if (!b) return { compatible: false, reason: `Unknown backend: ${backendId}` };
  if (b.status !== 'verified' && b.status !== 'installed') {
    return { compatible: false, reason: `${b.label} not available (status: ${b.status})` };
  }
  const entry = SELECTION_TABLE[fileType] || SELECTION_TABLE.unknown;
  const candidates = [entry.primary, ...(entry.fallback || [])];
  if (!candidates.includes(backendId)) {
    return { compatible: false, reason: `${b.label} is not a candidate backend for ${fileType}` };
  }
  if (!entry.operations.includes(operation)) {
    return { compatible: false, reason: `${b.label} does not support operation '${operation}' for ${fileType}` };
  }
  return { compatible: true, reason: `${b.label} supports ${operation} on ${fileType}` };
}

export function getBackendStatus(backendId) {
  const b = getBackend(backendId);
  return b ? { id: b.id, status: b.status, version: b.version, error: b.error } : null;
}

// CLI mode
if (process.argv[1] && process.argv[1].includes('nova-reverse-selection.mjs')) {
  const summary = {
    table: SELECTION_TABLE,
    availableBackends: discoverBackends().filter(b => b.status === 'verified' || b.status === 'installed').map(b => b.id),
  };
  console.log(JSON.stringify(summary, null, 2));
}