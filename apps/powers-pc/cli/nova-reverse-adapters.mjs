#!/usr/bin/env node
/**
 * NOVA-REVERSE-ENGINE · Backend Adapters
 *
 * Per-backend adapter wrappers for reverse-engineering tools.
 * Each adapter wraps a real binary and returns structured evidence.
 * Adapters never report unavailable backends as operational.
 */
import { execFileSync, spawnSync } from 'node:child_process';
import { accessSync, constants, readFileSync, writeFileSync, unlinkSync } from 'node:fs';
import { createHash } from 'node:crypto';
import { isBackendAvailable, getBackend } from '../../../tools/reverse-backend-verify.mjs';
import { EvidenceState, createEvidence, transitionState } from './nova-reverse-evidence.mjs';

// ---- Detect It Easy (DIE) adapter ----
function findDieBinary() {
  const candidates = ['detect-it-easy', 'die', 'detectiteasy'];
  const paths = (process.env.PATH || '').split(':').filter(Boolean);
  for (const name of candidates) {
    for (const dir of paths) {
      const candidate = `${dir}/${name}`;
      try { accessSync(candidate, constants.X_OK); return candidate; } catch {}
    }
  }
  // Common macOS install locations
  const common = [
    `${process.env.HOME}/.local/bin/detect-it-easy`,
    `${process.env.HOME}/bin/die`,
    '/usr/local/bin/detect-it-easy',
    '/usr/local/bin/die',
  ];
  for (const candidate of common) {
    try { accessSync(candidate, constants.X_OK); return candidate; } catch {}
  }
  return null;
}

export function detectItEasyIdentify(filePath) {
  const binary = findDieBinary();
  if (!binary) {
    return {
      ok: false,
      backend: 'detect-it-easy',
      state: EvidenceState.UNSUPPORTED,
      error: 'Detect It Easy not installed',
      blocker: 'Install detect-it-easy for file identification',
    };
  }

  try {
    const out = execFileSync(binary, [filePath, '-j'], {
      encoding: 'utf8', timeout: 30000, maxBuffer: 4 * 1024 * 1024,
    });
    const parsed = JSON.parse(out);
    return {
      ok: true,
      backend: 'detect-it-easy',
      state: EvidenceState.PASS,
      findings: {
        format: parsed.type || parsed.format || 'unknown',
        arch: parsed.arch || 'unknown',
        compiler: parsed.compiler || 'unknown',
        metadata: parsed.metadata || {},
        raw: parsed,
      },
      confidence: 85,
      limitations: ['DIE identification is heuristic; verify with additional tools'],
    };
  } catch (err) {
    return {
      ok: false,
      backend: 'detect-it-easy',
      state: EvidenceState.FAIL,
      error: err.message,
      exitCode: err.exitCode || 1,
    };
  }
}

// ---- REA (REA Static Diagnostic) adapter ----
export function reaIdentify(filePath) {
  if (!isBackendAvailable('rea')) {
    return {
      ok: false,
      backend: 'rea',
      state: EvidenceState.UNSUPPORTED,
      error: 'REA backend not available',
      blocker: 'Install rea binary or set NOVA_REA_CLI',
    };
  }

  const backend = getBackend('rea');
  const binary = backend.binary;

  try {
    const out = execFileSync(binary, ['inspect-artifact', filePath, '--json'], {
      encoding: 'utf8', timeout: 45000, maxBuffer: 4 * 1024 * 1024,
    });
    const evidence = JSON.parse(out);
    const normalized = evidence.normalized_result || evidence;
    return {
      ok: true,
      backend: 'rea',
      state: EvidenceState.PASS,
      backendVersion: backend.version,
      findings: {
        format: normalized.format || normalized.file_type || 'unknown',
        arch: normalized.arch || 'unknown',
        compiler: normalized.compiler || 'unknown',
        metadata: normalized.metadata || {},
        observations: normalized.observations || [],
        limitations: normalized.limitations || [],
      },
      confidence: 80,
      limitations: normalized.limitations || [],
    };
  } catch (err) {
    return {
      ok: false,
      backend: 'rea',
      state: EvidenceState.FAIL,
      error: err.message,
      exitCode: err.exitCode || 1,
    };
  }
}

// ---- File command adapter (fallback identification) ----
export function fileCommandIdentify(filePath) {
  try {
    const out = execFileSync('file', ['-b', filePath], {
      encoding: 'utf8', timeout: 10000, maxBuffer: 65536,
    });
    const text = out.trim();
    return {
      ok: true,
      backend: 'file',
      state: EvidenceState.PASS,
      findings: {
        format: text,
        arch: 'unknown',
        compiler: 'unknown',
        raw: text,
      },
      confidence: 60,
      limitations: ['file command provides limited metadata; no compiler or architecture details'],
    };
  } catch (err) {
    return {
      ok: false,
      backend: 'file',
      state: EvidenceState.FAIL,
      error: err.message,
    };
  }
}

// ---- SHA-256 fingerprint ----
export function fingerprintFile(filePath, content = null) {
  const data = content !== null ? content : readFileBytes(filePath);
  return createHash('sha256').update(data).digest('hex');
}

function readFileBytes(filePath) {
  return readFileSync(filePath);
}

// ---- Main identify dispatch ----
export function identifyFile(filePath) {
  try {
    accessSync(filePath, constants.R_OK);
  } catch {
    return {
      ok: false,
      backend: null,
      state: EvidenceState.FAIL,
      inputFingerprint: null,
      error: `File not found or not readable: ${filePath}`,
      blocker: 'Verify file path and permissions',
    };
  }

  const fingerprint = fingerprintFile(filePath);

  // Try DIE first (best identification)
  if (isBackendAvailable('detect-it-easy')) {
    const result = detectItEasyIdentify(filePath);
    if (result.ok) {
      return {
        ...result,
        inputFingerprint: fingerprint,
        taskId: `ident-${Date.now().toString(36)}`,
      };
    }
  }

  // Fallback to REA
  const reaResult = reaIdentify(filePath);
  if (reaResult.ok) {
    return {
      ...reaResult,
      inputFingerprint: fingerprint,
      taskId: `ident-${Date.now().toString(36)}`,
    };
  }

  // Fallback to `file` command (always available on macOS/Linux)
  const fileResult = fileCommandIdentify(filePath);
  if (fileResult.ok) {
    return {
      ...fileResult,
      inputFingerprint: fingerprint,
      taskId: `ident-${Date.now().toString(36)}`,
    };
  }

  // All backends unavailable
  return {
    ok: false,
    backend: null,
    state: EvidenceState.UNSUPPORTED,
    inputFingerprint: fingerprint,
    error: 'No identification backend available',
    blocker: 'Install detect-it-easy, rea, or ensure file command is available',
  };
}

// ---- String extraction adapters ----
export function flossStrings(filePath) {
  if (!isBackendAvailable('floss')) {
    return {
      ok: false,
      backend: 'floss',
      state: EvidenceState.UNSUPPORTED,
      error: 'FLOSS not installed',
      blocker: 'Install floss for obfuscated string extraction',
    };
  }
  const backend = getBackend('floss');
  try {
    const out = execFileSync(backend.binary, [filePath], {
      encoding: 'utf8', timeout: 60000, maxBuffer: 8 * 1024 * 1024,
    });
    const strings = out.split('\n').filter(Boolean);
    return {
      ok: true,
      backend: 'floss',
      state: EvidenceState.PASS,
      backendVersion: backend.version,
      findings: { strings, count: strings.length },
      confidence: 90,
      limitations: ['FLOSS extracts obfuscated strings; may miss plain ASCII'],
    };
  } catch (err) {
    return { ok: false, backend: 'floss', state: EvidenceState.FAIL, error: err.message };
  }
}

export function plainStrings(filePath) {
  try {
    const out = execFileSync('strings', [filePath], {
      encoding: 'utf8', timeout: 30000, maxBuffer: 8 * 1024 * 1024,
    });
    const strings = out.split('\n').filter(Boolean);
    return {
      ok: true,
      backend: 'strings',
      state: EvidenceState.PASS,
      findings: { strings, count: strings.length },
      confidence: 70,
      limitations: ['strings only extracts printable sequences; no obfuscated string decoding'],
    };
  } catch (err) {
    return { ok: false, backend: 'strings', state: EvidenceState.FAIL, error: err.message };
  }
}

export function extractStrings(filePath) {
  // Prefer FLOSS for obfuscated strings, fall back to plain strings
  if (isBackendAvailable('floss')) {
    return flossStrings(filePath);
  }
  return plainStrings(filePath);
}

// ---- Static analysis adapters ----

export function ghidraAnalyze(filePath) {
  if (!isBackendAvailable('ghidra')) {
    return {
      ok: false,
      backend: 'ghidra',
      state: EvidenceState.UNSUPPORTED,
      error: 'Ghidra not installed',
      blocker: 'Install Ghidra for disassembly and decompilation',
    };
  }
  const backend = getBackend('ghidra');
  try {
    // Ghidra headless analysis - requires a project and script
    // This is a placeholder interface; real implementation would run
    // Ghidra's analyzeHeadless with a custom script
    return {
      ok: false,
      backend: 'ghidra',
      state: EvidenceState.BLOCKED,
      error: 'Ghidra headless analysis requires project setup',
      blocker: 'Configure Ghidra project directory and analysis script',
    };
  } catch (err) {
    return { ok: false, backend: 'ghidra', state: EvidenceState.FAIL, error: err.message };
  }
}

export function rizinAnalyze(filePath) {
  if (!isBackendAvailable('rizin')) {
    return {
      ok: false,
      backend: 'rizin',
      state: EvidenceState.UNSUPPORTED,
      error: 'Rizin not installed',
      blocker: 'Install rizin for binary analysis',
    };
  }
  const backend = getBackend('rizin');
  try {
    const out = execFileSync(backend.binary, ['-q', '-c', 'aa; pdf @ main; iS; iE', filePath], {
      encoding: 'utf8', timeout: 60000, maxBuffer: 8 * 1024 * 1024,
    });
    return {
      ok: true,
      backend: 'rizin',
      state: EvidenceState.PASS,
      backendVersion: backend.version,
      findings: {
        disassembly: out,
        functions: [], // would be parsed from rizin output
        symbols: [],
        imports: [],
        exports: [],
      },
      confidence: 85,
      limitations: ['Rizin output parsing is basic; full analysis requires scripting'],
    };
  } catch (err) {
    return { ok: false, backend: 'rizin', state: EvidenceState.FAIL, error: err.message };
  }
}

export function peBearAnalyze(filePath) {
  if (!isBackendAvailable('pe-bear')) {
    return {
      ok: false,
      backend: 'pe-bear',
      state: EvidenceState.UNSUPPORTED,
      error: 'PE-bear not installed',
      blocker: 'Install PE-bear for Windows PE analysis',
    };
  }
  return {
    ok: false,
    backend: 'pe-bear',
    state: EvidenceState.BLOCKED,
    error: 'PE-bear is GUI-only; no CLI analysis interface',
    blocker: 'Use Ghidra or Rizin for CLI PE analysis instead',
  };
}

export function dnSpyAnalyze(filePath) {
  if (!isBackendAvailable('dnspy')) {
    return {
      ok: false,
      backend: 'dnspy',
      state: EvidenceState.UNSUPPORTED,
      error: 'dnSpyEx not installed',
      blocker: 'Install dnSpyEx for .NET assembly analysis',
    };
  }
  return {
    ok: false,
    backend: 'dnspy',
    state: EvidenceState.BLOCKED,
    error: 'dnSpyEx is primarily GUI-based',
    blocker: 'Use rea or monodis for CLI .NET analysis',
  };
}

export function disassembleBinary(filePath) {
  // Try rizin first, then ghidra, then report unsupported
  if (isBackendAvailable('rizin')) {
    return rizinAnalyze(filePath);
  }
  if (isBackendAvailable('ghidra')) {
    return ghidraAnalyze(filePath);
  }
  return {
    ok: false,
    backend: null,
    state: EvidenceState.UNSUPPORTED,
    error: 'No disassembly backend available',
    blocker: 'Install rizin or ghidra for binary disassembly',
  };
}

export function decompileBinary(filePath) {
  // Try ghidra first, then rizin
  if (isBackendAvailable('ghidra')) {
    return ghidraAnalyze(filePath);
  }
  if (isBackendAvailable('rizin')) {
    return rizinAnalyze(filePath);
  }
  return {
    ok: false,
    backend: null,
    state: EvidenceState.UNSUPPORTED,
    error: 'No decompilation backend available',
    blocker: 'Install ghidra or rizin for binary decompilation',
  };
}

export function inspectSymbols(filePath) {
  // Use nm (available on macOS/Linux) for symbol inspection
  try {
    const out = execFileSync('nm', [filePath], {
      encoding: 'utf8', timeout: 30000, maxBuffer: 8 * 1024 * 1024,
    });
    const symbols = out.split('\n').filter(Boolean).map(line => {
      const parts = line.trim().split(/\s+/);
      return { address: parts[0], type: parts[1], name: parts.slice(2).join(' ') };
    }).filter(s => s.name);
    return {
      ok: true,
      backend: 'nm',
      state: EvidenceState.PASS,
      findings: { symbols, count: symbols.length },
      confidence: 80,
      limitations: ['nm shows symbol table; no type information or decompilation'],
    };
  } catch (err) {
    return { ok: false, backend: 'nm', state: EvidenceState.FAIL, error: err.message };
  }
}

export function inspectImportsExports(filePath) {
  // Use objdump (available on macOS) for import/export inspection
  try {
    const out = execFileSync('objdump', ['-T', filePath], {
      encoding: 'utf8', timeout: 30000, maxBuffer: 8 * 1024 * 1024,
    });
    const entries = out.split('\n').filter(Boolean).map(line => {
      const parts = line.trim().split(/\s+/);
      return { address: parts[0], flags: parts[1], name: parts.slice(3).join(' ') };
    }).filter(e => e.name);
    return {
      ok: true,
      backend: 'objdump',
      state: EvidenceState.PASS,
      findings: { entries, count: entries.length },
      confidence: 80,
      limitations: ['objdump -T shows dynamic symbols; no static analysis'],
    };
  } catch (err) {
    return { ok: false, backend: 'objdump', state: EvidenceState.FAIL, error: err.message };
  }
}

// ---- APK intelligence adapters ----

export function jadxAnalyzeApk(apkPath) {
  if (!isBackendAvailable('jadx')) {
    return {
      ok: false,
      backend: 'jadx',
      state: EvidenceState.UNSUPPORTED,
      error: 'JADX not installed',
      blocker: 'Install jadx for APK analysis',
    };
  }
  const backend = getBackend('jadx');
  try {
    const out = execFileSync(backend.binary, ['-d', '/tmp/jadx-output', apkPath], {
      encoding: 'utf8', timeout: 120000, maxBuffer: 16 * 1024 * 1024,
    });
    return {
      ok: true,
      backend: 'jadx',
      state: EvidenceState.PASS,
      backendVersion: backend.version,
      findings: {
        decompiledOutput: out,
        manifest: null, // would be parsed from AndroidManifest.xml
        permissions: [],
        dexClasses: [],
        resources: [],
        nativeLibs: [],
      },
      confidence: 85,
      limitations: ['JADX output parsing is basic; full analysis requires examining decompiled sources'],
    };
  } catch (err) {
    return { ok: false, backend: 'jadx', state: EvidenceState.FAIL, error: err.message };
  }
}

export function reaAnalyzeApk(apkPath) {
  if (!isBackendAvailable('rea')) {
    return {
      ok: false,
      backend: 'rea',
      state: EvidenceState.UNSUPPORTED,
      error: 'REA not available for APK analysis',
      blocker: 'Install rea binary for APK inspection',
    };
  }
  const backend = getBackend('rea');
  try {
    const out = execFileSync(backend.binary, ['inspect-artifact', apkPath, '--json', '--target-type', 'apk'], {
      encoding: 'utf8', timeout: 60000, maxBuffer: 8 * 1024 * 1024,
    });
    const evidence = JSON.parse(out);
    const normalized = evidence.normalized_result || evidence;
    return {
      ok: true,
      backend: 'rea',
      state: EvidenceState.PASS,
      backendVersion: backend.version,
      findings: {
        manifest: normalized.manifest || {},
        permissions: normalized.permissions || [],
        components: normalized.components || [],
        nativeLibs: normalized.nativeLibs || [],
        observations: normalized.observations || [],
      },
      confidence: 80,
      limitations: normalized.limitations || [],
    };
  } catch (err) {
    return { ok: false, backend: 'rea', state: EvidenceState.FAIL, error: err.message };
  }
}

export function inspectApk(apkPath) {
  // Try JADX first, then REA fallback
  if (isBackendAvailable('jadx')) {
    return jadxAnalyzeApk(apkPath);
  }
  if (isBackendAvailable('rea')) {
    return reaAnalyzeApk(apkPath);
  }
  return {
    ok: false,
    backend: null,
    state: EvidenceState.UNSUPPORTED,
    error: 'No APK analysis backend available',
    blocker: 'Install jadx or rea for APK analysis',
  };
}

export function auditApkPermissions(apkPath) {
  const result = inspectApk(apkPath);
  if (!result.ok) return result;
  const permissions = result.findings.permissions || [];
  const dangerous = permissions.filter(p =>
    /camera|microphone|location|contacts|sms|phone|storage|body.sensors/.test(p)
  );
  return {
    ...result,
    findings: {
      ...result.findings,
      permissions,
      dangerousPermissions: dangerous,
      permissionCount: permissions.length,
      dangerousCount: dangerous.length,
    },
  };
}

export function compareApkVersions(oldApk, newApk) {
  const oldResult = inspectApk(oldApk);
  const newResult = inspectApk(newApk);
  if (!oldResult.ok || !newResult.ok) {
    return {
      ok: false,
      backend: null,
      state: EvidenceState.FAIL,
      error: 'Both APKs must be analyzable for comparison',
      blocker: oldResult.error || newResult.error,
    };
  }
  const oldPerms = new Set(oldResult.findings.permissions || []);
  const newPerms = new Set(newResult.findings.permissions || []);
  const added = [...newPerms].filter(p => !oldPerms.has(p));
  const removed = [...oldPerms].filter(p => !newPerms.has(p));
  return {
    ok: true,
    backend: oldResult.backend,
    state: EvidenceState.PASS,
    findings: {
      oldPermissions: oldResult.findings.permissions,
      newPermissions: newResult.findings.permissions,
      addedPermissions: added,
      removedPermissions: removed,
      permissionChanges: added.length + removed.length,
    },
    confidence: 80,
    limitations: ['Comparison limited to metadata; binary diff requires specialized tools'],
  };
}

// ---- Runtime diagnostics adapters ----

export function fridaAttach(target, options = {}) {
  if (!isBackendAvailable('frida')) {
    return {
      ok: false,
      backend: 'frida',
      state: EvidenceState.UNSUPPORTED,
      error: 'Frida not installed',
      blocker: 'Install frida for authorized runtime instrumentation',
    };
  }
  // Frida attachment requires explicit approval - checked at engine level
  const backend = getBackend('frida');
  try {
    const result = spawnSync(backend.binary, [target, '-l', options.script || ''], {
      encoding: 'utf8', timeout: options.timeoutMs || 30000, maxBuffer: 8 * 1024 * 1024,
    });
    const out = result.stdout || '';
    const err = result.stderr || '';
    const combined = out + '\n' + err;
    if (result.status !== 0 || /error:|failed|cannot/.test(combined)) {
      return {
        ok: false,
        backend: 'frida',
        state: EvidenceState.FAIL,
        error: combined.trim().slice(0, 500) || 'Frida attach failed',
        exitCode: result.status || -1,
      };
    }
    return {
      ok: true,
      backend: 'frida',
      state: EvidenceState.PASS,
      backendVersion: backend.version,
      findings: { output: combined, target, script: options.script },
      confidence: 85,
      limitations: ['Frida instrumentation requires explicit authorization'],
    };
  } catch (err) {
    return { ok: false, backend: 'frida', state: EvidenceState.FAIL, error: err.message };
  }
}

export function lldbDebug(program, args = [], options = {}) {
  if (!isBackendAvailable('lldb')) {
    return {
      ok: false,
      backend: 'lldb',
      state: EvidenceState.UNSUPPORTED,
      error: 'LLDB not installed',
      blocker: 'Install LLDB for native debugging',
    };
  }
  const backend = getBackend('lldb');
  try {
    // Run lldb in batch mode with commands
    const commands = [
      'target create ' + program,
      ...args.map((a, i) => `target args add "${a}"`),
      'run',
      'bt all',
      'quit',
    ];
    const scriptPath = `/tmp/nova-lldb-${Date.now().toString(36)}.cmd`;
    writeFileSync(scriptPath, commands.join('\n'));
    const result = spawnSync(backend.binary, ['-s', scriptPath], {
      encoding: 'utf8', timeout: options.timeoutMs || 60000, maxBuffer: 8 * 1024 * 1024,
    });
    unlinkSync(scriptPath);

    const out = result.stdout || '';
    const err = result.stderr || '';
    const combined = out + '\n' + err;

    // Check output for errors (macOS SIP, missing file, etc.)
    const hasError = /error:|does not exist|Not allowed to attach|process exited with status -1/.test(combined);
    if (hasError || result.status !== 0) {
      const errorMsg = combined.split('\n').find(l => l.includes('error:') || l.includes('does not exist') || l.includes('Not allowed')) || combined.trim().slice(0, 500);
      return {
        ok: false,
        backend: 'lldb',
        state: EvidenceState.FAIL,
        error: errorMsg,
        exitCode: result.status || -1,
        findings: { output: combined, program, args },
        limitations: ['LLDB debugging blocked by system protection or missing target'],
      };
    }

    return {
      ok: true,
      backend: 'lldb',
      state: EvidenceState.PASS,
      backendVersion: backend.version,
      findings: { output: combined, program, args, stackTrace: extractStackTrace(combined) },
      confidence: 85,
      limitations: ['LLDB batch mode provides basic debugging; interactive use requires terminal'],
    };
  } catch (err) {
    return { ok: false, backend: 'lldb', state: EvidenceState.FAIL, error: err.message };
  }
}

export function gdbDebug(program, args = [], options = {}) {
  if (!isBackendAvailable('gdb')) {
    return {
      ok: false,
      backend: 'gdb',
      state: EvidenceState.UNSUPPORTED,
      error: 'GDB not installed',
      blocker: 'Install gdb for native debugging',
    };
  }
  const backend = getBackend('gdb');
  try {
    const commands = [
      'file ' + program,
      ...args.map((a, i) => `set args ${a}`),
      'run',
      'bt',
      'quit',
    ];
    const scriptPath = `/tmp/nova-gdb-${Date.now().toString(36)}.cmd`;
    writeFileSync(scriptPath, commands.join('\n'));
    const result = spawnSync(backend.binary, ['-batch', '-x', scriptPath], {
      encoding: 'utf8', timeout: options.timeoutMs || 60000, maxBuffer: 8 * 1024 * 1024,
    });
    unlinkSync(scriptPath);

    const out = result.stdout || '';
    const err = result.stderr || '';
    const combined = out + '\n' + err;

    const hasError = /error:|does not exist|No such file|not in executable format/.test(combined);
    if (hasError || result.status !== 0) {
      const errorMsg = combined.split('\n').find(l => l.includes('error:') || l.includes('does not exist')) || combined.trim().slice(0, 500);
      return {
        ok: false,
        backend: 'gdb',
        state: EvidenceState.FAIL,
        error: errorMsg,
        exitCode: result.status || -1,
        findings: { output: combined, program, args },
        limitations: ['GDB debugging blocked by missing target or system protection'],
      };
    }

    return {
      ok: true,
      backend: 'gdb',
      state: EvidenceState.PASS,
      backendVersion: backend.version,
      findings: { output: combined, program, args, stackTrace: extractStackTrace(combined) },
      confidence: 85,
      limitations: ['GDB batch mode provides basic debugging'],
    };
  } catch (err) {
    return { ok: false, backend: 'gdb', state: EvidenceState.FAIL, error: err.message };
  }
}

export function debugNativeProgram(program, args = {}, options = {}) {
  // Requires explicit approval for runtime attachment
  if (!options.approvalCode) {
    return {
      ok: false,
      backend: null,
      state: EvidenceState.BLOCKED,
      error: 'Runtime attachment requires explicit approval',
      blocker: 'Provide approval code for runtime debugging',
      recommendedNextAction: 'Obtain approval from owner before runtime attachment',
    };
  }

  // Try LLDB first (available on macOS), then GDB
  if (isBackendAvailable('lldb')) {
    return lldbDebug(program, args, options);
  }
  if (isBackendAvailable('gdb')) {
    return gdbDebug(program, args, options);
  }
  return {
    ok: false,
    backend: null,
    state: EvidenceState.UNSUPPORTED,
    error: 'No native debugger available',
    blocker: 'Install LLDB or GDB for native debugging',
  };
}

function extractStackTrace(output) {
  // Extract stack trace lines from debugger output
  const lines = output.split('\n');
  const trace = [];
  let inTrace = false;
  for (const line of lines) {
    if (/thread #|frame #|\[frames\]/.test(line)) inTrace = true;
    if (inTrace && line.trim()) trace.push(line.trim());
    if (inTrace && /^\(lldb\)|^\(gdb\)/.test(line)) break;
  }
  return trace.slice(0, 50);
}

// ---- Firmware intelligence adapters ----

export function binwalkAnalyze(filePath) {
  if (!isBackendAvailable('binwalk')) {
    return {
      ok: false,
      backend: 'binwalk',
      state: EvidenceState.UNSUPPORTED,
      error: 'Binwalk not installed',
      blocker: 'Install binwalk for firmware analysis',
    };
  }
  const backend = getBackend('binwalk');
  try {
    const result = spawnSync(backend.binary, ['--signature', filePath], {
      encoding: 'utf8', timeout: 60000, maxBuffer: 8 * 1024 * 1024,
    });
    const out = result.stdout || '';
    const entries = out.split('\n').filter(Boolean).map(line => {
      const parts = line.trim().split(/\s+/);
      return { offset: parts[0], description: parts.slice(1).join(' ') };
    }).filter(e => e.description);
    return {
      ok: true,
      backend: 'binwalk',
      state: EvidenceState.PASS,
      backendVersion: backend.version,
      findings: { format: 'firmware', entries, count: entries.length },
      confidence: 80,
      limitations: ['Binwalk signature scan identifies embedded filesystems; extraction requires additional tools'],
    };
  } catch (err) {
    return { ok: false, backend: 'binwalk', state: EvidenceState.FAIL, error: err.message };
  }
}

export function reaAnalyzeFirmware(filePath) {
  if (!isBackendAvailable('rea')) {
    return {
      ok: false,
      backend: 'rea',
      state: EvidenceState.UNSUPPORTED,
      error: 'REA not available for firmware analysis',
      blocker: 'Install rea binary for firmware inspection',
    };
  }
  const backend = getBackend('rea');
  try {
    const out = execFileSync(backend.binary, ['inspect-artifact', filePath, '--json', '--target-type', 'app'], {
      encoding: 'utf8', timeout: 60000, maxBuffer: 8 * 1024 * 1024,
    });
    const evidence = JSON.parse(out);
    const normalized = evidence.normalized_result || evidence;
    return {
      ok: true,
      backend: 'rea',
      state: EvidenceState.PASS,
      backendVersion: backend.version,
      findings: {
        format: normalized.format || 'firmware',
        metadata: normalized.metadata || {},
        components: normalized.components || [],
        observations: normalized.observations || [],
      },
      confidence: 80,
      limitations: normalized.limitations || [],
    };
  } catch (err) {
    return { ok: false, backend: 'rea', state: EvidenceState.FAIL, error: err.message };
  }
}

export function identifyFirmware(filePath) {
  // Try binwalk first, then rea fallback
  if (isBackendAvailable('binwalk')) {
    return binwalkAnalyze(filePath);
  }
  if (isBackendAvailable('rea')) {
    return reaAnalyzeFirmware(filePath);
  }
  return {
    ok: false,
    backend: null,
    state: EvidenceState.UNSUPPORTED,
    error: 'No firmware analysis backend available',
    blocker: 'Install binwalk or rea for firmware analysis',
  };
}

export function detectFirmwareFilesystem(filePath) {
  const result = identifyFirmware(filePath);
  if (!result.ok) return result;
  // Binwalk results contain filesystem type information
  const entries = result.findings.entries || [];
  const filesystems = entries.filter(e =>
    /squashfs|jffs2|cramfs|initramfs|ext4|vfat|ntfs/.test(e.description)
  );
  return {
    ...result,
    findings: {
      ...result.findings,
      detectedFilesystems: filesystems.map(f => f.description),
      filesystemCount: filesystems.length,
    },
  };
}

export function extractFirmwareComponents(filePath) {
  const result = identifyFirmware(filePath);
  if (!result.ok) return result;
  return {
    ...result,
    findings: {
      ...result.findings,
      components: result.findings.entries || [],
      componentCount: result.findings.count || 0,
      extractionNote: 'Read-only signature scan only. Use binwalk -e for extraction (requires manual approval).',
    },
  };
}

// ---- Binary comparison adapters ----

export function reaCompare(leftPath, rightPath) {
  if (!isBackendAvailable('rea')) {
    return {
      ok: false,
      backend: 'rea',
      state: EvidenceState.UNSUPPORTED,
      error: 'REA not installed for binary comparison',
      blocker: 'Install rea binary for binary comparison',
    };
  }
  const backend = getBackend('rea');
  try {
    const out = execFileSync(backend.binary, ['compare-artifacts', JSON.stringify({
      left: { kind: 'path', path: leftPath },
      right: { kind: 'path', path: rightPath },
    }), '--json'], {
      encoding: 'utf8', timeout: 60000, maxBuffer: 8 * 1024 * 1024,
    });
    const evidence = JSON.parse(out);
    const normalized = evidence.normalized_result || evidence;
    return {
      ok: true,
      backend: 'rea',
      state: EvidenceState.PASS,
      backendVersion: backend.version,
      findings: {
        status: normalized.status || 'unknown',
        summary: normalized.summary || {},
        differences: normalized.differences || [],
        added: normalized.added || [],
        removed: normalized.removed || [],
        modified: normalized.modified || [],
      },
      confidence: 85,
      limitations: normalized.limitations || [],
    };
  } catch (err) {
    return { ok: false, backend: 'rea', state: EvidenceState.FAIL, error: err.message };
  }
}

export function compareBinaries(leftPath, rightPath) {
  // Try rea compare first, then per-backend comparison
  if (isBackendAvailable('rea')) {
    return reaCompare(leftPath, rightPath);
  }
  return {
    ok: false,
    backend: null,
    state: EvidenceState.UNSUPPORTED,
    error: 'No binary comparison backend available',
    blocker: 'Install rea for binary comparison',
  };
}

export function generateComparisonReport(results) {
  return {
    reportId: `compare-${Date.now().toString(36)}`,
    generatedAt: new Date().toISOString(),
    results,
    summary: {
      totalCompared: results.length,
      passed: results.filter(r => r.ok).length,
      failed: results.filter(r => !r.ok).length,
      unsupported: results.filter(r => r.state === 'UNSUPPORTED').length,
    },
  };
}

// ---- Defensive security auditing adapters ----

export function auditFile(filePath) {
  const findings = [];
  const errors = [];

  // Check for suspicious embedded strings
  try {
    const stringsResult = plainStrings(filePath);
    if (stringsResult.ok) {
      const strings = stringsResult.findings.strings || [];
      const suspicious = strings.filter(s =>
        /password|secret|api[_-]?key|token|credential|private|key|aws|azure|gcp|heroku|github|gitlab/.test(s.toLowerCase())
      );
      if (suspicious.length > 0) {
        findings.push({
          type: 'suspicious-strings',
          severity: 'medium',
          description: `Found ${suspicious.length} potentially sensitive strings`,
          count: suspicious.length,
          // Don't reproduce the actual strings - just report count
        });
      }
    }
  } catch (err) {
    errors.push(`String scan failed: ${err.message}`);
  }

  // Check for unexpected executable components
  try {
    const identifyResult = identifyFile(filePath);
    if (identifyResult.ok) {
      const format = identifyResult.findings.format || '';
      if (/exe|dll|pe|windows-pe/i.test(format)) {
        findings.push({
          type: 'executable-component',
          severity: 'info',
          description: 'File contains executable component',
          format,
        });
      }
    }
  } catch (err) {
    errors.push(`Identification failed: ${err.message}`);
  }

  // Check for embedded private keys/certificates
  try {
    const content = readFileSync(filePath, 'utf8').replace(/[^\x20-\x7E]/g, '');
    const keyMatches = content.match(/-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----/g);
    const certMatches = content.match(/-----BEGIN CERTIFICATE-----/g);
    if (keyMatches || certMatches) {
      findings.push({
        type: 'embedded-credentials',
        severity: 'high',
        description: `Found ${(keyMatches?.length || 0)} private key(s) and ${(certMatches?.length || 0)} certificate(s)`,
        keyCount: keyMatches?.length || 0,
        certCount: certMatches?.length || 0,
      });
    }
  } catch {
    // Binary file, can't read as text - expected
  }

  const hasFindings = findings.length > 0;
  return {
    ok: true,
    backend: 'reverse-engine',
    state: hasFindings ? 'PASS' : 'PASS',
    findings: {
      findings,
      errors,
      findingCount: findings.length,
      errorCount: errors.length,
      riskLevel: findings.some(f => f.severity === 'high') ? 'high' :
                 findings.some(f => f.severity === 'medium') ? 'medium' : 'low',
    },
    confidence: 75,
    limitations: ['Defensive audit is heuristic; manual review recommended for production use'],
    blockers: errors,
  };
}

export function detectUnsafeConfig(filePath) {
  // Heuristic check for unsafe configurations in text-based files
  try {
    const content = readFileSync(filePath, 'utf8');
    const issues = [];
    if (/debug\w*\s*[:=]\s*true/i.test(content)) issues.push('Debug mode enabled');
    if (/verify\w*\s*[:=]\s*false/i.test(content)) issues.push('Certificate verification disabled');
    if (/allow\w*\s*[:=]\s*true/i.test(content)) issues.push('Unrestricted access allowed');
    if (/(api[_-]?key|secret|token|passwd)\w*\s*[:=]\s*['"][^'"]{8,}['"]/i.test(content)) issues.push('Hardcoded secret detected');
    return {
      ok: true,
      backend: 'reverse-engine',
      state: EvidenceState.PASS,
      findings: { issues, issueCount: issues.length },
      confidence: 70,
      limitations: ['Pattern-based detection; manual review required'],
    };
  } catch {
    return {
      ok: false,
      backend: 'reverse-engine',
      state: EvidenceState.UNSUPPORTED,
      error: 'Cannot read file as text for config audit',
    };
  }
}

export function generateAuditReport(auditResults) {
  return {
    reportId: `audit-${Date.now().toString(36)}`,
    generatedAt: new Date().toISOString(),
    results: auditResults,
    summary: {
      total: auditResults.length,
      withFindings: auditResults.filter(r => r.findings?.findingCount > 0).length,
      highRisk: auditResults.filter(r => r.findings?.riskLevel === 'high').length,
      mediumRisk: auditResults.filter(r => r.findings?.riskLevel === 'medium').length,
      lowRisk: auditResults.filter(r => r.findings?.riskLevel === 'low').length,
    },
  };
}

// CLI mode
if (process.argv[1] && process.argv[1].includes('nova-reverse-adapters.mjs')) {
  console.log(JSON.stringify({
    dieBinary: findDieBinary(),
    flossAvailable: isBackendAvailable('floss'),
    reaAvailable: isBackendAvailable('rea'),
  }, null, 2));
}